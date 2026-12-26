// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 The shared minimum (redesign stage 3, item 10). Replies, edits, deletions and reactions travel as the
 KQ packets Android sends: 186, 187 and 188 between two people, 0x41, 0x42 and 0x43 in a group; read
 receipts (0.2.57) as 189 between two people. Each test hands objcTox's receive path the exact bytes
 Android builds and checks what comes out, and that a packet of another shape is left alone. Markup
 this build cannot read is shown in words, never as a service string.
 */
class AirPacketTests: XCTestCase {
    /// Stands in for OCTTox: the 1:1 receive path reads only its delegate.
    @objc private final class FakeTox: NSObject {
        @objc var delegate: AnyObject?
    }

    /// Records what the 1:1 receive path hands over, by the selectors of OCTToxDelegate.
    @objc private final class Sink: NSObject {
        var calls: [String] = []
        var arrived: XCTestExpectation?

        private func record(_ call: String) {
            calls.append(call)
            arrived?.fulfill()
        }

        @objc(tox:friendMessageEditWithMsgv3Hash:newText:editTs:friendNumber:)
        func edit(_ tox: AnyObject, hash: String, newText: String, editTs: UInt32, friendNumber: Int32) {
            record("edit \(hash) \(editTs) \(friendNumber) \(newText)")
        }

        @objc(tox:friendMessageDeleteWithMsgv3Hash:friendNumber:)
        func deleteText(_ tox: AnyObject, hash: String, friendNumber: Int32) {
            record("delete text \(hash) \(friendNumber)")
        }

        @objc(tox:friendMessageDeleteWithFileIdHex:friendNumber:)
        func deleteFile(_ tox: AnyObject, fileId: String, friendNumber: Int32) {
            record("delete file \(fileId) \(friendNumber)")
        }

        @objc(tox:friendMessageReactionWithMsgv3Hash:emoji:add:friendNumber:)
        func reactText(_ tox: AnyObject, hash: String, emoji: String, add: Bool, friendNumber: Int32) {
            record("react text \(hash) \(emoji) \(add) \(friendNumber)")
        }

        @objc(tox:friendFileReactionWithFileIdHex:emoji:add:friendNumber:)
        func reactFile(_ tox: AnyObject, fileId: String, emoji: String, add: Bool, friendNumber: Int32) {
            record("react file \(fileId) \(emoji) \(add) \(friendNumber)")
        }

        @objc(tox:friendSeenWithAnchorType:anchorHex:seenTime:friendNumber:)
        func seen(_ tox: AnyObject, anchorType: UInt8, anchorHex: String, seenTime: UInt32, friendNumber: Int32) {
            record("seen \(anchorType) \(anchorHex) \(seenTime) \(friendNumber)")
        }

        @objc(tox:friendGroupInviteMemberWithReason:groupChatIdHex:memberPublicKeyHex:friendNumber:)
        func inviteMember(_ tox: AnyObject, reason: UInt8, groupChatIdHex: String, memberPublicKeyHex: String, friendNumber: Int32) {
            record("invite member \(reason) \(groupChatIdHex) \(memberPublicKeyHex) \(friendNumber)")
        }
    }

