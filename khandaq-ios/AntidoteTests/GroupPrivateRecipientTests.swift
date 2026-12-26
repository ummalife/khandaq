// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (29.11.2026, P0): a private message of a group goes to the member it was written to, and to nobody else. The
 owner wrote to a member privately and another member, who had just joined from another phone, read it. toxcore gives
 a freed peer number to the next member who joins and objcTox rewrites the row of that number with them; the screen
 of the private messages found its member by that number when the key was gone, took the newcomer's name, and sent
 the next message to the number, so to the newcomer.

 Keys of members are 64 hex digits each, named so that gitleaks does not take them for secrets.
 */
private let borisKey = String(repeating: "B0B1", count: 16)
private let carolKey = String(repeating: "CA01", count: 16)
private let davidKey = String(repeating: "DA01", count: 16)

extension AirComposeHintView {
    /// The length counter at the end of the line under the field, as VoiceOver reads it after the line; nil while it is
    /// hidden.
    var spokenCounter: String? {
        let spoken = accessibilityLabel ?? ""
        let line = hint.text
        if line.isEmpty {
            return spoken.isEmpty ? nil : spoken
        }
        return spoken.hasPrefix(line + ". ") ? String(spoken.dropFirst(line.count + 2)) : nil
    }
}

/// The screen of the private messages with one member stays on that member whatever happens to their peer number.
final class GroupPrivateScreenRecipientTests: XCTestCase {
    private let groupNumber: Int32 = 12
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var realmManager: OCTRealmManager?
    private var screen: GroupPeerPrivateController?
    private var ownNode: AirNetworkState = .connecting

    override func setUp() {
        super.setUp()
        // A private message goes only while our own node is online (UX-1, NET-01); the test host has no session.
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        screen = nil
        realmManager = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        AirSelfNetwork.update(ownNode)
        super.tearDown()
    }

    /// Boris leaves and Carol joins with the number he had: the screen is still Boris's and sends nothing to Carol.
    func testTheScreenStaysOnItsMemberWhenAnotherTakesTheirNumber() throws {
        let (chat, realm, groups) = try group()
        let boris = try addMember(peerId: 3, key: borisKey, name: "Boris", to: chat, realm)
        groups.onlinePeers[groupNumber] = [3]
        let screen = try open(chat, peer: boris, realm, groups)
        let field = try inputView(of: screen)
        XCTAssertEqual(screen.title, "Boris")
        XCTAssertTrue(field.fieldEnabled)

        // objcTox rewrites the row of number 3 with the member who has it now.
        try write(realm) {
            boris.peerPublicKeyHex = carolKey.lowercased()
            boris.peerName = "Carol"
        }
        peersUpdated(chat)

        XCTAssertEqual(screen.title, "Boris", "the screen took the name of the member who has the number now")
        XCTAssertEqual(screen.peerKey, borisKey)
        XCTAssertFalse(field.fieldEnabled, "the field takes a message for a member who is not in the group")
        XCTAssertEqual(try presence(of: screen),
                       String(localized: "air_group_author_not_here_format", NameDisplay.isolate("Boris")))

        field.text = "Only for you"
        screen.chatInputViewSendButtonPressed(field)
        XCTAssertTrue(groups.privateSends.isEmpty, "a private message was sent: \(groups.privateSends)")
    }

    /// Boris comes back under another number while Carol has his old one: the message goes to his new number.
    func testTheMemberBackUnderAnotherNumberGetsTheMessage() throws {
        let (chat, realm, groups) = try group()
        let boris = try addMember(peerId: 3, key: borisKey, name: "Boris", to: chat, realm)
        groups.onlinePeers[groupNumber] = [3]
        let screen = try open(chat, peer: boris, realm, groups)
        let field = try inputView(of: screen)

        try write(realm) {
            boris.peerPublicKeyHex = carolKey.lowercased()
            boris.peerName = "Carol"
        }
        peersUpdated(chat)
        _ = try addMember(peerId: 5, key: borisKey, name: "Boris", to: chat, realm)
        groups.onlinePeers[groupNumber] = [3, 5]
        peersUpdated(chat)

        XCTAssertEqual(screen.title, "Boris")
        XCTAssertTrue(field.fieldEnabled, "the field stayed off with the member back in the group")
        field.text = "Salam"
        screen.chatInputViewSendButtonPressed(field)

        XCTAssertEqual(groups.privateSends.count, 1)
        XCTAssertEqual(groups.privateSends.first?.publicKey, borisKey)
        XCTAssertEqual(groups.privateSends.first?.peerId, 5, "the message did not go to the number the member has now")
        let stored = try privateRows(in: chat)
        XCTAssertEqual(stored.count, 1)
        XCTAssertEqual(stored.first?.value(forKey: "groupPrivatePeerPubkey") as? String, borisKey.lowercased(), "the entry names someone else")
        XCTAssertEqual(stored.first?.value(forKey: "groupPrivatePeerId") as? Int32, 5)
    }

