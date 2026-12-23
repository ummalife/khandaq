// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C07): the contacts to choose one from, for New call and for Send to contact
 (FriendSelectController): the order the list opens with, Android's; the rows that keep their places while it is open,
 whoever comes online, goes or is removed; the search; the contact of the row handed on, once; Cancel and a swipe down;
 and the one card the rows draw between them, with the kit's rule and no separator of the system's.
 */
final class FriendSelectControllerTests: XCTestCase {
    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var ownNode: AirNetworkState = .connecting
    private var mutedKeys: [String] = []

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
    }

    override func tearDown() {
        // The screens go before the profile they read.
        for window in windows {
            window.endEditing(true)
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        mutedKeys.forEach { AirLocalStore.shared.setMutedUntil(0, chatKey: $0, isContact: true) }
        mutedKeys = []
        AirSelfNetwork.update(ownNode)
        super.tearDown()
    }

    // MARK: - The order

    /// Android's read_rows: online first, a contact muted for good after the others of its part, the one seen last
    /// first; ties by name, and by the key for two of one name.
    func testTheListOpensInAndroidsOrder() {
        let now: TimeInterval = 1_765_000_000
        let contacts = [
            pick("Zaid", "09"),
            pick("Khadija", "07", seen: now - 3600),
            pick("Hamza", "03", online: true, muted: true),
            pick("Yusuf", "02", online: true, seen: now - 5),
            pick("Bilal", "10", muted: true, seen: now),
            pick("Aisha", "08"),
            pick("amina", "01", online: true, seen: now - 90_000),
            pick("Omar", "06", seen: now - 60),
            pick("Omar", "05", seen: now - 60),
        ]
        let opened = ["amina 01", "Yusuf 02", "Hamza 03", "Omar 05", "Omar 06", "Khadija 07", "Aisha 08", "Zaid 09", "Bilal 10"]
        XCTAssertEqual(AirPickPerson.opening(contacts, language: "en").map(spoken), opened)
        XCTAssertEqual(AirPickPerson.opening(contacts.reversed(), language: "en").map(spoken), opened)
    }

    /// docs/DESIGN-online-badge.md 12.6, rule 6.
    func testAnOpenListKeepsTheRowsWhereTheyStand() {
        let opened = AirPickPerson.arranged([pick("Musa", "03"), pick("Bilal", "02", seen: 5), pick("Amina", "01", online: true)],
                                            keeping: [])
        XCTAssertEqual(opened.map(spoken), ["Amina 01", "Bilal 02", "Musa 03"])
        // Amina went, Musa came online, and three contacts are new; then Bilal is removed.
        let now = [pick("Zaid", "06", seen: 9), pick("Musa", "03", online: true), pick("Dawud", "04", online: true),
                   pick("Bilal", "02", seen: 5), pick("Amina", "01", seen: 7), pick("Harun", "05", online: true)]
        let later = AirPickPerson.arranged(now, keeping: opened)
        XCTAssertEqual(later.map(spoken), ["Amina 01", "Bilal 02", "Musa 03", "Dawud 04", "Harun 05", "Zaid 06"])
        XCTAssertEqual(AirPickPerson.arranged(now.filter { $0.person.name != "Bilal" }, keeping: later).map(spoken),
                       ["Amina 01", "Musa 03", "Dawud 04", "Harun 05", "Zaid 06"])
    }

    /// The facts of the order come from the contact and from the mute kept on this device: for good, not for a while.
    func testTheOrderReadsTheContactsOfTheProfile() throws {
        let profile = try makeProfile()
        let now = Date().timeIntervalSince1970
        for (number, name) in ["Amina", "Bilal", "Musa", "Yusuf"].enumerated() {
            try profile.add(name, number: number + 1, online: number < 2, seen: now - Double(number) * 86_400)
        }
        mute("01", until: ChatMute.forever)
        mute("03", until: Int64(now) + 3600)
        let contacts = AirPickPerson.people(friends: profile.objects.friends())
        XCTAssertEqual(contacts.filter { $0.isMutedForGood }.map { $0.person.name }, ["Amina"])
        XCTAssertEqual(contacts.filter { $0.isConnected }.map { $0.person.name }.sorted(), ["Amina", "Bilal"])
        XCTAssertEqual(AirPickPerson.opening(contacts).map { $0.person.name }, ["Bilal", "Amina", "Musa", "Yusuf"])
    }

    // MARK: - The open list

    /// Who comes online says so where they stand; the list opened next has the new order. A contact removed leaves, one
    /// that is new comes last.
    func testTheOpenListFollowsTheContactsInTheirPlaces() throws {
        let profile = try makeProfile()
        let now = Date().timeIntervalSince1970
        try profile.add("Amina", number: 1, online: true)
        let bilal = try profile.add("Bilal", number: 2, seen: now - 2 * 86_400)
        let musa = try profile.add("Musa", number: 3, seen: now - 3 * 86_400)
        let list = open(profile)
        XCTAssertEqual(rows(of: list).map { $0.nameLabel.text }, ["Amina", "Bilal", "Musa"])
        XCTAssertEqual(rows(of: list).map { $0.onlineDot.isShown }, [true, false, false])

        try profile.write {
            musa.connectionStatus = .UDP
            musa.isConnected = true
        }
        waitUntil { self.rows(of: list).last?.onlineDot.isShown == true }
        XCTAssertEqual(rows(of: list).map { $0.nameLabel.text }, ["Amina", "Bilal", "Musa"], "a row moved in an open list")
        XCTAssertEqual(rows(of: list).last?.accessibilityValue, String(localized: "air_reach_live"))
        XCTAssertEqual(rows(of: open(profile)).map { $0.nameLabel.text }, ["Amina", "Musa", "Bilal"])

        try profile.add("Aisha", number: 4, online: true)
        waitUntil { list.shown.count == 4 }
        XCTAssertEqual(rows(of: list).map { $0.nameLabel.text }, ["Amina", "Bilal", "Musa", "Aisha"])
        profile.remove(bilal)
        waitUntil { list.shown.count == 3 }
        XCTAssertEqual(rows(of: list).map { $0.nameLabel.text }, ["Amina", "Musa", "Aisha"])
    }

    /// The words of the reach under the name; none, and no dot, while our own node is not online.
    func testTheWordsUnderTheName() {
        XCTAssertEqual(AirPersonPickCell.words(for: .direct), String(localized: "air_reach_live"))
        XCTAssertEqual(AirPersonPickCell.words(for: .relay), String(localized: "air_reach_live"),
                       "the list tells the relay from the direct link")
        XCTAssertEqual(AirPersonPickCell.words(for: .away(secondsAgo: 300)), String(localized: "air_reach_minutes", 5))
        XCTAssertEqual(AirPersonPickCell.words(for: .pending), String(localized: "air_reach_pending"))
        XCTAssertEqual(AirPersonPickCell.words(for: .ownNode(.offline)), "")

        let cell = AirPersonPickCell(style: .default, reuseIdentifier: AirPersonPickCell.reuseId)
        cell.show(contact("Amina", "01", .relay), photo: nil, animated: false)
        XCTAssertTrue(cell.onlineDot.isShown)
        XCTAssertEqual(cell.reachLabel.textColor, KQColor.live)
        XCTAssertEqual(cell.accessibilityLabel, "Amina")
        XCTAssertEqual(cell.accessibilityValue, String(localized: "air_reach_live"))
        cell.show(contact("Bilal", "02", .away(secondsAgo: 300)), photo: nil, animated: false)
        XCTAssertFalse(cell.onlineDot.isShown)
        XCTAssertEqual(cell.reachLabel.textColor, KQColor.ink2)
        cell.show(contact("Musa", "03", .ownNode(.offline)), photo: nil, animated: false)
        XCTAssertFalse(cell.onlineDot.isShown)
        XCTAssertTrue(cell.reachLabel.isHidden)
        // VoiceOver says nothing for nil and for "" alike, and UIKit may give back either: the row is silent.
        XCTAssertEqual(cell.accessibilityValue ?? "", "")
    }

    /// A name of two lines leaves no room for the words that come with our own node: the row grows, and shrinks again.
    func testARowTakesTheHeightItsWordsNeed() throws {
        let profile = try makeProfile()
        try profile.add("Abdurrahman ibn Muhammad al-Khwarizmi of Khiva and Bukhara", number: 1, online: true)
        AirSelfNetwork.update(.offline)
        let list = open(profile)
        let row = try XCTUnwrap(rows(of: list).first)
        XCTAssertTrue(row.reachLabel.isHidden)
        let quiet = row.bounds.height

        AirSelfNetwork.update(.direct)
        let online = try XCTUnwrap(rows(of: list).first)
        XCTAssertFalse(online.reachLabel.isHidden)
        XCTAssertGreaterThan(online.bounds.height, quiet, "the words stand in the height of the name alone")
        XCTAssertTrue(online.fitsItsHeight)
        XCTAssertGreaterThanOrEqual(online.reachLabel.bounds.height, online.reachLabel.intrinsicContentSize.height - 0.5)

        AirSelfNetwork.update(.offline)
        XCTAssertEqual(try XCTUnwrap(rows(of: list).first).bounds.height, quiet, accuracy: 0.5)
    }

    // MARK: - The search

    /// A name found by any part of it, case and marks folded, in the order of the list; the words of a search that finds
    /// nobody; the whole list again once the field is empty.
    func testTheSearchFindsAContactByAnyPartOfTheName() throws {
        let profile = try makeProfile()
        for (index, name) in ["Zo\u{00EB} Amin", "Amina Safina", "Bilal Rahimov"].enumerated() {
            try profile.add(name, number: index + 1, seen: Double(1_700_000_000 - index * 86_400))
        }
        let list = open(profile)
        let everyone = ["Zo\u{00EB} Amin", "Amina Safina", "Bilal Rahimov"]
        XCTAssertEqual(rows(of: list).map { $0.nameLabel.text }, everyone)
        XCTAssertFalse(list.search.isHidden)
        XCTAssertFalse(list.search.textField.isFirstResponder, "the keyboard came before the field was touched")

        type("AMIN", in: list)
        XCTAssertEqual(rows(of: list).map { $0.nameLabel.text }, ["Zo\u{00EB} Amin", "Amina Safina"])
        type(" zoe ", in: list)
        XCTAssertEqual(rows(of: list).map { $0.nameLabel.text }, ["Zo\u{00EB} Amin"])
        XCTAssertTrue(list.note.isHidden)
        type("nobody", in: list)
        XCTAssertTrue(rows(of: list).isEmpty)
        XCTAssertFalse(list.note.isHidden)
        XCTAssertEqual(list.note.text, String(localized: "air_invite_nobody_found"))
        type("", in: list)
        XCTAssertEqual(rows(of: list).map { $0.nameLabel.text }, everyone)
        XCTAssertTrue(list.note.isHidden)
    }

    /// With no contact there is nothing to search, and the page says why it is empty.
    func testAProfileWithNoContacts() throws {
        let profile = try makeProfile()
        let list = open(profile)
        XCTAssertTrue(list.search.isHidden)
        XCTAssertFalse(list.note.isHidden)
        XCTAssertEqual(list.note.text, String(localized: "air_invite_no_contacts"))
        try profile.add("Amina", number: 1)
        waitUntil { list.shown.count == 1 }
        XCTAssertFalse(list.search.isHidden)
        XCTAssertTrue(list.note.isHidden)
    }

    // MARK: - The answer

    /// The row tapped hands its own contact on, also in what a search found, and the list answers once.
    func testTheContactOfTheRowTappedIsHandedOnOnce() throws {
        let profile = try makeProfile()
        for (index, name) in ["Amina", "Bilal", "Musa"].enumerated() {
            try profile.add(name, number: index + 1)
        }
        let list = open(profile)
        let answer = Answer()
        list.delegate = answer
        type("mus", in: list)
        tap(0, in: list)
        XCTAssertEqual(answer.chosen, ["Musa"])
        type("", in: list)
        tap(0, in: list)
        list.cancelButtonPressed()
        XCTAssertEqual(answer.chosen, ["Musa"], "a second tap while the list was leaving")
        XCTAssertEqual(answer.cancelled, 0, "Cancel after a choice")
    }

    /// Cancel and a swipe down leave the list, once: a file opened to be sent goes with it.
    func testCancelAndASwipeDownLeaveTheList() throws {
        let profile = try makeProfile()
        try profile.add("Amina", number: 1)
        for swiped in [false, true] {
            let list = open(profile)
            let answer = Answer()
            list.delegate = answer
            let sheet = UIPresentationController(presentedViewController: UIViewController(), presenting: nil)
            if swiped {
                list.presentationControllerDidDismiss(sheet)
            }
            else {
                list.cancelButtonPressed()
            }
            XCTAssertEqual(answer.cancelled, 1, swiped ? "a swipe down" : "Cancel")
            list.presentationControllerDidDismiss(sheet)
            tap(0, in: list)
            XCTAssertEqual(answer.cancelled, 1)
            XCTAssertEqual(answer.chosen, [])
        }
    }

    func testASwipeDownIsACancelOfTheGroupsToo() throws {
        let profile = try makeProfile()
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let theme = try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
        let groups = GroupSelectController(theme: theme, submanagerObjects: profile.objects,
                                           submanagerGroups: profile.groups)
        let answer = Answer()
        groups.delegate = answer
        groups.presentationControllerDidDismiss(UIPresentationController(presentedViewController: UIViewController(),
                                                                         presenting: nil))
        XCTAssertEqual(answer.cancelled, 1)
    }

    // MARK: - The card

    /// KHANDAQ (21.12.2026, main): the kit's rule over every row but the first, and no separator of the system: iOS 27
    /// draws one over the first row too, right under what stands over it. A row that becomes the first loses its rule,
    /// and the corners of the card go to the first row and the last.
    func testTheRowsDrawOneCardRuledAsTheKitDoes() throws {
        let profile = try makeProfile()
        let amina = try profile.add("Amina", number: 1, online: true)
        for (index, name) in ["Bilal", "Musa"].enumerated() {
            try profile.add(name, number: index + 2)
        }
        let top: CACornerMask = [.layerMinXMinYCorner, .layerMaxXMinYCorner]
        let bottom: CACornerMask = [.layerMinXMaxYCorner, .layerMaxXMaxYCorner]
        let list = open(profile)
        XCTAssertEqual(list.table.separatorStyle, .none, "the system's separators besides the kit's rule")
        XCTAssertEqual(ruled(list), [false, true, true])
        XCTAssertEqual(rows(of: list).map { $0.plate.layer.maskedCorners }, [top, [], bottom])
        XCTAssertEqual(rows(of: list).map { $0.plate.layer.cornerRadius }, [KQRadius.cardPhone, 0, KQRadius.cardPhone])
        for row in rows(of: list) {
            XCTAssertEqual(row.plate.frame.minX, KQSpacing.page, accuracy: 0.5)
            XCTAssertEqual(row.plate.frame.width, list.table.bounds.width - 2 * KQSpacing.page, accuracy: 0.5)
            XCTAssertEqual(row.bounds.height, KQSize.tileRow + 2 * KQSpacing.rowBlock, accuracy: 0.5)
        }

        profile.remove(amina)
        waitUntil { list.shown.count == 2 }
        XCTAssertEqual(ruled(list), [false, true], "after the first contact went")
        XCTAssertEqual(rows(of: list).map { $0.plate.layer.maskedCorners }, [top, bottom])
        type("mus", in: list)
        XCTAssertEqual(ruled(list), [false], "after a search")
        XCTAssertEqual(rows(of: list).map { $0.plate.layer.maskedCorners }, [top.union(bottom)])
    }

    // MARK: - Helpers

    private func key(_ digits: String) -> String {
        return String(repeating: digits, count: 32)
    }

    private func contact(_ name: String, _ digits: String, _ reach: AirReach) -> AirContactPerson {
        return AirContactPerson(publicKey: key(digits), name: name, reach: reach, avatarData: nil, tone: 1)
    }

    private func pick(_ name: String, _ digits: String, online: Bool = false, muted: Bool = false,
                      seen: TimeInterval = 0) -> AirPickPerson {
        return AirPickPerson(person: contact(name, digits, online ? .direct : .pending), isConnected: online,
                             isMutedForGood: muted, lastSeen: seen)
    }

    private func spoken(_ contact: AirPickPerson) -> String {
        return contact.person.name + " " + String(contact.person.publicKey.prefix(2))
    }

    private func mute(_ digits: String, until: Int64) {
        mutedKeys.append(key(digits))
        AirLocalStore.shared.setMutedUntil(until, chatKey: key(digits), isContact: true)
    }

    private func makeProfile() throws -> PickProfile {
        let profile = try PickProfile()
        directories.append(profile.directory)
        kept.append(profile)
        return profile
    }

    /// The list on the screen, in the stack it is presented in.
    private func open(_ profile: PickProfile) -> FriendSelectController {
        let list = FriendSelectController(submanagerObjects: profile.objects)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = KhandaqNavigationController(rootViewController: list)
        window.isHidden = false
        window.layoutIfNeeded()
        windows.append(window)
        return list
    }

    private func rows(of list: FriendSelectController) -> [AirPersonPickCell] {
        list.view.layoutIfNeeded()
        return (0..<list.table.numberOfRows(inSection: 0)).compactMap {
            list.table.cellForRow(at: IndexPath(row: $0, section: 0)) as? AirPersonPickCell
        }
    }

    /// Whether each row has the kit's rule over it; nil for a row without one at all.
    private func ruled(_ list: FriendSelectController) -> [Bool?] {
        return rows(of: list).map { row in
            row.plate.subviews.compactMap { $0 as? AirRowHairline }.first.map { !$0.isHidden }
        }
    }

    private func type(_ words: String, in list: FriendSelectController) {
        list.search.textField.text = words
        list.search.textField.sendActions(for: .editingChanged)
    }

    private func tap(_ row: Int, in list: FriendSelectController) {
        list.table.delegate?.tableView?(list.table, didSelectRowAt: IndexPath(row: row, section: 0))
    }

    /// Lets the main loop run until `condition` holds, 5 seconds at the most: a change of the profile comes through Realm
    /// on a later turn of the loop.
    private func waitUntil(_ condition: () -> Bool, file: StaticString = #file, line: UInt = #line) {
        let end = Date(timeIntervalSinceNow: 5)
        while !condition() && Date() < end {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(condition(), "the list did not follow the profile", file: file, line: line)
    }
}

/// What the list answered.
private final class Answer: FriendSelectControllerDelegate, GroupSelectControllerDelegate {
    private(set) var chosen: [String] = []
    private(set) var cancelled = 0

    func friendSelectController(_ controller: FriendSelectController, didSelectFriend friend: OCTFriend) {
        chosen.append(friend.nickname)
    }

    func friendSelectControllerCancel(_ controller: FriendSelectController) {
        cancelled += 1
    }

    func groupSelectController(_ controller: GroupSelectController, didSelectGroup chat: OCTChat) {}

    func groupSelectControllerCancel(_ controller: GroupSelectController) {
        cancelled += 1
    }
}

/// A profile of a test's own, every object of the app's copy of its class (OwnCaptionOrderTests says why).
final class PickProfile {
    let directory: URL
    let objects: OCTSubmanagerObjectsMock
    /// Which groups we left (`leftChats`).
    let groups = OCTSubmanagerGroupsMock()
    private let realmManager: OCTRealmManager

    init() throws {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("friend-select-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                            encryptionKey: nil))
        objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
    }

    /// The contact whose key repeats the two digits of `number`.
    @discardableResult
    func add(_ name: String, number: Int, online: Bool = false, seen: TimeInterval = 0) throws -> OCTFriend {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.friendNumber = Int32(number)
        friend.publicKey = String(repeating: String(format: "%02d", number), count: 32)
        friend.nickname = name
        friend.name = name
        friend.capabilities2 = ""
        friend.connectionStatus = online ? .UDP : .none
        friend.isConnected = online
        friend.lastSeenOnlineInterval = seen
        realmManager.add(friend)
        return friend
    }

    @discardableResult
    func addGroup(_ name: String, number: Int32 = 1) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = number
        chat.groupName = name
        realmManager.add(chat)
        return chat
    }

    /// A message with a file kept at `path`.
    func addMessage(withFileAt path: String) throws {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = (path as NSString).lastPathComponent
        file.internalFilePath = path
        file.fileType = .ready
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageFile = file
        realmManager.add(message)
    }

    func remove(_ friend: OCTFriend) {
        realmManager.delete(friend)
    }

    func write(_ change: () -> Void) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }
}
