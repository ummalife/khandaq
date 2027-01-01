// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 DESIGN-contact-ids.md (29.11.2026), the tests of its §5 on the iPhone. Our whole ID goes to each contact in the friend
 packet 161 (the vector of §1 byte for byte, read back, each drop of "Receiving"), once per connection and to the
 contacts online after a new antispam. It is kept for the contact who sent it, a newer one replaces it, it goes with the
 contact, and Copy puts it, or the key with the line beside it until it comes. New contact with exactly 64 characters
 says which of the four cases of §3 holds, and an offer made there to a member who is not online waits. An offer that
 waits is kept on disk, goes the first time its member is online in the group, then waits for its answer as any offer
 does, and is dropped after 30 days and with the group. A profile of schema 46 opens at 47 with no ID for its contacts.

 objcTox runs on profiles of the test's own, every object of the app's copy of its class (GroupTestBed says why), with
 stand-ins for Tox that answer as toxcore does and keep what was sent.
 */
final class ContactIdTests: XCTestCase {
    private var directories: [URL] = []
    /// What the submanagers hold weakly (their data sources) and what the screens need while a test looks at them.
    private var kept: [AnyObject] = []
    private var windows: [UIWindow] = []
    private var bed: GroupTestBed?

    /// The vector of §1: the key of 32 bytes 5A with the antispam DE AD BE EF, whose check is 60 42.
    private let vectorKey = String(repeating: "5A", count: 32)
    private let vectorAddress = String(repeating: "5A", count: 32) + "DEADBEEF6042"
    private let vectorPacket = ContactIdTests.packetOfTheVector()

    private let aminaKey = String(repeating: "A1", count: 32)
    private let bilalKey = String(repeating: "B1", count: 32)
    /// The key of Bilal's own ID, which is not their key in any group.
    private let bilalContactKey = String(repeating: "B3", count: 32)
    private let chenKey = String(repeating: "C1", count: 32)
    private let danaKey = String(repeating: "D1", count: 32)
    private let emreKey = String(repeating: "E1", count: 32)
    /// Your own key in the groups of the tests.
    private let ownGroupKey = String(repeating: "5E", count: 32)
    /// The key of «Lantern», a member of the group «Reading room» who is not a contact (lanternWorld).
    private let lanternKey = String(repeating: "E7", count: 32)
    /// The key of «Harbor», a contact in lanternWorld when it is asked for one.
    private let harborKey = String(repeating: "C7", count: 32)

    /// Your own ID.
    private var ownAddress: String {
        return address(key: String(repeating: "7F", count: 32), antispam: "00C0FFEE")
    }

