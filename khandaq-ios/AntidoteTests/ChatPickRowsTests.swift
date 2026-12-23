// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C03 forward): the kit's row of a chat to pick (AirChatPickCell) in the forward picker: the tile 40
 with its corners at 34 % of its side, the name and the line under it, the round mark where several are marked and none
 on a chat that takes no forward now, the kit's rule over every row but the first instead of the system's separators,
 rows at least 56 high. KHANDAQ (C07, 22.12.2026): the groups a file opened in Khandaq may go to (GroupSelectController)
 stand on the page of the contacts to choose from instead: its search, its card, the group's photo on its tile and its
 topic under its name, a tap handing the group on, once.
 */
final class ChatPickRowsTests: XCTestCase {
    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    private var kept: [AnyObject] = []

    override func tearDown() {
        for window in windows {
            window.isHidden = true
        }
        windows = []
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        super.tearDown()
    }

    func testTheRowOfTheForwardPickerIsTheKits() throws {
        let cell = AirChatPickCell(style: .default, reuseIdentifier: AirChatPickCell.reuseId)
        let group = ForwardTargets.Chat(id: "g1", kind: .group, title: "Book club", pinned: false, pinIndex: 0, latestMs: 1,
                                        refusal: "", gone: .none)
        cell.configure(chat: group, tile: (.group(initials: "BC", tone: 2), nil), chosen: true)
        let tile = try XCTUnwrap(ChatPickRowsTests.views(in: cell).compactMap { $0 as? AirTileView }.first)
        XCTAssertEqual(tile.intrinsicContentSize, CGSize(width: KQSize.tileHeader, height: KQSize.tileHeader))
        XCTAssertEqual(tile.currentCornerRadius, KQSize.tileHeader * KQRatio.avatarCorner, accuracy: 0.001)
        XCTAssertEqual(cell.titleLabel.text, "Book club")
        XCTAssertEqual(cell.titleLabel.textColor, KQColor.ink)
        XCTAssertTrue(cell.lineLabel.isHidden, "a line under the name of a chat that takes a forward")
        XCTAssertFalse(cell.mark.isHidden)
        XCTAssertTrue(cell.mark.isOn)
        XCTAssertNotEqual(cell.accessibilityTraits & UIAccessibilityTraitSelected, 0, "a marked chat is not read as chosen")
        XCTAssertEqual(cell.accessibilityIdentifier, "forward.row.g1")

        // A group where we only read: dimmed, its reason under the name, and no mark to set.
        let readOnly = ForwardTargets.Chat(id: "g2", kind: .group, title: "Lessons", pinned: false, pinIndex: 0, latestMs: 1,
                                           refusal: "Read only", gone: .none)
        cell.configure(chat: readOnly, tile: (.group(initials: "L", tone: 1), nil), chosen: false)
        XCTAssertTrue(cell.mark.isHidden)
        XCTAssertFalse(cell.lineLabel.isHidden)
        XCTAssertEqual(cell.lineLabel.text, "Read only")
        XCTAssertEqual(cell.titleLabel.textColor, KQColor.ink3)
        XCTAssertEqual(cell.accessibilityHint, "Read only")
        XCTAssertEqual(cell.accessibilityTraits & UIAccessibilityTraitSelected, 0)
    }

