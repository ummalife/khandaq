// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (names, docs/NAMES.md §5, §12.2): names that come from others, fed as raw bytes into objcTox's receive path
 (toxcore's callback of a friend's name, the decoding of the getters of group peers) and read back from what the screens
 show: the contact's displayName, the group's member list. Every case of name_vectors.json with `input_hex`, and the
 markup cases as bytes. objcTox and Realm objects are of the app's copy of their classes (OwnCaptionOrderTests says why).
 */
final class NameIncomingTests: XCTestCase {
    private var kept: [AnyObject] = []
    private var directories: [URL] = []
    private var bed: GroupTestBed?

    /// The markup cases of the vectors (§6.1): they come as bytes like any other name.
    private static let markupCases: Set<String> = [
        "script-tag", "img-onerror", "bold-tag", "named-entity", "numeric-entity", "javascript-url", "ampersand", "nul-then-tag",
    ]

    override func tearDown() {
        bed?.remove()
        bed = nil
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        kept = []
        super.tearDown()
    }

    // MARK: - The decoding

    func testTheDecoderOfObjcToxReplacesEachInvalidSequenceAsSwiftDoesAndKeepsNUL() throws {
        func decoded(_ bytes: [UInt8]) -> String {
            return bytes.withUnsafeBufferPointer { OCTToxStringFromUTF8BytesLossy($0.baseAddress, $0.count) }
        }
        XCTAssertEqual(decoded([]), "")
        XCTAssertEqual(decoded([0xFF]), "\u{FFFD}", "never \"__\" or nil")
        XCTAssertEqual(decoded([0x41, 0x00, 0x3C, 0x62, 0x3E]), "A\u{0}<b>", "a NUL is kept, not the end")
        XCTAssertEqual(decoded([0xC0, 0xBC]), "\u{FFFD}\u{FFFD}", "an overlong form")
        XCTAssertEqual(decoded([0xED, 0xA0, 0x80]), "\u{FFFD}\u{FFFD}\u{FFFD}", "a CESU surrogate")
        XCTAssertEqual(decoded([0xD0, 0x98, 0xD0]), "И\u{FFFD}", "a cut at the end")
        XCTAssertEqual(decoded([0xF0, 0x9F, 0x98, 0x80]), "\u{1F600}")

        for vector in try wireCases() {
            XCTAssertEqual(decoded(vector.bytes), String(decoding: vector.bytes, as: UTF8.self), vector.id)
        }
        // Unicode's maximal subparts, as Swift's own decoding has them, over random bytes biased to UTF-8 leads.
        var generator = SplitMix64(seed: 0x4B48_414E_4441_5131)
        let alphabet: [UInt8] = [0x00, 0x41, 0x7F, 0x80, 0x8F, 0x90, 0x9F, 0xA0, 0xBF, 0xC0, 0xC1, 0xC2, 0xDF, 0xE0, 0xE1,
                                 0xED, 0xEE, 0xEF, 0xF0, 0xF1, 0xF4, 0xF5, 0xFF]
        for _ in 0..<5000 {
            let length = Int(generator.next() % 12)
            let bytes = (0..<length).map { _ in alphabet[Int(generator.next() % UInt64(alphabet.count))] }
            XCTAssertEqual(decoded(bytes), String(decoding: bytes, as: UTF8.self), bytes.map { String(format: "%02X", $0) }.joined())
        }
    }

    // MARK: - A contact's name