    override func tearDown() {
        windows.forEach { $0.isHidden = true }
        windows = []
        kept = []
        bed?.remove()
        bed = nil
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: - The packet

    func testThePacketIsTheVectorOfTheContractByteForByte() throws {
        XCTAssertEqual(kOCTContactIdPacketId, 161)
        XCTAssertEqual(kOCTContactIdPacketLength, 42)
        XCTAssertEqual(address(key: vectorKey, antispam: "DEADBEEF"), vectorAddress, "the check of the vector is not 60 42")
        XCTAssertEqual(vectorPacket.count, 42)

        let packet = try XCTUnwrap(OCTContactIdPacket.packet(addressHex: vectorAddress))
        XCTAssertEqual([UInt8](packet), vectorPacket)
        let lower = try XCTUnwrap(OCTContactIdPacket.packet(addressHex: vectorAddress.lowercased()))
        XCTAssertEqual([UInt8](lower), vectorPacket, "an ID in lower case went as other bytes")

        // Read back from the contact whose key it starts with, in upper case.
        XCTAssertEqual(read(vectorPacket, from: vectorKey), vectorAddress)
        XCTAssertEqual(read(vectorPacket, from: vectorKey.lowercased()), vectorAddress)

        // An ID whose check does not hold, or that is not 76 hex characters, makes no packet.
        XCTAssertNil(OCTContactIdPacket.packet(addressHex: vectorKey + "DEADBEEF6043"))
        XCTAssertNil(OCTContactIdPacket.packet(addressHex: vectorKey))
        XCTAssertNil(OCTContactIdPacket.packet(addressHex: vectorAddress + "00"))
        XCTAssertNil(OCTContactIdPacket.packet(addressHex: ""))
    }

    func testAPacketThatDoesNotHoldIsDroppedAtEachCheckInTurn() {
        // 1. The length: one byte short, one over.
        XCTAssertNil(read(Array(vectorPacket.dropLast()), from: vectorKey))
        XCTAssertNil(read(vectorPacket + [0x00], from: vectorKey))

        // 2. The id, the magic and the version: a later version comes with rules this one does not know.
        let changes: [(index: Int, byte: UInt8)] = [(0, 0xA2), (1, 0x4C), (2, 0x52), (3, 0x02), (3, 0x00)]
        for change in changes {
            var changed = vectorPacket
            changed[change.index] = change.byte
            XCTAssertNil(read(changed, from: vectorKey), "byte \(change.index) as \(change.byte)")
        }

        // 3. The check of the address; a typo in the key is caught by it too, as the check is not recomputed.
        var check = vectorPacket
        check[41] ^= 0x01
        XCTAssertNil(read(check, from: vectorKey))
        var typo = vectorPacket
        typo[10] ^= 0x01
        XCTAssertNil(read(typo, from: hex(Array(typo[4..<36]))))

        // 4. The key of the address is not the key of the contact it came from.
        XCTAssertNil(read(vectorPacket, from: bilalKey))
        XCTAssertNil(read(vectorPacket, from: ""))
    }

    func testOnlyAPacketThatHoldsReachesTheContactsSubmanager() {
        XCTAssertEqual(deliver(vectorPacket, fromFriend: 3, key: vectorKey), ["3 \(vectorAddress)"])
        XCTAssertEqual(deliver(vectorPacket, fromFriend: 4, key: bilalKey, expectingCall: false), [], "an ID from another contact")
        XCTAssertEqual(deliver(Array(vectorPacket.dropLast()), fromFriend: 3, key: vectorKey, expectingCall: false), [])
        var version = vectorPacket
        version[3] = 0x02
        XCTAssertEqual(deliver(version, fromFriend: 3, key: vectorKey, expectingCall: false), [])
    }

    // MARK: - Sending

    func testOurIdGoesOncePerConnection() throws {
        let tox = try contactTox()
        let world = try friendsWorld(tox: tox)
        try addContact(key: aminaKey, friendNumber: 3, name: "Amina", to: world.realmManager)
        tox.keys[3] = aminaKey
        let ours = [UInt8](try XCTUnwrap(OCTContactIdPacket.packet(addressHex: ownAddress)))

        world.friends.friendConnectionChanged(tox: tox, status: .TCP, friendNumber: 3)
        XCTAssertEqual(tox.sent.map { $0.friendNumber }, [3], "our ID did not go when the contact came online")
        XCTAssertEqual(tox.sent.first?.bytes, ours)

        // A change between TCP and UDP is not a new connection.
        world.friends.friendConnectionChanged(tox: tox, status: .UDP, friendNumber: 3)
        world.friends.friendConnectionChanged(tox: tox, status: .TCP, friendNumber: 3)
        XCTAssertEqual(tox.sent.count, 1, "our ID went again within the connection")

        // Offline, then online again: a new connection.
        world.friends.friendConnectionChanged(tox: tox, status: OCTToxConnectionStatus.none, friendNumber: 3)
        XCTAssertEqual(tox.sent.count, 1)
        world.friends.friendConnectionChanged(tox: tox, status: .UDP, friendNumber: 3)
        XCTAssertEqual(tox.sent.count, 2)

        // A packet toxcore refuses is not tried again within the connection; it goes at the next one.
        tox.refuses = true
        world.friends.friendConnectionChanged(tox: tox, status: OCTToxConnectionStatus.none, friendNumber: 3)
        world.friends.friendConnectionChanged(tox: tox, status: .TCP, friendNumber: 3)
        XCTAssertEqual(tox.sent.count, 3, "our ID was not tried when the contact came online")
        tox.refuses = false
        world.friends.friendConnectionChanged(tox: tox, status: .UDP, friendNumber: 3)
        XCTAssertEqual(tox.sent.count, 3, "a refused packet was tried again")
        world.friends.friendConnectionChanged(tox: tox, status: OCTToxConnectionStatus.none, friendNumber: 3)
        world.friends.friendConnectionChanged(tox: tox, status: .TCP, friendNumber: 3)
        XCTAssertEqual(tox.sent.count, 4)

        // Only to contacts: a friend of toxcore that objcTox has no contact for gets nothing.
        tox.keys[9] = chenKey
        world.friends.friendConnectionChanged(tox: tox, status: .UDP, friendNumber: 9)
        XCTAssertEqual(tox.sent.map { $0.friendNumber }, [3, 3, 3, 3])
    }

    func testANewAntispamGoesToTheContactsOnlineThenAndToNoOneElse() throws {
        let real = try GroupTestBed.makeTox(savedData: nil)
        let tox = ContactIdTox(real: real)
        tox.keys = [3: aminaKey, 4: bilalKey, 5: chenKey]
        tox.connections = [3: .UDP, 4: OCTToxConnectionStatus.none, 5: .TCP]
        let user = try makeUser(tox: tox)
        let before: String = try XCTUnwrap(real.userAddress)
        let antispam: OCTToxNoSpam = real.nospam &+ 1

        user.nospam = antispam
        XCTAssertEqual(tox.sent.map { $0.friendNumber }, [3, 5], "not to every contact online, or to one offline")
        let after: String = try XCTUnwrap(real.userAddress)
        XCTAssertNotEqual(after, before, "the antispam did not change")
        XCTAssertEqual(String(after.prefix(64)), String(before.prefix(64)))
        let packet = [UInt8](try XCTUnwrap(OCTContactIdPacket.packet(addressHex: after)))
        XCTAssertEqual(tox.sent.map { $0.bytes }, [packet, packet], "the ID that went is not the new one")

        // The same antispam again is no new ID.
        user.nospam = antispam
        XCTAssertEqual(tox.sent.count, 2)
    }

    // MARK: - Keeping

    func testTheIdIsKeptForTheContactWhoSentItAndANewerOneReplacesIt() throws {
        let tox = try contactTox()
        let world = try friendsWorld(tox: tox)
        try addContact(key: vectorKey, friendNumber: 3, name: "Amina", to: world.realmManager)
        try addContact(key: bilalKey, friendNumber: 4, name: "Bilal", to: world.realmManager)
        tox.keys = [3: vectorKey, 4: bilalKey]
        XCTAssertNil(addressOfContact(vectorKey, in: world.realmManager), "a contact had an ID before theirs came")

        world.friends.receiveContactAddress(tox: tox, addressHex: vectorAddress, friendNumber: 3)
        XCTAssertEqual(addressOfContact(vectorKey, in: world.realmManager), vectorAddress)
        XCTAssertNil(addressOfContact(bilalKey, in: world.realmManager))

        // Their new antispam: the newer ID replaces the one before, and the same one again changes nothing.
        let newer = address(key: vectorKey, antispam: "01020304")
        world.friends.receiveContactAddress(tox: tox, addressHex: newer, friendNumber: 3)
        XCTAssertEqual(addressOfContact(vectorKey, in: world.realmManager), newer)
        world.friends.receiveContactAddress(tox: tox, addressHex: newer.lowercased(), friendNumber: 3)
        XCTAssertEqual(addressOfContact(vectorKey, in: world.realmManager), newer)

        // An ID that is not the sender's own is kept for nobody.
        world.friends.receiveContactAddress(tox: tox, addressHex: vectorAddress, friendNumber: 4)
        XCTAssertEqual(addressOfContact(vectorKey, in: world.realmManager), newer)
        XCTAssertNil(addressOfContact(bilalKey, in: world.realmManager))

        // Nor one whose check does not hold, nor the ID of someone who is no contact.
        XCTAssertFalse(world.friends.keepContactAddress(vectorKey + "DEADBEEF6043"))
        XCTAssertFalse(world.friends.keepContactAddress(address(key: chenKey, antispam: "00000000")))
        XCTAssertEqual(addressOfContact(vectorKey, in: world.realmManager), newer)

        // It makes nothing else: no request, no contact, nothing in a conversation.
        XCTAssertEqual(try rowCount("OCTFriendRequest", in: world.realmManager), 0)
        XCTAssertEqual(try rowCount("OCTFriend", in: world.realmManager), 2)
        XCTAssertEqual(try rowCount("OCTMessageAbstract", in: world.realmManager), 0)
    }

    func testTheIdTheContactWasAddedByIsKeptAndGoesWithTheContact() throws {
        // A Tox of the test's own takes the ID of the vector, as New contact hands it over, in either case.
        let real = try GroupTestBed.makeTox(savedData: nil)
        let world = try friendsWorld(tox: real)
        let friends = world.friends as AnyObject as! OCTSubmanagerFriends
        try friends.sendFriendRequest(toAddress: vectorAddress.lowercased(), message: "Salam")
        XCTAssertEqual(addressOfContact(vectorKey, in: world.realmManager), vectorAddress, "the ID they were added by")

        let contact = try XCTUnwrap(contactRow(vectorKey, in: world.realmManager))
        try friends.remove(unsafeBitCast(contact, to: OCTFriend.self))
        XCTAssertNil(contactRow(vectorKey, in: world.realmManager), "the contact is still there")
        XCTAssertFalse(world.friends.keepContactAddress(vectorAddress), "an ID was kept for a contact removed")

        // Added again by their key alone: the ID of before does not come back with them.
        try friends.addFriend(byPublicKey: vectorKey)
        XCTAssertNotNil(contactRow(vectorKey, in: world.realmManager))
        XCTAssertNil(addressOfContact(vectorKey, in: world.realmManager))
    }

    // MARK: - Copy

    func testCopyPutsTheWholeIdOnceItIsKnownAndTheKeyWithItsLineUntilThen() {
        let withId = AirContactCopy.of(address: vectorAddress.lowercased(), publicKey: vectorKey)
        XCTAssertEqual(withId.text, vectorAddress)
        XCTAssertEqual(withId.text.count, 76)
        XCTAssertEqual(withId.button, String(localized: "group_member_action_copy_id"))
        XCTAssertEqual(withId.done, String(localized: "group_member_action_copy_done"))
        XCTAssertNil(withId.note)

        let keyOnly = AirContactCopy.of(address: nil, publicKey: vectorKey.lowercased())
        XCTAssertEqual(keyOnly.text, vectorKey)
        XCTAssertEqual(keyOnly.text.count, 64)
        XCTAssertEqual(keyOnly.button, String(localized: "air_dossier_copy_key"))
        XCTAssertEqual(keyOnly.done, String(localized: "air_dossier_key_copied"))
        XCTAssertEqual(keyOnly.note, String(localized: "air_dossier_full_id_note"))

        // An ID of another key, or one whose check does not hold, is no ID of theirs: the key goes.
        XCTAssertEqual(AirContactCopy.of(address: address(key: bilalKey, antispam: "DEADBEEF"), publicKey: vectorKey), keyOnly)
        XCTAssertEqual(AirContactCopy.of(address: vectorKey + "DEADBEEF6043", publicKey: vectorKey), keyOnly)
        XCTAssertEqual(AirContactCopy.of(address: "", publicKey: vectorKey), keyOnly)
    }

    /// The card of a contact (the contacts of an iPad, FriendCardController): Copy on the key it shows puts what Copy on
    /// the contact's screen on an iPhone puts, their whole ID once it is known and else the key. It put the key made into
    /// 76 characters with an antispam of zeros (normalizedToxAddress), an ID that is not theirs.
    func testCopyOnTheCardOfAContactPutsTheirIdOnceItIsKnownElseTheKey() throws {
        XCTAssertEqual(try copiedFromTheCard(address: vectorAddress.lowercased()), vectorAddress, "the card did not put their ID")
        XCTAssertEqual(try copiedFromTheCard(address: nil), vectorKey, "the card did not put their key")
        XCTAssertEqual(try copiedFromTheCard(address: address(key: bilalKey, antispam: "DEADBEEF")), vectorKey,
                       "the card put an ID of another key")
    }

    func testTheDossierOffersTheIdOrTheKeyWithTheLineBesideIt() {
        let withId = dossier(address: vectorAddress)
        XCTAssertEqual(view(in: withId, "air.chat.dossier.copy")?.accessibilityLabel, String(localized: "group_member_action_copy_id"))
        XCTAssertNil(view(in: withId, "air.chat.dossier.copy.note"), "the line stands beside Copy ID")

        let keyOnly = dossier(address: nil)
        XCTAssertEqual(view(in: keyOnly, "air.chat.dossier.copy")?.accessibilityLabel, String(localized: "air_dossier_copy_key"))
        XCTAssertEqual((view(in: keyOnly, "air.chat.dossier.copy.note") as? UILabel)?.text, String(localized: "air_dossier_full_id_note"))
    }

    func testCopyOnAMemberWhoIsAContactPutsTheirIdOnceItCameElseTheIdOfTheExchange() throws {
        let world = try offerWorld(listing: [])
        // The exchange made Bilal of the group the contact with the vector's key, and brought their ID of then.
        let exchanged = address(key: vectorKey, antispam: "0A0B0C0D")
        let link = try GroupTestBed.appClass("OCTGroupContactLink", as: OCTGroupContactLink.Type.self)
            .init(contactPublicKeyHex: vectorKey, contactAddressHex: exchanged)
        world.store.saveLink(link, forMember: bilalKey.lowercased(), inGroup: world.chatId)
        try addContact(key: vectorKey, friendNumber: 3, name: "Bilal", to: world.realmManager)
        XCTAssertEqual(world.groups.contactAddress(forMemberPublicKeyHex: bilalKey, in: world.chat), exchanged)

        // Their packet brings their ID of now: Copy puts it from then on.
        let friends = try friendsWorld(tox: contactTox(), realmManager: world.realmManager).friends
        XCTAssertTrue(friends.keepContactAddress(vectorAddress))
        XCTAssertEqual(world.groups.contactAddress(forMemberPublicKeyHex: bilalKey, in: world.chat), vectorAddress)
    }

    // MARK: - New contact with 64 characters

    func testSixtyFourCharactersSayWhoseKeyTheyAreInTheOrderOfTheContract() throws {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = "book-club"
        let bilal = AirGroupMemberMatch(memberKey: bilalKey, name: "Bilal", groupName: "Book club", chat: chat)
        let ownKey = String(ownAddress.prefix(64))

        func line(_ key: String, own: Set<String> = [], contacts: [String: String] = [:],
                  members: [String: AirGroupMemberMatch] = [:], waiting: Set<String> = []) -> AirKeyLine? {
            return AirKeyLine.of(key: key,
                                 isOwn: { own.contains($0) },
                                 contact: { key in contacts[key].map { (publicKey: key, name: $0) } },
                                 member: { members[$0] },
                                 isWaiting: { waiting.contains($0.memberKey) })
        }

        // 1. Your own key, whoever else it might be.
        XCTAssertEqual(line(ownKey, own: [ownKey], contacts: [ownKey: "Amina"], members: [ownKey: bilal]), .own)
        // 2. A contact, before a member of a group.
        XCTAssertEqual(line(aminaKey.lowercased(), contacts: [aminaKey: "Amina"], members: [aminaKey: bilal]),
                       .contact(publicKey: aminaKey, name: "Amina"))
        // 3. A member of one of your groups, and the same while an offer to them waits.
        XCTAssertEqual(line(bilalKey, members: [bilalKey: bilal]), .member(bilal, waiting: false))
        XCTAssertEqual(line(bilalKey, members: [bilalKey: bilal], waiting: [bilalKey]), .member(bilal, waiting: true))
        // 4. Nobody you know.
        XCTAssertEqual(line(chenKey), .unknown)
        // Anything but exactly 64 hex characters is no key.
        XCTAssertNil(line(String(chenKey.dropLast())))
        XCTAssertNil(line(chenKey + "0"))
        XCTAssertNil(line(String(chenKey.dropLast()) + "G"))
        XCTAssertNil(line(""))

        // What each says, and the link under it.
        XCTAssertEqual(AirKeyLine.own.text, String(localized: "air_nc_key_own"))
        XCTAssertNil(AirKeyLine.own.link)
        let contact = AirKeyLine.contact(publicKey: aminaKey, name: "Amina")
        XCTAssertEqual(contact.text, String(localized: "air_nc_key_contact_format", NameDisplay.isolate("Amina")))
        XCTAssertEqual(contact.link, String(localized: "air_group_open_chat"))
        XCTAssertEqual(AirKeyLine.member(bilal, waiting: false).text, bilal.title)
        XCTAssertEqual(AirKeyLine.member(bilal, waiting: false).link, String(localized: "air_cmd_member_note"))
        XCTAssertEqual(AirKeyLine.member(bilal, waiting: true).text,
                       String(localized: "air_group_contact_waiting_format", NameDisplay.isolate("Bilal"), NameDisplay.isolate("Book club")))
        XCTAssertNil(AirKeyLine.member(bilal, waiting: true).link)
        XCTAssertEqual(AirKeyLine.unknown.text, String(localized: "air_nc_key_unknown"))
        XCTAssertNil(AirKeyLine.unknown.link)
    }

    /// KHANDAQ (redesign v2, C08 requestSent, main's decision 17.12): a request sent turns the screen into the kit's hero:
    /// the amber clock (said to VoiceOver as before), the title and words, the card of the whole ID it went to, Done
    /// filled at the foot under the page; once they accept, their tile with the dot of someone online.
    func testARequestSentShowsTheClockTheIdAndDoneAtTheFoot() throws {
        let world = try newContactWorld()
        let screen = newContact(world, key: vectorAddress)
        XCTAssertTrue(screen.canSend)
        (screen.element("air.newContact.send") as? UIControl)?.sendActions(for: .touchUpInside)
        screen.controller.view.layoutIfNeeded()

        let title = try XCTUnwrap(screen.element("air.newContact.sentTitle") as? UILabel)
        XCTAssertEqual(title.text, String(localized: "air_nc_sent_title"))
        XCTAssertNotNil(screen.element("air.newContact.clock") as? AirHeroTile)
        XCTAssertNil(screen.element("air.newContact.tile"))
        let top = try XCTUnwrap(screen.element("air.newContact.path"))
        XCTAssertEqual(top.accessibilityLabel, String(localized: "air_nc_path_label_format", String(localized: "air_nc_them")))
        let card = try XCTUnwrap(screen.element("air.newContact.sentId") as? AirIdCard)
        XCTAssertEqual(card.keyLabel.text?.components(separatedBy: .whitespacesAndNewlines).joined(), vectorAddress)
        let done = try XCTUnwrap(screen.element("air.newContact.done") as? AirButton)
        let view: UIView = screen.controller.view
        XCTAssertGreaterThan(done.convert(done.bounds, to: view).minY, card.convert(card.bounds, to: view).maxY)
        XCTAssertEqual(done.bounds.height, AirButton.height, accuracy: 0.5)
        XCTAssertNil(screen.element("air.newContact.send"))
        done.sendActions(for: .touchUpInside)
        XCTAssertEqual(screen.recorder.finished, 1)

        let accepted = AirNewContactController.acceptedTile(initials: "AM", toneKey: aminaKey)
        XCTAssertTrue(accepted.subviews.contains { $0 is AirTileView })
        XCTAssertTrue(accepted.subviews.contains { $0 is AirOnlineDot })
    }

    /// KHANDAQ (APP-13 i2, docs/SPOKEN.md section 5): once they accept, VoiceOver hears "Request accepted" once, after
    /// what it is saying, as Android says the new title of its pane; their going offline and online again after that
    /// says nothing more. What New contact tells a screen reader is heard through AirNewContactController.post.
    func testRequestAcceptedIsSaidOnceAfterWhatVoiceOverSays() throws {
        let ear = listenToNewContact()
        let world = try newContactWorld()
        let screen = newContact(world, key: vectorAddress)
        // The verdict of the ID put in, said as the screen opens (APP-13 i12), before the request goes.
        XCTAssertEqual(ear.words, [String(localized: "air_nc_verdict_ok")])
        ear.clear()
        (screen.element("air.newContact.send") as? UIControl)?.sendActions(for: .touchUpInside)
        let title = try XCTUnwrap(screen.element("air.newContact.sentTitle") as? UILabel)
        XCTAssertEqual(ear.words, [], "something was said before they accepted")

        let friend = try connect(vectorKey, in: world)
        waitUntil("they accepted") { title.text == String(localized: "air_nc_accepted_title") }
        XCTAssertEqual(ear.words, [String(localized: "air_nc_accepted_title")])
        XCTAssertEqual(ear.queued, [true], "Request accepted was said over what VoiceOver was saying")

        let realm = world.objects.realm
        for online in [false, true] {
            realm.beginWriteTransaction()
            friend.isConnected = online
            try realm.commitWriteTransaction()
            settle(0.2)
        }
        XCTAssertEqual(ear.words, [String(localized: "air_nc_accepted_title")], "Request accepted was said again")
    }

    /// KHANDAQ (APP-13 i2, docs/SPOKEN.md section 4, rule 3): nothing the other side does moves VoiceOver's focus. Once
    /// they accept, the focus stays where the person left it: the screen posts no change of its layout or of the
    /// screen for it, only the announcement of its new title.
    func testRequestAcceptedLeavesVoiceOversFocusWhereItWas() throws {
        let ear = listenToNewContact()
        let world = try newContactWorld()
        let screen = newContact(world, key: vectorAddress)
        // What the screen said as it opened, the verdict of the ID put in (APP-13 i12), and the screen its Send
        // changes to (APP-13 i19), the person's own, are not this test's.
        (screen.element("air.newContact.send") as? UIControl)?.sendActions(for: .touchUpInside)
        let title = try XCTUnwrap(screen.element("air.newContact.sentTitle") as? UILabel)
        ear.clear()
        try connect(vectorKey, in: world)
        waitUntil("they accepted") { title.text == String(localized: "air_nc_accepted_title") }
        settle(0.2)
        XCTAssertEqual(ear.told, [UIAccessibilityAnnouncementNotification], "VoiceOver's focus was moved")
    }

    /// KHANDAQ (APP-13 i19, docs/SPOKEN.md section 5): Send changes the screen to "Request on its way", and VoiceOver's
    /// focus goes to its title, once, by a change of the screen through AirNewContactController.post; nothing is
    /// announced for it.
    func testRequestOnItsWayTakesVoiceOversFocusToItsTitleOnce() throws {
        let ear = listenToNewContact()
        let world = try newContactWorld()
        let screen = newContact(world, key: vectorAddress)
        ear.clear()
        (screen.element("air.newContact.send") as? UIControl)?.sendActions(for: .touchUpInside)
        let title = try XCTUnwrap(screen.element("air.newContact.sentTitle") as? UILabel)
        XCTAssertEqual(title.text, String(localized: "air_nc_sent_title"))
        XCTAssertEqual(ear.told, [UIAccessibilityScreenChangedNotification])
        XCTAssertEqual(ear.moved.map { $0 === title }, [true], "the focus did not go to the title")
        XCTAssertEqual(ear.words, [])
    }

    /// KHANDAQ (APP-13 i12, docs/SPOKEN.md section 5): a verdict that turns into another kind as an ID is put in, and
    /// the line of 64 characters that are a key, is said after what VoiceOver says, the characters it echoes first,
    /// where it was said over them: an ID whose check does not match, and your own key, each once, with no change of
    /// layout or screen.
    func testTheVerdictThatTurnsIsSaidAfterWhatVoiceOverSays() throws {
        let ear = listenToNewContact()
        let world = try newContactWorld()
        let wrong = newContact(world, key: String(vectorAddress.dropLast()) + "3")
        let own = newContact(world, key: String(ownAddress.prefix(64)))
        let bad = String(localized: "air_nc_verdict_bad")
        let ownKey = String(localized: "air_nc_key_own")
        XCTAssertEqual(wrong.verdict, bad)
        XCTAssertEqual(own.verdict, ownKey)
        XCTAssertEqual(ear.words, [bad, ownKey])
        XCTAssertEqual(ear.queued, [true, true], "a verdict was said over what VoiceOver was saying")
        XCTAssertEqual(ear.told, [UIAccessibilityAnnouncementNotification, UIAccessibilityAnnouncementNotification])
    }

    /// KHANDAQ (APP-13 i12, docs/SPOKEN.md section 5): a request the profile refuses at Send says why on the line
    /// under Send, and VoiceOver hears it after what it says of the tap, where it was said over it.
    func testARefusedRequestSaysWhyAfterWhatVoiceOverSays() throws {
        let ear = listenToNewContact()
        let world = try newContactWorld()
        let screen = newContact(world, key: vectorAddress, friends: RefusingFriends())
        ear.clear()
        (screen.element("air.newContact.send") as? UIControl)?.sendActions(for: .touchUpInside)
        let why = String(localized: "error_contact_request_already_sent")
        XCTAssertEqual((screen.element("air.newContact.error") as? UILabel)?.text, why)
        XCTAssertEqual(ear.words, [why])
        XCTAssertEqual(ear.queued, [true], "why was said over what VoiceOver was saying")
        XCTAssertNil(screen.element("air.newContact.sentTitle"), "a refused request went")
    }

    /// KHANDAQ (CNT-13, as Android's AirNewContactActivity.refreshVerdict): the line under Send says nothing for a key
    /// of 64 characters, whose own line says what it is and what to do instead (DESIGN-contact-ids.md section 3), in
    /// each of its four cases, and Send has no hint then; an ID short of its 76 characters keeps "Paste the whole ID
    /// first".
    func testTheLineUnderSendSaysNothingForAKeyOf64Characters() throws {
        let world = try lanternWorld(online: false, contact: true)
        let lines = [String(ownAddress.prefix(64)): String(localized: "air_nc_key_own"),
                     harborKey: String(localized: "air_nc_key_contact_format", NameDisplay.isolate("Harbor")),
                     lanternKey: String(localized: "air_cmd_member_format", NameDisplay.isolate("Lantern"),
                                        NameDisplay.isolate("Reading room")),
                     String(repeating: "F3", count: 32): String(localized: "air_nc_key_unknown")]
        for (key, line) in lines {
            let screen = newContact(world, key: key)
            XCTAssertEqual(screen.verdict, line)
            XCTAssertFalse(screen.canSend, "64 characters went as a request")
            XCTAssertNil(screen.why, "a line under Send with \(line)")
            XCTAssertNil(screen.sendHint, "a hint of Send with \(line)")
        }
        let short = newContact(world, key: String(vectorAddress.prefix(60)))
        let whole = String(localized: "air_nc_why_whole")
        XCTAssertEqual(short.why, whole, "an ID short of its 76 characters lost its line under Send")
        XCTAssertEqual(short.sendHint, whole)
    }

    /// KHANDAQ (CNT-13, as Android's AirNewContactActivity.refreshVerdict: an error from the last attempt belongs to
    /// that ID): the error over Send stays while the ID it was for does, a message typed too, and goes once the ID
    /// changes; the same ID typed again does not bring it back before another Send.
    func testTheErrorOverSendGoesOnceTheIdChanges() throws {
        let world = try newContactWorld()
        let screen = newContact(world, key: vectorAddress, friends: RefusingFriends())
        (screen.element("air.newContact.send") as? UIControl)?.sendActions(for: .touchUpInside)
        let why = String(localized: "error_contact_request_already_sent")
        XCTAssertEqual(screen.error, why)
        screen.type(message: "Hello again")
        XCTAssertEqual(screen.error, why, "the error went with a change of the message")
        screen.replaceId(with: String(vectorAddress.dropLast(4)))
        XCTAssertNil(screen.error, "the error of the ID before stayed over Send")
        screen.replaceId(with: vectorAddress)
        XCTAssertNil(screen.error, "the error came back with its ID before another Send")
    }

    /// KHANDAQ (redesign v2, C08; main 17.12, DECISIONS-W1, as Android d70cd6e33): your QR code is the glyph at the end
    /// of the bar and opens your own QR page; your ID with Copy stays in the form; a request sent leaves the bar the way
    /// back only.
    func testYourQRCodeIsTheGlyphOfTheBarUntilARequestIsSent() throws {
        let world = try newContactWorld()
        let screen = newContact(world, key: vectorAddress)
        let item = try XCTUnwrap(screen.controller.navigationItem.rightBarButtonItem, "no glyph of your QR code in the bar")
        XCTAssertEqual(item.accessibilityIdentifier, "air.newContact.ownQr")
        XCTAssertEqual(item.accessibilityLabel, String(localized: "air_you_show_qr"))
        XCTAssertNotNil(item.image)
        XCTAssertNotNil(screen.element("air.newContact.ownId"), "your ID left the form")
        XCTAssertNotNil(screen.element("air.newContact.copyOwn"), "Copy left your ID")
        let action = try XCTUnwrap(item.action)
        UIApplication.shared.sendAction(action, to: item.target, from: item, for: nil)
        XCTAssertEqual(screen.recorder.ownQRShown, 1)

        (screen.element("air.newContact.send") as? UIControl)?.sendActions(for: .touchUpInside)
        screen.controller.view.layoutIfNeeded()
        XCTAssertNotNil(screen.element("air.newContact.sentTitle"))
        XCTAssertNil(screen.controller.navigationItem.rightBarButtonItem, "the glyph stays over a request sent")
    }

    /// KHANDAQ (redesign v2, C08 newContact): the kit's form: Clear at the end of the ID's heading, the bars of the
    /// ruler in the action colour, the verdict of an ID in order after its tick in the action colour, a wrong check after
    /// a warning in red, Send request with its glyph on the foot, your ID in the kit's ID card with Copy in its heading.
    func testNewContactIsTheKitsForm() throws {
        let world = try newContactWorld()
        let screen = newContact(world, key: vectorAddress)
        let view: UIView = screen.controller.view
        let heading = try XCTUnwrap(screen.element("air.newContact.clear"))
        let field = try XCTUnwrap(screen.element("air.newContact.id"))
        XCTAssertFalse(heading.isHidden)
        XCTAssertLessThan(heading.convert(heading.bounds, to: view).maxY, field.convert(field.bounds, to: view).minY)
        let glyph = try XCTUnwrap(screen.element("air.newContact.verdictGlyph") as? UIImageView)
        XCTAssertFalse(glyph.isHidden)
        XCTAssertEqual(glyph.tintColor, KQColor.accent)
        XCTAssertEqual((screen.element("air.newContact.verdict") as? UILabel)?.textColor, KQColor.accent)
        let ownId = try XCTUnwrap(screen.element("air.newContact.ownId"))
        var card: UIView? = ownId
        while let next = card, !(next is AirIdCard) {
            card = next.superview
        }
        XCTAssertNotNil(card, "your ID is not in the kit's ID card")
        XCTAssertTrue(screen.element("air.newContact.copyOwn") is AirQuietButton)

        let wrong = newContact(world, key: String(vectorAddress.dropLast()) + "3")
        let wrongGlyph = try XCTUnwrap(wrong.element("air.newContact.verdictGlyph") as? UIImageView)
        XCTAssertFalse(wrongGlyph.isHidden)
        XCTAssertEqual(wrongGlyph.tintColor, KQColor.danger)
    }

    /// KHANDAQ (redesign v2, C08 scanQR): the scanner is the kit's page: Scan QR in the bar with Cancel, the camera's
    /// dark plate with rounded corners, square in the column, and the four corner marks standing still inside it.
    func testTheScannerIsTheKitsDarkPlateWithCornerMarks() throws {
        let scanner = QRScannerController(theme: ThemeAppearance.resolvedTheme())
        // Loaded and laid out only: on the screen it would ask for the camera.
        scanner.loadViewIfNeeded()
        scanner.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        scanner.view.layoutIfNeeded()
        XCTAssertEqual(scanner.title, String(localized: "air_nc_scan"))
        XCTAssertNotNil(scanner.navigationItem.leftBarButtonItem)
        XCTAssertEqual(scanner.plate.layer.cornerRadius, KQRadius.sheetPhone)
        XCTAssertEqual(scanner.plate.bounds.width, 390 - 2 * KQSpace.x16, accuracy: 0.5)
        XCTAssertEqual(scanner.plate.bounds.height, scanner.plate.bounds.width, accuracy: 0.5)
        let frame = try XCTUnwrap(scanner.plate.subviews.first { $0 is QRScannerAimView })
        XCTAssertEqual(frame.frame, scanner.plate.bounds.insetBy(dx: KQSpace.x32, dy: KQSpace.x32))
        XCTAssertFalse(QRScannerAimView.marks(in: frame.bounds).isEmpty)
        // The page's words under the plate, as on Android, in every language the app ships.
        XCTAssertEqual(scanner.hintLabel.text, String(localized: "qr_scan_hint"))
        XCTAssertGreaterThanOrEqual(scanner.hintLabel.frame.minY, scanner.plate.frame.maxY + KQSpace.x16 - 0.5)
        assertTranslated(["qr_scan_hint"])
    }

    /// KHANDAQ (redesign v2, C08 `contacts`): the people of the Contacts page by name in the language's order, kept by
    /// the search as the Air list matches a title (no case, no accents).
    func testTheContactsPageOrdersAndFindsThePeople() {
        let people = [("Zaid", "B"), ("Amina", "A"), ("Ömer", "C"), ("ahmad", "D")].map {
            AirContactPerson(publicKey: $0.1, name: $0.0, reach: .direct, avatarData: nil, tone: 0)
        }
        XCTAssertEqual(AirContactPerson.listed(people, query: "", language: "en").map { $0.name }, ["ahmad", "Amina", "Ömer", "Zaid"])
        XCTAssertEqual(AirContactPerson.listed(people, query: "  om ", language: "en").map { $0.name }, ["Ömer"])
        XCTAssertEqual(AirContactPerson.listed(people, query: "a", language: "en").map { $0.name }, ["ahmad", "Amina", "Zaid"])
    }

    /// KHANDAQ (redesign v2, C08 `contacts`): Requests has its count as the kit's counter on the accent, before the
    /// chevron, as Android's row: none at zero, VoiceOver hearing it as the value.
    func testRequestsHasItsCountOnTheAccent() throws {
        let row = AirSettingRow(title: "Requests", icon: "user-plus")
        row.setCount(2)
        let counter = try XCTUnwrap(row.counter)
        XCTAssertFalse(counter.isHidden)
        XCTAssertEqual(counter.countText, AppDigits.number(2))
        XCTAssertEqual(counter.backgroundColor, KQColor.accent)
        XCTAssertNil(row.valueLabel.text, "the count is not a value's words")
        XCTAssertEqual(row.accessibilityValue, AppDigits.number(2))
        row.setCount(0)
        XCTAssertTrue(counter.isHidden)
        XCTAssertEqual(row.accessibilityValue, "")
    }

    /// KHANDAQ (redesign v2, C08 `contacts`): a person online, by a direct link or through a relay, reads Online after
    /// the live dot, as the kit's contacts and Android's page; anyone else the chat list's words of their reach.
    func testAContactOnlineReadsOnlineAndTheOthersTheirReach() {
        let online = String(localized: "air_you_presence_online")
        XCTAssertEqual(AirContactRow.words(for: .direct), online)
        XCTAssertEqual(AirContactRow.words(for: .relay), online)
        for reach in [AirReach.away(secondsAgo: 1500), .away(secondsAgo: 86400 * 3), .pending, .connecting] {
            XCTAssertEqual(AirContactRow.words(for: reach), AirRowCell.reachText(reach), "\(reach)")
        }
        let row = AirContactRow(person: AirContactPerson(publicKey: "A", name: "Amina", reach: .relay, avatarData: nil,
                                                         tone: 0), photo: nil)
        XCTAssertEqual(row.accessibilityLabel, NameDisplay.isolate("Amina") + ", " + online)
    }

    /// KHANDAQ (redesign v2, C08 `contacts`): the page of the Contacts tab: the title, the search, Requests and New
    /// contact on a card, the people on theirs; a tap on a person opens them, the actions call out; while the search has
    /// words the actions give way, and nothing found says so.
    func testTheContactsPageShowsThePeopleAndItsActions() throws {
        let world = try newContactWorld()
        let page = AirContactsPage(objects: world.objects)
        var opened: [String] = []
        var newContact = 0
        var requests = 0
        page.onOpenPerson = { opened.append($0) }
        page.onNewContact = { newContact += 1 }
        page.onRequests = { requests += 1 }
        page.loadViewIfNeeded()
        XCTAssertEqual(page.title, String(localized: "contacts_title"))
        XCTAssertEqual(page.navigationItem.rightBarButtonItem?.accessibilityLabel, String(localized: "air_new_contact"))
        XCTAssertEqual(page.shown.map { $0.name }, ["Amina"])
        XCTAssertNil(page.requestsRow.valueLabel.text, "a count with no request")
        // The search says Search, as the kit's contacts and Android's page (chat_list_search_hint).
        XCTAssertEqual(page.search.textField.placeholder, String(localized: "air_contacts_search"))
        assertTranslated(["air_contacts_search"])

        func all(_ view: UIView) -> [UIView] {
            return view.subviews + view.subviews.flatMap { all($0) }
        }
        let row = try XCTUnwrap(all(page.view).compactMap { $0 as? AirContactRow }.first)
        XCTAssertTrue(row.isAccessibilityElement)
        XCTAssertTrue(row.accessibilityLabel?.contains("Amina") ?? false)
        row.sendActions(for: .touchUpInside)
        XCTAssertEqual(opened, [aminaKey])
        page.newContactRow.sendActions(for: .touchUpInside)
        page.requestsRow.sendActions(for: .touchUpInside)
        XCTAssertEqual(newContact, 1)
        XCTAssertEqual(requests, 1)

        page.search.onChange?("zzz")
        XCTAssertTrue(page.shown.isEmpty)
        let nothing = try XCTUnwrap(all(page.view).first { $0.accessibilityIdentifier == "air.contacts.nothing" })
        XCTAssertFalse(nothing.isHidden)
        XCTAssertTrue(page.requestsRow.superview?.superview?.superview?.isHidden ?? false, "the actions stay while searching")
        page.search.onChange?("ami")
        XCTAssertEqual(page.shown.map { $0.name }, ["Amina"])
        XCTAssertTrue(nothing.isHidden)
    }

    func testNewContactSaysWhoseKeyItIsAndAnOfferMadeThereWaitsForTheMember() throws {
        let world = try newContactWorld()
        // KHANDAQ (names, docs/NAMES.md §6.2): the names in the lines are isolated.
        let memberLine = String(localized: "air_cmd_member_format", NameDisplay.isolate("Bilal"), NameDisplay.isolate("Book club"))
        let waitingLine = String(localized: "air_group_contact_waiting_format", NameDisplay.isolate("Bilal"), NameDisplay.isolate("Book club"))

        // 1. Your own key: of your ID, or yours in one of your groups.
        for key in [String(ownAddress.prefix(64)), ownGroupKey] {
            let screen = newContact(world, key: key)
            XCTAssertEqual(screen.verdict, String(localized: "air_nc_key_own"))
            XCTAssertNil(screen.link)
            XCTAssertFalse(screen.canSend, "64 characters went as a request")
        }

        // 2. A contact, named as the list names them, with their conversation to open.
        let contact = newContact(world, key: aminaKey.lowercased())
        XCTAssertEqual(contact.verdict, String(localized: "air_nc_key_contact_format", NameDisplay.isolate("Amina")))
        XCTAssertEqual(contact.link, String(localized: "air_group_open_chat"))
        XCTAssertFalse(contact.canSend)
        contact.tapLink()
        XCTAssertEqual(contact.recorder.openedChats, [aminaKey])

        // 3. A member of one of your groups: one toxcore lists, or one known only by a message in its history.
        XCTAssertEqual(newContact(world, key: danaKey).verdict, String(localized: "air_cmd_member_format", NameDisplay.isolate("Dana"), NameDisplay.isolate("Book club")))
        let member = newContact(world, key: bilalKey)
        XCTAssertEqual(member.verdict, memberLine)
        XCTAssertEqual(member.link, String(localized: "air_cmd_member_note"))
        XCTAssertFalse(member.canSend)

        // 4. Nobody you know.
        let nobody = newContact(world, key: chenKey)
        XCTAssertEqual(nobody.verdict, String(localized: "air_nc_key_unknown"))
        XCTAssertNil(nobody.link)
        XCTAssertFalse(nobody.canSend)

        // The offer made from the line: Bilal is not online in the group, so it waits, and the line says so.
        member.tapLink()
        XCTAssertTrue(world.groups.hasWaitingContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat))
        XCTAssertEqual(member.verdict, waitingLine)
        XCTAssertNil(member.link, "an offer that waits was offered again")
        let again = newContact(world, key: bilalKey)
        XCTAssertEqual(again.verdict, waitingLine)
        XCTAssertNil(again.link)
    }

