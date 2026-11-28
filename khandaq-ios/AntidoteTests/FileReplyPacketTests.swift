// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (28.11.2026, groups-2811 SPEC item 2): a voice note, a photo, a video or a file sent with the reply bar open
 answers that message. A file has no text to carry the reply's header, so the header goes beside it: in lossless
 packet 191 between two people, in NGC custom packet 0x45 in a group, byte for byte as Android and the desktop send
 them. The vectors are the SPEC's: the file id 00..1F, the time 1795867200 (0x6B0AC240).
 */
final class FileReplyPacketTests: XCTestCase {
    /// Stands in for OCTTox: the 1:1 receive path reads only its delegate.
    @objc private final class FakeTox: NSObject {
        @objc var delegate: AnyObject?
    }

    /// Records what the 1:1 receive path hands over for a file reply.
    @objc private final class Sink: NSObject {
        var calls: [String] = []
        var arrived: XCTestExpectation?

        @objc(tox:friendFileReplyWithFileIdHex:header:friendNumber:)
        func fileReply(_ tox: AnyObject, fileIdHex: String, header: String, friendNumber: Int32) {
            calls.append("\(fileIdHex) \(friendNumber) \(header)")
            arrived?.fulfill()
        }
    }

    static let fileIdHex = "000102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F"
    static let time: UInt32 = 1_795_867_200
    static let header = "[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n[KQ/end]\n"
    static let cyrillicHeader = "[KQ|7|0F0E0D0C|1795867260000|Самина]\nНа месте\n[KQ/end]\n"

    static let friendVector = "bf4b510102000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f6b0ac2405b4b517c34327c41314232433344347c313739353836373230303030307c416d696e615d0a53656520796f7520617420666976650a5b4b512f656e645d0a"
    static let groupVector = "667788113435014502000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f6b0ac2405b4b517c34327c41314232433344347c313739353836373230303030307c416d696e615d0a53656520796f7520617420666976650a5b4b512f656e645d0a"
    static let cyrillicVector = "bf4b510102000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f6b0ac2405b4b517c377c30463045304430437c313739353836373236303030307cd0a1d0b0d0bcd0b8d0bdd0b05d0ad09dd0b020d0bcd0b5d181d182d0b50a5b4b512f656e645d0a"

    // MARK: The bytes of the SPEC

    func testTheOneToOnePacketIsTheVectorOfTheSpec() throws {
        XCTAssertEqual(Self.header.utf8.count, 62)
        let packet = try XCTUnwrap(OCTFileReplyPacket.friendPacket(fileIdHex: Self.fileIdHex, time: Self.time, header: Self.header))
        XCTAssertEqual(packet.count, 103)
        XCTAssertEqual(hex(packet), Self.friendVector)
    }

    func testTheGroupPacketIsTheVectorOfTheSpec() throws {
        let packet = try XCTUnwrap(OCTFileReplyPacket.groupPacket(fileIdHex: Self.fileIdHex, time: Self.time, header: Self.header))
        XCTAssertEqual(packet.count, 107)
        XCTAssertEqual(hex(packet), Self.groupVector)
    }

    func testACyrillicHeaderGoesAsItsUtf8() throws {
        XCTAssertEqual(Self.cyrillicHeader.utf8.count, 68)
        let packet = try XCTUnwrap(OCTFileReplyPacket.friendPacket(fileIdHex: Self.fileIdHex, time: Self.time, header: Self.cyrillicHeader))
        XCTAssertEqual(hex(packet), Self.cyrillicVector)
    }

    /// The header the app puts beside a file is the one a text reply carries, with an empty body.
    func testTheHeaderOfAFileIsTheHeaderOfATextReplyWithoutItsBody() {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = 42
        meta.senderPubkeyTail = "A1B2C3D4"
        meta.sortTimestampMs = 1_795_867_200_000
        meta.senderName = "Amina"
        meta.previewText = "See you at five"
        XCTAssertEqual(MessageReplyHelper.encode(meta, bodyText: ""), Self.header)
        XCTAssertTrue(OCTFileReplyPacket.isReplyHeader(MessageReplyHelper.encode(meta, bodyText: "")))
    }