    func testRawBytesOfAContactsNameReachTheScreensCleanedAndAreStoredAsTheyCame() throws {
        let realmManager = try makeRealmManager("names-contacts")
        let tox = NameFriendsTox()
        let profile = NameProfile(tox: tox, realmManager: realmManager)
        let friends = try GroupTestBed.appClass("OCTSubmanagerFriendsImpl", as: OCTSubmanagerFriendsImpl.Type.self).init()
        // The data source and the delegate are weak: the test keeps them.
        friends.setValue(profile, forKey: "dataSource")
        tox.delegate = friends
        kept += [tox, profile, friends, realmManager]

        let cases = try wireCases()
        XCTAssertGreaterThanOrEqual(cases.count, 14, "every input_hex case and the markup ones")
        for (index, vector) in cases.enumerated() {
            let number = OCTToxFriendNumber(index + 1)
            tox.keys[number] = contactKey(index)
            try addContact(key: contactKey(index), friendNumber: number, to: realmManager)
            // As toxcore calls it: `length` bytes, not ended by a NUL, with the OCTTox as its user data.
            vector.bytes.withUnsafeBufferPointer { buffer in
                friendNameCallback(nil, UInt32(bitPattern: number), buffer.baseAddress, buffer.count,
                                   Unmanaged.passUnretained(tox).toOpaque())
            }
        }
        drainMainQueue()

        for (index, vector) in cases.enumerated() {
            let key = contactKey(index)
            let row = try XCTUnwrap(contactRow(key, in: realmManager), vector.id)
            let friend = unsafeBitCast(row, to: OCTFriend.self)
            let expected = vector.name.isEmpty
                ? KhandaqNames.fallbackLabel(publicKey: key, role: .contact, language: NameDisplay.language)
                : vector.name
            XCTAssertEqual(friend.displayName, expected, vector.id)
            XCTAssertEqual(AirInviteCandidates.name(of: friend), expected, vector.id)
            XCTAssertEqual(friend.cleanName, vector.name, vector.id)
            // §5.4: stored as it came, decoded with U+FFFD and nothing dropped (no "__", no nil, NUL and markup kept).
            XCTAssertEqual(row.value(forKey: "name") as? String, String(decoding: vector.bytes, as: UTF8.self), vector.id)
        }
    }

    func testAContactWhoseNameCleansToNothingOrIsADefaultIsTheLabelOfTheirKey() throws {
        let key = "00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEE0F"
        let language = NameDisplay.language
        let label = KhandaqNames.fallbackLabel(publicKey: key, role: .contact, language: language)
        XCTAssertTrue(label.hasSuffix("#DDEE0F"), label)
        XCTAssertEqual(NameDisplay.contact(nickname: "\u{200B}\u{202E}", name: "\u{200B}\u{202E}", publicKey: key), label)
        XCTAssertEqual(NameDisplay.contact(nickname: "DDEE0F", name: "Khandaq", publicKey: key), label,
                       "objcTox's short label in the nickname is no name, nor is the default \"Khandaq\"")
        XCTAssertEqual(NameDisplay.contact(nickname: key, name: "TRIfA_x", publicKey: key), label)
        XCTAssertEqual(NameDisplay.contact(nickname: "Kha\u{200B}ndaq", name: "", publicKey: key), label,
                       "the defaults are told on the cleaned name")
        XCTAssertEqual(NameDisplay.contact(nickname: "Мама", name: "<b>Eve</b>", publicKey: key), "Мама", "the alias first")
        XCTAssertEqual(NameDisplay.contact(nickname: "", name: "<b>Eve</b>", publicKey: key), "b Eve b")
    }

    // MARK: - Members of a group

    func testRawBytesOfMembersNamesReachTheMemberListCleanedOneRowPerKey() throws {
        let cases = try wireCases()
        var peers = cases.enumerated().map { index, vector -> MembersTox.Peer in
            let raw = vector.bytes.withUnsafeBufferPointer { OCTToxStringFromUTF8BytesLossy($0.baseAddress, $0.count) }
            return MembersTox.Peer(peerId: UInt32(index + 1), key: memberKey(index), name: raw, role: .user, online: true)
        }
        // toxcore lists a key twice while an old peer number is not dropped yet: one row, the online peer's.
        let twiceKey = memberKey(cases.count)
        peers += [MembersTox.Peer(peerId: UInt32(cases.count + 1), key: twiceKey, name: "Zubayr Old", role: .user, online: false),
                  MembersTox.Peer(peerId: UInt32(cases.count + 2), key: twiceKey, name: "Zubayr Now", role: .user, online: true)]
        let members = try listMembers(peers)
        XCTAssertEqual(members.filter { $0.publicKey == twiceKey }.map { $0.name }, ["Zubayr Now"], "a key listed twice is two rows")

        var uses: [String: Int] = [:]
        for vector in cases where !vector.name.isEmpty {
            uses[vector.name, default: 0] += 1
        }
        for (index, vector) in cases.enumerated() {
            let key = memberKey(index)
            let rows = members.filter { $0.publicKey == key }
            XCTAssertEqual(rows.count, 1, vector.id)
            let expected: String
            if vector.name.isEmpty {
                expected = KhandaqNames.fallbackLabel(publicKey: key, role: .member, language: NameDisplay.language)
            }
            else if (uses[vector.name] ?? 0) > 1 {
                expected = vector.name + " #" + KhandaqNames.keySuffix(key)
            }
            else {
                expected = vector.name
            }
            XCTAssertEqual(rows.first?.name, expected, vector.id)
            XCTAssertEqual(rows.first?.cleanName, vector.name, vector.id)
        }
    }