    func testTheForwardPickerRulesItsRowsAsTheKitDoes() throws {
        let chats = [
            ForwardTargets.Chat(id: "saved", kind: .saved, title: "Saved Messages", pinned: true, pinIndex: 0, latestMs: 3,
                                refusal: "", gone: .none),
            ForwardTargets.Chat(id: "amina", kind: .person, title: "Amina", pinned: false, pinIndex: 0, latestMs: 2,
                                refusal: "", gone: .none),
            ForwardTargets.Chat(id: "bilal", kind: .person, title: "Bilal", pinned: false, pinIndex: 0, latestMs: 1,
                                refusal: "", gone: .none),
        ]
        let picker = ForwardPicker(title: "Forward", chats: chats, tiles: ["saved": (.saved, nil)], privateOf: nil,
                                   chosen: { _, _ in })
        host(picker)
        let table = try XCTUnwrap(ChatPickRowsTests.views(in: picker.view).compactMap { $0 as? UITableView }.first)
        XCTAssertEqual(table.separatorStyle, .none, "the system's separators besides the kit's rule")
        table.layoutIfNeeded()
        let cells = (0..<3).compactMap { table.cellForRow(at: IndexPath(row: $0, section: 0)) as? AirChatPickCell }
        XCTAssertEqual(cells.count, 3)
        let rules = cells.map { cell in cell.contentView.subviews.compactMap { $0 as? AirRowHairline }.first }
        XCTAssertEqual(rules.map { $0?.isHidden }, [true, false, false], "the rule over every row but the first")
        for cell in cells {
            XCTAssertGreaterThanOrEqual(cell.bounds.height, KQSize.rowDesk - 0.5)
        }
        XCTAssertEqual(cells.first?.titleLabel.text, "Saved Messages")
    }

    func testTheGroupsOfAFileOpenedInKhandaqStandOnTheCardOfTheContacts() throws {
        let (objects, realmManager) = try profile()
        let realm: RLMRealm = realmManager.realm
        let photoGroup = try group(named: "Book club", number: 1, topic: "Every Friday", latest: 20, in: realmManager)
        let jpeg = try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture())
        let state = OCTGroupPhotoState.photo(jpeg, setAt: 1_765_000_000)
        realm.beginWriteTransaction()
        photoGroup.groupPhotoSetAt = Int64(bitPattern: state.setAt)
        photoGroup.groupPhotoSize = Int32(state.size)
        photoGroup.groupPhotoHash = state.digest
        photoGroup.groupPhotoData = jpeg
        try realm.commitWriteTransaction()
        let plain = try group(named: "Lessons", number: 2, topic: "", latest: 10, in: realmManager)
        try group(named: "Friday circle", number: 3, topic: "", latest: 30, in: realmManager)