    /// The beds of the tests of 162 and of 0x43 on a member's text, and what their submanagers hold weakly (their data
    /// sources and delegates).
    private var beds: [GroupTestBed] = []
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    private let anchor = [UInt8](0..<32)
    private let anchorHex = "000102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F"
    private let thumbsUp = "\u{1F44D}"
    private let groupMagic: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01]

    private func bytes(_ parts: [UInt8]...) -> [UInt8] {
        return parts.flatMap { $0 }
    }

    private func bigEndian(_ value: UInt32) -> [UInt8] {
        return [UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)]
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

    // MARK: 186, 187, 188 between two people

    func testAnEditFromAndroidArrivesWithItsMessageTimeAndText() {
        let text = "Салам, исправил"
        let packet = bytes([186, 0x4B, 0x51, 1], anchor, bigEndian(16_909_060), Array(text.utf8))
        XCTAssertEqual(deliver(packet), ["edit \(anchorHex) 16909060 5 \(text)"])
    }

    /// Version 2 since task 50 (docs/LONG-TEXTS.md 6.2): an edit of up to 4096 characters in slices of 1331 bytes, after
    /// the header its slice's index and the count of slices. One slice of one is the whole edit.
    func testAnEditOfVersionTwoInOneSliceArrives() {
        let packet = bytes([186, 0x4B, 0x51, 2], anchor, bigEndian(16_909_060), [0, 1], Array("Салам".utf8))
        XCTAssertEqual(deliver(packet), ["edit \(anchorHex) 16909060 5 Салам"])
    }

    func testAPacketOfAnotherVersionOrLengthIsLeftAlone() {
        XCTAssertEqual(deliver(bytes([186, 0x4B, 0x51, 3], anchor, bigEndian(1), [0x78]), expectingCall: false), [])
        // Version 2 with no index and count of its slice.
        XCTAssertEqual(deliver(bytes([186, 0x4B, 0x51, 2], anchor, bigEndian(1), [0x78]), expectingCall: false), [])
        XCTAssertEqual(deliver(bytes([187, 0x4B, 0x51, 1], anchor, [0, 0, 1]), expectingCall: false), [])
        XCTAssertEqual(deliver(bytes([188, 0x4B, 0x51, 1, 3], anchor, bigEndian(1), [1, 1, 0x41]), expectingCall: false), [],
                       "an anchor of an unknown kind")
    }

    func testADeleteFromAndroidNamesTheTextOrTheFile() {
        XCTAssertEqual(deliver(bytes([187, 0x4B, 0x51, 1], anchor, bigEndian(1_700_000_000))), ["delete text \(anchorHex) 5"])
        XCTAssertEqual(deliver(bytes([187, 0x4B, 0x51, 1, 2], anchor, bigEndian(1_700_000_000))), ["delete file \(anchorHex) 5"])
    }

    func testAReactionFromAndroidNamesItsEmojiAndWhetherItIsAddedOrTaken() {
        let emoji = Array(thumbsUp.utf8)
        let add = bytes([188, 0x4B, 0x51, 1, 1], anchor, bigEndian(1_700_000_000), [1, UInt8(emoji.count)], emoji)
        XCTAssertEqual(deliver(add), ["react text \(anchorHex) \(thumbsUp) true 5"])

        let remove = bytes([188, 0x4B, 0x51, 1, 2], anchor, bigEndian(1_700_000_000), [0, 1, 0x2A])
        XCTAssertEqual(deliver(remove), ["react file \(anchorHex) * false 5"])

        let noEmoji = bytes([188, 0x4B, 0x51, 1, 1], anchor, bigEndian(1), [1, 0, 0x41])
        XCTAssertEqual(deliver(noEmoji, expectingCall: false), [])
    }

    // MARK: 189, a read receipt (0.2.57)

    /// The two test vectors of the read receipt SPEC, as all three clients send them.
    private var seenTextVector: [UInt8] {
        return bytes([0xBD, 0x4B, 0x51, 0x01, 0x01], anchor, [0x65, 0x53, 0xF1, 0x00])
    }

    private var seenFileVector: [UInt8] {
        return bytes([0xBD, 0x4B, 0x51, 0x01, 0x02], [UInt8](repeating: 0xFF, count: 32), [0, 0, 0, 0])
    }

    func testAReadReceiptNamesTheTextOrTheFileThePersonHasSeen() {
        XCTAssertEqual(seenTextVector.count, 41)
        XCTAssertEqual(deliver(seenTextVector), ["seen 1 \(anchorHex) \(0x6553F100) 5"])
        XCTAssertEqual(deliver(seenFileVector), ["seen 2 \(String(repeating: "F", count: 64)) 0 5"])
    }

    func testAReadReceiptOfAnotherShapeIsLeftAlone() {
        XCTAssertEqual(deliver(Array(seenTextVector.prefix(40)), expectingCall: false), [], "a byte short")
        XCTAssertEqual(deliver(seenTextVector + [0], expectingCall: false), [], "a byte over")
        for (offset, value) in [(1, UInt8(0x4C)), (2, 0x52), (3, 2), (4, 0), (4, 3)] {
            var packet = seenTextVector
            packet[offset] = value
            XCTAssertEqual(deliver(packet, expectingCall: false), [], "byte \(offset) set to \(value)")
        }
    }

    // MARK: 0x41, 0x42, 0x43 in a group

    /// Without a profile behind it the group path stops after reading the packet: YES means it took the
    /// bytes for its own kind, NO that it left them for another reader.
    private let groups = OCTSubmanagerGroupsImpl()

    func testAGroupEditFromAndroidIsTakenForAnEdit() {
        let edit = bytes(groupMagic, [0x41], bigEndian(7), bigEndian(1_700_000_000), Array("Исправил".utf8))
        XCTAssertTrue(groups.handleIncomingGroupEditPacket(withGroupNumber: 0, peerId: 1, data: Data(edit)))
        XCTAssertFalse(groups.handleIncomingGroupEditPacket(withGroupNumber: 0, peerId: 1, data: Data(Array(edit.prefix(15)))))
        var foreign = edit
        foreign[0] = 0x67
        XCTAssertFalse(groups.handleIncomingGroupEditPacket(withGroupNumber: 0, peerId: 1, data: Data(foreign)))
        XCTAssertFalse(groups.handleIncomingGroupDeletePacket(withGroupNumber: 0, peerId: 1, data: Data(edit)),
                       "an edit was taken for a delete")
    }

    func testAGroupDeleteFromAndroidIsTakenForATextOrAFile() {
        let text = bytes(groupMagic, [0x42], bigEndian(7), bigEndian(1_700_000_000))
        let file = bytes(groupMagic, [0x42, 0x02], anchor, bigEndian(1_700_000_000))
        XCTAssertEqual(text.count, 16)
        XCTAssertEqual(file.count, 45)
        XCTAssertTrue(groups.handleIncomingGroupDeletePacket(withGroupNumber: 0, peerId: 1, data: Data(text)))
        XCTAssertTrue(groups.handleIncomingGroupDeletePacket(withGroupNumber: 0, peerId: 1, data: Data(file)))
        XCTAssertFalse(groups.handleIncomingGroupDeletePacket(withGroupNumber: 0, peerId: 1, data: Data(bytes(text, [0, 0, 0, 0]))))
    }

    func testAGroupReactionFromAndroidIsTakenForAReaction() {
        let emoji = Array(thumbsUp.utf8)
        let author = [UInt8](repeating: 0xAB, count: 32)
        let reaction = bytes(groupMagic, [0x43, 0x01], anchor, author, bigEndian(1_700_000_000), [1, UInt8(emoji.count)], emoji)
        XCTAssertGreaterThanOrEqual(reaction.count, 80)
        XCTAssertTrue(groups.handleIncomingGroupReactionPacket(withGroupNumber: 0, peerId: 1, data: Data(reaction)))
        XCTAssertFalse(groups.handleIncomingGroupReactionPacket(withGroupNumber: 0, peerId: 1, data: Data(Array(reaction.prefix(79)))))
        var foreign = reaction
        foreign[7] = 0x44
        XCTAssertFalse(groups.handleIncomingGroupReactionPacket(withGroupNumber: 0, peerId: 1, data: Data(foreign)))
    }

    /// KHANDAQ (0.2.63): a reaction on a group file names the file's author. Android finds a file anchor by
    /// the author together with the hash, and up to 0.2.62 the author went out zero, so Android dropped every
    /// reaction an iPhone set on a group file. An author that is not known leaves the slot zero, as before.
    func testAReactionOnAGroupFileNamesItsAuthor() throws {
        let author = String(repeating: "c1", count: 32)
        let named = try XCTUnwrap(groups.kqGroupReactionPacket(forMsgIdHash: anchorHex, authorHex: author,
                                                               emoji: thumbsUp, add: true))
        let emoji = Array(thumbsUp.utf8)
        XCTAssertEqual([UInt8](named), bytes(groupMagic, [0x43, 0x02], anchor, [UInt8](repeating: 0xC1, count: 32),
                                             Array([UInt8](named)[73..<77]), [1, UInt8(emoji.count)], emoji))
        XCTAssertTrue(groups.handleIncomingGroupReactionPacket(withGroupNumber: 0, peerId: 1, data: named),
                      "the receive path no longer takes it for a reaction")

        for unknown in [nil, "", "c1c1", String(repeating: "zz", count: 32), String(repeating: "c1", count: 33)] {
            let packet = try XCTUnwrap(groups.kqGroupReactionPacket(forMsgIdHash: anchorHex, authorHex: unknown,
                                                                    emoji: thumbsUp, add: true))
            XCTAssertEqual(Array([UInt8](packet)[41..<73]), [UInt8](repeating: 0, count: 32),
                           "author \(unknown ?? "nil") was not left zero")
        }
    }

    // MARK: 0x43 on a member's text, by the key its row kept (inbox #73)

    /// KHANDAQ (inbox #73): a reaction from the desktop or Android names a member's text by the id toxcore gave it and
    /// its author's key, and it lands on the text whose row kept that key. It went by the author's name among the
    /// members toxcore lists now, so a reaction to the text of an author who is not listed now (offline, or gone) was
    /// dropped, and so was every reaction to a text of the group's history whose author was not listed when it came.
    func testAReactionToAMembersTextLandsByTheKeyItsRowKeptWhenItsAuthorIsNotListed() throws {
        let world = try reactionWorld()
        let live = try storeLiveText(messageId: 0x0BAD_F00D, peerId: 5, name: "Amina", key: aminaKey, in: world)
        let relayed = storeRelayedText(messageId: 0x1234_ABCD, key: aminaKey, name: "Amina", in: world)

        XCTAssertTrue(react(textReaction(messageId: 0x0BAD_F00D, author: aminaKey), in: world))
        XCTAssertTrue(react(textReaction(messageId: 0x1234_ABCD, author: aminaKey), in: world))

        XCTAssertEqual(reactions(of: live), [thumbsUp: [bilalKey]], "a live text")
        XCTAssertEqual(reactions(of: relayed), [thumbsUp: [bilalKey]], "a text of the group's history")
    }

    /// The same when its author is listed under another name now: the name the row froze is not theirs any more. A text
    /// of another member with the same id never takes it, and a row that kept no key still goes by the name its author
    /// has now, as before.
    func testAReactionToAMembersTextLandsByTheKeyWhenItsAuthorHasAnotherNameNow() throws {
        let world = try reactionWorld()
        try list(peerId: 5, name: "Amina K", key: aminaKey, in: world)
        try list(peerId: 9, name: "Chen", key: chenKey, in: world)
        let chens = try storeLiveText(messageId: 77, peerId: 9, name: "Chen", key: chenKey, in: world)
        let aminas = try storeLiveText(messageId: 77, peerId: 5, name: "Amina", key: aminaKey, in: world)
        let keyless = try storeLiveText(messageId: 78, peerId: 5, name: "Amina K", key: nil, in: world)

        react(textReaction(messageId: 77, author: aminaKey), in: world)
        XCTAssertEqual(reactions(of: aminas), [thumbsUp: [bilalKey]])
        XCTAssertEqual(reactions(of: chens), [:], "another member's text took it")

        react(textReaction(messageId: 77, author: chenKey, emoji: "\u{1F525}"), in: world)
        XCTAssertEqual(reactions(of: chens), ["\u{1F525}": [bilalKey]])

        react(textReaction(messageId: 78, author: aminaKey), in: world)
        XCTAssertEqual(reactions(of: keyless), [thumbsUp: [bilalKey]], "a row that kept no key")
    }

    /// KHANDAQ (inbox #73): our reaction to a member's text names the key its row kept of its author, as Android and the
    /// desktop name it. It named the member listed now under the name the row froze, else whoever has the row's peer
    /// number now: a reaction to the text of an author gone offline went out as another member's or not at all, and one
    /// to a text of the group's history whose author was not listed when it came (no peer number) as one to ours.
    func testOurReactionToAMembersTextNamesTheKeyItsRowKept() throws {
        let world = try reactionWorld()
        // Two of her texts came while she had the numbers 5 and 6. She is offline now: toxcore gave 5 to another member,
        // and 6 to nobody yet.
        world.tox.keys[5] = chenKey
        let reissued = try storeLiveText(messageId: 0x0BAD_F00D, peerId: 5, name: "Amina", key: aminaKey, in: world)
        let unheld = try storeLiveText(messageId: 0x0BAD_F00E, peerId: 6, name: "Amina", key: aminaKey, in: world)
        let relayed = storeRelayedText(messageId: 0x1234_ABCD, key: aminaKey, name: "Amina", in: world)

        let rows: [(row: OCTMessageAbstract, messageId: UInt32, what: String)] = [
            (reissued, 0x0BAD_F00D, "a live text whose author's number is another's now"),
            (unheld, 0x0BAD_F00E, "a live text whose author's number nobody has now"),
            (relayed, 0x1234_ABCD, "a text of the group's history")
        ]
        for (row, messageId, what) in rows {
            let before = world.tox.sent.count
            world.groups.toggleReaction(onGroupMessage: row, emoji: thumbsUp, in: world.bed.chat)
            XCTAssertEqual(world.tox.sent.count, before + 1, "\(what): no reaction went")
            let packet = world.tox.sent.last ?? []
            XCTAssertEqual(packet, textReaction(messageId: messageId, author: aminaKey, time: timeOf(packet)), what)
        }

        // Ours goes under our key in the group, as before.
        let own = try storeOwnText(messageId: 0x00C0_FFEE, in: world)
        world.groups.toggleReaction(onGroupMessage: own, emoji: thumbsUp, in: world.bed.chat)
        let packet = world.tox.sent.last ?? []
        XCTAssertEqual(packet, textReaction(messageId: 0x00C0_FFEE, author: world.ownKey, time: timeOf(packet)))
    }

    /// The same for a file of the group's history whose author was not listed when it came: it went out under our key,
    /// and Android and the desktop, which find a file by its author together with its id, found none.
    func testOurReactionToAFileOfTheGroupsHistoryNamesTheKeyItKept() throws {
        let world = try reactionWorld()
        let file = storeRelayedFile(key: aminaKey, in: world)

        world.groups.toggleReaction(onGroupMessage: file, emoji: thumbsUp, in: world.bed.chat)

        let packet = world.tox.sent.last ?? []
        XCTAssertEqual(packet, fileReaction(author: aminaKey, time: timeOf(packet)))
    }

    /// A reaction to one of our messages is told to the app as a reaction to ours; one to a member's text or file of
    /// the group's history, which has no peer number either, is not. toxcore's id 0 is a text still on its way and
    /// names none.
    func testOnlyAReactionToOurOwnMessageIsToldAsOneToOurs() throws {
        let world = try reactionWorld()
        let own = try storeOwnText(messageId: 0x00C0_FFEE, in: world)
        let waiting = try storeOwnText(messageId: 0, in: world)
        let relayed = storeRelayedText(messageId: 0x1234_ABCD, key: aminaKey, name: "Amina", in: world)
        let relayedFile = storeRelayedFile(key: aminaKey, in: world)
        var told: [String] = []
        let observer = world.profile.center.addObserver(forName: .octMessageReaction, object: nil, queue: nil) { note in
            told.append(note.userInfo?[kOCTMessageReactionMessageUniqueIdentifierKey] as? String ?? "?")
        }
        defer {
            world.profile.center.removeObserver(observer)
        }

        react(textReaction(messageId: 0x1234_ABCD, author: aminaKey), in: world)
        XCTAssertEqual(reactions(of: relayed), [thumbsUp: [bilalKey]])
        react(fileReaction(author: aminaKey), in: world)
        XCTAssertEqual(reactions(of: relayedFile), [thumbsUp: [bilalKey]])
        XCTAssertEqual(told, [], "a member's message was told as ours")

        react(textReaction(messageId: 0x00C0_FFEE, author: world.ownKey), in: world)
        XCTAssertEqual(reactions(of: own), [thumbsUp: [bilalKey]])
        XCTAssertEqual(told, [own.uniqueIdentifier])

        react(textReaction(messageId: 0, author: world.ownKey), in: world)
        XCTAssertEqual(reactions(of: waiting), [:], "a reaction landed on a text still on its way")
    }

    /// The groups submanager of objcTox on a bed of its own with its group «Book club» (GroupTestBed says why every
    /// object is of the app's copy of its class), a stand-in for Tox where Bilal has peer number 7, and the chats
    /// submanager, which tells the app of a reaction to one of our messages.
    private func reactionWorld() throws -> ReactionWorld {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Book club")
        beds.append(bed)
        let tox = ReactionTox(real: bed.tox)
        tox.keys = [7: bilalKey]
        let profile = InviteMemberProfile(tox: tox, realmManager: bed.realmManager)
        let chats = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data sources are weak: the test keeps them.
        chats.setValue(profile, forKey: "dataSource")
        impl.setValue(profile, forKey: "dataSource")
        profile.chats = chats
        kept += [tox, profile, impl, chats]
        return ReactionWorld(bed: bed, tox: tox, profile: profile, impl: impl,
                             ownKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group).uppercased())
    }

    /// A 0x43 on a text as Android and the desktop build it: the anchor type 1, the text's id in 4 bytes and zeros to 32,
    /// the author's key, the time, the action and the emoji.
    private func textReaction(messageId: UInt32, author: String, emoji: String? = nil, time: [UInt8]? = nil) -> [UInt8] {
        let emojiBytes = Array((emoji ?? thumbsUp).utf8)
        return bytes(groupMagic, [0x43, 0x01], bigEndian(messageId), [UInt8](repeating: 0, count: 28), hexBytes(author),
                     time ?? bigEndian(1_700_000_000), [1, UInt8(emojiBytes.count)], emojiBytes)
    }

    /// A 0x43 on a file as Android and the desktop build it: the anchor type 2, the file's id (`anchor`), its author's
    /// key, the time, the action and the emoji.
    private func fileReaction(author: String, time: [UInt8]? = nil) -> [UInt8] {
        let emoji = Array(thumbsUp.utf8)
        return bytes(groupMagic, [0x43, 0x02], anchor, hexBytes(author), time ?? bigEndian(1_700_000_000),
                     [1, UInt8(emoji.count)], emoji)
    }

    /// The time a reaction packet went with.
    private func timeOf(_ packet: [UInt8]) -> [UInt8] {
        return packet.count >= 77 ? Array(packet[73..<77]) : []
    }

    /// Hands the groups submanager a 0x43 from the member with that peer number, Bilal by default, as toxcore hands it.
    @discardableResult
    private func react(_ packet: [UInt8], in world: ReactionWorld, from peerId: UInt32 = 7) -> Bool {
        return world.impl.handleIncomingGroupReactionPacket(withGroupNumber: world.bed.group, peerId: peerId, data: Data(packet))
    }

    /// Who reacted to the row with which emoji, as the row keeps it.
    private func reactions(of row: OCTMessageAbstract) -> [String: [String]] {
        guard let data = row.reactionsJSON?.data(using: .utf8),
              let entries = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return [:]
        }
        var reactions: [String: [String]] = [:]
        for entry in entries {
            // KHANDAQ (#48 packet copies): the entry of the members' times has no emoji: no reaction, as no chip shows it.
            if let emoji = entry["e"] as? String, !emoji.isEmpty, let actors = entry["p"] as? [String] {
                reactions[emoji] = actors
            }
        }
        return reactions
    }

    /// A member's text as objcTox stores one that came live: the peer number its author had then, the name it froze,
    /// and the key it froze on the row in lower case (groupTextSenderPubkeyToFreeze); nil keeps no key, as a row
    /// stored before the keys were kept.
    private func storeLiveText(messageId: UInt32, peerId: Int32, name: String, key: String?,
                               in world: ReactionWorld) throws -> OCTMessageAbstract {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = "Salam"
        messageText.messageId = OCTToxMessageId(bitPattern: messageId)
        messageText.groupPeerName = name
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.groupSyncDedupTimestamp = message.dateInterval
        message.groupSenderPeerId = peerId
        message.groupPrivatePeerPubkey = key?.lowercased()
        message.chatUniqueIdentifier = world.bed.chat.uniqueIdentifier
        message.messageText = messageText
        world.bed.realmManager.add(message)
        return message
    }

    /// A member's text as the group's history brought it (OCTRealmManager): the key it claims, the name in the packet,
    /// and no peer number, as when its author was not listed when it came.
    private func storeRelayedText(messageId: UInt32, key: String, name: String, in world: ReactionWorld) -> OCTMessageAbstract {
        return world.bed.realmManager.addGroupSyncedMessage(withText: "Salam", type: .normal, chat: world.bed.chat, peerId: 0,
                                                            peerName: name, senderPubkeyHex: key,
                                                            messageId: OCTToxMessageId(bitPattern: messageId),
                                                            dateInterval: Date().timeIntervalSince1970)
    }

    /// A member's photo as the group's history brought it, its id `anchor`, with no peer number as `storeRelayedText`.
    private func storeRelayedFile(key: String, in world: ReactionWorld) -> OCTMessageAbstract {
        return world.bed.realmManager.addGroupSyncedMessage(withFileName: "photo.jpg", fileSize: 3, filePath: "photo.jpg",
                                                            fileType: .ready, chat: world.bed.chat, peerId: 0,
                                                            peerName: "Amina", senderPubkeyHex: key, fileUTI: "public.jpeg",
                                                            groupMsgIdHashHex: anchorHex,
                                                            dateInterval: Date().timeIntervalSince1970)
    }

    /// One of our own texts as objcTox stores it: once it went with the id toxcore gave it, or waiting with none (0).
    private func storeOwnText(messageId: UInt32, in world: ReactionWorld) throws -> OCTMessageAbstract {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = "Salam"
        messageText.isDelivered = messageId != 0
        messageText.messageId = OCTToxMessageId(bitPattern: messageId)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.groupPendingSend = messageId == 0
        message.chatUniqueIdentifier = world.bed.chat.uniqueIdentifier
        message.messageText = messageText
        world.bed.realmManager.add(message)
        return message
    }

    /// A member as toxcore lists them now: the group's peers objcTox keeps.
    private func list(peerId: Int32, name: String, key: String, in world: ReactionWorld) throws {
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.uniqueIdentifier = "\(world.bed.chat.uniqueIdentifier ?? ""):\(peerId)"
        peer.chatUniqueIdentifier = world.bed.chat.uniqueIdentifier
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key.lowercased()
        world.bed.realmManager.add(peer)
    }

    // MARK: 162, which member of a group a contact is (29.11.2026, inbox #70)

    /// The test vector of DESIGN-group-invite-members.md §2: why 02, the group id 32 bytes 0x11, the key 32 bytes 0x22.
    private var inviteMemberVector: [UInt8] {
        return bytes([0xA2, 0x4B, 0x51, 0x01, 0x02], [UInt8](repeating: 0x11, count: 32), [UInt8](repeating: 0x22, count: 32))
    }

    private let vectorGroup = String(repeating: "11", count: 32)
    private let vectorMember = String(repeating: "22", count: 32)
    private let aminaKey = String(repeating: "A1", count: 32)
    private let bilalKey = String(repeating: "B1", count: 32)
    private let chenKey = String(repeating: "C1", count: 32)

    func testTheInviteMemberPacketIsTheVectorOfTheContractByteForByte() throws {
        XCTAssertEqual(kOCTGroupInviteMemberPacketId, 162)
        XCTAssertEqual(kOCTGroupInviteMemberPacketLength, 69)
        XCTAssertEqual(inviteMemberVector.count, 69)

        let built = [UInt8](try XCTUnwrap(OCTGroupInviteMemberPacket.packet(reason: .alreadyMember,
                                                                           groupChatIdHex: vectorGroup,
                                                                           memberPublicKeyHex: vectorMember)))
        XCTAssertEqual(built.count, 69)
        XCTAssertEqual(Array(built[0..<5]), [0xA2, 0x4B, 0x51, 0x01, 0x02], "the id, the magic, the version and why")
        for index in 5..<37 {
            XCTAssertEqual(built[index], 0x11, "byte \(index), of the group id")
        }
        for index in 37..<69 {
            XCTAssertEqual(built[index], 0x22, "byte \(index), of the key")
        }
        XCTAssertEqual(built, inviteMemberVector)
        // The bytes are hex, as in the contract's dump: 0x11 (17) and 0x22 (34), not decimal 11 and 22.
        XCTAssertEqual(built.map { String(format: "%02X", $0) }.joined(),
                       "A24B510102" + String(repeating: "11", count: 32) + String(repeating: "22", count: 32))
        XCTAssertEqual(built[5], 17)
        XCTAssertEqual(built[37], 34)
        let lower = try XCTUnwrap(OCTGroupInviteMemberPacket.packet(reason: .alreadyMember,
                                                                    groupChatIdHex: vectorGroup.lowercased(),
                                                                    memberPublicKeyHex: vectorMember.lowercased()))
        XCTAssertEqual([UInt8](lower), inviteMemberVector, "lower case went as other bytes")
        var joined = inviteMemberVector
        joined[4] = 0x01
        let joinedPacket = try XCTUnwrap(OCTGroupInviteMemberPacket.packet(reason: .joined, groupChatIdHex: vectorGroup,
                                                                           memberPublicKeyHex: vectorMember))
        XCTAssertEqual([UInt8](joinedPacket), joined)

        // Read back, in upper case.
        let read = try XCTUnwrap(parseInviteMember(inviteMemberVector))
        XCTAssertEqual(read.reason, .alreadyMember)
        XCTAssertEqual(read.groupChatIdHex, vectorGroup)
        XCTAssertEqual(read.memberPublicKeyHex, vectorMember)
        XCTAssertEqual(parseInviteMember(joined)?.reason, .joined)

        // A group id or a key that is not 32 bytes of hex, or a reason the contract does not know, makes no packet.
        XCTAssertNil(OCTGroupInviteMemberPacket.packet(reason: .alreadyMember, groupChatIdHex: String(vectorGroup.dropLast(2)),
                                                       memberPublicKeyHex: vectorMember))
        XCTAssertNil(OCTGroupInviteMemberPacket.packet(reason: .alreadyMember, groupChatIdHex: vectorGroup,
                                                       memberPublicKeyHex: String(repeating: "zz", count: 32)))
        let unknown = try XCTUnwrap(OCTGroupInviteMemberReason(rawValue: 0x03))
        XCTAssertNil(OCTGroupInviteMemberPacket.packet(reason: unknown, groupChatIdHex: vectorGroup, memberPublicKeyHex: vectorMember))
    }

    func testAnInviteMemberPacketThatDoesNotHoldIsDroppedAtEachCheckInTurn() {
        var dropped: [(String, [UInt8])] = []
        // 1. The length: one byte short, one over.
        dropped.append(("68 bytes", Array(inviteMemberVector.dropLast())))
        dropped.append(("70 bytes", inviteMemberVector + [0x22]))
        // 2. Another magic, another version: a later version comes with rules this one does not know.
        for (offset, value) in [(1, UInt8(0x4C)), (2, 0x52), (3, 0x02), (3, 0x00)] {
            var packet = inviteMemberVector
            packet[offset] = value
            dropped.append(("byte \(offset) set to \(value)", packet))
        }
        // 3. A reason the contract does not know.
        for why in [UInt8(0x00), 0x03] {
            var packet = inviteMemberVector
            packet[4] = why
            dropped.append(("why \(why)", packet))
        }
        for (what, packet) in dropped {
            XCTAssertNil(parseInviteMember(packet), what)
        }

        // Through OCTTox's lossless callback: what holds reaches the delegate, what does not stops there.
        XCTAssertEqual(deliver(inviteMemberVector), ["invite member 2 \(vectorGroup) \(vectorMember) 5"])
        for (what, packet) in dropped {
            XCTAssertEqual(deliver(packet, expectingCall: false), [], what)
        }
    }

    /// Checks 4 and 5 of the receipt: a group we are in, and a key that is not our own there. What holds reaches the app
    /// with the contact's key; nothing goes back.
    func testOnlyAGroupWeAreInAndAKeyThatIsNotOursThereReachTheApp() throws {
        let world = try inviteWorld()
        XCTAssertEqual(receiveInviteMember(.alreadyMember, group: world.chatId, member: vectorMember, from: 3, in: world),
                       ["2 \(world.chatId) \(vectorMember) \(aminaKey)"])
        XCTAssertEqual(receiveInviteMember(.joined, group: world.chatId.lowercased(), member: vectorMember.lowercased(), from: 4,
                                           in: world),
                       ["1 \(world.chatId) \(vectorMember) \(bilalKey)"], "the app has the keys in upper case")

        // 4. A group we are not in.
        XCTAssertEqual(receiveInviteMember(.alreadyMember, group: vectorGroup, member: vectorMember, from: 3, in: world), [])
        // 5. Our own key in that group, in either case.
        XCTAssertEqual(receiveInviteMember(.alreadyMember, group: world.chatId, member: world.ownKey, from: 3, in: world), [])
        XCTAssertEqual(receiveInviteMember(.alreadyMember, group: world.chatId, member: world.ownKey.lowercased(), from: 3,
                                           in: world), [])
        // Our own key there cannot be read: check 5 cannot be made, and the packet could name us.
        world.tox.ownKeyUnreadable = true
        XCTAssertEqual(receiveInviteMember(.alreadyMember, group: world.chatId, member: vectorMember, from: 3, in: world), [])
        world.tox.ownKeyUnreadable = false
        // A friend number toxcore knows no contact for.
        XCTAssertEqual(receiveInviteMember(.alreadyMember, group: world.chatId, member: vectorMember, from: 9, in: world), [])
        XCTAssertTrue(world.tox.sent.isEmpty, "a packet 162 was answered")
    }

    /// The member's side: an invitation to a group we are in makes no card and joins nothing; its sender hears our key in
    /// that group (why 02), at most once a minute per contact, and one that toxcore refused is not retried.
    func testAnInvitationToAGroupWeAreInIsDroppedAndAnsweredOnceAMinute() throws {
        let world = try inviteWorld()
        let invite = Data(hexBytes(world.chatId) + [0x07, 0x07, 0x07])
        let answer = bytes([0xA2, 0x4B, 0x51, 0x01, 0x02], hexBytes(world.chatId), hexBytes(world.ownKey))
        XCTAssertEqual(answer.count, 69)

        XCTAssertEqual(invitation(invite, from: 3, in: world), [], "a card for a group we are in")
        XCTAssertEqual(world.tox.sent.map { $0.friendNumber }, [3])
        XCTAssertEqual(world.tox.sent.first?.bytes, answer)

        // Again within the minute: dropped, and nothing goes. Another contact's invitation is answered on its own.
        XCTAssertEqual(invitation(invite, from: 3, in: world), [])
        XCTAssertEqual(world.tox.sent.map { $0.friendNumber }, [3])
        XCTAssertEqual(invitation(invite, from: 4, in: world), [])
        XCTAssertEqual(world.tox.sent.map { $0.friendNumber }, [3, 4])
        XCTAssertEqual(world.tox.sent.last?.bytes, answer)

        // A minute on, the next invitation is answered again.
        try rewindInviteMemberSends(to: aminaKey, in: world, by: 61)
        XCTAssertEqual(invitation(invite, from: 3, in: world), [])
        XCTAssertEqual(world.tox.sent.map { $0.friendNumber }, [3, 4, 3])

        // One that toxcore refuses (the contact is not online) is not tried again: the next invitation asks again.
        world.tox.keys[5] = chenKey
        world.tox.refuses = true
        XCTAssertEqual(invitation(invite, from: 5, in: world), [])
        world.tox.refuses = false
        XCTAssertEqual(invitation(invite, from: 5, in: world), [])
        XCTAssertEqual(invitation(invite, from: 5, in: world), [])
        XCTAssertEqual(world.tox.sent.map { $0.friendNumber }, [3, 4, 3, 5, 5], "refused, taken, then one a minute")

        // An invitation to a group we are not in is a card, as before, and nothing goes.
        let other = Data([UInt8](repeating: 0x3C, count: 32) + [0x07])
        XCTAssertEqual(invitation(other, from: 3, in: world, expectingCard: true), [3])
        XCTAssertEqual(world.tox.sent.count, 5)
    }

    /// After an accept the contact whose invitation it was hears our key in the new group (why 01): toxcore makes it
    /// before the accept returns, and it is not our key in any other group.
    func testAfterJoiningByAnInvitationItsSenderHearsOurKeyInTheNewGroup() throws {
        let world = try inviteWorld()
        let invite = Data([UInt8](repeating: 0x3C, count: 32) + [0x07])
        _ = try world.groups.acceptGroupInvite(fromFriendNumber: 4, invite: invite, groupName: "Hikes", password: nil)
        let joined = try XCTUnwrap(world.tox.accepted.first, "toxcore was not asked to accept")
        let chatId = try world.bed.tox.groupChatIdHex(forGroupNumber: joined).uppercased()
        let ownKey = try world.bed.tox.groupSelfPublicKeyHex(forGroupNumber: joined).uppercased()
        XCTAssertNotEqual(ownKey, world.ownKey, "toxcore makes a key for every group")
        XCTAssertEqual(world.tox.sent.map { $0.friendNumber }, [4], "only to the contact who invited")
        XCTAssertEqual(world.tox.sent.first?.bytes, bytes([0xA2, 0x4B, 0x51, 0x01, 0x01], hexBytes(chatId), hexBytes(ownKey)))
    }

    private func parseInviteMember(_ packet: [UInt8]) -> OCTGroupInviteMemberPacket? {
        return packet.withUnsafeBufferPointer { bytes -> OCTGroupInviteMemberPacket? in
            guard let base = bytes.baseAddress else {
                return nil
            }
            return OCTGroupInviteMemberPacket.parse(bytes: base, length: bytes.count)
        }
    }

    private func hexBytes(_ hex: String) -> [UInt8] {
        var bytes: [UInt8] = []
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            bytes.append(UInt8(hex[index..<next], radix: 16) ?? 0)
            index = next
        }
        return bytes
    }

    /// The groups submanager of objcTox on a bed of its own with its group «Book club» (GroupTestBed says why every
    /// object is of the app's copy of its class), and a stand-in for Tox that knows Amina (3) and Bilal (4).
    private func inviteWorld() throws -> InviteWorld {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Book club")
        beds.append(bed)
        let tox = InviteMemberTox(real: bed.tox)
        tox.keys = [3: aminaKey, 4: bilalKey]
        let profile = InviteMemberProfile(tox: tox, realmManager: bed.realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        let cards = InviteCardSink()
        // The data source and the delegate are weak: the test keeps them.
        impl.setValue(profile, forKey: "dataSource")
        impl.setValue(cards, forKey: "delegate")
        kept += [tox, profile, impl, cards]
        return InviteWorld(bed: bed, tox: tox, profile: profile, impl: impl, cards: cards,
                           chatId: try bed.tox.groupChatIdHex(forGroupNumber: bed.group).uppercased(),
                           ownKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group).uppercased())
    }

    /// Hands the groups submanager a packet 162 from that friend that OCTTox let through, and returns what reached the
    /// app: why, the group, the key there and the contact's key.
    private func receiveInviteMember(_ reason: OCTGroupInviteMemberReason, group: String, member: String,
                                     from friendNumber: OCTToxFriendNumber, in world: InviteWorld) -> [String] {
        var told: [String] = []
        let observer = world.profile.center.addObserver(forName: .octGroupInviteMember, object: nil, queue: nil) { note in
            let info = note.userInfo ?? [:]
            told.append([(info[kOCTGroupInviteMemberReasonKey] as? NSNumber)?.stringValue ?? "?",
                         info[kOCTGroupInviteMemberGroupChatIdKey] as? String ?? "?",
                         info[kOCTGroupInviteMemberPublicKeyKey] as? String ?? "?",
                         info[kOCTGroupInviteMemberContactPublicKeyKey] as? String ?? "?"].joined(separator: " "))
        }
        defer {
            world.profile.center.removeObserver(observer)
        }
        world.impl.receiveInviteMember(tox: world.tox, reason: reason.rawValue, groupChatIdHex: group, memberPublicKeyHex: member,
                                       friendNumber: friendNumber)
        return told
    }

    /// Hands the groups submanager an invitation from that friend as toxcore does, and returns the friend numbers of the
    /// cards that reached the app.
    private func invitation(_ inviteData: Data, from friendNumber: OCTToxFriendNumber, in world: InviteWorld,
                            expectingCard: Bool = false) -> [OCTToxFriendNumber] {
        world.cards.cards = []
        let arrived = expectation(description: "the card reached the app")
        arrived.isInverted = !expectingCard
        world.cards.arrived = arrived
        world.impl.receiveGroupInvite(tox: world.tox, friendNumber: friendNumber, inviteData: inviteData, groupName: "Book club")
        // A card goes through the main queue.
        wait(for: [arrived], timeout: expectingCard ? 2 : 0.3)
        world.cards.arrived = nil
        return world.cards.cards
    }

    /// As if the packets 162 to the contact of `contactKey` had gone `seconds` earlier.
    private func rewindInviteMemberSends(to contactKey: String, in world: InviteWorld, by seconds: TimeInterval) throws {
        let sentAt = try XCTUnwrap(world.impl.value(forKey: "groupInviteMemberSentAt") as? NSMutableDictionary)
        let prefix = contactKey.lowercased() + "|"
        let keys = sentAt.allKeys.compactMap { $0 as? String }.filter { $0.hasPrefix(prefix) }
        XCTAssertFalse(keys.isEmpty, "nothing went to that contact")
        for key in keys {
            sentAt[key] = NSNumber(value: ((sentAt[key] as? NSNumber)?.doubleValue ?? 0) - seconds)
        }
    }

    // MARK: A readable stand-in

    func testMarkupThisBuildCannotReadIsShownInWords() {
        let newerReply = "[KQ|r2|ABCDEF12|Amina]\nquote\n[KQ/end]\nСалам"
        XCTAssertEqual(MessageReplyHelper.parse(newerReply).bodyText, "Салам")
        XCTAssertNil(MessageReplyHelper.parse(newerReply).reply)

        XCTAssertEqual(MessageReplyHelper.parse("[KQ|poll|1|2|3]").bodyText, String(localized: "air_message_unknown_format"))
        XCTAssertEqual(GroupMentionHelper.notificationPreviewText("[KQ|poll|1|2|3]"), String(localized: "air_message_unknown_format"),
                       "a notification says the same")
    }

    func testKnownMarkupAndPlainTextAreUntouched() {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = 42
        meta.senderPubkeyTail = "ABCDEF12"
        meta.sortTimestampMs = 1_700_000_000_000
        meta.senderName = "Amina"
        meta.previewText = "quote"
        let reply = MessageReplyHelper.parse(MessageReplyHelper.encode(meta, bodyText: "Салам"))
        XCTAssertEqual(reply.reply?.localMessageId, 42)
        XCTAssertEqual(reply.bodyText, "Салам")

        let mention = GroupMentionHelper.parse("[KQ|m|ABCDEF12|Amina][KQ/m]Салам")
        XCTAssertEqual(mention.bodyText, "Салам")

        XCTAssertEqual(MessageReplyHelper.parse("[KQ is a word here]").bodyText, "[KQ is a word here]")
        XCTAssertEqual(MessageReplyHelper.parse("see [KQ|x] inside").bodyText, "see [KQ|x] inside")
    }

    /// KHANDAQ (0.2.56): the header of a reply ends at its first "]", so a "]" in the author's name cut it
    /// there and the rest of the name spilled into the quote.
    func testABracketInTheAuthorsNameDoesNotCutTheReplyHeader() throws {
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = 7
        meta.senderPubkeyTail = "ABCDEF12"
        meta.sortTimestampMs = 1_700_000_000_000
        meta.senderName = "Amina [work]"
        meta.previewText = "quote"
        let parsed = MessageReplyHelper.parse(MessageReplyHelper.encode(meta, bodyText: "Салам"))
        let reply = try XCTUnwrap(parsed.reply)
        // The name read up to the header's first "]" is cleaned (docs/NAMES.md §5): the "[" goes too.
        XCTAssertEqual(reply.senderName, "Amina work")
        XCTAssertEqual(reply.previewText, "quote")
        XCTAssertEqual(parsed.bodyText, "Салам")
    }
}