    /// KHANDAQ (APP-13 i19, docs/SPOKEN.md section 5): the link of the line goes as the offer it made waits, and
    /// VoiceOver's focus on it goes to the line, which says the offer waits, as Android's does (APP-13 a7): one layout
    /// change; the words of the toast are its own.
    func testTheLinkOfAnOfferThatWaitsGivesVoiceOversFocusToTheLine() throws {
        let ear = listenToNewContact()
        let world = try newContactWorld()
        let screen = newContact(world, key: bilalKey)
        let link = try XCTUnwrap(screen.element("air.newContact.verdictLink"))
        let line = try XCTUnwrap(screen.element("air.newContact.verdict"))
        XCTAssertNotNil(screen.link)
        ear.focused = link
        ear.clear()
        screen.tapLink()
        XCTAssertEqual(screen.verdict, bilalWaitingLine())
        XCTAssertNil(screen.link)
        XCTAssertEqual(ear.moved.map { $0 === line }, [true], "the focus on the link did not go to the line")
        XCTAssertEqual(ear.told, [UIAccessibilityLayoutChangedNotification])
    }

    /// KHANDAQ (APP-13 i19): a focus elsewhere stays where it is as the link of an offer that waits goes.
    func testAFocusElsewhereStaysAsTheLinkOfAnOfferThatWaitsGoes() throws {
        let ear = listenToNewContact()
        let world = try newContactWorld()
        let screen = newContact(world, key: bilalKey)
        XCTAssertNotNil(screen.link)
        ear.focused = UILabel()
        ear.clear()
        screen.tapLink()
        XCTAssertEqual(screen.verdict, bilalWaitingLine())
        XCTAssertNil(screen.link)
        XCTAssertEqual(ear.told, [], "a focus elsewhere moved")
    }