        let picker = GroupSelectController(theme: try theme(), submanagerObjects: objects,
                                           submanagerGroups: OCTSubmanagerGroupsMock())
        let chosen = ChosenGroup()
        picker.delegate = chosen
        host(UINavigationController(rootViewController: picker))
        picker.loadViewIfNeeded()
        let table = picker.table
        XCTAssertEqual(table.separatorStyle, .none)
        XCTAssertEqual(picker.view.backgroundColor, KQColor.bg)
        XCTAssertFalse(picker.search.isHidden, "no search")
        XCTAssertTrue(picker.note.isHidden)
        XCTAssertEqual(picker.shown.map { $0.title }, ["Friday circle", "Book club", "Lessons"], "the latest activity first")
        let rows = self.rows(of: picker)
        XCTAssertEqual(rows.count, 3, "the old cell is still there")
        let book = rows[1]
        XCTAssertEqual(book.nameLabel.text, "Book club")
        XCTAssertEqual(book.reachLabel.text, "Every Friday")
        XCTAssertFalse(book.reachLabel.isHidden)
        XCTAssertEqual(book.accessibilityLabel, "Book club")
        XCTAssertEqual(book.accessibilityValue, "Every Friday")
        XCTAssertEqual(book.accessibilityIdentifier, "group.select.row")
        XCTAssertFalse(book.onlineDot.isShown, "a group with the dot of somebody online")
        let tile = try XCTUnwrap(ChatPickRowsTests.views(in: book).compactMap { $0 as? AirTileView }.first)
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: tile) === AirGroupPhoto.image(of: photoGroup), "no photo")
        XCTAssertEqual(rows[2].nameLabel.text, "Lessons")
        XCTAssertTrue(rows[2].reachLabel.isHidden)
        // VoiceOver says nothing for nil and for "" alike, and UIKit may give back either: the row is silent.
        XCTAssertEqual(rows[2].accessibilityValue ?? "", "")
        // One card: its corners on the first row and the last, the kit's rule over every row but the first.
        let top: CACornerMask = [.layerMinXMinYCorner, .layerMaxXMinYCorner]
        let bottom: CACornerMask = [.layerMinXMaxYCorner, .layerMaxXMaxYCorner]
        XCTAssertEqual(rows.map { $0.plate.layer.maskedCorners }, [top, [], bottom])
        XCTAssertEqual(rows.map { row in row.plate.subviews.compactMap { $0 as? AirRowHairline }.first.map { !$0.isHidden } },
                       [false, true, true])

        // The search finds any part of a name; nothing found says so.
        type("less", in: picker)
        XCTAssertEqual(picker.shown.map { $0.title }, ["Lessons"])
        XCTAssertEqual(self.rows(of: picker).map { $0.plate.layer.maskedCorners }, [top.union(bottom)])
        type("zzz", in: picker)
        XCTAssertEqual(picker.shown.count, 0)
        XCTAssertFalse(picker.note.isHidden)
        XCTAssertEqual(picker.note.text, String(localized: "air_forward_none"))
        type("", in: picker)
        XCTAssertEqual(picker.shown.count, 3)

        tap(2, in: picker)
        XCTAssertEqual(chosen.groups.map { $0.uniqueIdentifier }, [plain.uniqueIdentifier], "the tap gave another group")
        tap(0, in: picker)
        picker.cancelButtonPressed()
        XCTAssertEqual(chosen.groups.count, 1, "it answered twice")
        XCTAssertEqual(chosen.cancelled, 0, "it answered twice")
    }

    /// With no group at all the list says so, with no search over it; Cancel answers once.
    func testWithNoGroupTheListSaysSo() throws {
        let (objects, _) = try profile()
        let picker = GroupSelectController(theme: try theme(), submanagerObjects: objects,
                                           submanagerGroups: OCTSubmanagerGroupsMock())
        let chosen = ChosenGroup()
        picker.delegate = chosen
        host(UINavigationController(rootViewController: picker))
        picker.loadViewIfNeeded()
        XCTAssertTrue(picker.search.isHidden, "a search over nothing")
        XCTAssertFalse(picker.note.isHidden)
        XCTAssertEqual(picker.note.text, String(localized: "group_select_no_groups"))
        XCTAssertEqual(picker.table.numberOfRows(inSection: 0), 0)
        picker.cancelButtonPressed()
        picker.presentationControllerDidDismiss(UIPresentationController(presentedViewController: UIViewController(),
                                                                         presenting: nil))
        XCTAssertEqual(chosen.cancelled, 1)
    }

    /// KHANDAQ (22.12.2026, docs/DESIGN-forward-multi.md G11): Send to group lists the groups we are in, as Forward
    /// does: a group we left is not there, the search does not find it, and one left while the list is open hands
    /// nothing on. With every group left the list says there is none.
    func testAGroupWeLeftIsNotAmongTheGroupsOfAFile() throws {
        let (objects, realmManager) = try profile()
        let old = try group(named: "Old circle", number: 1, topic: "", latest: 40, in: realmManager)
        let book = try group(named: "Book club", number: 2, topic: "", latest: 20, in: realmManager)
        let lessons = try group(named: "Lessons", number: 3, topic: "", latest: 10, in: realmManager)
        let groups = OCTSubmanagerGroupsMock()
        try groups.leaveGroupKeepingHistory(in: old)

        let picker = GroupSelectController(theme: try theme(), submanagerObjects: objects, submanagerGroups: groups)
        let chosen = ChosenGroup()
        picker.delegate = chosen
        host(UINavigationController(rootViewController: picker))
        picker.loadViewIfNeeded()
        XCTAssertEqual(picker.shown.map { $0.title }, ["Book club", "Lessons"], "a group we left is offered")
        XCTAssertEqual(rows(of: picker).count, 2)
        type("old", in: picker)
        XCTAssertEqual(picker.shown.count, 0, "the search finds a group we left")
        XCTAssertFalse(picker.note.isHidden)
        XCTAssertEqual(picker.note.text, String(localized: "air_forward_none"))
        type("", in: picker)

        // Left while the list is open: its row stays where it stood, and a tap on it hands nothing on.
        try groups.leaveGroupKeepingHistory(in: lessons)
        tap(1, in: picker)
        XCTAssertEqual(chosen.groups.count, 0, "a group we left was handed on")
        tap(0, in: picker)
        XCTAssertEqual(chosen.groups.map { $0.uniqueIdentifier }, [book.uniqueIdentifier])

        try groups.leaveGroupKeepingHistory(in: book)
        let none = GroupSelectController(theme: try theme(), submanagerObjects: objects, submanagerGroups: groups)
        host(UINavigationController(rootViewController: none))
        none.loadViewIfNeeded()
        XCTAssertEqual(none.shown.count, 0)
        XCTAssertTrue(none.search.isHidden, "a search over groups we left")
        XCTAssertEqual(none.note.text, String(localized: "group_select_no_groups"))
    }

    /// A row of a person given again to a group keeps neither the dot nor the words of the person.
    func testARowOfAPersonGivenToAGroupKeepsNeitherTheDotNorTheWords() {
        let row = AirPersonPickCell(style: .default, reuseIdentifier: AirPersonPickCell.reuseId)
        let amina = AirContactPerson(publicKey: String(repeating: "01", count: 32), name: "Amina", reach: .direct,
                                     avatarData: nil, tone: 1)
        row.show(amina, photo: nil, animated: false)
        XCTAssertTrue(row.onlineDot.isShown)
        XCTAssertEqual(row.person, amina)
        row.show(group: "Book club", topic: "", tile: .group(initials: "BC", tone: 2), photo: nil)
        XCTAssertFalse(row.onlineDot.isShown)
        XCTAssertNil(row.person)
        XCTAssertEqual(row.nameLabel.text, "Book club")
        XCTAssertTrue(row.reachLabel.isHidden)
        XCTAssertEqual(row.reachLabel.textColor, KQColor.ink2)
        XCTAssertEqual(row.accessibilityLabel, "Book club")
        // VoiceOver says nothing for nil and for "" alike, and UIKit may give back either: the row is silent.
        XCTAssertEqual(row.accessibilityValue ?? "", "")
    }

    // MARK: - Helpers

    static func views(in root: UIView) -> [UIView] {
        return [root] + root.subviews.flatMap { views(in: $0) }
    }

    private func host(_ controller: UIViewController) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        windows.append(window)
    }

    private func rows(of picker: GroupSelectController) -> [AirPersonPickCell] {
        picker.view.layoutIfNeeded()
        return (0..<picker.table.numberOfRows(inSection: 0)).compactMap {
            picker.table.cellForRow(at: IndexPath(row: $0, section: 0)) as? AirPersonPickCell
        }
    }

    private func type(_ words: String, in picker: GroupSelectController) {
        picker.search.textField.text = words
        picker.search.textField.sendActions(for: .editingChanged)
    }

    private func tap(_ row: Int, in picker: GroupSelectController) {
        picker.table.delegate?.tableView?(picker.table, didSelectRowAt: IndexPath(row: row, section: 0))
    }

    private func theme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    /// A Realm of the test's own with its objects submanager.
    private func profile() throws -> (OCTSubmanagerObjectsMock, OCTRealmManager) {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("chat-pick-rows-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        return (objects, realmManager)
    }

    @discardableResult
    private func group(named name: String, number: Int32, topic: String, latest: TimeInterval,
                       in realmManager: OCTRealmManager) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = "chat-pick-\(number)"
        chat.isGroup = true
        chat.groupNumber = number
        chat.groupName = name
        chat.groupTopic = topic
        chat.groupChatIdHex = String(repeating: String(format: "%02X", number), count: 32)
        chat.lastActivityDateInterval = latest
        realmManager.add(chat)
        return chat
    }
}

private final class ChosenGroup: GroupSelectControllerDelegate {
    private(set) var groups: [OCTChat] = []
    private(set) var cancelled = 0

    func groupSelectController(_ controller: GroupSelectController, didSelectGroup chat: OCTChat) {
        groups.append(chat)
    }

    func groupSelectControllerCancel(_ controller: GroupSelectController) {
        cancelled += 1
    }
}
