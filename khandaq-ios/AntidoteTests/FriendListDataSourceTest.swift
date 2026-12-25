// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (the list of contacts on the iPad; docs/SPOKEN.md section 3, APP-12): the data source of the list of contacts,
 on a Realm of the test's own. The contacts alone are one section with no header; requests come first, under a header
 of their own, and the contacts after them under theirs. The row of a request says its message and its key, each after
 its title, with the colon and the comma of the language; the row of a contact says the name, and its presence only
 while our own node is online (PRS-01).
 */
class FriendListDataSourceTest: XCTestCase {
    private let firstKey = String(repeating: "C3", count: 32)
    private let secondKey = String(repeating: "D4", count: 32)
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var savedNetwork = AirSelfNetwork.state
    private var savedOnlineSeen = (OnlineSeenNow.setting, OnlineSeenNow.restoredAt)

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        savedNetwork = AirSelfNetwork.state
        savedOnlineSeen = (OnlineSeenNow.setting, OnlineSeenNow.restoredAt)
    }

    override func tearDown() {
        kept.removeAll()
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories.removeAll()
        AirSelfNetwork.update(savedNetwork)
        OnlineSeenNow.update(setting: savedOnlineSeen.0, restoredAt: savedOnlineSeen.1)
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    /// The contacts alone, or a list that shows no requests: one section of the contacts, with no header.
    func testTheContactsAloneAreOneSectionWithNoHeader() throws {
        let objects = try makeProfile(friends: ["Amina", "Yusuf", "Zaid"], requests: [])
        let lists: [Results<OCTFriendRequest>?] = [objects.friendRequests(), nil]
        for requests in lists {
            let source = try dataSource(objects, requests: requests)
            XCTAssertEqual(source.numberOfSections(), 1)
            XCTAssertEqual(source.numberOfRowsInSection(0), 3)
            XCTAssertNil(source.titleForHeaderInSection(0))
            XCTAssertEqual(names(source, section: 0, rows: 3), ["Amina", "Yusuf", "Zaid"])
        }
    }

    /// Requests come first, under a header of their own, and the contacts after them under theirs.
    func testRequestsComeFirstUnderAHeaderOfTheirOwn() throws {
        speak("en")
        let objects = try makeProfile(friends: ["Amina", "Yusuf", "Zaid"],
                                      requests: [(firstKey, "Hello, it is Yusuf"), (secondKey, nil)])
        let source = try dataSource(objects, requests: requestsByKey(objects))
        XCTAssertEqual(source.numberOfSections(), 2)
        XCTAssertEqual(source.numberOfRowsInSection(0), 2)
        XCTAssertEqual(source.numberOfRowsInSection(1), 3)
        XCTAssertEqual(source.titleForHeaderInSection(0), "Contact Requests")
        XCTAssertEqual(source.titleForHeaderInSection(1), "Contacts")
        XCTAssertEqual(names(source, section: 0, rows: 2), ["request " + firstKey, "request " + secondKey])
        XCTAssertEqual(names(source, section: 1, rows: 3), ["Amina", "Yusuf", "Zaid"])
    }

    /// The row of a request says "Contact Request", then its message and its key, each after its title, with the colon
    /// and the comma of the language (APP-12): "：" and "、" in Japanese. A request with no message says its key alone.
    func testTheRowOfARequestSaysItsMessageAndKeyWithTheMarksOfTheLanguage() throws {
        speak("en")
        let objects = try makeProfile(friends: ["Amina"],
                                      requests: [(firstKey, "Hello, it is Yusuf"), (secondKey, nil)])
        let source = try dataSource(objects, requests: requestsByKey(objects))
        let withMessage = source.modelAtIndexPath(IndexPath(row: 0, section: 0))
        XCTAssertEqual(withMessage.topText, firstKey)
        XCTAssertEqual(withMessage.bottomText, "Hello, it is Yusuf")
        XCTAssertEqual(withMessage.accessibilityLabel, "Contact Request")
        XCTAssertEqual(withMessage.accessibilityValue, "Message: Hello, it is Yusuf, Public Key: " + firstKey)
        XCTAssertEqual(source.modelAtIndexPath(IndexPath(row: 1, section: 0)).accessibilityValue,
                       "Public Key: " + secondKey)

        speak("ja")
        let japanese = source.modelAtIndexPath(IndexPath(row: 0, section: 0))
        XCTAssertEqual(japanese.accessibilityLabel, "連絡先リクエスト")
        XCTAssertEqual(japanese.accessibilityValue, "メッセージ\u{FF1A}Hello, it is Yusuf\u{3001}公開鍵\u{FF1A}" + firstKey)
    }

    /// The row of a contact: the name, over the words of their presence and as what VoiceOver says first, then those
    /// words; the dot of someone online. While our own node is not online nothing of the others is known: no words and
    /// no dot (PRS-01, docs/DESIGN-online-badge.md section 3).
    func testTheRowOfAContactSaysItsNameAndItsPresenceOnlyWhileOurNodeIsOnline() throws {
        speak("en")
        OnlineSeenNow.update(setting: .everyone, restoredAt: 0)
        AirSelfNetwork.update(.direct)
        let objects = try makeProfile(friends: ["Amina", "Yusuf"], online: ["Amina"], requests: [])
        let source = try dataSource(objects, requests: objects.friendRequests())

        let online = source.modelAtIndexPath(IndexPath(row: 0, section: 0))
        XCTAssertEqual(online.topText, "Amina")
        XCTAssertEqual(online.accessibilityLabel, "Amina")
        XCTAssertEqual(online.bottomText, "Online")
        XCTAssertEqual(online.accessibilityValue, "Online")
        XCTAssertTrue(online.presenceIsOnline)

        let neverSeen = source.modelAtIndexPath(IndexPath(row: 1, section: 0))
        XCTAssertEqual(neverSeen.topText, "Yusuf")
        XCTAssertEqual(neverSeen.accessibilityLabel, "Yusuf")
        XCTAssertEqual(neverSeen.bottomText, "last connected a long time ago")
        XCTAssertEqual(neverSeen.accessibilityValue, "last connected a long time ago")
        XCTAssertFalse(neverSeen.presenceIsOnline)

        AirSelfNetwork.update(.offline)
        for (row, name) in ["Amina", "Yusuf"].enumerated() {
            let model = source.modelAtIndexPath(IndexPath(row: row, section: 0))
            XCTAssertEqual(model.topText, name)
            XCTAssertEqual(model.accessibilityLabel, name)
            XCTAssertEqual(model.bottomText, "", name)
            XCTAssertEqual(model.accessibilityValue, "", name)
            XCTAssertFalse(model.presenceIsOnline, name)
        }
    }

    /// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): back on the screen after more than 30 s, a contact
    /// toxcore lists online reads "Connecting..." with no dot until a packet of theirs counts; one offline reads as
    /// before.
    func testAContactOnlineReadsConnectingUntilHeardFromAfterAReturn() throws {
        speak("en")
        OnlineSeenNow.update(setting: .everyone, restoredAt: 0)
        AirSelfNetwork.update(.direct)
        let objects = try makeProfile(friends: ["Amina", "Yusuf"], online: ["Amina"], requests: [])
        let source = try dataSource(objects, requests: objects.friendRequests())
        defer {
            ReturnCheck.shared.forget()
        }
        // The contacts of the test have no friend number of their own: 0, both.
        ReturnCheck.shared.returned(selfOnline: true, connected: [0], watch: 1)

        let checked = source.modelAtIndexPath(IndexPath(row: 0, section: 0))
        XCTAssertEqual(checked.bottomText, "Connecting...")
        XCTAssertEqual(checked.accessibilityValue, "Connecting...")
        XCTAssertFalse(checked.presenceIsOnline, "a dot on a contact not heard from since the return")
        let offline = source.modelAtIndexPath(IndexPath(row: 1, section: 0))
        XCTAssertEqual(offline.bottomText, "last connected a long time ago")

        ReturnCheck.shared.friend(0, dropped: false, watch: 1)
        let heard = source.modelAtIndexPath(IndexPath(row: 0, section: 0))
        XCTAssertEqual(heard.bottomText, "Online")
        XCTAssertTrue(heard.presenceIsOnline)
    }

    // MARK: - Helpers

    private func speak(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    /// A profile of the test's own: a Realm in a folder of its own, with `friends` by their nicknames, those of
    /// `online` online by UDP and the others never seen, and `requests` by their keys and messages. The folder goes at
    /// the end of the test.
    private func makeProfile(friends: [String], online: [String] = [],
                             requests: [(key: String, message: String?)]) throws -> OCTSubmanagerObjects {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("friend-list-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(managerClass.init(databaseFileURL: file, encryptionKey: nil))
        kept.append(realmManager)
        for (index, nickname) in friends.enumerated() {
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.nickname = nickname
            friend.publicKey = String(repeating: "B2", count: 28) + String(format: "BBBB%04d", index)
            friend.capabilities2 = ""
            friend.connectionStatus = online.contains(nickname) ? .UDP : .none
            realmManager.add(friend)
        }
        for (index, request) in requests.enumerated() {
            let made = try GroupTestBed.appClass("OCTFriendRequest", as: OCTFriendRequest.Type.self).init()
            made.publicKey = request.key
            made.message = request.message
            made.dateInterval = 1_800_000_000 + TimeInterval(index)
            realmManager.add(made)
        }
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        return objects
    }

    /// The list's data source over the contacts of `objects` and `requests`. The contacts are sorted by their nicknames
    /// here so that each row can be named; the list itself keeps the order of the database.
    private func dataSource(_ objects: OCTSubmanagerObjects, requests: Results<OCTFriendRequest>?) throws
        -> FriendListDataSource {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let theme = try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
        let friends = objects.friends().sortedResultsUsingProperty("nickname", ascending: true)
        let source = FriendListDataSource(theme: theme, friends: friends, requests: requests)
        kept.append(source)
        return source
    }

    /// The requests of `objects` sorted by their keys, so that each row can be named.
    private func requestsByKey(_ objects: OCTSubmanagerObjects) -> Results<OCTFriendRequest> {
        return objects.friendRequests().sortedResultsUsingProperty("publicKey", ascending: true)
    }

    /// Who the first `rows` rows of `section` are: a contact by its name, a request by its key.
    private func names(_ source: FriendListDataSource, section: Int, rows: Int) -> [String] {
        return (0..<rows).map { row -> String in
            switch source.objectAtIndexPath(IndexPath(row: row, section: section)) {
                case .friend(let friend):
                    let name: String = friend.displayName
                    return name
                case .request(let request):
                    let key: String = request.publicKey
                    return "request " + key
            }
        }
    }
}