/// The groups submanager of objcTox on a bed of its own, with the stand-in for Tox where reactions come and go and its
/// data source.
private struct ReactionWorld {
    let bed: GroupTestBed
    let tox: ReactionTox
    let profile: InviteMemberProfile
    let impl: OCTSubmanagerGroupsImpl
    /// Our key in the bed's group, in upper case.
    let ownKey: String

    var groups: OCTSubmanagerGroups {
        // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
        return impl as AnyObject as! OCTSubmanagerGroups
    }
}

/// Stands in for OCTTox where a group reaction comes and goes: the keys of the group's members by the peer number
/// toxcore gives them now (none for a number nobody has), and every packet sent to the group, in order. Everything else
/// goes to the bed's Tox, its group and our key in it among it.
private final class ReactionTox: NSObject {
    var keys: [UInt32: String] = [:]
    private(set) var sent: [[UInt8]] = []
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

    @objc(groupPeerPublicKeyHexForGroupNumber:peerId:error:)
    func key(inGroupNumber groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> String? {
        return keys[peerId]
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func sendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        sent.append([UInt8](data))
        return true
    }
}

/// The groups submanager of objcTox on a bed of its own, with the stand-in for Tox, its data source and its delegate.
private struct InviteWorld {
    let bed: GroupTestBed
    let tox: InviteMemberTox
    let profile: InviteMemberProfile
    let impl: OCTSubmanagerGroupsImpl
    let cards: InviteCardSink
    /// The chat id of the bed's group and our key in it, in upper case.
    let chatId: String
    let ownKey: String