    /// KHANDAQ (CNT-13, Android's AirNewContactActivity.followVerdict): an offer from the line of a key that goes at
    /// once, its member online in the group, closes New contact with its toast, as Android's does: the toast stands on
    /// the stack New contact goes from, not on the screen that goes, and nothing moves VoiceOver's focus there. It
    /// takes the place of APP-13 i19's test of the link and the focus left on a New contact that stayed.
    func testAnOfferFromTheLineOfAKeyThatGoesAtOnceClosesNewContactWithItsToast() throws {
        let ear = listenToNewContact()
        let world = try lanternWorld(online: true)
        let screen = newContact(world, key: lanternKey, stacked: true)
        let stack = try XCTUnwrap(screen.controller.navigationController)
        let link = try XCTUnwrap(screen.element("air.newContact.verdictLink"))
        ear.focused = link
        ear.clear()
        screen.tapLink()
        XCTAssertFalse(world.groups.hasWaitingContactOfferToMember(withPublicKeyHex: lanternKey, in: world.chat))
        XCTAssertEqual(screen.recorder.finished, 1, "New contact stayed after the offer went")
        XCTAssertEqual(screen.toasts(on: stack.view),
                       [String(localized: "air_group_contact_request_sent_format", NameDisplay.isolate("Lantern"))],
                       "the toast of the offer is not on the stack New contact goes from")
        XCTAssertEqual(ear.told, [], "VoiceOver's focus moved on the screen that goes")
    }

    /// KHANDAQ (CNT-13; design/DESIGN.md, Errors and questions on the phone: errors never come as toasts): an offer
    /// from the line of a key that did not go says so on the line under Send, as Android's does: its words there and as
    /// the hint of Send, said once after what VoiceOver says of the tap, and no toast. The line of the key keeps its
    /// link to ask again, New contact stays, and the words go at the next change of the form, as Android's line is
    /// drawn again.
    func testAnOfferFromTheLineOfAKeyThatDidNotGoSaysItUnderSend() throws {
        let ear = listenToNewContact()
        let world = try lanternWorld(online: true, groups: RefusingGroups())
        let screen = newContact(world, key: lanternKey)
        let ask = String(localized: "air_cmd_member_note")
        XCTAssertEqual(screen.link, ask)
        ear.clear()
        screen.tapLink()
        let words = String(localized: "air_group_contact_failed")
        XCTAssertEqual(screen.why, words, "the line under Send does not say that the offer did not go")
        XCTAssertEqual(screen.sendHint, words, "the hint of Send is not the words under it")
        XCTAssertEqual(ear.words, [words], "New contact did not say them once")
        XCTAssertEqual(ear.queued, [true], "they were said over what VoiceOver says of the tap")
        XCTAssertEqual(screen.toasts(on: screen.controller.view), [], "the error came as a toast")
        XCTAssertEqual(screen.link, ask, "the link to ask again went")
        XCTAssertEqual(screen.recorder.finished, 0, "New contact closed on an offer that did not go")
        screen.type(message: "See you in the reading room")
        XCTAssertNotEqual(screen.why, words, "the words stayed past the next change of the form")
    }

    /// KHANDAQ (CNT-13): the words of an offer to a member that did not go are Android's and the desktop's
    /// (air_group_contact_failed): its English, Russian, Arabic and Chinese word for word, and a translation of their
    /// own in every language the app offers.
    func testTheWordsOfAnOfferThatDidNotGoAreAndroidsInEveryLanguage() throws {
        let android = ["en": "The request did not leave. Try again.", "ru": "Запрос не ушёл. Попробуйте ещё раз.",
                       "ar": "لم يُرسَل الطلب. حاول مرة أخرى.", "zh": "请求未能发出。请重试。"]
        let missing = "\u{1}missing"
        for language in AppLanguageList.offered {
            let table = try XCTUnwrap(AppStrings.table(language), "the app holds no words of \(language)")
            let words = table.localizedString(forKey: "air_group_contact_failed", value: missing, table: nil)
            XCTAssertNotEqual(words, missing, "\(language) has no words for an offer that did not go")
            if let same = android[language] {
                XCTAssertEqual(words, same, "\(language): not Android's words")
            }
        }
    }

    // MARK: - An offer to a member who is not online in the group