    func testThePacketsReadBackAsTheirReply() throws {
        let friend = bytes(Self.friendVector)
        let fromFriend = try XCTUnwrap(friend.withUnsafeBufferPointer {
            OCTFileReplyPacket.reply(friendBytes: $0.baseAddress, length: $0.count)
        })
        XCTAssertEqual(fromFriend.fileIdHex, Self.fileIdHex)
        XCTAssertEqual(fromFriend.time, Self.time)
        XCTAssertEqual(fromFriend.header, Self.header)

        let group = try XCTUnwrap(OCTFileReplyPacket.reply(groupPacket: Data(bytes(Self.groupVector))))
        XCTAssertEqual(group.fileIdHex, Self.fileIdHex)
        XCTAssertEqual(group.header, Self.header)

        let cyrillic = bytes(Self.cyrillicVector)
        let named = try XCTUnwrap(cyrillic.withUnsafeBufferPointer {
            OCTFileReplyPacket.reply(friendBytes: $0.baseAddress, length: $0.count)
        })
        XCTAssertEqual(named.header, Self.cyrillicHeader)
    }

    // MARK: What is not a reply

    func testAHeaderIsAReplyHeaderWithNothingAfterItsFooter() {
        XCTAssertTrue(OCTFileReplyPacket.isReplyHeader(Self.header))
        XCTAssertTrue(OCTFileReplyPacket.isReplyHeader(Self.cyrillicHeader))
        XCTAssertFalse(OCTFileReplyPacket.isReplyHeader(Self.header + "On my way"), "a header with a body")
        XCTAssertFalse(OCTFileReplyPacket.isReplyHeader("[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n[KQ/end]"),
                       "the footer without its line break")
        XCTAssertFalse(OCTFileReplyPacket.isReplyHeader("[KQ|42|A1B2C3D4|1795867200000|Amina]\nSee you at five\n"), "no footer")
        XCTAssertFalse(OCTFileReplyPacket.isReplyHeader("[KQ|x|A1B2C3D4|1795867200000|Amina]\nSee\n[KQ/end]\n"), "a local id of letters")
        XCTAssertFalse(OCTFileReplyPacket.isReplyHeader("[KQ|42|A1B2C3D4|soon|Amina]\nSee\n[KQ/end]\n"), "a time of letters")
        XCTAssertFalse(OCTFileReplyPacket.isReplyHeader("[KQ|42|A1B2C3D4]\nSee\n[KQ/end]\n"), "three fields")
        XCTAssertFalse(OCTFileReplyPacket.isReplyHeader("See you at five"))
        XCTAssertFalse(OCTFileReplyPacket.isReplyHeader(""))
        let long = "[KQ|42|A1B2C3D4|1795867200000|Amina]\n" + String(repeating: "a", count: 1_300) + "\n[KQ/end]\n"
        XCTAssertFalse(OCTFileReplyPacket.isReplyHeader(long), "more than 1300 bytes")
    }

    /// SPEC section 2, as settled for the three clients after review (28.11): the header ends exactly with
    /// "[KQ/end]\n". Android drops anything else, the desktop too; white space after the footer was let through here.
    func testAHeaderEndsExactlyWithItsFooterAndOneLineBreak() {
        let footerless = String(Self.header.dropLast("[KQ/end]\n".count))
        XCTAssertTrue(OCTFileReplyPacket.isReplyHeader(footerless + "[KQ/end]\n"))
        for (ending, what) in [("[KQ/end]", "no line break"),
                               ("[KQ/end]\r\n", "a CR LF"),
                               ("[KQ/end]\r", "a CR"),
                               ("[KQ/end] \n", "a space before the line break"),
                               ("[KQ/end]\n ", "a space after it"),
                               ("[KQ/end]\n\n", "an empty line after it"),
                               ("[KQ/end]\n\u{0}", "a NUL after it"),
                               ("[KQ/end]\n\u{200D}", "a joiner after it")] {
            XCTAssertFalse(OCTFileReplyPacket.isReplyHeader(footerless + ending), what)
        }

        let friend = bytes(Self.friendVector)
        XCTAssertNil(readFriend(Array(friend.dropLast()) + Array("\r\n".utf8)), "a 191 whose header ends with CR LF")
        XCTAssertNil(readFriend(friend + [0x20]), "a 191 with a space after its header")
        let group = bytes(Self.groupVector)
        XCTAssertNil(OCTFileReplyPacket.reply(groupPacket: Data(group.dropLast())), "a 0x45 whose header lost its line break")
    }

