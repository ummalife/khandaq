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

    func testTheQuestionOfAnInvitation() throws {
        var joined: [String] = []
        let alert = AirGroupPasswordPrompt.make(kind: .invitation) { joined.append($0) }
        XCTAssertEqual(alert.title, "Join with a password")
        XCTAssertNil(alert.message)
        XCTAssertEqual(alert.actions.map { $0.title ?? "" }, ["Cancel", "Join"])
        XCTAssertEqual(alert.preferredAction?.title, "Join")
        XCTAssertTrue(try XCTUnwrap(alert.preferredAction).isEnabled)

        let field = try XCTUnwrap(alert.textFields?.first)
        XCTAssertTrue(field.isSecureTextEntry)
        XCTAssertEqual(field.placeholder, "If the founder set one")
        XCTAssertEqual(field.accessibilityLabel, "Group password")
    }

    /// Rule 6: Enter password in a group this device synced says first that it is joined again as a new member.
    func testEnterPasswordSaysANewMemberWhereTheGroupSynced() throws {
        let fresh = AirGroupPasswordPrompt.make(kind: .enter(newMember: false)) { _ in }
        XCTAssertEqual(fresh.title, "Enter password")
        XCTAssertNil(fresh.message)
        XCTAssertFalse(try XCTUnwrap(fresh.preferredAction).isEnabled, "Join is on with an empty field")

        let rejoin = AirGroupPasswordPrompt.make(kind: .enter(newMember: true)) { _ in }
        XCTAssertEqual(rejoin.message,
                       "You join the group again as a new member: its history stays on this device, your role in it does not.")
    }

    /// The field refuses a keystroke past 32 bytes and turns Join on as it fills.
    func testTheFieldRefusesTheKeystrokePast32BytesAndTurnsJoinOn() throws {
        let alert = AirGroupPasswordPrompt.make(kind: .enter(newMember: false)) { _ in }
        let field = try XCTUnwrap(alert.textFields?.first)
        let delegate = try XCTUnwrap(field.delegate)
        let join = try XCTUnwrap(alert.preferredAction)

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

    /// Rules 4 and 6: the refusal for the password offers Enter password only where objcTox offers it.
    func testTheRefusalOffersEnterPasswordWhereObjcToxDoes() throws {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupChatIdHex = String(repeating: "C", count: 64)
        let groups = OfferingGroups()

        XCTAssertNil(AirGroupPasswordEntry.refusal(message: "Invalid group password.", chat: chat, submanagerGroups: groups))
        groups.offers = true
        let alert = try XCTUnwrap(AirGroupPasswordEntry.refusal(message: "Invalid group password.", chat: chat,
                                                                submanagerGroups: groups))
        XCTAssertEqual(alert.title, "Invalid group password.")
        XCTAssertEqual(alert.actions.map { $0.title ?? "" }, ["Enter password", "OK"])
        XCTAssertEqual(alert.preferredAction?.title, "Enter password")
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

private final class OfferingGroups: OCTSubmanagerGroupsMock {
    var offers = false

    override func groupOffersPasswordEntry(for chat: OCTChat!) -> Bool {
        return offers
    }
}