    func testAnOfferToAMemberNotOnlineWaitsAndGoesTheFirstTimeTheyAreOnlineInTheGroup() throws {
        let world = try offerWorld(listing: [bilal(online: false)])
        let groups = world.groups
        groups.refreshPeers(for: world.chat)
        let made = Date().timeIntervalSince1970

        XCTAssertEqual(groups.sendContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat), .memberOffline)
        XCTAssertEqual(world.tox.offers.count, 0, "an offer went to a member who is not online")
        XCTAssertTrue(groups.hasWaitingContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat))
        let first = try XCTUnwrap(world.store.pendingOffer(toMember: bilalKey, inGroup: world.chatId, at: now()))
        XCTAssertTrue(first.waiting)
        XCTAssertEqual(first.memberName, "Bilal")
        XCTAssertGreaterThanOrEqual(first.sentAt, made, "an offer that waits is kept with the time it was made")

        // A new offer to Bilal replaces the one that waits.
        XCTAssertEqual(groups.sendContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat), .memberOffline)
        let waiting = try XCTUnwrap(world.store.pendingOffer(toMember: bilalKey, inGroup: world.chatId, at: now()))
        XCTAssertNotEqual(waiting.nonceHex, first.nonceHex)
        XCTAssertEqual(world.store.pendingOffers(inGroup: world.chatId, at: now()).count, 1)

        // Nothing can answer it yet: an accept or a request that names its nonce ends nothing.
        let accept: OCTGroupContactPendingOffer? = world.store.takePendingOffer(toMember: bilalKey, inGroup: world.chatId,
                                                                               nonceHex: waiting.nonceHex, at: now())
        let request: OCTGroupContactPendingOffer? = world.store.takePendingOffer(withNonceHex: waiting.nonceHex, at: now())
        XCTAssertNil(accept)
        XCTAssertNil(request)
        XCTAssertTrue(groups.hasWaitingContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat))

        // The list changes with Bilal still offline: it waits on.
        groups.refreshPeers(for: world.chat)
        XCTAssertEqual(world.tox.offers.count, 0)

        // Bilal is online in the group: the offer goes by itself, with its own nonce, and is an offer that went.
        world.tox.members.peers = [bilal(online: true)]
        let wentAfter = Date().timeIntervalSince1970
        groups.refreshPeers(for: world.chat)
        XCTAssertEqual(world.tox.offers.map { $0.peerId }, [2])
        let packet = try XCTUnwrap(world.tox.offers.first.flatMap { OCTGroupContactExchange.parsePacket($0.data) })
        XCTAssertEqual(packet.kind, .offer)
        XCTAssertEqual(packet.nonceHex, waiting.nonceHex)
        XCTAssertEqual(packet.addressHex, ownAddress)
        XCTAssertFalse(groups.hasWaitingContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat))
        let went = try XCTUnwrap(world.store.pendingOffer(toMember: bilalKey, inGroup: world.chatId, at: now()))
        XCTAssertFalse(went.waiting)
        XCTAssertEqual(went.nonceHex, waiting.nonceHex)
        XCTAssertGreaterThanOrEqual(went.sentAt, wentAfter, "an offer that went is kept with the time it went")

        // It goes once.
        groups.refreshPeers(for: world.chat)
        XCTAssertEqual(world.tox.offers.count, 1)

        // From now on Bilal's accept ends it, as it ends any offer.
        let answered: OCTGroupContactPendingOffer? = world.store.takePendingOffer(toMember: bilalKey, inGroup: world.chatId,
                                                                                 nonceHex: went.nonceHex, at: now())
        XCTAssertEqual(answered?.nonceHex, went.nonceHex)
    }

    func testAnOfferToAMemberToxcoreDoesNotListWaitsForThemToo() throws {
        let world = try offerWorld(listing: [])
        world.groups.refreshPeers(for: world.chat)

        XCTAssertEqual(world.groups.sendContactOfferToMember(withPublicKeyHex: chenKey, in: world.chat), .memberOffline)
        XCTAssertTrue(world.groups.hasWaitingContactOfferToMember(withPublicKeyHex: chenKey, in: world.chat))
        XCTAssertEqual(world.tox.offers.count, 0)

        world.tox.members.peers = [MembersTox.Peer(peerId: 3, key: chenKey, name: "Chen", role: .user, online: true)]
        world.groups.refreshPeers(for: world.chat)
        XCTAssertEqual(world.tox.offers.map { $0.peerId }, [3])
        XCTAssertFalse(world.groups.hasWaitingContactOfferToMember(withPublicKeyHex: chenKey, in: world.chat))
    }

    /// toxcore finds by key a member it lists again, unconfirmed, while it tries to reach them, and gives them a
    /// connection; no packet reaches them before their handshake. An offer to them waits as for a member offline, not
    /// failed, and goes by itself once toxcore confirms them.
    func testAnOfferToAMemberToxcoreHasNotConfirmedWaitsUntilItDoes() throws {
        let world = try offerWorld(listing: [])
        world.tox.unconfirmed = [bilal(online: true)]
        world.groups.refreshPeers(for: world.chat)

        XCTAssertEqual(world.groups.sendContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat), .memberOffline)
        XCTAssertTrue(world.groups.hasWaitingContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat))
        XCTAssertTrue(try XCTUnwrap(world.store.pendingOffer(toMember: bilalKey, inGroup: world.chatId, at: now())).waiting)
        XCTAssertEqual(world.tox.offers.count, 0)

        // The list changes while toxcore still tries to reach them: the send fails, and the offer waits on.
        world.groups.refreshPeers(for: world.chat)
        XCTAssertEqual(world.tox.offers.count, 0)
        XCTAssertTrue(world.groups.hasWaitingContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat))

        // toxcore confirms them: it lists them, and the offer goes.
        world.tox.unconfirmed = []
        world.tox.members.peers = [bilal(online: true)]
        world.groups.refreshPeers(for: world.chat)
        XCTAssertEqual(world.tox.offers.map { $0.peerId }, [2])
        XCTAssertFalse(world.groups.hasWaitingContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat))
    }

    func testAnOfferThatWaitedThirtyDaysIsDroppedAndNeverGoes() throws {
        let world = try offerWorld(listing: [bilal(online: true),
                                             MembersTox.Peer(peerId: 3, key: chenKey, name: "Chen", role: .user, online: true)])
        let day: TimeInterval = 24 * 3600
        world.store.save(try offer(group: world.chatId, member: bilalKey, name: "Bilal", nonce: "00112233aabbccdd",
                                   sentAt: now() - 31 * day, waiting: true))
        world.store.save(try offer(group: world.chatId, member: chenKey, name: "Chen", nonce: "0123456789abcdef",
                                   sentAt: now() - 29 * day, waiting: true))

        XCTAssertFalse(world.groups.hasWaitingContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat))
        XCTAssertTrue(world.groups.hasWaitingContactOfferToMember(withPublicKeyHex: chenKey, in: world.chat))
        world.groups.refreshPeers(for: world.chat)
        XCTAssertEqual(world.tox.offers.map { $0.peerId }, [3], "an offer past its 30 days went, or one within them did not")
        XCTAssertNil(world.store.pendingOffer(toMember: bilalKey, inGroup: world.chatId, at: now()))
        XCTAssertEqual(world.store.pendingOffers(inGroup: world.chatId, at: now()).count, 1)
    }

    func testAWaitingOfferIsMarkedAsGoneOnlyWithItsOwnNonceAndOnce() throws {
        let world = try offerWorld(listing: [])
        world.store.save(try offer(group: world.chatId, member: bilalKey, name: "Bilal", nonce: "00112233aabbccdd",
                                   sentAt: now(), waiting: true))

        XCTAssertFalse(world.store.markWaitingOfferSent(toMember: bilalKey, inGroup: world.chatId, nonceHex: "0123456789abcdef", sentAt: now()),
                       "an offer replaced since was marked")
        XCTAssertTrue(world.store.markWaitingOfferSent(toMember: bilalKey, inGroup: world.chatId, nonceHex: "00112233AABBCCDD", sentAt: now()))
        XCTAssertFalse(world.store.markWaitingOfferSent(toMember: bilalKey, inGroup: world.chatId, nonceHex: "00112233aabbccdd", sentAt: now()),
                       "an offer that went was marked again")
        XCTAssertEqual(world.store.pendingOffer(toMember: bilalKey, inGroup: world.chatId, at: now())?.waiting, false)
    }

    func testLeavingTheGroupDropsTheOffersThatWaitThere() throws {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Book club")
        self.bed = bed
        let store = try contactStore(on: bed.realmManager)
        let chatId = try XCTUnwrap(bed.chat.groupChatIdHex).lowercased()
        let otherGroup = String(repeating: "ab", count: 32)

        // Nobody else is in the bed's group: an offer made there waits.
        XCTAssertEqual(bed.groups.sendContactOfferToMember(withPublicKeyHex: bilalKey, in: bed.chat), .memberOffline)
        XCTAssertTrue(bed.groups.hasWaitingContactOfferToMember(withPublicKeyHex: bilalKey, in: bed.chat))
        // An offer that waits in another group, and one that went in this one (its answer may come as a request).
        store.save(try offer(group: otherGroup, member: chenKey, name: "Chen", nonce: "00112233aabbccdd", sentAt: now(), waiting: true))
        store.save(try offer(group: chatId, member: danaKey, name: "Dana", nonce: "0123456789abcdef", sentAt: now(), waiting: false))

        try bed.groups.leaveGroup(withNumber: bed.group, partMessage: nil)

        XCTAssertNil(store.pendingOffer(toMember: bilalKey, inGroup: chatId, at: now()), "the offer that waited in the group left")
        XCTAssertNotNil(store.pendingOffer(toMember: chenKey, inGroup: otherGroup, at: now()))
        XCTAssertNotNil(store.pendingOffer(toMember: danaKey, inGroup: chatId, at: now()))
    }

    func testAMemberIsKnownFromEveryPlaceTheDeviceKeepsThemAndNeverByOurOwnName() throws {
        let world = try offerWorld(listing: [bilal(online: true)])
        let groups = world.groups
        groups.refreshPeers(for: world.chat)

        // In toxcore's list now, then kept by key once toxcore lists them no more.
        XCTAssertEqual(groups.knownMemberName(forPublicKeyHex: bilalKey.lowercased(), in: world.chat), "Bilal")
        world.tox.members.peers = []
        groups.refreshPeers(for: world.chat)
        XCTAssertEqual(groups.knownMemberName(forPublicKeyHex: bilalKey, in: world.chat), "Bilal", "the member kept by key")

        // An author of the group's history, by the name of their newest message: rows their own live copy proved
        // (GRP-29, rule 5 of section 13 of DESIGN-ngc-signed-history-sync.md: a row nobody confirmed is nobody's).
        let realmManager = world.realmManager
        _ = realmManager.addGroupSyncedMessage(withText: "Salam", type: .normal, chat: world.chat, peerId: 0, peerName: "Dana",
                                               senderPubkeyHex: danaKey, messageId: 1, dateInterval: now() - 120)
        _ = realmManager.addGroupSyncedMessage(withText: "Salam again", type: .normal, chat: world.chat, peerId: 0, peerName: "Dana K",
                                               senderPubkeyHex: danaKey, messageId: 2, dateInterval: now() - 60)
        world.impl.proveRelayedGroupText(in: world.chat, messageId: 1, text: "Salam", authorKeyHex: danaKey)
        world.impl.proveRelayedGroupText(in: world.chat, messageId: 2, text: "Salam again", authorKeyHex: danaKey)
        XCTAssertEqual(groups.knownMemberName(forPublicKeyHex: danaKey, in: world.chat), "Dana K")

        // A member we only wrote to privately is known by their key alone: a name on our own message is ours.
        _ = realmManager.addGroupPrivateMessage(withText: "Salam", type: .normal, chat: world.chat, peerId: 0, peerName: "AZ iOS",
                                                counterpartyId: 4, counterpartyPubkey: emreKey, messageId: 3, isOutgoing: true)
        XCTAssertEqual(groups.knownMemberName(forPublicKeyHex: emreKey, in: world.chat), "")

        // A member an offer of ours went to, or waits for.
        world.store.save(try offer(group: world.chatId, member: chenKey, name: "Chen", nonce: "00112233aabbccdd", sentAt: now(), waiting: true))
        XCTAssertEqual(groups.knownMemberName(forPublicKeyHex: chenKey, in: world.chat), "Chen")

        // You are no member to yourself, and nobody else is known.
        XCTAssertNil(groups.knownMemberName(forPublicKeyHex: ownGroupKey, in: world.chat))
        XCTAssertNil(groups.knownMemberName(forPublicKeyHex: String(repeating: "F1", count: 32), in: world.chat))
    }

    // MARK: - A row nobody confirmed (GRP-29, rule 5 of section 13 of DESIGN-ngc-signed-history-sync.md)

    // The key such a row names is what the member who relayed it put there. The signed history is set up as the
    // submanager sets it up at its start; it says whether a row of the history names its author.

    /// A key that only rows nobody confirmed name, a text and a file, is no member: New contact finds nobody by it, and
    /// the name those rows came with names nobody.
    func testAKeyOnlyRowsNobodyConfirmedNameIsNoMember() throws {
        let world = try offerWorld(listing: [bilal(online: true)])
        world.impl.setupSignedHistoryIfNeeded()
        let realmManager = world.realmManager
        _ = realmManager.addGroupSyncedMessage(withText: "Salam", type: .normal, chat: world.chat, peerId: 0,
                                               peerName: "Amina", senderPubkeyHex: chenKey, messageId: 11,
                                               dateInterval: now() - 120)
        _ = realmManager.addGroupSyncedMessage(withFileName: "garden.jpg", fileSize: 3, filePath: "garden.jpg",
                                               fileType: .ready, chat: world.chat, peerId: 0, peerName: "Amina",
                                               senderPubkeyHex: chenKey, fileUTI: "public.jpeg",
                                               groupMsgIdHashHex: String(repeating: "A7", count: 32),
                                               dateInterval: now() - 60)

        XCTAssertNil(world.groups.knownMemberName(forPublicKeyHex: chenKey, in: world.chat))
    }

    /// A member who left is found by their own rows, and named by the newest of them that names its author: never by a
    /// newer row nobody confirmed under their key.
    func testAMemberWhoLeftIsFoundByTheirOwnRowsAndNamedByThemNeverByOneNobodyConfirmed() throws {
        let world = try offerWorld(listing: [bilal(online: true)])
        world.impl.setupSignedHistoryIfNeeded()
        let realmManager = world.realmManager
        _ = realmManager.addGroupSyncedMessage(withText: "Salam", type: .normal, chat: world.chat, peerId: 0,
                                               peerName: "Dana", senderPubkeyHex: danaKey, messageId: 21,
                                               dateInterval: now() - 600)
        world.impl.proveRelayedGroupText(in: world.chat, messageId: 21, text: "Salam", authorKeyHex: danaKey)
        _ = realmManager.addGroupSyncedMessage(withText: "Meet at six", type: .normal, chat: world.chat, peerId: 0,
                                               peerName: "Karim", senderPubkeyHex: danaKey, messageId: 22,
                                               dateInterval: now() - 60)

        XCTAssertEqual(world.groups.knownMemberName(forPublicKeyHex: danaKey, in: world.chat), "Dana")
    }

    /// A member toxcore lists is named as toxcore names them, whatever a row nobody confirmed under their key says.
    func testAMemberInTheGroupIsNamedAsToxcoreNamesThemWhateverARowNobodyConfirmedSays() throws {
        let world = try offerWorld(listing: [bilal(online: true)])
        world.impl.setupSignedHistoryIfNeeded()
        world.groups.refreshPeers(for: world.chat)
        _ = world.realmManager.addGroupSyncedMessage(withText: "Meet at six", type: .normal, chat: world.chat,
                                                     peerId: 0, peerName: "Karim", senderPubkeyHex: bilalKey,
                                                     messageId: 31, dateInterval: now() - 60)

        XCTAssertEqual(world.groups.knownMemberName(forPublicKeyHex: bilalKey, in: world.chat), "Bilal")
    }

    // MARK: - A member who is a contact already (inbox #90)

    // A contact added by their ID, or through another group, is no member of this one: NGC gives everyone a key of their
    // own in each group. The exchange in this group links the two, and a member who is a contact already answers it at
    // once. No row of a contact changes then, so the screens that draw the group's members (the photo of the contact, Add
    // to contacts, where the contact is online) hear of it as a change of its members.

    /// Bilal, whose offer in this group names a contact: once that contact confirms him (SEC-08), the accept goes, Bilal
    /// is known as the contact here, and the screens of the group hear of it.
    func testAnOfferFromAMemberWhoIsAContactAlreadyTellsTheScreensOfTheGroup() throws {
        let world = try offerWorld(listing: [bilal(online: true)])
        world.groups.refreshPeers(for: world.chat)
        try addContact(key: bilalContactKey, friendNumber: 4, name: "Bilal Rahimov", to: world.realmManager)
        let heard = listenForMembers(of: world)

        try deliver(.offer, nonce: "0123456789abcdef", fromBilalIn: world)

        // KHANDAQ (SEC-08): nothing until the contact confirms the member over their own connection.
        XCTAssertNil(world.groups.contactPublicKey(forMemberPublicKeyHex: bilalKey, in: world.chat))
        XCTAssertEqual(world.tox.offers.count, 0, "the accept went before the contact confirmed the member")
        XCTAssertEqual(heard.chats, [], "the screens heard of a member the contact has not confirmed")
        world.impl.contact(bilalContactKey, answeredSubject: try bilalSubject(in: world), yes: true)

        XCTAssertEqual(world.groups.contactPublicKey(forMemberPublicKeyHex: bilalKey, in: world.chat), bilalContactKey)
        XCTAssertEqual(world.tox.offers.compactMap { OCTGroupContactExchange.parsePacket($0.data)?.kind }, [.accept])
        XCTAssertEqual(heard.chats, [world.chat.uniqueIdentifier], "the screens of the group did not hear that Bilal is the contact")
    }

    /// Add to contacts on Bilal, whose accept names a contact: once that contact confirms him (SEC-08), Bilal is known as
    /// the contact here, and the screens of the group hear of it.
    func testAnAcceptFromAMemberWhoIsAContactAlreadyTellsTheScreensOfTheGroup() throws {
        let world = try offerWorld(listing: [bilal(online: true)])
        world.groups.refreshPeers(for: world.chat)
        try addContact(key: bilalContactKey, friendNumber: 4, name: "Bilal Rahimov", to: world.realmManager)
        world.profile.friends = try friendsWorld(tox: world.tox, realmManager: world.realmManager).friends
        XCTAssertEqual(world.groups.sendContactOfferToMember(withPublicKeyHex: bilalKey, in: world.chat), .sent)
        let offer = try XCTUnwrap(world.tox.offers.first.flatMap { OCTGroupContactExchange.parsePacket($0.data) })
        let heard = listenForMembers(of: world)

        try deliver(.accept, nonce: offer.nonceHex, fromBilalIn: world)

        // KHANDAQ (SEC-08): nothing until the contact confirms the member over their own connection.
        XCTAssertNil(world.groups.contactPublicKey(forMemberPublicKeyHex: bilalKey, in: world.chat))
        XCTAssertEqual(heard.chats, [], "the screens heard of a member the contact has not confirmed")
        world.impl.contact(bilalContactKey, answeredSubject: try bilalSubject(in: world), yes: true)

        XCTAssertEqual(world.groups.contactPublicKey(forMemberPublicKeyHex: bilalKey, in: world.chat), bilalContactKey)
        XCTAssertEqual(heard.chats, [world.chat.uniqueIdentifier], "the screens of the group did not hear that Bilal is the contact")
    }

    /// An offer from a member who is no contact links nobody: it waits as a contact request, and the screens hear nothing.
    func testAnOfferFromAMemberWhoIsNoContactTellsTheScreensNothing() throws {
        let world = try offerWorld(listing: [bilal(online: true)])
        world.groups.refreshPeers(for: world.chat)
        let heard = listenForMembers(of: world)

        try deliver(.offer, nonce: "0123456789abcdef", fromBilalIn: world)

        XCTAssertNil(world.groups.contactPublicKey(forMemberPublicKeyHex: bilalKey, in: world.chat))
        let requests = try GroupTestBed.appClass("OCTFriendRequest", as: OCTFriendRequest.Type.self)
            .objects(in: world.realmManager.realm, with: NSPredicate(format: "publicKey ==[c] %@", bilalContactKey))
        XCTAssertEqual(requests.count, 1, "the offer does not wait as a contact request")
        XCTAssertEqual(heard.chats, [], "the screens heard of a member who is no contact")
    }

    // MARK: - Strings

    func testTheNewStringsAreInEveryLanguageWithTheirPlaces() {
        let keys = ["air_dossier_full_id_note", "air_nc_key_own", "air_nc_key_contact_format", "air_nc_key_unknown",
                    "air_group_contact_waiting_format"]
        for language in AppLanguage.supportedCodes {
            guard let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil, forLocalization: language),
                  let table = NSDictionary(contentsOfFile: path) as? [String: String] else {
                XCTFail("no Localizable.strings for \(language)")
                continue
            }
            for key in keys {
                XCTAssertFalse((table[key] ?? "").isEmpty, "\(language): no \(key)")
            }
            XCTAssertEqual(table["air_nc_key_contact_format"]?.components(separatedBy: "%@").count, 2, "\(language): the contact's name")
            let waiting = table["air_group_contact_waiting_format"] ?? ""
            XCTAssertTrue(waiting.contains("%1$@") && waiting.contains("%2$@"), "\(language): the member and the group")
            XCTAssertNil(table["air_group_contact_offline_format"], "\(language): the toast of an offer to a member offline is back")
            if language == "en" {
                XCTAssertEqual(table["air_dossier_full_id_note"], "Their full ID comes when they are online with an up-to-date Khandaq.")
                XCTAssertEqual(table["air_nc_key_own"], "This is your own key.")
                XCTAssertEqual(table["air_nc_key_contact_format"], "«%@» is in your contacts.")
                XCTAssertEqual(table["air_group_contact_waiting_format"], "The request goes when «%1$@» is back in «%2$@».")
                XCTAssertEqual(table["air_nc_key_unknown"],
                               "This is a key, not an ID: a Khandaq ID has 76 characters. Ask them for their ID, or use Add to contacts on them in a group.")
            }
        }
    }

    // MARK: - Schema 47

    func testAProfileOfSchema46OpensAt47WithNoIdForItsContacts() throws {
        let directory = try makeDirectory("contact-ids-46")
        let url = directory.appendingPathComponent("schema46.realm")
        try writeSchema46Profile(at: url) { realm in
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.uniqueIdentifier = "friend-46"
            friend.publicKey = self.vectorKey
            friend.nickname = "Amina"
            friend.name = "Amina"
            friend.friendNumber = 3
            realm.add(friend)
        }

        let manager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url, encryptionKey: nil))
        // The profile opens at the schema of today: 48 since the system rows keep their names (GroupSystemPayloadTests), 49
        // since the marks of the chat list (ChatBadgesTests), 50 since a row a backup restored is marked
        // (ProfileBackupHistoryTests), 51 since a message keeps its end (AutoDeleteEngineTests), 52 since a group keeps its
        // photo (GroupPhotoStoreTests), 53 since a message keeps the words its edits replaced (EditHistoryTests), 54 since
        // a contact and a member keep whether they ask not to be shown online (OnlineSeenVectorsTests), 55 since a member's
        // text keeps its author's signature and a row of the history who relayed it (GroupLiveSignatureTests), 56 since a
        // member's file keeps its author's signature its record proved (GroupFileRecordClientTests), 57 since a member
        // keeps when this device first saw it online (GroupKnownMembersTests), 58 since a row of a group keeps where it
        // stands and a group with topics the times of its rows (ForumTopicStoreTests), 59 since a text of a group keeps
        // the whole it is a part of (GroupWholeLiveTests), 60 since a row of a caption that came in the fields of a
        // BEGIN keeps the row of its file and the file the hash of the tail it came in (GroupBeginCaptionTests).
        // KHANDAQ (task 57): 61 since a text of a person keeps whether it stands as a row from a push (PushRowsTests).
        XCTAssertEqual(manager.realm.configuration.schemaVersion, 61)
        let row = try XCTUnwrap(contactRow(vectorKey, in: manager), "the contact of the profile of schema 46 is gone")
        XCTAssertEqual(row.value(forKey: "uniqueIdentifier") as? String, "friend-46")
        XCTAssertEqual(row.value(forKey: "nickname") as? String, "Amina")
        XCTAssertNil(row.value(forKey: "address"), "a contact of before has an ID nobody sent")

        // Their packet keeps their ID there from then on.
        let friends = try friendsWorld(tox: contactTox(), realmManager: manager).friends
        XCTAssertTrue(friends.keepContactAddress(vectorAddress))
        XCTAssertEqual(addressOfContact(vectorKey, in: manager), vectorAddress)
    }

    // MARK: - Helpers

    private static func packetOfTheVector() -> [UInt8] {
        var packet: [UInt8] = [0xA1, 0x4B, 0x51, 0x01]
        packet += [UInt8](repeating: 0x5A, count: 32)
        packet += [0xDE, 0xAD, 0xBE, 0xEF, 0x60, 0x42]
        return packet
    }

    private func now() -> TimeInterval {
        return Date().timeIntervalSince1970
    }

    /// A stand-in for Tox with your ID, in front of a Tox of the test's own that answers whatever else objcTox asks.
    private func contactTox() throws -> ContactIdTox {
        return try ContactIdTox(real: GroupTestBed.makeTox(savedData: nil), ownAddress: ownAddress)
    }

    /// The address a packet from the contact with the key `senderKey` carries, as objcTox reads it.
    private func read(_ packet: [UInt8], from senderKey: String) -> String? {
        return packet.withUnsafeBufferPointer { bytes -> String? in
            guard let base = bytes.baseAddress else {
                return nil
            }
            return OCTContactIdPacket.addressHex(bytes: base, length: bytes.count, senderPublicKeyHex: senderKey)
        }
    }

    /// Hands a packet from that friend to objcTox's lossless callback and returns what reached the contacts' delegate.
    private func deliver(_ packet: [UInt8], fromFriend friendNumber: OCTToxFriendNumber, key: String, expectingCall: Bool = true) -> [String] {
        let sink = ContactAddressSink()
        let arrived = expectation(description: "the ID reached the delegate")
        arrived.isInverted = !expectingCall
        sink.arrived = arrived
        let tox = ContactIdTox(real: nil)
        tox.keys[friendNumber] = key
        tox.delegate = sink
        let userData = Unmanaged.passUnretained(tox).toOpaque()
        packet.withUnsafeBufferPointer { bytes in
            friendLosslessPacketCallback(nil, UInt32(bitPattern: friendNumber), bytes.baseAddress, bytes.count, userData)
        }
        // The receive path hops to the main queue before it calls the delegate.
        wait(for: [arrived], timeout: expectingCall ? 2 : 0.3)
        return sink.calls
    }

    /// A Tox ID of `key` and `antispam` with the check toxcore puts after them.
    private func address(key: String, antispam: String) -> String {
        let bytes = self.bytes(key + antispam)
        var check: [UInt8] = [0, 0]
        for (index, byte) in bytes.enumerated() {
            check[index % 2] ^= byte
        }
        return hex(bytes + check)
    }

    private func bytes(_ hex: String) -> [UInt8] {
        var bytes: [UInt8] = []
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            bytes.append(UInt8(hex[index..<next], radix: 16) ?? 0)
            index = next
        }
        return bytes
    }

    private func hex(_ bytes: [UInt8]) -> String {
        return bytes.map { String(format: "%02X", $0) }.joined()
    }

    private func makeDirectory(_ name: String) throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("\(name)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        return directory
    }

    private func makeRealmManager(_ name: String) throws -> OCTRealmManager {
        let directory = try makeDirectory(name)
        return try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
    }

    private func contactStore(on realmManager: OCTRealmManager) throws -> OCTGroupContactStore {
        return try XCTUnwrap(GroupTestBed.appClass("OCTGroupContactStore", as: OCTGroupContactStore.Type.self).init(realmManager: realmManager))
    }

    private func offer(group: String, member: String, name: String, nonce: String, sentAt: TimeInterval,
                       waiting: Bool) throws -> OCTGroupContactPendingOffer {
        return try GroupTestBed.appClass("OCTGroupContactPendingOffer", as: OCTGroupContactPendingOffer.Type.self)
            .init(groupChatIdHex: group.lowercased(), memberPublicKeyHex: member.lowercased(), memberName: name, nonceHex: nonce,
                  sentAt: sentAt, waiting: waiting)
    }

    private func bilal(online: Bool) -> MembersTox.Peer {
        return MembersTox.Peer(peerId: 2, key: bilalKey, name: "Bilal", role: .user, online: online)
    }

    /// The friends submanager of objcTox on a profile of the test's own (or on `realmManager`), with `tox`.
    private func friendsWorld(tox: NSObject, realmManager: OCTRealmManager? = nil) throws -> FriendsWorld {
        let realmManager = try realmManager ?? makeRealmManager("contact-ids")
        let profile = ContactIdProfile(tox: tox, realmManager: realmManager)
        let friends = try GroupTestBed.appClass("OCTSubmanagerFriendsImpl", as: OCTSubmanagerFriendsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        friends.setValue(profile, forKey: "dataSource")
        kept += [tox, profile, friends, realmManager]
        return FriendsWorld(friends: friends, realmManager: realmManager)
    }

    /// The user submanager of objcTox with `tox`, as the profile's antispam is changed through it.
    private func makeUser(tox: ContactIdTox) throws -> OCTSubmanagerUser {
        let profile = ContactIdProfile(tox: tox, realmManager: try makeRealmManager("contact-ids-user"))
        let user = try GroupTestBed.appClass("OCTSubmanagerUserImpl", as: NSObject.Type.self).init()
        user.setValue(profile, forKey: "dataSource")
        kept += [tox, profile, user]
        return user as AnyObject as! OCTSubmanagerUser
    }

    /// The groups submanager on a bed of its own with its group «Book club», a stand-in for Tox that says the group is
    /// connected and lists `peers` (you first, with the key 5E), and the store of the exchange on the same profile.
    private func offerWorld(listing peers: [MembersTox.Peer]) throws -> OfferWorld {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Book club")
        self.bed = bed
        let members = MembersTox(real: bed.tox, selfKey: ownGroupKey, peers: peers)
        let tox = OfferTox(members: members, selfKey: ownGroupKey, ownAddress: ownAddress)
        let profile = ContactIdProfile(tox: tox, realmManager: bed.realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(profile, forKey: "dataSource")
        kept += [members, tox, profile, impl]
        let chatId = try XCTUnwrap(bed.chat.groupChatIdHex).lowercased()
        return OfferWorld(groups: impl as AnyObject as! OCTSubmanagerGroups,
                          impl: impl,
                          profile: profile,
                          tox: tox,
                          store: try contactStore(on: bed.realmManager),
                          realmManager: bed.realmManager,
                          chat: bed.chat,
                          chatId: chatId)
    }

    /// KHANDAQ (SEC-08): the subject of the question about Bilal's key in the group of `world`.
    private func bilalSubject(in world: OfferWorld) throws -> Data {
        return try XCTUnwrap(OCTGroupMemberProof.subject(chatIdHex: world.chatId, memberPublicKeyHex: bilalKey))
    }

    /// Hands objcTox a packet of the exchange with Bilal's own ID from Bilal (peer 2) in the group of `world`, as toxcore's
    /// callback of private packets does.
    private func deliver(_ kind: OCTGroupContactPacketKind, nonce: String, fromBilalIn world: OfferWorld) throws {
        let group = try XCTUnwrap(bed?.group)
        let packet = try XCTUnwrap(OCTGroupContactExchange.packet(with: kind,
                                                                  addressHex: address(key: bilalContactKey, antispam: "0BADF00D"),
                                                                  nonceHex: nonce))
        world.impl.tox(world.tox, groupCustomPrivatePacketWithGroupNumber: group, peerId: 2, data: packet)
    }

    /// The chats whose members objcTox says changed on the profile of `world`, from now until the test ends.
    private func listenForMembers(of world: OfferWorld) -> MembersHeard {
        let heard = MembersHeard(center: world.profile.notificationCenter)
        kept.append(heard)
        return heard
    }

    private func addContact(key: String, friendNumber: OCTToxFriendNumber, name: String, to realmManager: OCTRealmManager) throws {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = key
        friend.nickname = name
        friend.name = name
        friend.friendNumber = friendNumber
        realmManager.add(friend)
    }

    private func contactRow(_ key: String, in realmManager: OCTRealmManager) -> AnyObject? {
        guard let friendClass = try? GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self) else {
            return nil
        }
        let rows = friendClass.objects(in: realmManager.realm, with: NSPredicate(format: "publicKey ==[c] %@", key))
        return rows.count > 0 ? rows.object(at: 0) as AnyObject : nil
    }

    private func addressOfContact(_ key: String, in realmManager: OCTRealmManager) -> String? {
        return contactRow(key, in: realmManager)?.value(forKey: "address") as? String
    }

    private func rowCount(_ className: String, in realmManager: OCTRealmManager) throws -> UInt {
        let rowClass = try GroupTestBed.appClass(className, as: RLMObject.Type.self)
        return rowClass.objects(in: realmManager.realm, with: NSPredicate(value: true)).count
    }

    /// What Copy on the key of the card of the vector's contact puts, their ID being `address`: on a pasteboard of the
    /// test's own, not the device's.
    private func copiedFromTheCard(address: String?) throws -> String? {
        let realmManager = try makeRealmManager("contact-ids-card")
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = vectorKey
        friend.address = address
        friend.nickname = "Amina"
        friend.name = "Amina"
        friend.friendNumber = 3
        realmManager.add(friend)
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let card = FriendCardController(theme: ThemeAppearance.resolvedTheme(), friend: friend, submanagerObjects: objects)
        kept += [realmManager, objects, card]
        card.loadViewIfNeeded()

        let table = try XCTUnwrap(descendants(of: card.view).compactMap { $0 as? UITableView }.first, "the card has no table")
        // The last section: the key.
        let cell = card.tableView(table, cellForRowAt: IndexPath(row: 0, section: table.numberOfSections - 1))
        let label = try XCTUnwrap(descendants(of: cell).compactMap { $0 as? CopyLabel }.first, "the key has no Copy")
        XCTAssertEqual(label.text, vectorKey, "the card does not show the key")
        let pasteboard = UIPasteboard.withUniqueName()
        defer {
            UIPasteboard.remove(withName: pasteboard.name)
        }
        label.pasteboard = pasteboard
        label.copy(nil)
        return pasteboard.string
    }

    private func descendants(of view: UIView) -> [UIView] {
        return view.subviews.flatMap { [$0] + descendants(of: $0) }
    }

    /// The contact dossier of the vector's key, with their whole ID or without it.
    private func dossier(address: String?) -> AirDossierView {
        let content = AirDossierContent(name: "Amina", statusMessage: "", tile: .person(initials: "A", tone: 1), photo: nil,
                                        initials: "A", link: AirLinkState.none, linkText: "",
                                        notifications: "", notifyValue: "", verification: "", isVerified: false,
                                        key: vectorKey, address: address)
        let dossier = AirDossierView()
        dossier.configure(content)
        return dossier
    }

    private func view(in root: UIView, _ identifier: String) -> UIView? {
        if root.accessibilityIdentifier == identifier {
            return root
        }
        for subview in root.subviews {
            if let found = view(in: subview, identifier) {
                return found
            }
        }
        return nil
    }

    /// New contact over the mocks of the UI tests and a profile of its own: Amina is a contact, Bilal a member of the
    /// group «Book club» who is not online in it, Dana only a name in its history; your own key in the group is 5E.
    private func newContactWorld() throws -> NewContactWorld {
        let realmManager = try makeRealmManager("new-contact-keys")
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = "book-club"
        chat.isGroup = true
        chat.groupNumber = 0
        chat.groupName = "Book club"
        chat.groupChatIdHex = String(repeating: "ab", count: 32)
        realmManager.add(chat)

        try addContact(key: aminaKey, friendNumber: 3, name: "Amina", to: realmManager)

        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.uniqueIdentifier = "book-club:7"
        peer.chatUniqueIdentifier = "book-club"
        peer.peerId = 7
        peer.peerPublicKeyHex = bilalKey.lowercased()
        peer.peerName = "Bilal"
        realmManager.add(peer)

        _ = realmManager.addGroupSyncedMessage(withText: "Salam", type: .normal, chat: chat, peerId: 0, peerName: "Dana",
                                               senderPubkeyHex: danaKey, messageId: 1, dateInterval: now() - 60)

        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realmManager.realm
        groups.selfPublicKey = ownGroupKey
        let friends = OCTSubmanagerFriendsMock()
        kept += [realmManager, objects, groups, friends]
        return NewContactWorld(objects: objects, groups: groups, friends: friends, chat: chat)
    }

    /// New contact over the mocks of the UI tests and a profile of its own, for an offer from the line of a key
    /// (CNT-13): «Lantern» is a member of the group «Reading room», online in it when `online`, and `groups` answers
    /// the offer: the mock of the UI tests, which sends it to a member online and keeps it for one who is not, or one
    /// that refuses it. «Harbor» is a contact when `contact`.
    private func lanternWorld(online: Bool, contact: Bool = false,
                              groups: OCTSubmanagerGroupsMock = OCTSubmanagerGroupsMock()) throws -> NewContactWorld {
        let realmManager = try makeRealmManager("new-contact-offer")
        if contact {
            try addContact(key: harborKey, friendNumber: 4, name: "Harbor", to: realmManager)
        }
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = "reading-room"
        chat.isGroup = true
        chat.groupNumber = 0
        chat.groupName = "Reading room"
        chat.groupChatIdHex = String(repeating: "cd", count: 32)
        realmManager.add(chat)

        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.uniqueIdentifier = "reading-room:7"
        peer.chatUniqueIdentifier = "reading-room"
        peer.peerId = 7
        peer.peerPublicKeyHex = lanternKey.lowercased()
        peer.peerName = "Lantern"
        realmManager.add(peer)

        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        groups.realm = realmManager.realm
        groups.selfPublicKey = ownGroupKey
        if online {
            groups.onlinePeers[chat.groupNumber] = [7]
        }
        let friends = OCTSubmanagerFriendsMock()
        kept += [realmManager, objects, groups, friends]
        return NewContactWorld(objects: objects, groups: groups, friends: friends, chat: chat)
    }

    /// What New contact told a screen reader by itself, in order: each notification, and the words of each
    /// announcement with whether it was to be said after what VoiceOver is saying.
    private final class NewContactEar {
        var told: [UIAccessibilityNotifications] = []
        var words: [String] = []
        var queued: [Bool] = []
        /// The views each change of the layout or of the screen named, in order.
        var moved: [UIView?] = []
        /// The view VoiceOver's focus stands on (AirNewContactController.isFocused); nil for none of the screen's.
        var focused: UIView?

        /// Forgets what it heard: what a screen said as it opened, before the step a test listens to.
        func clear() {
            told = []
            words = []
            queued = []
            moved = []
        }
    }

    /// The line of the verdict while the offer to Bilal waits.
    private func bilalWaitingLine() -> String {
        return String(localized: "air_group_contact_waiting_format", NameDisplay.isolate("Bilal"),
                      NameDisplay.isolate("Book club"))
    }

    /// Listens to New contact through AirNewContactController.post until the test ends.
    private func listenToNewContact() -> NewContactEar {
        let ear = NewContactEar()
        let postBefore = AirNewContactController.post
        let isFocusedBefore = AirNewContactController.isFocused
        AirNewContactController.post = { notification, argument in
            ear.told.append(notification)
            guard notification == UIAccessibilityAnnouncementNotification else {
                ear.moved.append(argument as? UIView)
                return
            }
            let words = argument as? NSAttributedString
            ear.words.append(words?.string ?? (argument as? String) ?? String(describing: argument))
            ear.queued.append(words.map { $0.isEqual(to: TheirVideosAskedFor.queued($0.string)) } ?? false)
        }
        AirNewContactController.isFocused = { view in
            return view === ear.focused
        }
        addTeardownBlock {
            AirNewContactController.post = postBefore
            AirNewContactController.isFocused = isFocusedBefore
        }
        return ear
    }

    /// The contact of `key` in the world's profile, online: as they are once they accept a request.
    @discardableResult
    private func connect(_ key: String, in world: NewContactWorld) throws -> OCTFriend {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = key
        friend.nickname = "Vector"
        friend.name = "Vector"
        friend.friendNumber = 9
        friend.connectionStatus = .UDP
        friend.isConnected = true
        let realm = world.objects.realm
        realm.beginWriteTransaction()
        realm.add(friend)
        try realm.commitWriteTransaction()
        return friend
    }

    private func waitUntil(_ what: String, file: StaticString = #filePath, line: UInt = #line,
                           _ condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(3)
        while !condition() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        XCTAssertTrue(condition(), "not in 3 s: \(what)", file: file, line: line)
    }

    private func settle(_ seconds: TimeInterval) {
        RunLoop.current.run(until: Date().addingTimeInterval(seconds))
    }

    /// New contact opened with `key` in its field, on the screen: on a stack of its own when `stacked`, as the tabs
    /// push it.
    private func newContact(_ world: NewContactWorld, key: String,
                            friends: OCTSubmanagerFriendsMock? = nil, stacked: Bool = false) -> NewContactScreen {
        if let friends = friends {
            kept.append(friends)
        }
        let controller = AirNewContactController(submanagerFriends: friends ?? world.friends,
                                                 submanagerObjects: world.objects,
                                                 submanagerGroups: world.groups,
                                                 ownAddress: ownAddress,
                                                 prefilled: key)
        let recorder = NewContactRecorder()
        controller.delegate = recorder
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = stacked ? UINavigationController(rootViewController: controller) : controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        windows.append(window)
        kept += [recorder]
        return NewContactScreen(controller: controller, recorder: recorder)
    }

    /// A profile as the app before this change wrote it (schema 46): today's classes with OCTFriend without its address,
    /// written by the app's copy of Realm, which the profile is opened with after.
    private func writeSchema46Profile(at url: URL, rows: (RLMRealm) throws -> Void) throws {
        let today = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url.deletingLastPathComponent().appendingPathComponent("today.realm"), encryptionKey: nil))
        // Realm's own schema objects, of the app's copy of Realm: read and changed by key.
        let schema = today.realm.schema.copy() as AnyObject
        let objectSchemas = try XCTUnwrap(schema.value(forKey: "objectSchema") as? [AnyObject])
        let friendSchema = try XCTUnwrap(objectSchemas.first { ($0.value(forKey: "className") as? String) == "OCTFriend" })
        let properties = try XCTUnwrap(friendSchema.value(forKey: "properties") as? [AnyObject])
        let before = properties.filter { ($0.value(forKey: "name") as? String) != "address" }
        XCTAssertEqual(before.count, properties.count - 1, "today's contact has no address")
        friendSchema.setValue(before, forKey: "properties")

        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self).default()
        configuration.fileURL = url
        configuration.schemaVersion = 46
        // The default configuration of the process may come with these from objcTox: a new file needs neither.
        configuration.deleteRealmIfMigrationNeeded = false
        configuration.migrationBlock = nil
        (configuration as AnyObject).setValue(schema, forKey: "customSchema")
        let realmClass: AnyClass = try XCTUnwrap(NSClassFromString("RLMRealm"))
        try autoreleasepool {
            let opened = (realmClass as AnyObject).perform(NSSelectorFromString("realmWithConfiguration:error:"), with: configuration, with: nil)
            let realm = unsafeBitCast(try XCTUnwrap(opened?.takeUnretainedValue(), "the profile of schema 46 did not open"),
                                      to: RLMRealm.self)
            let written = (realm.schema.value(forKey: "objectSchema") as? [AnyObject])?
                .first { ($0.value(forKey: "className") as? String) == "OCTFriend" }?
                .value(forKey: "properties") as? [AnyObject]
            XCTAssertEqual(written?.contains { ($0.value(forKey: "name") as? String) == "address" }, false, "the profile of 46 has the address")
            realm.beginWriteTransaction()
            do {
                try rows(realm)
            }
            catch {
                realm.cancelWriteTransaction()
                throw error
            }
            try realm.commitWriteTransaction()
        }
    }
}