    func testNoPacketIsMadeOfABadIdOrHeader() {
        XCTAssertNil(OCTFileReplyPacket.friendPacket(fileIdHex: String(Self.fileIdHex.dropLast(2)), time: Self.time, header: Self.header))
        XCTAssertNil(OCTFileReplyPacket.friendPacket(fileIdHex: String(repeating: "G", count: 64), time: Self.time, header: Self.header))
        XCTAssertNil(OCTFileReplyPacket.friendPacket(fileIdHex: Self.fileIdHex, time: Self.time, header: Self.header + "body"))
        XCTAssertNil(OCTFileReplyPacket.groupPacket(fileIdHex: "", time: Self.time, header: Self.header))
    }

    func testAPacketOfAnotherShapeIsNoReply() {
        let friend = bytes(Self.friendVector)
        for (offset, value) in [(0, UInt8(190)), (1, 0x4C), (2, 0x52), (3, 2), (4, 1)] {
            var packet = friend
            packet[offset] = value
            XCTAssertNil(readFriend(packet), "byte \(offset) set to \(value)")
        }
        XCTAssertNil(readFriend(Array(friend.prefix(41))), "no header")
        XCTAssertNil(readFriend(friend + Array("On my way".utf8)), "a header with a body")
        XCTAssertNil(readFriend(Array(friend.prefix(41)) + [0xFF, 0xFE]), "a header that is no UTF-8")

        let group = bytes(Self.groupVector)
        for (offset, value) in [(0, UInt8(0x67)), (6, 2), (7, 0x41), (8, 1)] {
            var packet = group
            packet[offset] = value
            XCTAssertNil(OCTFileReplyPacket.reply(groupPacket: Data(packet)), "byte \(offset) set to \(value)")
        }
        XCTAssertNil(OCTFileReplyPacket.reply(groupPacket: Data(group.prefix(45))), "no header")
    }

    // MARK: The receive paths

    func testAReplyFromTheFriendReachesTheDelegate() {
        XCTAssertEqual(deliver(bytes(Self.friendVector)), ["\(Self.fileIdHex) 5 \(Self.header)"])
        XCTAssertEqual(deliver(bytes(Self.cyrillicVector)), ["\(Self.fileIdHex) 5 \(Self.cyrillicHeader)"])
    }

    func testABadReplyFromTheFriendIsDroppedQuietly() {
        var other = bytes(Self.friendVector)
        other[3] = 2
        XCTAssertEqual(deliver(other, expectingCall: false), [], "another version")
        XCTAssertEqual(deliver(bytes(Self.friendVector) + Array("x".utf8), expectingCall: false), [], "a header with a body")
    }

    /// Without a profile behind it the group path stops after reading the packet: YES means it took the bytes for its
    /// own kind (a malformed one too, dropped), NO that it left them for another reader.
    func testTheGroupPathTakesItsOwnKindAlone() {
        let groups = OCTSubmanagerGroupsImpl()
        let reply = Data(bytes(Self.groupVector))
        XCTAssertTrue(groups.handleIncomingGroupFileReplyPacket(withGroupNumber: 0, peerId: 1, data: reply))
        XCTAssertTrue(groups.handleIncomingGroupFileReplyPacket(withGroupNumber: 0, peerId: 1, data: reply.prefix(45)),
                      "a malformed 0x45 went to another reader")

        var edit = bytes(Self.groupVector)
        edit[7] = 0x41
        XCTAssertFalse(groups.handleIncomingGroupFileReplyPacket(withGroupNumber: 0, peerId: 1, data: Data(edit)))
        XCTAssertFalse(groups.handleIncomingGroupEditPacket(withGroupNumber: 0, peerId: 1, data: reply), "a file reply was taken for an edit")
        XCTAssertFalse(groups.handleIncomingGroupDeletePacket(withGroupNumber: 0, peerId: 1, data: reply))
        XCTAssertFalse(groups.handleIncomingGroupReactionPacket(withGroupNumber: 0, peerId: 1, data: reply))
    }

