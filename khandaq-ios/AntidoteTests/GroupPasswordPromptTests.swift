// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 GRP-10 (docs/GROUP-SETTINGS.md section 2; section 4, rules 6 and 9): the field of a group's password asked on an
 invitation and by Enter password, the refusal that offers Enter password, and the line of 9.4.
 */
final class GroupPasswordPromptTests: XCTestCase {
    override func setUp() {
        super.setUp()
        AppLanguage.set("en")
    }

    /// Section 2: at most 32 bytes of UTF-8 once the white space around it is off.
    func testTheFieldTakesAtMost32BytesWithoutTheWhiteSpaceAroundIt() {
        XCTAssertTrue(AirGroupPasswordPrompt.takes(""))
        XCTAssertTrue(AirGroupPasswordPrompt.takes(String(repeating: "a", count: 32)))
        XCTAssertFalse(AirGroupPasswordPrompt.takes(String(repeating: "a", count: 33)))
        XCTAssertTrue(AirGroupPasswordPrompt.takes("  " + String(repeating: "a", count: 32) + "\n\u{3000}"))
        XCTAssertTrue(AirGroupPasswordPrompt.takes(String(repeating: "\u{e9}", count: 16)), "16 x 2 bytes")
        XCTAssertFalse(AirGroupPasswordPrompt.takes(String(repeating: "\u{65e5}", count: 11)), "11 x 3 bytes")
    }

    /// Join with a password joins with an empty field (no password); Enter password does not, as the group refused ours.
    func testJoinIsOffWithAnEmptyFieldOnlyForEnterPassword() {
        XCTAssertTrue(AirGroupPasswordPrompt.canJoin("", kind: .invitation))
        XCTAssertTrue(AirGroupPasswordPrompt.canJoin("secret", kind: .invitation))
        XCTAssertFalse(AirGroupPasswordPrompt.canJoin(String(repeating: "a", count: 33), kind: .invitation))
        for newMember in [false, true] {
            XCTAssertFalse(AirGroupPasswordPrompt.canJoin("", kind: .enter(newMember: newMember)))
            XCTAssertFalse(AirGroupPasswordPrompt.canJoin(" \t ", kind: .enter(newMember: newMember)))
            XCTAssertTrue(AirGroupPasswordPrompt.canJoin("secret", kind: .enter(newMember: newMember)))
            XCTAssertFalse(AirGroupPasswordPrompt.canJoin(String(repeating: "a", count: 33), kind: .enter(newMember: newMember)))
        }
    }

    /// KHANDAQ (redesign v2, C06): the question comes from below on the card of the app's questions, not as a system
    /// alert: its title, the secret base field, Join and Cancel.
    func testTheQuestionOfAnInvitation() throws {
        var joined: [String] = []
        let sheet = AirGroupPasswordPrompt.make(kind: .invitation) { joined.append($0) }
        sheet.loadViewIfNeeded()
        XCTAssertEqual(sheet.modalPresentationStyle, .pageSheet)
        XCTAssertEqual(sheet.view.accessibilityIdentifier, "air.groupPassword.sheet")
        XCTAssertEqual(sheet.titleText, "Join with a password")
        XCTAssertNil(sheet.messageText)
        XCTAssertTrue(labels(in: sheet.view).contains {
            $0.text == "Join with a password" && $0.accessibilityTraits & UIAccessibilityTraitHeader != 0
        })
        XCTAssertEqual(sheet.joinButton.accessibilityLabel, "Join")
        XCTAssertTrue(sheet.joinButton.isEnabled)
        XCTAssertEqual(sheet.cancelButton.accessibilityLabel, "Cancel")

        let field = sheet.line.field
        XCTAssertTrue(field.isSecureTextEntry)
        XCTAssertEqual(field.attributedPlaceholder?.string, "If the founder set one")
        XCTAssertEqual(field.accessibilityLabel, "Group password")
        XCTAssertEqual(field.accessibilityIdentifier, "air.groupPassword.field")
        XCTAssertEqual(field.returnKeyType, .join)
        XCTAssertTrue(field.isDescendant(of: sheet.view))
        XCTAssertEqual(joined, [])
    }

    /// Rule 6: Enter password in a group this device synced says first that it is joined again as a new member.
    func testEnterPasswordSaysANewMemberWhereTheGroupSynced() throws {
        let fresh = AirGroupPasswordPrompt.make(kind: .enter(newMember: false)) { _ in }
        fresh.loadViewIfNeeded()
        XCTAssertEqual(fresh.titleText, "Enter password")
        XCTAssertNil(fresh.messageText)
        XCTAssertFalse(fresh.joinButton.isEnabled, "Join is on with an empty field")

        let rejoin = AirGroupPasswordPrompt.make(kind: .enter(newMember: true)) { _ in }
        rejoin.loadViewIfNeeded()
        let words = "You join the group again as a new member: its history stays on this device, your role in it does not."
        XCTAssertEqual(rejoin.messageText, words)
        XCTAssertTrue(labels(in: rejoin.view).contains { $0.text == words && !$0.isHidden })
    }