    /// KHANDAQ (UX-1, NET-01): while our own node is not online the line under the member's name says its state in the
    /// words of the Network screen, though toxcore still lists them online, and Send lets nothing go: the text stays in
    /// the field. With our node back the line is theirs again, at once, and the text goes.
    func testOurOwnNodeNotOnlineTakesTheMembersPresenceAndSendWaits() throws {
        let (chat, realm, groups) = try group()
        let boris = try addMember(peerId: 3, key: borisKey, name: "Boris", to: chat, realm)
        groups.onlinePeers[groupNumber] = [3]
        let screen = try open(chat, peer: boris, realm, groups)
        let field = try inputView(of: screen)
        let online = try XCTUnwrap(presence(of: screen))
        XCTAssertNotEqual(online, "No network")

        AirSelfNetwork.update(.offline)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
        XCTAssertEqual(try presence(of: screen), "No network")
        field.text = "Salam"
        screen.chatInputViewSendButtonPressed(field)
        XCTAssertTrue(groups.privateSends.isEmpty, "a private message went while our own node was not online")
        XCTAssertEqual(field.text, "Salam", "the text left the field")

        AirSelfNetwork.update(.connecting)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
        XCTAssertEqual(try presence(of: screen), "Connecting")

        AirSelfNetwork.update(.direct)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
        XCTAssertEqual(try presence(of: screen), online)
        screen.chatInputViewSendButtonPressed(field)
        XCTAssertEqual(groups.privateSends.map { $0.text }, ["Salam"])
    }

    /// KHANDAQ (redesign v2, C06, drawn as the conversation with one person): a member online has the dot on their
    /// photo and the word of it in the live colour after the role; neither while they are away or our own node is not
    /// online, from the same state as the words.
    func testAMemberOnlineHasTheDotAndTheLiveWord() throws {
        let (chat, realm, groups) = try group()
        let boris = try addMember(peerId: 3, key: borisKey, name: "Boris", to: chat, realm)
        groups.onlinePeers[groupNumber] = [3]
        let screen = try open(chat, peer: boris, realm, groups)
        let title = try XCTUnwrap(screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first,
                                  "the screen has no title")
        let dot = try XCTUnwrap(title.subviews.compactMap { $0 as? AirOnlineDot }.first, "the title has no dot")
        let online = String(localized: "air_reach_live")
        XCTAssertTrue(title.presence.hasSuffix(online), "the line is \(title.presence)")
        XCTAssertTrue(title.presenceIsLive)
        XCTAssertEqual(title.presenceLivePart, online, "the role takes the live colour too")
        XCTAssertTrue(dot.isShown, "no dot on the photo of a member online")

        groups.onlinePeers[groupNumber] = []
        peersUpdated(chat)
        XCTAssertFalse(title.presenceIsLive, "the dot stays on a member away")
        XCTAssertNil(title.presenceLivePart)
        XCTAssertFalse(dot.isShown)

        groups.onlinePeers[groupNumber] = [3]
        peersUpdated(chat)
        XCTAssertTrue(title.presenceIsLive)
        AirSelfNetwork.update(.offline)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
        XCTAssertEqual(title.presence, "No network")
        XCTAssertFalse(title.presenceIsLive, "the dot says online while our own node is not")
        XCTAssertNil(title.presenceLivePart)
        XCTAssertFalse(dot.isShown)
    }

    /// KHANDAQ (inbox #80): the line under the field names the member whole, as the header does, in each of its
    /// states. The first word alone left two devices of one person, "Isa Windows" and "Isa MacOS", the same "Isa".
    func testTheLineUnderTheFieldNamesTheMemberWhole() throws {
        let ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        defer {
            AirSelfNetwork.update(ownNode)
        }
        let (chat, realm, groups) = try group()
        let isa = try addMember(peerId: 3, key: borisKey, name: "Isa Windows", to: chat, realm)
        groups.onlinePeers[groupNumber] = [3]
        let screen = try open(chat, peer: isa, realm, groups)
        let hint = try XCTUnwrap(inputView(of: screen).hintView, "the field has no line under it")
        XCTAssertEqual(screen.title, "Isa Windows")
        XCTAssertEqual(hint.hint.text, "", "that the member is online is the line under the name (task 19A)")

        groups.onlinePeers[groupNumber] = []
        peersUpdated(chat)
        XCTAssertEqual(hint.hint.text, String(localized: "air_group_private_hint_away_format", NameDisplay.isolate("Isa Windows")))

        // The member leaves: objcTox gives their row to the member who has the number now.
        try write(realm) {
            isa.peerPublicKeyHex = carolKey.lowercased()
            isa.peerName = "Carol"
        }
        peersUpdated(chat)
        XCTAssertEqual(hint.hint.text, String(localized: "air_group_author_not_here_format", NameDisplay.isolate("Isa Windows")))
    }