    // MARK: Replies that come before their file

    func testAReplyWaitsTwoMinutesForItsFile() {
        var now: TimeInterval = 1_000
        let store: OCTFileReplyWaitingStore = OCTFileReplyWaitingStore(lifetime: 120, capacity: 64) { now }
        store.keep(header: Self.header, senderKey: "ab", fileIdHex: "cd")
        now += 119
        XCTAssertEqual(store.takeHeader(senderKey: "AB", fileIdHex: "CD"), Self.header, "the key and the id are hex in any case")
        XCTAssertNil(store.takeHeader(senderKey: "AB", fileIdHex: "CD"), "a reply was taken twice")

        store.keep(header: Self.header, senderKey: "ab", fileIdHex: "cd")
        now += 121
        XCTAssertNil(store.takeHeader(senderKey: "ab", fileIdHex: "cd"), "a reply outlived its two minutes")
        XCTAssertEqual(store.count, 0)
    }

    func testAReplyIsKeptForItsSenderAndItsFileAlone() {
        let store: OCTFileReplyWaitingStore = OCTFileReplyWaitingStore(lifetime: 120, capacity: 64) { 0 }
        store.keep(header: Self.header, senderKey: "ab", fileIdHex: "cd")
        XCTAssertNil(store.takeHeader(senderKey: "ef", fileIdHex: "cd"), "another member took the reply")
        XCTAssertNil(store.takeHeader(senderKey: "ab", fileIdHex: "ef"), "another file took the reply")
        store.keep(header: Self.cyrillicHeader, senderKey: "ab", fileIdHex: "cd")
        XCTAssertEqual(store.count, 1, "a second reply for the file did not replace the first")
        XCTAssertEqual(store.takeHeader(senderKey: "ab", fileIdHex: "cd"), Self.cyrillicHeader)
    }

    /// Unknown ids do not pile up: 64 at most, the oldest going first.
    func testTheStoreKeepsSixtyFourRepliesTheOldestGoingFirst() {
        let store: OCTFileReplyWaitingStore = OCTFileReplyWaitingStore(lifetime: 120, capacity: 64) { 0 }
        for index in 0..<70 {
            store.keep(header: Self.header, senderKey: "ab", fileIdHex: String(format: "%02X", index))
        }
        XCTAssertEqual(store.count, 64)
        XCTAssertNil(store.takeHeader(senderKey: "ab", fileIdHex: "05"))
        XCTAssertEqual(store.takeHeader(senderKey: "ab", fileIdHex: "06"), Self.header)
        XCTAssertEqual(store.takeHeader(senderKey: "ab", fileIdHex: "45"), Self.header)
    }

    // MARK: - Helpers

    private func readFriend(_ packet: [UInt8]) -> OCTFileReplyPacket? {
        return packet.withUnsafeBufferPointer {
            OCTFileReplyPacket.reply(friendBytes: $0.baseAddress, length: $0.count)
        }
    }

    /// Hands a 1:1 packet from friend 5 to objcTox and returns what reached the delegate.
    private func deliver(_ packet: [UInt8], expectingCall: Bool = true) -> [String] {
        let sink = Sink()
        let arrived = expectation(description: "the packet reached the delegate")
        arrived.isInverted = !expectingCall
        sink.arrived = arrived
        let tox = FakeTox()
        tox.delegate = sink
        let userData = Unmanaged.passUnretained(tox).toOpaque()
        packet.withUnsafeBufferPointer { bytes in
            friendLosslessPacketCallback(nil, 5, bytes.baseAddress, bytes.count, userData)
        }
        // The receive path hops to the main queue before it calls the delegate.
        wait(for: [arrived], timeout: expectingCall ? 2 : 0.3)
        return sink.calls
    }

