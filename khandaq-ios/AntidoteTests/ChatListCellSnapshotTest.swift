// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import XCTest
@testable import Antidote

class ChatListCellSnapshotTest: CellSnapshotTest {
    override func setUp() {
        super.setUp()
    }

    func testDefault() {
        let model = ChatListCellModel()
        model.avatar = image
        model.nickname = "dvor"
        model.message = "Hi! This is some random message."
        model.dateText = "Yesterday"
        model.status = .offline
        model.isUnread = false

        let cell = ChatListCell()
        cell.setupWithTheme(theme, model: model)

        updateCellLayout(cell)
        verifyView(cell)
    }

    func testLongMessage() {
        let model = ChatListCellModel()
        model.avatar = image
        model.nickname = "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore et dolore magna aliqua."
        model.message = "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore et dolore magna aliqua. Ut enim ad minim veniam, quis nostrud exercitation ullamco laboris nisi ut aliquip ex ea commodo consequat. Duis aute irure dolor in reprehenderit in voluptate velit esse cillum dolore eu fugiat nulla pariatur. Excepteur sint occaecat cupidatat non proident, sunt in culpa qui officia deserunt mollit anim id est laborum. "
        model.dateText = "Yesterday"
        model.status = .online
        model.isUnread = false

        let cell = ChatListCell()
        cell.setupWithTheme(theme, model: model)

        updateCellLayout(cell)
        verifyView(cell)
    }

    func testUnread() {
        let model = ChatListCellModel()
        model.avatar = image
        model.nickname = "dvor"
        model.message = "Hi! This is some random message."
        model.dateText = "10:37"
        model.status = .away
        model.isUnread = true

        let cell = ChatListCell()
        cell.setupWithTheme(theme, model: model)

        updateCellLayout(cell)
        verifyView(cell)
    }

    /// KHANDAQ (01.12.2026): a pinned chat whose name does not fit: the name, 4 pt, the pin in the secondary colour,
    /// then the date.
    func testAPinnedChatWithALongName() {
        let cell = ChatListCell()
        cell.setupWithTheme(theme, model: pinnedChatWithALongName())

        updateCellLayout(cell)
        verifyView(cell)
    }

    /// The same in the dark: set up with the theme the app loads in the dark, in a window of its own, so the dark
    /// reaches the pin's colour as it does in the app.
    func testAPinnedChatWithALongNameInTheDark() {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 480))
        window.overrideUserInterfaceStyle = .dark
        let cell = ChatListCell()
        window.addSubview(cell)
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        let path = Bundle.main.path(forResource: "dark-theme", ofType: "yaml")!
        let darkTheme = try! Theme(yamlString: try! String(contentsOfFile: path, encoding: .utf8))
        cell.setupWithTheme(darkTheme, model: pinnedChatWithALongName())

        updateCellLayout(cell)
        FBSnapshotVerifyView(cell, identifier: "dark")
    }

    private func pinnedChatWithALongName() -> ChatListCellModel {
        let model = ChatListCellModel()
        model.avatar = image
        model.nickname = "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore et dolore magna aliqua."
        model.message = "Hi! This is some random message."
        model.dateText = "Yesterday"
        model.status = .online
        model.isUnread = false
        model.isPinned = true
        return model
    }
}

/// KHANDAQ (01.12.2026): the pin keeps its 4 pt only when it is there. A chat that is not pinned gives its name the
/// width it had before pins, 4 pt to the place of the star and 5 pt before the date; 4 pt more for a pin it has not cut
/// "dolor..." to "dolo...".
class ChatListCellPinGapTests: XCTestCase {
    private let longName = "Lorem ipsum dolor sit amet, consectetur adipiscing elit, sed do eiusmod tempor incididunt ut labore et dolore magna aliqua."

    func testAChatThatIsNotPinnedLeavesNoSpaceForAPin() throws {
        XCTAssertEqual(try spaceBetweenNameAndDate(pinned: false),
                       4.0 + CGFloat(ChatListCell.Constants.NicknameToDateMinOffset),
                       accuracy: 0.01)
    }

    func testAPinnedChatKeepsItsSpaceBeforeThePin() throws {
        // 4 pt to the place of the star, 4 pt before the pin, the pin of 14 pt, 5 pt before the date.
        XCTAssertEqual(try spaceBetweenNameAndDate(pinned: true),
                       4.0 + CGFloat(ChatListCell.Constants.PinLeadingOffset) + 14.0
                           + CGFloat(ChatListCell.Constants.NicknameToDateMinOffset),
                       accuracy: 0.01)
    }

    /// The space from the end of a name too long to fit to the date, in a cell 320 pt wide.
    private func spaceBetweenNameAndDate(pinned: Bool) throws -> CGFloat {
        let model = ChatListCellModel()
        model.nickname = longName
        model.message = "Hi"
        model.dateText = "Yesterday"
        model.isPinned = pinned
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let theme = try Theme(yamlString: try String(contentsOfFile: path, encoding: .utf8))
        let cell = ChatListCell()
        cell.setupWithTheme(theme, model: model)
        let size = cell.systemLayoutSizeFitting(CGSize(width: 320, height: 1000),
                                                withHorizontalFittingPriority: .required,
                                                verticalFittingPriority: .fittingSizeLevel)
        cell.frame = CGRect(x: 0, y: 0, width: 320, height: ceil(size.height))
        cell.setNeedsLayout()
        cell.layoutIfNeeded()
        let labels = cell.contentView.subviews.compactMap { $0 as? UILabel }
        let name = try XCTUnwrap(labels.first { $0.text == longName }, "no name")
        let date = try XCTUnwrap(labels.first { $0.text == "Yesterday" }, "no date")
        XCTAssertLessThan(name.frame.width, 320, "the name fits, so nothing measures the space")
        return date.frame.minX - name.frame.maxX
    }
}

