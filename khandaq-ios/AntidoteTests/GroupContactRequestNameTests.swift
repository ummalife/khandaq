// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #141): the card of a request a member sent from a group names them. The name is kept when their offer
/// comes, and toxcore may not have it yet then (a member who has just joined): the card said "Group member" for good.
/// It names them by the name they had when they asked, else by the one this device knows for their key in the group
/// now, else by the label of their key, as Android and the desktop do.
final class GroupContactRequestNameTests: XCTestCase {
    private let chatId = String(repeating: "c1", count: 32)
    private let memberKey = String(repeating: "4d", count: 29) + "3da1b2"
    private let contactKey = String(repeating: "E7", count: 32)
    private var kept: [AnyObject] = []
    private var filter: AirFilter = .all

    override func setUp() {
        super.setUp()
        filter = AirFilter.current
        AirFilter.current = .all
    }

    override func tearDown() {
        AirFilter.current = filter
        kept = []
        super.tearDown()
    }

    func testAMemberWhoseNameCameAfterTheirOfferIsNamedOnTheCard() throws {
        let world = try RequestWorld(chatId: chatId)
        try world.addMember("Bilal", key: memberKey)
        try world.addRequest(from: contactKey)
        world.friends.offer = OCTGroupContactOffer(memberName: "", groupName: "Book club", groupChatIdHex: chatId,
                                                   memberPublicKeyHex: memberKey)

        XCTAssertEqual(try requestKinds(in: world), [.member(name: "Bilal", group: "Book club")])
    }

    func testAMemberNobodyNamesIsNamedByTheLabelOfTheirKey() throws {
        let world = try RequestWorld(chatId: chatId)
        try world.addRequest(from: contactKey)
        world.friends.offer = OCTGroupContactOffer(memberName: "", groupName: "Book club", groupChatIdHex: chatId,
                                                   memberPublicKeyHex: memberKey)

        let label = KhandaqNames.fallbackLabel(publicKey: memberKey, role: .member, language: NameDisplay.language)
        XCTAssertTrue(label.hasSuffix("#3DA1B2"), label)
        XCTAssertEqual(try requestKinds(in: world), [.member(name: label, group: "Book club")])
    }

    func testTheNameAMemberHadWhenTheyAskedStays() throws {
        let world = try RequestWorld(chatId: chatId)
        try world.addMember("Bilal", key: memberKey)
        try world.addRequest(from: contactKey)
        world.friends.offer = OCTGroupContactOffer(memberName: "Amina", groupName: "Book club", groupChatIdHex: chatId,
                                                   memberPublicKeyHex: memberKey)

        XCTAssertEqual(try requestKinds(in: world), [.member(name: "Amina", group: "Book club")])
    }

    func testTheNotificationOfTheRequestNamesThemAsTheCardDoes() throws {
        let world = try RequestWorld(chatId: chatId)
        let offer = OCTGroupContactOffer(memberName: "", groupName: "Book club", groupChatIdHex: chatId,
                                         memberPublicKeyHex: memberKey)
        XCTAssertEqual(AirGroupContactOffer.requesterName(of: offer, submanagerGroups: world.groups,
                                                          submanagerObjects: world.objects),
                       KhandaqNames.fallbackLabel(publicKey: memberKey, role: .member, language: NameDisplay.language))
        // Kept with their messages in the group: a member who is not listed now.
        try world.store("Salam", by: memberKey, name: "Chen")
        XCTAssertEqual(AirGroupContactOffer.requesterName(of: offer, submanagerGroups: world.groups,
                                                          submanagerObjects: world.objects), "Chen")
        // Without the profile's submanagers, as before them: the label of the key.
        XCTAssertEqual(AirGroupContactOffer.requesterName(of: offer, submanagerGroups: nil, submanagerObjects: nil),
                       KhandaqNames.fallbackLabel(publicKey: memberKey, role: .member, language: NameDisplay.language))
    }

    // MARK: - Helpers

    private func requestKinds(in world: RequestWorld) throws -> [AirRequestKind] {
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: UITableView(),
                                     submanagerChats: world.chats, submanagerGroups: world.groups,
                                     submanagerObjects: world.objects, submanagerFriends: world.friends)
        // The list holds its submanagers weakly: the test keeps them.
        kept += [world, list]
        return list.snapshot.sections.flatMap { $0.items }.compactMap {
            if case .request(let request) = $0 {
                return request.kind
            }
            return nil
        }
    }
}

/// The offer the request of a member came with.
private final class OfferingFriends: OCTSubmanagerFriendsMock {
    var offer: OCTGroupContactOffer?

    override func groupContactOffer(for friendRequest: OCTFriendRequest) -> OCTGroupContactOffer? {
        return offer
    }
}

/// A profile of the test's own: one group, the members toxcore lists in it, the requests that wait.
private final class RequestWorld {
    let realmManager: OCTRealmManager
    let groups = OCTSubmanagerGroupsMock()
    let objects: OCTSubmanagerObjectsMock
    let chats: OCTSubmanagerChatsMock
    let friends = OfferingFriends()
    let chat: OCTChat

    init(chatId: String) throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("request-name-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                            encryptionKey: nil))
        groups.realm = realmManager.realm
        objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        chats = OCTSubmanagerChatsMock(realm: realmManager.realm)
        chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 4
        chat.groupName = "Book club"
        chat.groupChatIdHex = chatId
        chat.lastActivityDateInterval = 1_800_000_000
        chat.lastReadDateInterval = 1_800_003_600
        realmManager.add(chat)
    }

    func addMember(_ name: String, key: String) throws {
        let chatKey: String = chat.uniqueIdentifier
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.uniqueIdentifier = "\(chatKey):7"
        peer.chatUniqueIdentifier = chatKey
        peer.peerId = 7
        peer.peerName = name
        peer.peerPublicKeyHex = key.lowercased()
        realmManager.add(peer)
    }

    func addRequest(from key: String) throws {
        let request = try GroupTestBed.appClass("OCTFriendRequest", as: OCTFriendRequest.Type.self).init()
        request.publicKey = key
        request.message = "From the group «Book club»"
        request.dateInterval = 1_800_000_100
        realmManager.add(request)
    }

    /// A text of a member in the group's feed, as objcTox stores one: with the author's key and name.
    func store(_ text: String, by key: String, name: String) throws {
        let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = text
        messageText.isDelivered = true
        messageText.groupSenderPubkey = key.lowercased()
        messageText.groupPeerName = name
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = 1_800_000_050
        message.sortTimestamp = 1_800_000_050
        message.groupSenderPeerId = 7
        message.messageText = messageText
        realmManager.add(message)
    }
}