    private func bytes(_ hex: String) -> [UInt8] {
        var result: [UInt8] = []
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            result.append(UInt8(hex[index..<next], radix: 16)!)
            index = next
        }
        return result
    }

    private func hex(_ data: Data) -> String {
        return data.map { String(format: "%02x", $0) }.joined()
    }
}

/**
 The rows a file reply lands on, in a profile of the test's own: the friend's file takes the reply its packet 191 names
 it with, once, and our own file never takes one from the friend; a reply that comes before its file waits for the
 file's row. Our own file sent as a reply goes out with its header in 191.
 */
final class FriendFileReplyRowTests: XCTestCase {
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var tox: ReplyTox?
    private var dataSource: ReplyDataSource?
    private var files: OCTSubmanagerFilesImpl?
    private var friend: OCTFriend?
    private var chat: OCTChat?

    private let friendKey = String(repeating: "C4", count: 32)
    private let header = FileReplyPacketTests.header
    private let fileIdHex = FileReplyPacketTests.fileIdHex

    override func setUp() {
        super.setUp()
        do {
            try makeProfile()
        }
        catch {
            XCTFail("no profile to receive in: \(error)")
        }
    }

    override func tearDown() {
        files = nil
        dataSource = nil
        tox = nil
        chat = nil
        friend = nil
        realmManager = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    func testTheReplyLandsOnTheRowOfTheFriendsFile() throws {
        let row = try storeFile(from: friend, fileIdHex: fileIdHex.lowercased())

        try XCTUnwrap(files).receiveFileReply(tox: nil, fileIdHex: fileIdHex, header: header, friendNumber: 5)

        XCTAssertEqual(replyHeader(of: row), header)
        XCTAssertEqual(MessageReplyHelper.parse(replyHeader(of: row)).reply?.previewText, "See you at five")
    }

    func testARowThatHasAReplyKeepsIt() throws {
        let row = try storeFile(from: friend, fileIdHex: fileIdHex)
        let files = try XCTUnwrap(self.files)
        files.receiveFileReply(tox: nil, fileIdHex: fileIdHex, header: header, friendNumber: 5)

        files.receiveFileReply(tox: nil, fileIdHex: fileIdHex, header: FileReplyPacketTests.cyrillicHeader, friendNumber: 5)

        XCTAssertEqual(replyHeader(of: row), header, "a second packet changed the reply")
    }

    func testAReplyForAFileOfOursIsIgnored() throws {
        let ours = try storeFile(from: nil, fileIdHex: fileIdHex)

        try XCTUnwrap(files).receiveFileReply(tox: nil, fileIdHex: fileIdHex, header: header, friendNumber: 5)

        XCTAssertNil(replyHeader(of: ours), "the friend gave our file a reply")
        XCTAssertEqual(waiting()?.count, 0, "the reply waits for a file of ours")
    }

    func testAHeaderWithABodyIsDropped() throws {
        let row = try storeFile(from: friend, fileIdHex: fileIdHex)

        try XCTUnwrap(files).receiveFileReply(tox: nil, fileIdHex: fileIdHex, header: header + "On my way", friendNumber: 5)

        XCTAssertNil(replyHeader(of: row))
    }

    func testAReplyThatComesBeforeItsFileWaitsForTheRow() throws {
        let files = try XCTUnwrap(self.files)
        files.receiveFileReply(tox: nil, fileIdHex: fileIdHex, header: header, friendNumber: 5)
        XCTAssertEqual(waiting()?.count, 1, "the reply did not wait")

        let row = try storeFile(from: friend, fileIdHex: fileIdHex)
        files.takeWaitingFileReply(for: row, friend: try XCTUnwrap(friend))

        XCTAssertEqual(replyHeader(of: row), header)
        XCTAssertEqual(waiting()?.count, 0)
    }

    func testOurFileSentAsAReplyGoesWithItsHeaderIn191() throws {
        let ours = try storeFile(from: nil, fileIdHex: fileIdHex, replyHeader: header)

        try XCTUnwrap(files).sendFileReply(of: ours, friendNumber: 5)

        let packets = try XCTUnwrap(tox).packets
        XCTAssertEqual(packets.count, 1)
        let packet = [UInt8](try XCTUnwrap(packets.first))
        let vector = [UInt8](Data(hexString: FileReplyPacketTests.friendVector))
        XCTAssertEqual(Array(packet.prefix(37)), Array(vector.prefix(37)), "the packet names another file")
        XCTAssertEqual(Array(packet.dropFirst(41)), Array(vector.dropFirst(41)), "the header changed on its way")
    }

    func testAFileThatAnswersNothingSendsNoPacket() throws {
        let ours = try storeFile(from: nil, fileIdHex: fileIdHex)

        try XCTUnwrap(files).sendFileReply(of: ours, friendNumber: 5)

        XCTAssertEqual(try XCTUnwrap(tox).packets.count, 0)
    }

    // MARK: - Helpers

    private func makeProfile() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("file-reply-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory

        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = friendKey
        friend.capabilities2 = ""
        realmManager.add(friend)
        self.chat = realmManager.getOrCreateChat(with: friend)
        self.friend = friend
        self.realmManager = realmManager

        let tox = ReplyTox(friendKey: friendKey)
        let dataSource = ReplyDataSource(tox: tox, realmManager: realmManager)
        let files = try appClass("OCTSubmanagerFilesImpl", as: NSObject.Type.self).init()
        files.setValue(dataSource, forKey: "dataSource")
        self.tox = tox
        self.dataSource = dataSource
        // The app's copy of the class, which this bundle's Swift does not take for its own.
        self.files = unsafeBitCast(files, to: OCTSubmanagerFilesImpl.self)
    }

    /// objcTox and Realm are linked into this test bundle as well as into the app, and the two copies do not mix
    /// (OwnCaptionOrderTests): every objcTox object of the test is made from the class of its name.
    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    /// A file of the friend's (`sender`) or ours (nil), as objcTox stores one, with its Tox file id.
    private func storeFile(from sender: OCTFriend?, fileIdHex: String, replyHeader: String? = nil) throws -> OCTMessageAbstract {
        let realmManager = try XCTUnwrap(self.realmManager)
        let path = try XCTUnwrap(directory).appendingPathComponent("\(UUID().uuidString).m4a").path
        let message = try XCTUnwrap(realmManager.addMessage(withFileNumber: 0, fileType: .ready, fileSize: 48_000, fileName: "voice.m4a",
                                                            filePath: path, fileUTI: nil, chat: try XCTUnwrap(chat), sender: sender))
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        message.messageFile?.fileIdHex = fileIdHex
        message.messageFile?.replyHeader = replyHeader
        try realm.commitWriteTransaction()
        return message
    }

    private func replyHeader(of message: OCTMessageAbstract) -> String? {
        return message.value(forKeyPath: "messageFile.replyHeader") as? String
    }

    private func waiting() -> OCTFileReplyWaitingStore? {
        guard let store = files?.value(forKey: "fileRepliesWaiting") as AnyObject? else {
            return nil
        }
        return unsafeBitCast(store, to: OCTFileReplyWaitingStore.self)
    }
}

/// Stands in for OCTTox: friend 5 is the friend of the test, and every packet goes out and is kept.
private final class ReplyTox: NSObject {
    private let friendKey: String
    private(set) var packets: [Data] = []

    init(friendKey: String) {
        self.friendKey = friendKey
        super.init()
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(fromFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return friendNumber == 5 ? friendKey : nil
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        packets.append(bytes)
        return true
    }
}

/// What OCTSubmanagerFilesImpl asks of OCTManager while it takes or sends a file reply.
private final class ReplyDataSource: NSObject {
    private let tox: ReplyTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: ReplyTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }
}

private extension Data {
    init(hexString: String) {
        var bytes: [UInt8] = []
        var index = hexString.startIndex
        while index < hexString.endIndex {
            let next = hexString.index(index, offsetBy: 2)
            bytes.append(UInt8(hexString[index..<next], radix: 16) ?? 0)
            index = next
        }
        self.init(bytes)
    }
}
