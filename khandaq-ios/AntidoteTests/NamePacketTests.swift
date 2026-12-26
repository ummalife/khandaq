// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import UserNotifications
import XCTest
@testable import Antidote

/**
 KHANDAQ (names, docs/NAMES.md §4, §9, §12.3): the names inside Khandaq packets, which the sender writes and nobody
 signs. A text of the history sync (0x02) is stored and shown under the name the members list gives its author's key
 (finding X-4), its 25-byte field is cut on a letter's boundary by the sender and read whole by the receiver; a push
 preview is titled with the names this device gives the contact and the group (finding X-2); the author over a quote is
 named by this device; a mention stands only with the handle this client makes for that key. objcTox and Realm objects
 are of the app's copy of their classes (OwnCaptionOrderTests says why).
 */
final class NamePacketTests: XCTestCase {
    private let authorKey = String(repeating: "A17A", count: 16)
    private let otherKey = String(repeating: "B0B1", count: 16)
    private let groupId = String(repeating: "6A1D", count: 16)
    /// The member that serves the history.
    private let relayPeer: UInt32 = 7
    private let fsi = "\u{2068}"
    private let pdi = "\u{2069}"
    private var bed: GroupTestBed?

    override func tearDown() {
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    // MARK: - History sync 0x02

    func testAHistoryTextUnderAForgedNameIsStoredAndShownUnderTheLocalNameOfItsKey() throws {
        let bed = try makeBed()
        try listMember(authorKey, name: "Иса", peerId: 9, in: bed)

        serve(historyPacket(id: 301, author: authorKey, name: Array("Admin".utf8), text: "Salam"), to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the history text was not stored")
        XCTAssertEqual(storedName(of: row), "Иса", "the row was frozen under the name the packet gave")
        XCTAssertEqual(AirGroupTranscript.peerName(of: row, in: bed.chat, groups: bed.groups), "Иса")
    }

    func testAHistoryTextOfAnAuthorNobodyListsShowsThePacketsNameCleanedUntilTheyAreListed() throws {
        let bed = try makeBed()
        let forged = "Ad\u{202E}min\u{200B}"

        serve(historyPacket(id: 302, author: authorKey, name: Array(forged.utf8), text: "Who is this"), to: bed)

        let row = try XCTUnwrap(rows(in: bed).first, "the history text was not stored")
        XCTAssertEqual(storedName(of: row), forged, "the name is stored as it came")
        XCTAssertEqual(AirGroupTranscript.peerName(of: row, in: bed.chat, groups: bed.groups), "Admin")

        // Once the members list names the key, a row the history brought goes by that name, as rows stored before the
        // insert took the list's name do.
        try listMember(authorKey, name: "Иса", peerId: 9, in: bed)
        XCTAssertEqual(AirGroupTranscript.peerName(of: row, in: bed.chat, groups: bed.groups), "Иса")
    }

    func testTheNameFieldIsReadUpToItsPaddingWithEveryByteAndWithoutALetterCutOff() throws {
        let bed = try makeBed()
        let full = Array("ABCDEFGHIJKLMNOPQRSTUVWXY".utf8)
        let cutLetter = Array(String(repeating: "B", count: 23).utf8) + [0xD0]
        let paddedThenMore = Array("Иса".utf8) + [0x00] + Array("Admin".utf8)
        let invalidInside = Array("A".utf8) + [0xFF] + Array("B".utf8)
        let cases: [(name: [UInt8], text: String, stored: String)] = [
            (full, "one", "ABCDEFGHIJKLMNOPQRSTUVWXY"),
            (cutLetter, "two", String(repeating: "B", count: 23)),
            (paddedThenMore, "three", "Иса"),
            (invalidInside, "four", "A\u{FFFD}B"),
        ]

        for (index, item) in cases.enumerated() {
            serve(historyPacket(id: 310 + UInt32(index), author: authorKey, name: item.name, text: item.text), to: bed)
        }

        let stored = Dictionary(uniqueKeysWithValues: rows(in: bed).map { (text(of: $0), storedName(of: $0)) })
        for item in cases {
            XCTAssertEqual(stored[item.text], item.stored, "the name of \(item.text) was read as \(String(describing: stored[item.text]))")
        }
    }

    func testTheSenderCutsALongNameOnALettersBoundaryAndTheReceiverReadsItWhole() throws {
        let sender = try makeHistorySync(selfKey: authorKey)
        let names: [(name: String, sent: String)] = [
            (String(repeating: "A", count: 24) + "йB", String(repeating: "A", count: 24)),
            (String(repeating: "Иса", count: 5), String(repeating: "Иса", count: 4)),
            (String(repeating: "C", count: 23) + "👍🏽", String(repeating: "C", count: 23)),
        ]
        let bed = try makeBed()

        for (index, item) in names.enumerated() {
            let row = try outgoingRow(text: "cut \(index)", messageId: 400 + UInt32(index), name: item.name)
            let packet = try XCTUnwrap(sender.syncPacket(for: row, groupNumber: 0), "no packet for \(item.name)")
            let field = [UInt8](packet[48..<73])
            let used = field.firstIndex(of: 0) ?? field.count
            XCTAssertEqual(String(bytes: field[..<used], encoding: .utf8), item.sent, "the name was cut inside a letter: \(field)")
            XCTAssertTrue(field[used...].allSatisfy { $0 == 0 }, "the field is not padded with zeros")

            serve(packet, to: bed)
        }

        let stored = Dictionary(uniqueKeysWithValues: rows(in: bed).map { (text(of: $0), storedName(of: $0)) })
        for (index, item) in names.enumerated() {
            XCTAssertEqual(stored["cut \(index)"], item.sent)
        }
    }

    // MARK: - Push previews

    func testAPushIsTitledWithTheNamesThisDeviceGivesItsSenderAndItsGroup() throws {
        let names = PushNamesRecord(contacts: [PushNotifyRecord.key(of: authorKey): "Иса"],
                                    groups: [PushNotifyRecord.key(of: groupId): "Family"])

        let direct = try open(["v": 1, "k": "text", "b": "Salam", "n": "Мама"], names: names)
        XCTAssertEqual(direct.title, "Иса", "the contact is titled with the name they put in the preview")
        XCTAssertEqual(direct.body, "Salam")

        let group = try open(["v": 1, "k": "text", "b": "Salam", "n": "Мама", "gid": groupId, "g": "Khandaq Security"],
                             names: names)
        XCTAssertEqual(group.title, "Family")
        XCTAssertEqual(group.body, fsi + "Иса" + pdi + ": Salam")
    }

    func testAPushFromSomebodyThisDeviceDoesNotKnowShowsTheirNamesCleanedOnOneLine() throws {
        let direct = try open(["v": 1, "k": "text", "b": "Salam", "n": "Ma\u{202E}ma\n<b>"], names: nil)
        XCTAssertEqual(direct.title, KhandaqNames.sanitizeIncomingName("Ma\u{202E}ma\n<b>"))
        XCTAssertFalse(direct.title.contains("\n"))
        XCTAssertFalse(direct.title.unicodeScalars.contains { $0.value == 0x202E })

        let group = try open(["v": 1, "k": "text", "b": "Salam", "n": "Bilal\nAdmin", "gid": groupId, "g": "Gr\u{202E}oup\nNews"],
                             names: PushNamesRecord(contacts: [:], groups: [:]))
        XCTAssertEqual(group.title, "Group News")
        XCTAssertFalse(group.body.contains("\n"), "a line break of a name reached the body: \(group.body.debugDescription)")
        XCTAssertTrue(group.body.hasPrefix(fsi + KhandaqNames.sanitizeIncomingName("Bilal\nAdmin") + pdi + ": "))
    }

    func testTheAppMirrorsItsNamesByHashedKeysOnly() throws {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = authorKey
        friend.name = "Ma\u{202E}ma"
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupChatIdHex = groupId
        chat.groupName = "Fam\u{202E}ily\n"

        let record = PushNameMirror.record(friends: [friend], groups: [chat])

        XCTAssertEqual(record.contactName(authorKey), friend.displayName)
        XCTAssertEqual(record.contactName(authorKey.lowercased()), friend.displayName)
        XCTAssertEqual(record.groupName(groupId), "Family")
        let json = String(decoding: try JSONEncoder().encode(record), as: UTF8.self)
        XCTAssertFalse(json.uppercased().contains(authorKey), "a contact's key is in the record in the clear")
        XCTAssertFalse(json.uppercased().contains(groupId), "a group's id is in the record in the clear")
    }

    // MARK: - Reply headers

    func testTheAuthorOverAQuoteIsNamedByThisDeviceAndTheHeadersNameOnlyCleaned() throws {
        let tail = MessageReplyHelper.pubkeyTail(authorKey)
        let forged = "Ad\u{202E}min<b>"
        let text = "[KQ|1|\(tail)|1700000000000|\(forged)]\nThe quoted words\n[KQ/end]\nMy answer"

        let reply = try XCTUnwrap(MessageReplyHelper.parse(text).reply)
        XCTAssertEqual(reply.senderName, NameDisplay.clean(forged))
        XCTAssertFalse(reply.senderName.contains("<"))

        let known = ReplyAuthorNames([(key: authorKey, name: "Иса"), (key: otherKey, name: "Bilal")])
        XCTAssertEqual(MessageReplyHelper.namedLocally(reply, by: known)?.senderName, "Иса")

        let unknown = ReplyAuthorNames([(key: otherKey, name: "Bilal")])
        XCTAssertEqual(MessageReplyHelper.namedLocally(reply, by: unknown)?.senderName, NameDisplay.clean(forged))

        // Two keys that share the tail name nobody.
        let twin = String(otherKey.prefix(56)) + tail
        let shared = ReplyAuthorNames([(key: authorKey, name: "Иса"), (key: twin, name: "Impostor")])
        XCTAssertEqual(MessageReplyHelper.namedLocally(reply, by: shared)?.senderName, NameDisplay.clean(forged))
    }

    // MARK: - Mentions

    func testAMentionStandsOnlyWithTheHandleThisClientMakesForItsKey() {
        let shortKey = String(authorKey.prefix(60))
        let thirdKey = String(repeating: "C3C4", count: 16)
        let members = [
            AirGroupMember(peerId: 1, name: "Amina", publicKey: authorKey, role: .user, isOnline: true, lastSeen: 0, isSelf: false),
            AirGroupMember(peerId: 2, name: "Agent 007", publicKey: otherKey, role: .user, isOnline: true, lastSeen: 0, isSelf: false),
        ]
        let handles = GroupMentionHelper.handles(for: members)
        let aminaHandle = handles[authorKey] ?? ""
        let block = GroupMentionHelper.mentionBlockPrefix
            + "\(authorKey):\(aminaHandle);\(otherKey):Admin;\(shortKey):Amina;\(thirdKey):<script>"
            + GroupMentionHelper.mentionBlockSuffix

        let parsed = GroupMentionHelper.parse(block + "\nSalam @\(aminaHandle)")

        XCTAssertEqual(aminaHandle, "Amina")
        XCTAssertEqual(parsed.mentions.map { $0.pubkey }, [authorKey, otherKey],
                       "a key that is not 64 hex digits or a handle that is not one was read")
        let verified = GroupMentionHelper.verified(parsed.mentions, handles: handles)
        XCTAssertEqual(verified.map { $0.pubkey }, [authorKey], "a mention under a handle the sender chose was kept")
        XCTAssertNotEqual(handles[otherKey]?.lowercased(), "admin")
    }

    // MARK: - Helpers

    private func makeBed() throws -> GroupTestBed {
        let bed = try GroupTestBed(peerName: "AZ iOS", privacy: .public)
        self.bed = bed
        return bed
    }

    /// The members list of the bed's group names `key` `name`, as objcTox keeps a member toxcore listed.
    private func listMember(_ key: String, name: String, peerId: Int32, in bed: GroupTestBed) throws {
        let row = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        row.uniqueIdentifier = "\(bed.chat.uniqueIdentifier ?? ""):\(peerId)"
        row.chatUniqueIdentifier = bed.chat.uniqueIdentifier
        row.peerId = peerId
        row.peerPublicKeyHex = key.lowercased()
        row.peerName = name
        row.peerRole = Int32(OCTToxGroupRole.user.rawValue)
        bed.realmManager.add(row)
    }

    /// A text of the history sync (type 0x02) sent ten minutes ago: magic, layer 1, type 2, the message id, the author's
    /// key, the time, the name field of 25 bytes (`name`, padded with zeros), the text.
    private func historyPacket(id: UInt32, author: String, name: [UInt8], text: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]
        bytes += bigEndian(id)
        bytes += hexBytes(author)
        bytes += bigEndian(UInt32(Date().timeIntervalSince1970 - 600))
        let field = Array(name.prefix(25))
        bytes += field + [UInt8](repeating: 0, count: 25 - field.count)
        bytes += Array(text.utf8)
        return Data(bytes)
    }

    private func serve(_ packet: Data, to bed: GroupTestBed) {
        bed.impl.setupHistSyncIfNeeded()
        bed.impl.histSync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: relayPeer, data: packet)
    }