    /// KHANDAQ (30.11.2026): every toxcore released so far counts the type byte of a private message against its 1372
    /// bytes, so the member's phone refused a part of 1372: no ack came back, nothing after it got through, and about a
    /// minute later the member was dropped with all of it. A long text with no space to end a part at went in parts of
    /// exactly 1372 bytes, in letters of one, two and four bytes alike. Its parts take 1371 bytes at the most, each as
    /// many whole letters as fit.
    func testALongPrivateTextGoesInPartsOf1371BytesAtTheMost() throws {
        let (chat, realm, groups) = try group()
        let boris = try addMember(peerId: 3, key: borisKey, name: "Boris", to: chat, realm)
        groups.onlinePeers[groupNumber] = [3]
        let screen = try open(chat, peer: boris, realm, groups)
        let field = try inputView(of: screen)

        // 3000 bytes without a space: Latin letters of one byte, Cyrillic of two, emoji of four.
        let texts: [(text: String, partBytes: [Int])] = [
            (String(repeating: "a", count: 3000), [1371, 1371, 258]),
            (String(repeating: "ж", count: 1500), [1370, 1370, 260]),
            (String(repeating: "\u{1F600}", count: 750), [1368, 1368, 264]),
        ]
        for (text, partBytes) in texts {
            let letter = "in letters of \(text.utf8.count / text.count) bytes"
            let before = groups.privateSends.count
            field.text = text
            screen.chatInputViewSendButtonPressed(field)
            let parts = privateSends(after: before, expecting: partBytes.count, groups)

            XCTAssertEqual(parts.map { $0.text.utf8.count }, partBytes, "the parts of a long text \(letter)")
            XCTAssertEqual(parts.map { $0.peerId }, Array(repeating: 3, count: partBytes.count),
                           "a part was refused \(letter)")
            XCTAssertEqual(parts.map { $0.text }.joined(), text, "the parts do not make the text \(letter)")
        }
    }

    /// A text of 1371 bytes fits one private message: it goes whole, as one, in letters of one, two and four bytes.
    func testAPrivateTextOf1371BytesGoesAsOne() throws {
        let (chat, realm, groups) = try group()
        let boris = try addMember(peerId: 3, key: borisKey, name: "Boris", to: chat, realm)
        groups.onlinePeers[groupNumber] = [3]
        let screen = try open(chat, peer: boris, realm, groups)
        let field = try inputView(of: screen)

        for text in [String(repeating: "a", count: 1371),
                     String(repeating: "ж", count: 685) + "a",
                     String(repeating: "\u{1F600}", count: 342) + "abc"] {
            XCTAssertEqual(text.utf8.count, 1371)
            let before = groups.privateSends.count
            field.text = text
            screen.chatInputViewSendButtonPressed(field)
            let parts = privateSends(after: before, expecting: 1, groups)

            XCTAssertEqual(parts.map { $0.text }, [text],
                           "a text that fits one private message went in \(parts.count) parts")
            XCTAssertEqual(parts.first?.peerId, 3)
        }
    }

    /// The counter under the field counts the room of a private message: 1371 bytes fill it, 1372 go as two messages.
    func testTheCounterOfThePrivateFieldCountsTheRoomOfAPrivateMessage() throws {
        let (chat, realm, groups) = try group()
        let boris = try addMember(peerId: 3, key: borisKey, name: "Boris", to: chat, realm)
        groups.onlinePeers[groupNumber] = [3]
        let screen = try open(chat, peer: boris, realm, groups)
        let field = try inputView(of: screen)
        let hint = try XCTUnwrap(field.hintView, "the field has no line under it")

        field.text = String(repeating: "a", count: 1371)
        XCTAssertEqual(hint.spokenCounter, AirComposeLimit.counterText(remaining: 0))
        field.text = String(repeating: "a", count: 1372)
        XCTAssertEqual(hint.spokenCounter, String(localized: "air_compose_parts_format", 2))
        field.text = String(repeating: "\u{1F600}", count: 343)
        XCTAssertEqual(hint.spokenCounter, String(localized: "air_compose_parts_format", 2), "1372 bytes of emoji")
    }

    // MARK: - Helpers

