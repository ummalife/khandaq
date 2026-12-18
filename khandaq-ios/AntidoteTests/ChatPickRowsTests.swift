// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C03 forward): the kit's row of a chat to pick (AirChatPickCell) in the forward picker and in the
 groups a file opened in Khandaq may go to (GroupSelectController, on the old ChatListCell before): the tile 40 with its
 corners at 34 % of its side, the name and the line under it, the round mark where several are marked and none on a
 chat that takes no forward now, the kit's rule over every row but the first instead of the system's separators, rows
 at least 56 high; the group's photo on its tile and its topic under its name, a tap handing the group on.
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

    func testTheGroupsOfAFileOpenedInKhandaqStandOnTheSameRows() throws {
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

        let picker = GroupSelectController(theme: try theme(), submanagerObjects: objects)
        let chosen = ChosenGroup()
        picker.delegate = chosen
        host(UINavigationController(rootViewController: picker))
        let table = try XCTUnwrap(ChatPickRowsTests.views(in: picker.view).compactMap { $0 as? UITableView }.first)
        XCTAssertEqual(table.separatorStyle, .none)
        XCTAssertEqual(table.backgroundColor, KQColor.surface)
        table.layoutIfNeeded()
        let first = try XCTUnwrap(table.cellForRow(at: IndexPath(row: 0, section: 0)) as? AirChatPickCell,
                                  "the old cell is still there")
        XCTAssertEqual(first.titleLabel.text, "Book club")
        XCTAssertEqual(first.lineLabel.text, "Every Friday")
        XCTAssertTrue(first.mark.isHidden, "a group to open at a tap has a mark")
        XCTAssertEqual(first.accessibilityLabel, "Book club, Every Friday")
        let tile = try XCTUnwrap(ChatPickRowsTests.views(in: first).compactMap { $0 as? AirTileView }.first)
        XCTAssertTrue(GroupPhotoScreensTests.shownPhoto(in: tile) === AirGroupPhoto.image(of: photoGroup), "no photo")
        let second = try XCTUnwrap(table.cellForRow(at: IndexPath(row: 1, section: 0)) as? AirChatPickCell)
        XCTAssertEqual(second.titleLabel.text, "Lessons")
        XCTAssertTrue(second.lineLabel.isHidden)
        XCTAssertEqual(second.accessibilityLabel, "Lessons")

        table.delegate?.tableView?(table, didSelectRowAt: IndexPath(row: 1, section: 0))
        XCTAssertEqual(chosen.group?.uniqueIdentifier, plain.uniqueIdentifier, "the tap gave another group")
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
    private(set) var group: OCTChat?

    func groupSelectController(_ controller: GroupSelectController, didSelectGroup chat: OCTChat) {
        group = chat
    }

    func groupSelectControllerCancel(_ controller: GroupSelectController) {}
}