// MARK: - Stand-ins

private struct FriendsWorld {
    let friends: OCTSubmanagerFriendsImpl
    let realmManager: OCTRealmManager
}

private struct OfferWorld {
    let groups: OCTSubmanagerGroups
    /// The same submanager, for the callbacks of toxcore it answers.
    let impl: OCTSubmanagerGroupsImpl
    let profile: ContactIdProfile
    let tox: OfferTox
    let store: OCTGroupContactStore
    let realmManager: OCTRealmManager
    let chat: OCTChat
    /// The group's chat id, lower case, as the store keeps it.
    let chatId: String
}

private struct NewContactWorld {
    let objects: OCTSubmanagerObjectsMock
    let groups: OCTSubmanagerGroupsMock
    let friends: OCTSubmanagerFriendsMock
    let chat: OCTChat
}

/// New contact on the screen: the line under the ruler, the link under it (nil while hidden) and "Send request".
private struct NewContactScreen {
    let controller: AirNewContactController
    let recorder: NewContactRecorder

    var verdict: String? {
        return (find("air.newContact.verdict") as? UILabel)?.text
    }

    var link: String? {
        guard let link = find("air.newContact.verdictLink"), !link.isHidden else {
            return nil
        }
        return link.accessibilityLabel
    }

    var canSend: Bool {
        return (find("air.newContact.send") as? UIControl)?.isEnabled ?? false
    }