    /// A history sync that builds the packets of this device, whose key in the group is `selfKey`.
    private func makeHistorySync(selfKey: String) throws -> OCTNgcGroupHistSync {
        return try XCTUnwrap(GroupTestBed.appClass("OCTNgcGroupHistSync", as: OCTNgcGroupHistSync.Type.self).init(
            sendPrivatePacketBlock: { _, _, _, _ in true },
            peerPublicKeyBlock: { _, _ in nil },
            peerNameForPeerIdBlock: { _, _ in nil },
            defaultPeerNameBlock: { "Member" },
            selfPublicKeyBlock: { _ in selfKey },
            peerIdForPublicKeyBlock: { _, _ in 0 },
            isPublicGroupBlock: { _ in false },
            selfPeerIdBlock: { _ in 0 },
            peerIdsBlock: { _ in [] },
            chatForGroupBlock: { _, _ in nil },
            messagesToSyncBlock: { _ in [] },
            messageExistsBlock: { _, _, _, _, _, _, _ in false },
            fileExistsBlock: { _, _ in false },
            insertSyncedMessageBlock: { _, _, _, _, _, _, _, _, _ in nil },
            insertSyncedFileBlock: { _, _, _, _, _, _, _, _, _, _, _ in nil },
            incomingFilesDirectoryBlock: { _ in NSTemporaryDirectory() },
            fileUTIBlock: { _ in "public.data" },
            isBlockedPeerBlock: { _, _ in false },
            deliveryReceiptBlock: { _, _, _ in },
            fileSyncConfirmationBlock: { _, _, _ in }))
    }