    /// The private messages the screen sent since `before`, once `count` of them went (each part after the first goes
    /// on the main queue once the one before it was taken), and any that went a moment after.
    private func privateSends(after before: Int, expecting count: Int,
                              _ groups: OCTSubmanagerGroupsMock) -> [(text: String, peerId: UInt32?)] {
        let deadline = Date(timeIntervalSinceNow: 2)
        while groups.privateSends.count < before + count, Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.02))
        }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
        return groups.privateSends[before...].map { (text: $0.text, peerId: $0.peerId) }
    }

    private func group() throws -> (OCTChat, RLMRealm, OCTSubmanagerGroupsMock) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-private-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        // Of the app's classes: this bundle has copies of its own, which Realm does not mix with them.
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = groupNumber
        chat.groupName = "Book club"
        realmManager.add(chat)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realmManager.realm
        kept += [realmManager, groups]
        self.realmManager = realmManager
        return (chat, realmManager.realm, groups)
    }

    /// KHANDAQ (04.12.2026): a logout or a switch of profile lets the managers go while the screen of a member may stay a
    /// moment longer. The next thing it hears reads none of them, and it stops listening for good: the read of the
    /// members trapped on a manager that was gone (AirSelfNetwork.didChange after a logout, seen on a simulator). Here it
    /// hears the band of the network, whose answer reads no manager, so the code before this trapped on nothing either.
    func testTheScreenStopsListeningOnceItsManagersAreGone() throws {
        let (chat, realm, _) = try group()
        let boris = try addMember(peerId: 3, key: borisKey, name: "Boris", to: chat, realm)
        weak var goneGroups: OCTSubmanagerGroupsMock?
        weak var goneObjects: OCTSubmanagerObjectsMock?
        try autoreleasepool {
            let groups = OCTSubmanagerGroupsMock()
            groups.realm = realm
            let objects = OCTSubmanagerObjectsMock(realm: realm)
            goneGroups = groups
            goneObjects = objects
            let screen = GroupPeerPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                                    chat: chat,
                                                    peer: boris,
                                                    submanagerGroups: groups,
                                                    submanagerObjects: objects)
            screen.loadViewIfNeeded()
            self.screen = screen
            // Realm's first answer for the thread comes on the next turn of the loop: it comes while the managers are
            // here, as it does on a device, so nothing it does reads one that went.
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
        }
        let screen = try XCTUnwrap(self.screen)
        XCTAssertNil(goneGroups, "nothing else holds the managers")
        XCTAssertNil(goneObjects, "nothing else holds the managers")
        XCTAssertFalse(Self.observers(of: screen).isEmpty, "the screen listens while it stands")

        NotificationCenter.default.post(name: AirNetworkNotice.didChange, object: nil)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
        let left = Self.observers(of: screen)
        // Whatever the code under test did, nothing it still hears runs after this test without its managers.
        left.forEach { NotificationCenter.default.removeObserver($0) }
        XCTAssertTrue(left.isEmpty, "the screen stops listening once its managers are gone")
    }

    /// What the screen listens to, read without an accessor of its own.
    private static func observers(of screen: GroupPeerPrivateController) -> [NSObjectProtocol] {
        for child in Mirror(reflecting: screen).children where child.label == "observers" {
            return child.value as? [NSObjectProtocol] ?? []
        }
        return []
    }

    /// The private messages of the chat, objects of the app's class read by key.
    private func privateRows(in chat: OCTChat) throws -> [NSObject] {
        let messageClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTMessageAbstract"), "no OCTMessageAbstract")
        let results = try XCTUnwrap(realmManager?.objects(with: messageClass,
                                                          predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupPrivateMessage == YES",
                                                                                 chat.uniqueIdentifier)),
                                    "no messages to read")
        return (0..<results.count).compactMap { results.object(at: $0) as? NSObject }
    }

    private func addMember(peerId: Int32, key: String, name: String, to chat: OCTChat, _ realm: RLMRealm) throws -> OCTGroupPeer {
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.uniqueIdentifier = "\(chat.uniqueIdentifier ?? ""):\(peerId)"
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = peerId
        peer.peerName = name
        peer.peerPublicKeyHex = key.lowercased()
        try write(realm) {
            realm.add(peer)
        }
        return peer
    }

    private func open(_ chat: OCTChat, peer: OCTGroupPeer, _ realm: RLMRealm, _ groups: OCTSubmanagerGroupsMock) throws -> GroupPeerPrivateController {
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        kept.append(objects)
        let screen = GroupPeerPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                                chat: chat,
                                                peer: peer,
                                                submanagerGroups: groups,
                                                submanagerObjects: objects)
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        self.screen = screen
        return screen
    }

    private func write(_ realm: RLMRealm, _ change: () -> Void) throws {
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    /// What objcTox posts once it has stored the members toxcore lists now; the screen hears it on the main queue.
    private func peersUpdated(_ chat: OCTChat) {
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil,
                                        userInfo: [kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chat.uniqueIdentifier])
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
    }

    private func inputView(of screen: GroupPeerPrivateController) throws -> ChatInputView {
        return try XCTUnwrap(firstView(ChatInputView.self, in: screen.view), "the screen has no field")
    }

    /// The line under the name in the title, which says whether the member is online or not in the group now (task 19A:
    /// no band under the bar).
    private func presence(of screen: GroupPeerPrivateController) throws -> String? {
        let title = try XCTUnwrap(screen.navigationItem.leftBarButtonItems?.compactMap { $0.customView as? ChatPrivateTitleView }.first,
                                  "the screen has no title")
        return title.presence
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }
}