    func tapLink() {
        (find("air.newContact.verdictLink") as? UIControl)?.sendActions(for: .touchUpInside)
    }

    /// The line under Send, nil while it is hidden.
    var why: String? {
        guard let line = find("air.newContact.why") as? UILabel, !line.isHidden else {
            return nil
        }
        return line.text
    }

    /// The hint VoiceOver gives with Send.
    var sendHint: String? {
        return find("air.newContact.send")?.accessibilityHint
    }

    /// The error over Send, nil while it is hidden.
    var error: String? {
        guard let line = find("air.newContact.error") as? UILabel, !line.isHidden else {
            return nil
        }
        return line.text
    }

    /// Puts `hex` in the ID field in place of all it holds, as a paste over a selection does.
    func replaceId(with hex: String) {
        guard let field = find("air.newContact.id") as? UITextView else {
            return
        }
        let all = NSRange(location: 0, length: (field.text as NSString).length)
        _ = field.delegate?.textView?(field, shouldChangeTextIn: all, replacementText: hex)
    }

    /// The words of each toast that stands on `host` itself, not on a view inside it.
    func toasts(on host: UIView) -> [String] {
        return host.subviews.compactMap { $0 as? AirToast }.map { texts(in: $0).joined(separator: " ") }
    }

    /// Types `text` as the message, as the keyboard does: the field changes and says so.
    func type(message text: String) {
        guard let field = find("air.newContact.message") as? UITextView else {
            return
        }
        field.text = text
        field.delegate?.textViewDidChange?(field)
    }