    /// §5.5 (the desktop dropped a member whose name another had): look-alikes clean to one name, and both members are
    /// listed, each told apart by the suffix of their key; the handle comes from the name alone.
    func testTwoMembersOfOneNameAreBothListedEachWithTheirKey() throws {
        let isa = memberKey(1)
        let impostor = memberKey(2)
        let members = try listMembers([
            MembersTox.Peer(peerId: 1, key: isa, name: "Иса", role: .user, online: true),
            MembersTox.Peer(peerId: 2, key: impostor, name: "И\u{200B}са", role: .user, online: true),
            MembersTox.Peer(peerId: 3, key: memberKey(3), name: "Bilal", role: .user, online: false),
        ])
        let isaRow = try XCTUnwrap(members.first { $0.publicKey == isa })
        let impostorRow = try XCTUnwrap(members.first { $0.publicKey == impostor })
        XCTAssertEqual(isaRow.name, "Иса #" + KhandaqNames.keySuffix(isa))
        XCTAssertEqual(impostorRow.name, "Иса #" + KhandaqNames.keySuffix(impostor))
        XCTAssertNotEqual(isaRow.name, impostorRow.name)
        XCTAssertEqual(members.first { $0.publicKey == memberKey(3) }?.name, "Bilal", "a name of one member has no suffix")
        XCTAssertEqual(isaRow.cleanName, "Иса")
    }

    /// §5.5: names that only look alike are two names still, each with the key beside it.
    func testMembersWhoseNamesLookAlikeAreToldApartByKey() throws {
        let oleg = memberKey(1)
        let impostor = memberKey(2)
        let members = try listMembers([
            MembersTox.Peer(peerId: 1, key: oleg, name: "Олег", role: .user, online: true),
            MembersTox.Peer(peerId: 2, key: impostor, name: "0лег", role: .user, online: true),
            MembersTox.Peer(peerId: 3, key: memberKey(3), name: "2лег", role: .user, online: true),
        ])
        XCTAssertEqual(members.first { $0.publicKey == oleg }?.name, "Олег #" + KhandaqNames.keySuffix(oleg))
        XCTAssertEqual(members.first { $0.publicKey == impostor }?.name, "0лег #" + KhandaqNames.keySuffix(impostor))
        XCTAssertEqual(members.first { $0.publicKey == impostor }?.cleanName, "0лег")
        XCTAssertEqual(members.first { $0.publicKey == memberKey(3) }?.name, "2лег")
    }