    /// The field refuses a keystroke past 32 bytes and turns Join on as it fills.
    func testTheFieldRefusesTheKeystrokePast32BytesAndTurnsJoinOn() throws {
        let sheet = AirGroupPasswordPrompt.make(kind: .enter(newMember: false)) { _ in }
        sheet.loadViewIfNeeded()
        let field = sheet.line.field
        let delegate = try XCTUnwrap(field.delegate)
        let join = sheet.joinButton

        field.text = String(repeating: "a", count: 31)
        XCTAssertEqual(delegate.textField?(field, shouldChangeCharactersIn: NSRange(location: 31, length: 0),
                                           replacementString: "b"), true)
        field.text = String(repeating: "a", count: 32)
        XCTAssertEqual(delegate.textField?(field, shouldChangeCharactersIn: NSRange(location: 32, length: 0),
                                           replacementString: "b"), false)
        XCTAssertEqual(delegate.textField?(field, shouldChangeCharactersIn: NSRange(location: 32, length: 0),
                                           replacementString: " "), true, "white space at the end does not count")

        field.text = "secret"
        field.sendActions(for: .editingChanged)
        XCTAssertTrue(join.isEnabled)
        field.text = "  "
        field.sendActions(for: .editingChanged)
        XCTAssertFalse(join.isEnabled)
    }

    /// Join hands over what was typed, once; Return does what Join does while Join is on, and nothing while it is off.
    func testJoinHandsOverWhatWasTypedOnce() throws {
        var joined: [String] = []
        let sheet = AirGroupPasswordPrompt.make(kind: .enter(newMember: false)) { joined.append($0) }
        sheet.loadViewIfNeeded()
        let field = sheet.line.field
        XCTAssertEqual(field.delegate?.textFieldShouldReturn?(field), false)
        XCTAssertEqual(joined, [], "Return while Join is off")

        field.text = "secret"
        field.sendActions(for: .editingChanged)
        _ = field.delegate?.textFieldShouldReturn?(field)
        sheet.joinButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(joined, ["secret"])
    }

    /// Rules 4 and 6: the refusal for the password offers Enter password only where objcTox offers it, from below on
    /// the card of the app's questions, with Cancel.
    func testTheRefusalOffersEnterPasswordWhereObjcToxDoes() throws {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupChatIdHex = String(repeating: "C", count: 64)
        let groups = OfferingGroups()

        XCTAssertNil(AirGroupPasswordEntry.refusal(message: "Invalid group password.", chat: chat, submanagerGroups: groups))
        groups.offers = true
        let card = try XCTUnwrap(AirGroupPasswordEntry.refusal(message: "Invalid group password.", chat: chat,
                                                               submanagerGroups: groups))
        card.loadViewIfNeeded()
        XCTAssertTrue(labels(in: card.view).contains {
            $0.text == "Invalid group password." && $0.accessibilityTraits & UIAccessibilityTraitHeader != 0
        })
        XCTAssertEqual(card.verbButton.accessibilityLabel, "Enter password")
        XCTAssertEqual(card.cancelButton.accessibilityLabel, "Cancel")
    }

    /// Rule 9.4: the inviter by name while they are a contact, a member otherwise; nothing while no join waits.
    func testTheLineAsksTheInviterOrAMember() {
        XCTAssertNil(AirGroupPasswordJoinLine.text(inviterKey: nil, contactName: "Amina"))
        XCTAssertEqual(AirGroupPasswordJoinLine.text(inviterKey: "", contactName: nil),
                       "If the group does not open, ask a member to invite you again.")
        XCTAssertEqual(AirGroupPasswordJoinLine.text(inviterKey: String(repeating: "A", count: 64), contactName: nil),
                       "If the group does not open, ask a member to invite you again.")
        XCTAssertEqual(AirGroupPasswordJoinLine.text(inviterKey: String(repeating: "A", count: 64), contactName: "Amina"),
                       "If the group does not open, ask \u{2068}Amina\u{2069} to invite you again.")
    }
}

private func labels(in view: UIView) -> [UILabel] {
    return allViews(in: view).compactMap { $0 as? UILabel }
}

private func allViews(in view: UIView) -> [UIView] {
    return [view] + view.subviews.flatMap { allViews(in: $0) }
}

private final class OfferingGroups: OCTSubmanagerGroupsMock {
    var offers = false

    override func groupOffersPasswordEntry(for chat: OCTChat!) -> Bool {
        return offers
    }
}