    private func texts(in view: UIView) -> [String] {
        let own = (view as? UILabel)?.text.map { [$0] } ?? []
        return own + view.subviews.flatMap { texts(in: $0) }
    }

    /// The view with `identifier` on the screen, or nil.
    func element(_ identifier: String) -> UIView? {
        return find(identifier)
    }

    private func find(_ identifier: String, in root: UIView? = nil) -> UIView? {
        let root = root ?? controller.view!
        if root.accessibilityIdentifier == identifier {
            return root
        }
        for subview in root.subviews {
            if let found = find(identifier, in: subview) {
                return found
            }
        }
        return nil
    }
}

/// A profile that refuses every request, as toxcore refuses one already sent.
private final class RefusingFriends: OCTSubmanagerFriendsMock {
    override func sendFriendRequest(toAddress address: String!, message: String!) throws {
        throw NSError(domain: "me.dvor.objcTox.OCTToxErrorDomain", code: OCTToxErrorFriendAdd.alreadySent.rawValue,
                      userInfo: nil)
    }
}

/// The groups of the UI tests where no offer to a member goes, as when toxcore refuses its packet.
private final class RefusingGroups: OCTSubmanagerGroupsMock {
    override func sendContactOfferToMember(withPublicKeyHex memberPublicKeyHex: String,
                                           in chat: OCTChat) -> OCTGroupContactOfferResult {
        return .failed
    }
}

private final class NewContactRecorder: AirNewContactControllerDelegate {
    private(set) var openedChats: [String] = []

    func newContactScanQR(_ controller: AirNewContactController, take: @escaping ([String]) -> Bool) {
    }

    func newContactOpenChat(_ controller: AirNewContactController, publicKey: String) {
        openedChats.append(publicKey)
    }

    func newContactOpenRequests(_ controller: AirNewContactController) {
    }

    private(set) var finished = 0

    func newContactDidFinish(_ controller: AirNewContactController) {
        finished += 1
    }

    private(set) var ownQRShown = 0

    func newContactShowOwnQR(_ controller: AirNewContactController) {
        ownQRShown += 1
    }
}

/// Records the IDs objcTox's receive path hands over, by the selector of OCTToxDelegate.
@objc private final class ContactAddressSink: NSObject {
    var calls: [String] = []
    var arrived: XCTestExpectation?

    @objc(tox:friendContactAddress:friendNumber:)
    func contactAddress(_ tox: AnyObject, addressHex: String, friendNumber: Int32) {
        calls.append("\(friendNumber) \(addressHex)")
        arrived?.fulfill()
    }
}

/// Stands in for OCTTox where objcTox sends and receives our ID: the contacts toxcore knows by friend number, with their
/// keys and connections, and every packet 161 sent, in order. Everything else goes to a Tox of the test's own when there
/// is one; our address is that Tox's, which follows its antispam, unless one is given.
private final class ContactIdTox: NSObject {
    var keys: [OCTToxFriendNumber: String] = [:]
    var connections: [OCTToxFriendNumber: OCTToxConnectionStatus] = [:]
    /// toxcore refuses the packets (for it the contact is not online).
    var refuses = false
    private(set) var sent: [(friendNumber: OCTToxFriendNumber, bytes: [UInt8])] = []
    @objc var delegate: AnyObject?
    private let real: OCTTox?
    private let ownAddress: String?

    init(real: OCTTox?, ownAddress: String? = nil) {
        self.real = real
        self.ownAddress = ownAddress
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return real
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || (real?.responds(to: aSelector) ?? false)
    }

    @objc var userAddress: String {
        return ownAddress ?? real?.userAddress ?? ""
    }

    @objc(publicKeyFromFriendNumber:error:)
    func key(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return keys[friendNumber]
    }

    @objc(friendConnectionStatusWithFriendNumber:error:)
    func connection(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> OCTToxConnectionStatus {
        return connections[friendNumber] ?? OCTToxConnectionStatus.none
    }

    @objc func friendsArray() -> [NSNumber] {
        return keys.keys.sorted().map { NSNumber(value: $0) }
    }

    @objc(friendNameWithFriendNumber:error:)
    func name(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return nil
    }

    @objc(friendGetCapabilitiesWithFriendNumber:)
    func capabilities(ofFriendNumber friendNumber: OCTToxFriendNumber) -> OCTToxCapabilities {
        return 0
    }

    @objc(friendGetLastOnlineWithFriendNumber:error:)
    func lastOnline(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> Date? {
        return nil
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(toFriendNumber friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        guard bytes.first == kOCTContactIdPacketId else {
            return true
        }
        sent.append((friendNumber: friendNumber, bytes: [UInt8](bytes)))
        return !refuses
    }

    /// The wake URL that goes with a contact coming online where Firebase has a token: taken, and kept by nobody.
    @objc(sendLosslessPacketWithFriendNumber:pktid:data:error:)
    func sendLosslessPacket(toFriendNumber friendNumber: OCTToxFriendNumber, pktid: UInt8, data: String, error: NSErrorPointer) -> Bool {
        return true
    }
}

/// Stands in for OCTTox in the groups submanager where a member is offered a contact: the group is connected, toxcore
/// lists the members MembersTox lists and finds one by their key, and every packet of the exchange that goes is kept.
private final class OfferTox: NSObject {
    let members: MembersTox
    private(set) var offers: [(peerId: UInt32, data: Data)] = []
    /// The members toxcore finds by key but does not list: the ones it lists again, unconfirmed, while it tries to
    /// reach them. toxcore gives them a connection, and a packet to one of them fails, as before the handshake.
    var unconfirmed: [MembersTox.Peer] = []
    private let selfKey: String
    private let ownAddress: String

    init(members: MembersTox, selfKey: String, ownAddress: String) {
        self.members = members
        self.selfKey = selfKey
        self.ownAddress = ownAddress
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    @objc var userAddress: String {
        return ownAddress
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }

    @objc(groupSelfPublicKeyHexForGroupNumber:error:)
    func groupSelfPublicKeyHex(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        return selfKey
    }

    @objc(groupPeerIdForPublicKeyHex:groupNumber:error:)
    func groupPeerId(publicKeyHex: String, groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        if let peer = (members.peers + unconfirmed).first(where: { $0.key.caseInsensitiveCompare(publicKeyHex) == .orderedSame }) {
            return peer.peerId
        }
        error?.pointee = NSError(domain: "OfferTox", code: 1, userInfo: [NSLocalizedDescriptionKey: "no member with that key"])
        return UInt32.max
    }

    @objc(groupPeerConnectionStatusForGroupNumber:peerId:error:)
    func groupPeerConnectionStatus(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> OCTToxConnectionStatus {
        if unconfirmed.contains(where: { $0.peerId == peerId }) {
            return .TCP
        }
        return members.groupPeerConnectionStatus(groupNumber: groupNumber, peerId: peerId, error: error)
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        if unconfirmed.contains(where: { $0.peerId == peerId }) {
            error?.pointee = NSError(domain: "OfferTox", code: 2, userInfo: [NSLocalizedDescriptionKey: "no handshake yet"])
            return false
        }
        if OCTGroupContactExchange.isContactPacket(data) {
            offers.append((peerId: peerId, data: data))
        }
        return true
    }
}

/// The chats objcTox names in its "the members of the group changed", as the screens of the group hear it.
private final class MembersHeard {
    private(set) var chats: [String] = []
    private let center: NotificationCenter
    private var token: NSObjectProtocol?

    init(center: NotificationCenter) {
        self.center = center
        token = center.addObserver(forName: .octGroupPeersUpdated, object: nil, queue: nil) { [weak self] note in
            self?.chats.append(note.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String ?? "")
        }
    }

    deinit {
        token.map { center.removeObserver($0) }
    }
}

/// What the friends, user and groups submanagers ask their manager for (OCTSubmanagerDataSource): the stand-in for Tox,
/// the profile's Realm, and nothing else of a manager.
private final class ContactIdProfile: NSObject {
    private let tox: NSObject
    private let realmManager: OCTRealmManager
    /// Where objcTox posts what it tells the screens.
    let notificationCenter = NotificationCenter()
    /// The friends submanager the groups submanager hands an accept to; none unless a test sets it.
    var friends: NSObject?

    init(tox: NSObject, realmManager: OCTRealmManager) {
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

    @objc func managerGetChats() -> NSObject? {
        return nil
    }

    @objc func managerGetFriends() -> NSObject? {
        return friends
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFileStorage() -> NSObject? {
        return nil
    }
}