    var groups: OCTSubmanagerGroups {
        // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
        return impl as AnyObject as! OCTSubmanagerGroups
    }
}

/// Stands in for OCTTox where an invitation comes and a packet 162 goes: the contacts toxcore knows by friend number,
/// with their keys; our own key in a group, which it can make unreadable; every friend packet sent, in order (toxcore
/// takes it unless it `refuses`); and an accept that joins as toxcore does, in a new group with a key of its own.
/// Everything else goes to the bed's Tox, its group among it.
private final class InviteMemberTox: NSObject {
    var keys: [OCTToxFriendNumber: String] = [:]
    var refuses = false
    var ownKeyUnreadable = false
    private(set) var sent: [(friendNumber: OCTToxFriendNumber, bytes: [UInt8])] = []
    private(set) var accepted: [OCTToxGroupNumber] = []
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

    @objc(publicKeyFromFriendNumber:error:)
    func key(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return keys[friendNumber]
    }

    @objc(groupSelfPublicKeyHexForGroupNumber:error:)
    func ownKey(inGroupNumber groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        return ownKeyUnreadable ? nil : try? real.groupSelfPublicKeyHex(forGroupNumber: groupNumber)
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(toFriendNumber friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        sent.append((friendNumber: friendNumber, bytes: [UInt8](bytes)))
        return !refuses
    }

    @objc(groupInviteAcceptWithFriendNumber:inviteData:peerName:password:error:)
    func acceptInvite(fromFriendNumber friendNumber: OCTToxFriendNumber, inviteData: Data, peerName: String, password: String?,
                      error: NSErrorPointer) -> OCTToxGroupNumber {
        let number = real.groupNew(with: .private, groupName: "Hikes", peerName: peerName, error: error)
        if number != kOCTToxGroupNumberFailure {
            accepted.append(number)
        }
        return number
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox and a center
/// of its own; the chats submanager only when a test gives it one.
private final class InviteMemberProfile: NSObject {
    let center = NotificationCenter()
    var chats: NSObject?
    private let tox: NSObject
    private let realmManager: OCTRealmManager

    init(tox: NSObject, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetChats() -> NSObject? {
        return chats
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
        return center
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }
}

/// The app as the groups submanager tells it of an invitation (OCTSubmanagerGroupsDelegate): the card of each.
private final class InviteCardSink: NSObject {
    var cards: [OCTToxFriendNumber] = []
    var arrived: XCTestExpectation?

    @objc(submanagerGroups:didReceiveInviteFromFriendNumber:inviteData:groupName:)
    func receive(_ submanager: AnyObject, friendNumber: OCTToxFriendNumber, inviteData: Data, groupName: String?) {
        cards.append(friendNumber)
        arrived?.fulfill()
    }
}