/**
 objcTox's groups submanager sends a private message to a key: it finds the member's number by the key and checks the
 number against it on the tox queue, in the block of the send, and sends nothing when the key is not in the group.
 The stand-in for Tox below answers as toxcore does and keeps what it was asked.
 */
final class GroupPrivateSendByKeyTests: XCTestCase {
    private let groups = OCTSubmanagerGroupsImpl()
    /// The submanager holds its data source weakly.
    private var dataSource: PrivateSendDataSource?

    override func tearDown() {
        dataSource = nil
        super.tearDown()
    }

    /// Carol has the number Boris had; Boris is back under 5: the message goes to 5, checked and sent on the queue.
    func testTheMessageGoesToTheNumberTheKeyHasNow() throws {
        let tox = PrivateSendTox(peers: [3: carolKey, 5: borisKey])
        let result = try send("Only for you", to: borisKey, tox: tox)

        XCTAssertNil(result.error)
        XCTAssertEqual(tox.sends.map { $0.peerId }, [5])
        XCTAssertEqual(tox.sends.first?.text, "Only for you")
        XCTAssertEqual(tox.queueBlocks, 1)
        XCTAssertTrue(tox.callsOffQueue.isEmpty, "toxcore was asked off the tox queue: \(tox.callsOffQueue)")
        let row = try XCTUnwrap(dataSource?.realmManager.rows.first, "no row was kept of the message")
        XCTAssertEqual(row.counterpartyPubkey, borisKey, "the entry names a key other than the one asked for")
        XCTAssertEqual(row.counterpartyId, 5)
        XCTAssertTrue(row.isOutgoing)
    }

    /// Boris left and Carol has his number: nothing leaves, and the failure says the member is not in the group.
    func testNothingLeavesWhenNobodyHasTheKey() throws {
        let tox = PrivateSendTox(peers: [3: carolKey])
        let result = try send("Only for you", to: borisKey, tox: tox)

        XCTAssertTrue(tox.sends.isEmpty, "a private message went to \(tox.sends)")
        XCTAssertEqual((result.error as NSError?)?.code, OCTToxErrorGroupSendPrivateMessage.peerNotFound.rawValue)
        XCTAssertTrue(dataSource?.realmManager.rows.isEmpty ?? false, "a message that did not leave was kept")
    }

    /// toxcore answers a number for the key whose key is someone else's: nothing goes to that number.
    func testNothingLeavesWhenTheNumberFoundHasAnotherKey() throws {
        let tox = PrivateSendTox(peers: [3: carolKey])
        tox.numberForKey = [borisKey: 3]
        let result = try send("Only for you", to: borisKey, tox: tox)

        XCTAssertTrue(tox.sends.isEmpty, "a private message went to \(tox.sends)")
        XCTAssertEqual((result.error as NSError?)?.code, OCTToxErrorGroupSendPrivateMessage.peerNotFound.rawValue)
    }

    /// A key that is not one (as of an older row without a key) is refused before toxcore is asked anything.
    func testAKeyThatIsNotOneIsRefused() throws {
        let tox = PrivateSendTox(peers: [3: carolKey])
        let result = try send("Only for you", to: "", tox: tox)

        XCTAssertTrue(tox.sends.isEmpty)
        XCTAssertEqual(tox.queueBlocks, 0)
        XCTAssertEqual((result.error as NSError?)?.code, OCTToxErrorGroupSendPrivateMessage.peerNotFound.rawValue)
    }

    /// The key is matched whatever its case: objcTox keeps keys in lower case, toxcore reads them in upper case.
    func testTheKeyIsMatchedInEitherCase() throws {
        let tox = PrivateSendTox(peers: [5: borisKey])
        let result = try send("Salam", to: borisKey.lowercased(), tox: tox)

        XCTAssertNil(result.error)
        XCTAssertEqual(tox.sends.map { $0.peerId }, [5])
    }