    /// §5.5 in the list of contacts: the row of a conversation, and of a contact without one.
    func testContactsWhoseNamesLookAlikeAreToldApartByKeyInTheList() throws {
        let filter = AirFilter.current
        AirFilter.current = .all
        defer {
            AirFilter.current = filter
        }
        let realmManager = try makeRealmManager("names-list")
        for (index, name) in ["Захра", "3ахра", "Bilal", "\u{200B}"].enumerated() {
            try addContact(key: contactKey(index), friendNumber: OCTToxFriendNumber(index + 1), name: name, to: realmManager)
        }
        // The first one has a conversation, the others are rows of contacts.
        let row = try XCTUnwrap(contactRow(contactKey(0), in: realmManager))
        _ = realmManager.getOrCreateChat(with: unsafeBitCast(row, to: OCTFriend.self))
        let realm: RLMRealm = realmManager.realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: UITableView(), submanagerChats: chats,
                                     submanagerGroups: groups, submanagerObjects: objects, submanagerFriends: friends)
        // The list holds its submanagers weakly: the test keeps them.
        kept += [chats, groups, objects, friends, list]
        let entries: [AirEntry] = list.snapshot.sections.flatMap { $0.items }.compactMap {
            if case .entry(let entry) = $0 {
                return entry
            }
            return nil
        }
        XCTAssertEqual(Set(entries.map { $0.title }), [
            "Захра #" + KhandaqNames.keySuffix(contactKey(0)),
            "3ахра #" + KhandaqNames.keySuffix(contactKey(1)),
            "Bilal",
            KhandaqNames.fallbackLabel(publicKey: contactKey(3), role: .contact, language: NameDisplay.language),
        ])
        XCTAssertEqual(entries.filter { $0.kind == .direct }.map { $0.title }, ["Захра #" + KhandaqNames.keySuffix(contactKey(0))])
    }

    // MARK: - Helpers

    private struct WireCase {
        let id: String
        let bytes: [UInt8]
        let name: String
    }

    private struct VectorFile: Decodable {
        struct Case: Decodable {
            struct Incoming: Decodable {
                let name: String
            }
            let id: String
            let input: String?
            let input_hex: String?
            let incoming: Incoming?
        }
        let cases: [Case]
    }

    /// Every case with `input_hex`, and the markup cases as their UTF-8 bytes, with the name the vectors expect.
    /// JSONDecoder, not JSONSerialization: that one drops a U+FEFF at the start of a string.
    private func wireCases() throws -> [WireCase] {
        let url = try XCTUnwrap(Bundle(for: NameIncomingTests.self).url(forResource: "name_vectors", withExtension: "json"))
        let file = try JSONDecoder().decode(VectorFile.self, from: Data(contentsOf: url))
        var result: [WireCase] = []
        for item in file.cases {
            guard let name = item.incoming?.name else {
                continue
            }
            if let hex = item.input_hex {
                result.append(WireCase(id: item.id, bytes: try bytes(ofHex: hex), name: name))
            }
            else if NameIncomingTests.markupCases.contains(item.id), let input = item.input {
                result.append(WireCase(id: item.id, bytes: Array(input.utf8), name: name))
            }
        }
        return result
    }

    private func bytes(ofHex hex: String) throws -> [UInt8] {
        let digits = Array(hex.utf8)
        guard digits.count % 2 == 0 else {
            throw NSError(domain: "NameIncomingTests", code: 1, userInfo: [NSLocalizedDescriptionKey: "odd hex"])
        }
        return try stride(from: 0, to: digits.count, by: 2).map { index in
            guard let byte = UInt8(String(decoding: digits[index..<index + 2], as: UTF8.self), radix: 16) else {
                throw NSError(domain: "NameIncomingTests", code: 2, userInfo: [NSLocalizedDescriptionKey: "bad hex"])
            }
            return byte
        }
    }

    private func contactKey(_ index: Int) -> String {
        return String(format: "C0%062lX", index + 1)
    }

    private func memberKey(_ index: Int) -> String {
        return String(format: "A0%062lX", index + 1)
    }

    /// The blocks objcTox's callbacks put on the main queue have run.
    private func drainMainQueue() {
        let done = expectation(description: "main queue")
        DispatchQueue.main.async {
            done.fulfill()
        }
        wait(for: [done], timeout: 10)
    }

    private func makeRealmManager(_ name: String) throws -> OCTRealmManager {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("\(name)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        return try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
    }

    /// A contact as adding one stores them: no name yet.
    private func addContact(key: String, friendNumber: OCTToxFriendNumber, name: String = "",
                            to realmManager: OCTRealmManager) throws {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = key
        friend.nickname = ""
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

    /// The member list of the screens (AirGroupMembers.load) of a group whose toxcore lists you and `peers`, after
    /// objcTox took them in (refreshPeersForChat).
    private func listMembers(_ peers: [MembersTox.Peer]) throws -> [AirGroupMember] {
        let bed = try GroupTestBed(peerName: "AZ iOS")
        self.bed = bed
        let tox = MembersTox(real: bed.tox, selfKey: String(format: "5E%062lX", 0), peers: peers)
        let profile = NameProfile(tox: tox, realmManager: bed.realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        impl.setValue(profile, forKey: "dataSource")
        kept += [tox, profile, impl]
        let groups = impl as AnyObject as! OCTSubmanagerGroups
        groups.refreshPeers(for: bed.chat)
        return AirGroupMembers.load(chat: bed.chat, submanagerGroups: groups)
    }
}

/// Stands in for OCTTox in the callback of a friend's name: the delegate it calls and the key of each friend number.
private final class NameFriendsTox: NSObject {
    @objc weak var delegate: AnyObject?
    var keys: [OCTToxFriendNumber: String] = [:]

    @objc(publicKeyFromFriendNumber:error:)
    func key(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return keys[friendNumber]
    }
}

/// What the friends and groups submanagers ask their manager for (OCTSubmanagerDataSource).
private final class NameProfile: NSObject {
    private let tox: NSObject
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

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
}

/// A fixed sequence of numbers, so a failing case can be found again.
private struct SplitMix64 {
    private var state: UInt64

    init(seed: UInt64) {
        state = seed
    }

    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var value = state
        value = (value ^ (value >> 30)) &* 0xBF58_476D_1CE4_E5B9
        value = (value ^ (value >> 27)) &* 0x94D0_49BB_1331_11EB
        return value ^ (value >> 31)
    }
}