    /// A text this device sent in a group, under its name `name`.
    private func outgoingRow(text: String, messageId: UInt32, name: String) throws -> OCTMessageAbstract {
        let body = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        body.text = text
        body.messageId = OCTToxMessageId(messageId)
        body.groupPeerName = name
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = "names-group"
        message.dateInterval = Date().timeIntervalSince1970 - 300
        message.groupSenderPeerId = 0
        message.messageText = body
        return message
    }

    /// The messages of the group's chat, system lines left out.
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

    private func text(of row: OCTMessageAbstract) -> String {
        return (row as NSObject).value(forKeyPath: "messageText.text") as? String ?? "?"
    }

    private func storedName(of row: OCTMessageAbstract) -> String? {
        return (row as NSObject).value(forKeyPath: "messageText.groupPeerName") as? String
    }

    /// What the push extension shows for a preview with `fields`, sealed for this device by `authorKey`.
    private func open(_ fields: [String: Any], names: PushNamesRecord?) throws -> (title: String, body: String) {
        let masterKey = Data((0..<32).map { UInt8($0) })
        var payload = fields
        payload["ts"] = Date().timeIntervalSince1970
        let plaintext = try JSONSerialization.data(withJSONObject: payload)
        let key = try XCTUnwrap(PushPreviewCrypto.contactKey(masterKey: masterKey, publicKeyHex: authorKey))
        let box = try ChaChaPoly.seal(plaintext, using: key, authenticating: PushPreviewCrypto.associatedData)
        let sealed = (Data([PushPreviewCrypto.sealVersion]) + box.combined).base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
        let content = UNMutableNotificationContent()
        content.title = "Khandaq"
        content.body = "New message"

        let opened = PushPreviewPresenter.apply(to: content,
                                                userInfo: ["khq_pv": sealed, "sender_pubkey": authorKey],
                                                masterKey: masterKey,
                                                allowedSenders: Data(hexBytes(authorKey)),
                                                showsContent: true,
                                                language: "en",
                                                names: names)
        XCTAssertTrue(opened, "the preview did not open")
        return (content.title, content.body)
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
}