    /// KHANDAQ (30.11.2026): a private text of 1372 bytes, the room of a group message, is refused before toxcore is
    /// asked anything: every receiver released so far refuses it without an ack, and the link with the member stalls
    /// until toxcore drops them. In letters of one, two and four bytes alike.
    func testAPrivateTextOf1372BytesIsRefused() throws {
        for text in [String(repeating: "a", count: 1372),
                     String(repeating: "ж", count: 686),
                     String(repeating: "\u{1F600}", count: 343)] {
            let tox = PrivateSendTox(peers: [5: borisKey])
            let result = try send(text, to: borisKey, tox: tox)

            let error = result.error as NSError?
            XCTAssertEqual(error?.domain, kOCTToxErrorDomain)
            XCTAssertEqual(error?.code, OCTToxErrorGroupSendPrivateMessage.tooLong.rawValue, "\(text.count) letters")
            XCTAssertTrue(tox.sends.isEmpty, "a private text of \(text.count) letters, 1372 bytes, went")
            XCTAssertEqual(tox.queueBlocks, 0, "toxcore was asked about the member of a text that cannot go")
            XCTAssertTrue(dataSource?.realmManager.rows.isEmpty ?? false, "a message that did not leave was kept")
        }
    }

    /// A byte less goes: 1371 bytes in letters of one, two and four bytes.
    func testAPrivateTextOf1371BytesGoes() throws {
        for text in [String(repeating: "a", count: 1371),
                     String(repeating: "ж", count: 685) + "a",
                     String(repeating: "\u{1F600}", count: 342) + "abc"] {
            let tox = PrivateSendTox(peers: [5: borisKey])
            let result = try send(text, to: borisKey, tox: tox)

            XCTAssertNil(result.error, "a private text of \(text.count) letters, 1371 bytes, was refused")
            XCTAssertEqual(tox.sends.map { $0.text }, [text])
            XCTAssertEqual(tox.sends.first?.peerId, 5)
        }
    }

    // MARK: - Helpers

    private func send(_ text: String, to key: String, tox: PrivateSendTox) throws -> (message: OCTMessageAbstract?, error: Error?) {
        let dataSource = PrivateSendDataSource(tox: tox)
        self.dataSource = dataSource
        groups.setValue(dataSource, forKey: "dataSource")
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 4
        // The bridging header declares OCTSubmanagerGroupsImpl without the protocol it adopts.
        let sender = try XCTUnwrap(groups as? OCTSubmanagerGroups, "OCTSubmanagerGroupsImpl sends no private messages")
        var outcome: (message: OCTMessageAbstract?, error: Error?) = (nil, nil)
        var answered = false
        sender.sendPrivateMessage(text, toPeerPublicKey: key, in: chat, successBlock: { message in
            outcome = (message, nil)
            answered = true
        }, failureBlock: { error in
            outcome = (nil, error)
            answered = true
        })
        XCTAssertTrue(answered, "the send neither succeeded nor failed")
        return outcome
    }
}

/// Stands in for OCTTox: the members of the group by number with their keys, answered as toxcore answers them, and the
/// private messages it was asked to send. It notes whether each call came inside a block of the tox queue.
private final class PrivateSendTox: NSObject {
    private let peers: [UInt32: String]
    /// What toxcore answers for a key, when it is not the number that has the key.
    var numberForKey: [String: UInt32] = [:]
    private(set) var sends: [(text: String, peerId: UInt32)] = []
    private(set) var queueBlocks = 0
    private(set) var callsOffQueue: [String] = []
    private var onQueue = false

    init(peers: [UInt32: String]) {
        self.peers = peers
        super.init()
    }

    @objc(performSyncBlockOnToxQueue:)
    func performSyncBlockOnToxQueue(_ block: () -> Void) {
        queueBlocks += 1
        onQueue = true
        block()
        onQueue = false
    }

    @objc(groupPeerIdForPublicKeyHex:groupNumber:error:)
    func groupPeerId(forPublicKeyHex key: String, groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        note("groupPeerIdForPublicKeyHex")
        if let number = numberForKey[key.uppercased()] ?? peers.first(where: { $0.value == key.uppercased() })?.key {
            return number
        }
        error?.pointee = NSError(domain: "PrivateSendTox", code: 1, userInfo: [NSLocalizedDescriptionKey: "Peer not found"])
        return 0
    }

