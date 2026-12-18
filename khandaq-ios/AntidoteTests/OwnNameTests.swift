// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (names, docs/NAMES.md §3): an own name goes through validate_own_name on every path that sets it. objcTox
 refuses one that breaks a rule (the profile's name, your name in a group, an alias) and keeps a valid one normalized;
 the screens keep Save off and say what is wrong; a name kept from before the rules is never changed silently, and its
 editor opens on it cleaned with the words of the broken rule. objcTox and Realm objects are of the app's copy of their
 classes (OwnCaptionOrderTests says why).
 */
final class OwnNameTests: XCTestCase {
    private var bed: GroupTestBed?

    override func setUp() {
        super.setUp()
        OwnNameCheck.install()
    }

    override func tearDown() {
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    // MARK: - objcTox

    func testObjcToxRefusesAnOwnNameThatBreaksARuleAndKeepsAValidOneNormalized() throws {
        let bed = try GroupTestBed(peerName: "AZ iOS")
        self.bed = bed
        let impl = try GroupTestBed.appClass("OCTSubmanagerUserImpl", as: NSObject.Type.self).init()
        impl.setValue(bed.profile, forKey: "dataSource")
        let user = impl as AnyObject as! OCTSubmanagerUser

        for refused in ["<b>Isa</b>", "Ad\u{202E}min", "007", "Isa-007", "-Isa", "Иса  Иса"] {
            XCTAssertThrowsError(try user.setUserName(refused), "objcTox kept \(refused.debugDescription)") { error in
                XCTAssertEqual((error as NSError).domain, kOCTManagerErrorDomain)
                XCTAssertEqual((error as NSError).code, OCTOwnNameError.refused.rawValue)
            }
        }
        XCTAssertNoThrow(try user.setUserName("  Амина "))
        XCTAssertEqual(bed.tox.userName(), "Амина")
        // KHANDAQ (names, 01.12.2026): digits, and a hyphen or an apostrophe between two letters, in the ASCII form.
        XCTAssertNoThrow(try user.setUserName("Umm\u{2010}Ali O\u{2019}Brien 92"))
        XCTAssertEqual(bed.tox.userName(), "Umm-Ali O'Brien 92")

        XCTAssertThrowsError(try bed.groups.setGroupSelfPeerName("Isa\u{200B}", for: bed.chat))
        XCTAssertNoThrow(try bed.groups.setGroupSelfPeerName(" Иса ", for: bed.chat))
        XCTAssertEqual(try bed.tox.groupSelfName(forGroupNumber: bed.group), "Иса")
    }

    func testAnAliasThatBreaksARuleIsNotKept() throws {
        let bed = try GroupTestBed(peerName: "AZ iOS")
        self.bed = bed
        let impl = try GroupTestBed.appClass("OCTSubmanagerObjectsImpl", as: NSObject.Type.self).init()
        impl.setValue(bed.profile, forKey: "dataSource")
        let objects = impl as AnyObject as! OCTSubmanagerObjects
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.uniqueIdentifier = "alias-friend"
        friend.publicKey = String(repeating: "B1B2", count: 16)
        friend.name = "Bilal"
        friend.nickname = "Bilal"
        bed.realmManager.add(friend)
        let alias = { (friend as NSObject).value(forKey: "nickname") as? String }

        objects.change(friend, nickname: "<script>")
        XCTAssertEqual(alias(), "Bilal", "an alias with markup was kept")
        objects.change(friend, nickname: " Билал ")
        XCTAssertEqual(alias(), "Билал")
        objects.change(friend, nickname: "")
        XCTAssertEqual(alias(), "Bilal", "an empty alias gives the contact's own name back")
    }

    // MARK: - The screens

    func testFirstLaunchGoesOnOnlyWithANameThatBreaksNoRuleAndNormalized() {
        let page = AirFirstNameController(name: "Isa -007")
        var taken: [String] = []
        page.onNext = { name, _ in
            taken.append(name)
        }
        page.loadViewIfNeeded()

        XCTAssertFalse(page.mainButton.isEnabled, "Next takes a name with a hyphen before a digit")
        page.mainTapped()
        XCTAssertEqual(taken, [])

        page.nameField.text = "  Иса "
        page.nameField.onChange?()
        XCTAssertTrue(page.mainButton.isEnabled)
        page.mainTapped()
        XCTAssertEqual(taken, ["Иса"])

        page.nameField.text = "Isa 007"
        page.nameField.onChange?()
        XCTAssertTrue(page.mainButton.isEnabled, "Next refuses a name with digits")
    }

    func testTheAliasEditorGivesOnlyAValidChangedName() throws {
        var given: [String] = []
        let editor = TextEditController(theme: ThemeAppearance.resolvedTheme(), title: "Nickname", defaultValue: "Bilal", validatesName: true,
                                        changeTextHandler: { given.append($0) }, userFinishedEditing: {})
        editor.loadViewIfNeeded()
        // KHANDAQ (redesign v2, C08 rename): the kit's field page, the field inside the page's column.
        func all(_ view: UIView) -> [UIView] {
            return view.subviews.flatMap { [$0] + all($0) }
        }
        let field = try XCTUnwrap(all(editor.view).compactMap { $0 as? UITextField }.first)
        XCTAssertEqual(field.accessibilityIdentifier, "text.edit.field")
        XCTAssertTrue(field.superview is AirLineField, "the field is not the kit's")
        XCTAssertTrue(field.delegate is AirLineField, "the kit's field lost its delegate")

        field.text = "<b>Bilal</b>"
        field.sendActions(for: .editingChanged)
        XCTAssertEqual(editor.navigationItem.rightBarButtonItem?.isEnabled, false)
        editor.donePressed()
        XCTAssertEqual(given, [], "an alias with markup was given")

        field.text = "Bilal"
        editor.donePressed()
        XCTAssertEqual(given, [], "the alias it opened with was given again")

        field.text = " Билал "
        field.sendActions(for: .editingChanged)
        XCTAssertEqual(editor.navigationItem.rightBarButtonItem?.isEnabled, true)
        editor.donePressed()
        XCTAssertEqual(given, ["Билал"])
    }

    func testYourNameInAGroupIsSavedOnlyWhenItBreaksNoRule() throws {
        let bed = try GroupTestBed(peerName: "AZ iOS")
        self.bed = bed
        let editor = AirGroupFieldController(kind: .selfName, value: "Isa 007!", chat: bed.chat, submanagerGroups: bed.groups)
        editor.loadViewIfNeeded()
        let save = try XCTUnwrap(view(in: editor.view, id: "air.group.field.save") as? UIControl)
        let input = try XCTUnwrap(view(in: editor.view, id: "air.group.field.input") as? UITextField)
        let line = try XCTUnwrap(input.superview as? AirLineField)

        XCTAssertFalse(save.isEnabled, "Save is on for a name kept from before the rules")
        let note = try XCTUnwrap(view(in: editor.view, id: "air.field.note") as? UILabel)
        XCTAssertEqual(note.text, OwnNameCheck.words(of: OwnNameCheck.verdict("Isa 007!")))

        line.text = "Иса"
        line.onChange?()
        XCTAssertTrue(save.isEnabled)
    }

    // MARK: - A name from before the rules

    func testANameFromBeforeTheRulesIsFoundAndItsEditorOpensOnItCleaned() throws {
        XCTAssertEqual(OwnNameLegacy.firstBroken(profileName: "Isa<3", groupNames: []), .profile(raw: "Isa<3"))
        XCTAssertEqual(OwnNameLegacy.firstBroken(profileName: "Isa", groupNames: [(chatId: "G1", name: "Иса"),
                                                                                  (chatId: "G2", name: "Ad\u{202E}min")]),
                       .group(chatId: "G2", raw: "Ad\u{202E}min"))
        XCTAssertNil(OwnNameLegacy.firstBroken(profileName: "Isa", groupNames: [(chatId: "G1", name: nil)]))
        XCTAssertNil(OwnNameLegacy.firstBroken(profileName: "", groupNames: []), "an empty name is not one to fix")
        // KHANDAQ (names, 01.12.2026): a name only contract v1 refused, for its digits or its hyphen, is an ordinary
        // name now: the band goes by itself.
        for plain in ["Isa 007", "Иса2", "Jean-Luc", "O'Brien", "O\u{2019}Brien"] {
            XCTAssertNil(OwnNameLegacy.firstBroken(profileName: plain, groupNames: [(chatId: "G1", name: plain)]), plain)
        }

        let old = "Isa-007"
        var saved: [String] = []
        let editor = AirOwnNameFixController(title: "Your name", oldName: old, suggestion: OwnNameLegacy.suggestion(for: .profile(raw: old)))
        editor.save = { saved.append($0) }
        editor.loadViewIfNeeded()

        let input = try XCTUnwrap(view(in: editor.view, id: "air.own.name.input") as? UITextField)
        XCTAssertEqual(input.text, KhandaqNames.sanitizeIncomingName(old))
        XCTAssertEqual(input.text, "Isa 007")
        let note = try XCTUnwrap(view(in: editor.view, id: "air.field.note") as? UILabel)
        XCTAssertEqual(note.text, OwnNameCheck.words(of: OwnNameCheck.verdict(old)), "the editor does not say what was wrong")
        XCTAssertEqual(saved, [], "the name changed before Save")

        let save = try XCTUnwrap(view(in: editor.view, id: "air.own.name.save") as? UIControl)
        XCTAssertTrue(save.isEnabled)
        save.sendActions(for: .touchUpInside)
        XCTAssertEqual(saved, [KhandaqNames.sanitizeIncomingName(old)])
    }

    func testAProfileWithoutANameTakesItsFoldersNameOnlyWhenThatLeavesAValidOne() {
        XCTAssertEqual(OwnNameCheck.implicitName(fromProfile: "Isa"), "Isa")
        XCTAssertEqual(OwnNameCheck.implicitName(fromProfile: "Isa_2026"), KhandaqNames.validateOwnName(
            KhandaqNames.sanitizeIncomingName("Isa_2026")).normalized)
        XCTAssertNil(OwnNameCheck.implicitName(fromProfile: "2026"))
        XCTAssertNil(OwnNameCheck.implicitName(fromProfile: ""))
        XCTAssertEqual(GroupJoinHelper.peerName(userName: nil, profileName: "Isa_2026"), "Isa 2026")
        XCTAssertEqual(GroupJoinHelper.peerName(userName: nil, profileName: "<<>>"), "Khandaq")
        XCTAssertEqual(GroupJoinHelper.peerName(userName: "Isa-007", profileName: "Bilal"), "Isa-007",
                       "a Tox name from before the rules is announced as it is (§3.5), never changed silently")
    }

    private func view(in root: UIView, id: String) -> UIView? {
        if root.accessibilityIdentifier == id {
            return root
        }
        for child in root.subviews {
            if let found = view(in: child, id: id) {
                return found
            }
        }
        return nil
    }
}