    @objc(groupPeerPublicKeyHexForGroupNumber:peerId:error:)
    func groupPeerPublicKeyHex(forGroupNumber groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> String? {
        note("groupPeerPublicKeyHexForGroupNumber")
        return peers[peerId]
    }

    @objc(groupPeerRoleForGroupNumber:peerId:error:)
    func groupPeerRole(forGroupNumber groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> OCTToxGroupRole {
        note("groupPeerRoleForGroupNumber")
        return .user
    }

    @objc(groupSendPrivateMessage:type:groupNumber:peerId:error:)
    func groupSendPrivateMessage(_ message: String, type: OCTToxMessageType, groupNumber: OCTToxGroupNumber, peerId: UInt32,
                                 error: NSErrorPointer) -> Bool {
        note("groupSendPrivateMessage")
        sends.append((text: message, peerId: peerId))
        return true
    }

    private func note(_ call: String) {
        if !onQueue {
            callsOffQueue.append(call)
        }
    }
}

/// Stands in for OCTRealmManager: the rows objcTox keeps of the private messages it sent.
private final class PrivateSendRealmManager: NSObject {
    struct Row {
        let text: String
        let counterpartyId: UInt32
        let counterpartyPubkey: String?
        let isOutgoing: Bool
    }

    private(set) var rows: [Row] = []

    @objc(addGroupPrivateMessageWithText:type:chat:peerId:peerName:counterpartyId:counterpartyPubkey:messageId:isOutgoing:)
    func addGroupPrivateMessage(withText text: String, type: OCTToxMessageType, chat: AnyObject, peerId: UInt32,
                                peerName: String?, counterpartyId: UInt32, counterpartyPubkey: String?,
                                messageId: OCTToxMessageId, isOutgoing: Bool) -> AnyObject? {
        rows.append(Row(text: text, counterpartyId: counterpartyId, counterpartyPubkey: counterpartyPubkey, isOutgoing: isOutgoing))
        return nil
    }
}

/// What OCTSubmanagerGroupsImpl asks of OCTManager to send a private message.
private final class PrivateSendDataSource: NSObject {
    let realmManager = PrivateSendRealmManager()
    private let tox: PrivateSendTox

    init(tox: PrivateSendTox) {
        self.tox = tox
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerGetRealmManager() -> NSObject {
        return realmManager
    }
}

/**
 A history-sync record carries no private marker, so a client that serves its private rows (iOS before 0.2.40 did)
 hands a member's private message to us as group history. Stored as a public row, its Reply and Quote would send the
 private words to every member.
 */
final class GroupPrivateHistoryTwinTests: XCTestCase {
    /// The member that serves the history (any peer but us: our own peer id is 0).
    private let relayPeer: UInt32 = 7
    private var bed: GroupTestBed?

    override func tearDown() {
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    func testAPrivateMessageServedAsHistoryIsNotStoredAsAPublicOne() throws {
        let bed = try GroupTestBed(peerName: "AZ iOS", privacy: .public)
        self.bed = bed
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        try storePrivate("Only for you", from: borisKey, at: TimeInterval(sent), in: bed)

        serve(historyPacket(id: 91, author: borisKey, at: sent, name: "Boris", text: "Only for you"), to: bed)
        XCTAssertEqual(publicTexts(in: bed), [], "a private message was stored as a message of the group")

        // Boris's other words, and the same words from another member, are messages of the group.
        serve(historyPacket(id: 92, author: borisKey, at: sent + 20, name: "Boris", text: "Salam"), to: bed)
        serve(historyPacket(id: 93, author: carolKey, at: sent + 40, name: "Carol", text: "Only for you"), to: bed)
        XCTAssertEqual(publicTexts(in: bed).sorted(), ["Only for you", "Salam"])
    }

    /// Our own private message to a member is known by the member's key too, but it is ours: the member's own message
    /// with those words is not taken for it.
    func testOurPrivateMessageToAMemberDoesNotHideTheirWords() throws {
        let bed = try GroupTestBed(peerName: "AZ iOS", privacy: .public)
        self.bed = bed
        let sent = UInt32(Date().timeIntervalSince1970 - 600)
        try storePrivate("Salam", from: nil, to: borisKey, at: TimeInterval(sent), in: bed)

        serve(historyPacket(id: 94, author: borisKey, at: sent + 5, name: "Boris", text: "Salam"), to: bed)
        XCTAssertEqual(publicTexts(in: bed), ["Salam"])
    }

    // MARK: - Helpers

    /// A private message as objcTox keeps one: from the member with `author` (their number on the row), or ours to the
    /// member with `recipient` (no number); the counterparty's key in lower case.
    private func storePrivate(_ text: String, from author: String?, to recipient: String? = nil, at time: TimeInterval,
                              in bed: GroupTestBed) throws {
        let body = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        body.text = text
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = bed.chat.uniqueIdentifier
        message.dateInterval = time
        message.sortTimestamp = time
        message.groupPrivateMessage = true
        message.groupSenderPeerId = author != nil ? 5 : 0
        message.groupPrivatePeerId = 5
        message.groupPrivatePeerPubkey = (author ?? recipient)?.lowercased()
        message.messageText = body
        bed.realmManager.add(message)
    }

    /// A message of the history sync (OCTNgcGroupHistSync, type 0x02): magic, layer 1, type 2, the message id, the
    /// author's key, the time it was sent, the author's name in 25 bytes, the text.
    private func historyPacket(id: UInt32, author: String, at time: UInt32, name: String, text: String) -> Data {
        var bytes: [UInt8] = [0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x02]
        bytes += bigEndian(id)
        bytes += hexBytes(author)
        bytes += bigEndian(time)
        let nameBytes = Array(name.utf8.prefix(25))
        bytes += nameBytes + [UInt8](repeating: 0, count: 25 - nameBytes.count)
        bytes += Array(text.utf8)
        return Data(bytes)
    }

    /// To the history sync the submanager sets up, as a member's private packet.
    private func serve(_ packet: Data, to bed: GroupTestBed) {
        bed.impl.setupHistSyncIfNeeded()
        bed.impl.histSync.handleIncomingPrivatePacket(withGroupNumber: bed.group, peerId: relayPeer, data: packet)
    }

    private func publicTexts(in bed: GroupTestBed) -> [String] {
        guard let messageClass = NSClassFromString("OCTMessageAbstract"),
              let results = bed.realmManager.objects(with: messageClass,
                                                     predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == NO AND groupPrivateMessage == NO",
                                                                            bed.chat.uniqueIdentifier)) else {
            XCTFail("no messages to read")
            return []
        }
        return (0..<results.count).map { (results.object(at: $0) as AnyObject).value(forKeyPath: "messageText.text") as? String ?? "?" }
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

/// The members a sheet acts on are found by their key, not by a number another member may have now.
final class GroupMemberByKeyTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    func testAMemberIsFoundByTheirKeyAndNotByTheNumber() throws {
        let (chat, realm, groups) = try group()
        try addMember(peerId: 3, key: carolKey, name: "Carol", to: chat, realm)
        try addMember(peerId: 5, key: borisKey, name: "Boris", to: chat, realm)
        try addMember(peerId: OCTSubmanagerGroupsMock.selfPeerId, key: davidKey, name: "You", to: chat, realm)

        XCTAssertEqual(AirGroupMembers.peer(key: borisKey, peerId: 3, in: chat, submanagerGroups: groups)?.peerId, 5)
        XCTAssertEqual(AirGroupMembers.peer(key: borisKey.lowercased(), peerId: 3, in: chat, submanagerGroups: groups)?.peerId, 5)
        XCTAssertNil(AirGroupMembers.peer(key: String(repeating: "EE01", count: 16), peerId: 3, in: chat, submanagerGroups: groups),
                     "a member who is not in the group was found by a number another member has now")
        XCTAssertNil(AirGroupMembers.peer(key: davidKey, peerId: OCTSubmanagerGroupsMock.selfPeerId, in: chat, submanagerGroups: groups),
                     "you were found as a member")
        // An older row without a key: by the number.
        XCTAssertEqual(AirGroupMembers.peer(key: "", peerId: 3, in: chat, submanagerGroups: groups)?.peerName, "Carol")
    }

    private func group() throws -> (OCTChat, RLMRealm, OCTSubmanagerGroupsMock) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-member-key-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 12
        realmManager.add(chat)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realmManager.realm
        kept += [realmManager, groups]
        return (chat, realmManager.realm, groups)
    }

    private func addMember(peerId: UInt32, key: String, name: String, to chat: OCTChat, _ realm: RLMRealm) throws {
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.uniqueIdentifier = "\(chat.uniqueIdentifier ?? ""):\(peerId)"
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = Int32(bitPattern: peerId)
        peer.peerName = name
        peer.peerPublicKeyHex = key.lowercased()
        realm.beginWriteTransaction()
        realm.add(peer)
        try realm.commitWriteTransaction()
    }
}

/// A private message of a group is never offered its own group to be forwarded to.
final class GroupPrivateForwardTargetTests: XCTestCase {
    func testAPrivateMessageIsNotOfferedItsOwnGroup() throws {
        let group = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        group.isGroup = true
        let other = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        other.isGroup = true
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let privateEntry = messageClass.init()
        privateEntry.chatUniqueIdentifier = group.uniqueIdentifier
        privateEntry.groupPrivateMessage = true
        let publicEntry = messageClass.init()
        publicEntry.chatUniqueIdentifier = group.uniqueIdentifier

        XCTAssertFalse(MessageForwarder.offersTarget(group, forwarding: [privateEntry]), "the private words were offered to the whole group")
        XCTAssertFalse(MessageForwarder.offersTarget(group, forwarding: [publicEntry, privateEntry]))
        XCTAssertTrue(MessageForwarder.offersTarget(other, forwarding: [privateEntry]))
        XCTAssertTrue(MessageForwarder.offersTarget(group, forwarding: [publicEntry]))
    }
}
