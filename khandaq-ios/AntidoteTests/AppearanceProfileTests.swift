// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, design/DESIGN.md "One appearance document"): the theme belongs to the profile. Two profiles on
/// one phone keep two; a profile from before takes what the phone showed; a new one takes nothing of it; the sign-in
/// follows the system; what a newer version wrote stays. The profiles here are their stored text, as ProfileSettings
/// keeps it.
final class AppearanceProfileTests: XCTestCase {

    override func tearDown() {
        ThemeAppearance.closeProfile()
        super.tearDown()
    }

    func testEachProfileKeepsAThemeOfItsOwn() {
        var first: String?
        var second: String?
        ThemeAppearance.startNewProfile { first = $0 }
        ThemeAppearance.startNewProfile { second = $0 }

        ThemeAppearance.openProfile(stored: first, before: .dark) { first = $0 }
        XCTAssertEqual(ThemeAppearance.preference, .system, "a new profile takes nothing of what the phone showed")
        XCTAssertTrue(ThemeAppearance.choose(.dark))
        ThemeAppearance.openProfile(stored: second, before: .dark) { second = $0 }
        XCTAssertEqual(ThemeAppearance.preference, .system)
        XCTAssertTrue(ThemeAppearance.choose(.light))

        ThemeAppearance.openProfile(stored: first, before: .system) { first = $0 }
        XCTAssertEqual(ThemeAppearance.preference, .dark)
        ThemeAppearance.openProfile(stored: second, before: .system) { second = $0 }
        XCTAssertEqual(ThemeAppearance.preference, .light)
        XCTAssertEqual(AppearanceDocument(json: first ?? "")?.mode, .dark)
        XCTAssertEqual(AppearanceDocument(json: second ?? "")?.mode, .light)
    }

    func testAProfileFromBeforeTakesWhatThePhoneShowedAndKeepsIt() throws {
        var stored: String?
        ThemeAppearance.openProfile(stored: nil, before: .dark) { stored = $0 }
        XCTAssertEqual(ThemeAppearance.preference, .dark)
        let document = try XCTUnwrap(AppearanceDocument(json: stored ?? ""))
        XCTAssertEqual(document.object["format"] as? String, "khandaq-appearance")
        XCTAssertEqual(document.object["version"] as? Int, 1)
        XCTAssertEqual(document.mode, .dark)

        // A text that is no appearance reads as a profile from before.
        ThemeAppearance.openProfile(stored: "[\"dark\"]", before: .light) { stored = $0 }
        XCTAssertEqual(ThemeAppearance.preference, .light)
    }

    func testTheSignInFollowsTheSystemAndAChoiceThenStaysOutOfTheProfile() {
        var saves = 0
        var stored: String?
        ThemeAppearance.startNewProfile { stored = $0 }
        ThemeAppearance.openProfile(stored: stored, before: .system) { stored = $0; saves += 1 }
        XCTAssertTrue(ThemeAppearance.choose(.dark))
        XCTAssertFalse(ThemeAppearance.choose(.dark), "the mode in force is no change")
        XCTAssertEqual(saves, 1)

        ThemeAppearance.closeProfile()
        XCTAssertEqual(ThemeAppearance.preference, .system)
        XCTAssertTrue(ThemeAppearance.choose(.light))
        XCTAssertEqual(saves, 1, "no profile is open to keep it")
        XCTAssertEqual(AppearanceDocument(json: stored ?? "")?.mode, .dark)
    }

    func testWhatANewerVersionWroteIsKept() throws {
        let newer = "{\"format\": \"khandaq-appearance\", \"version\": 3, \"mode\": \"dusk\", \"theme\": \"sand\", "
            + "\"chats\": {\"0A1B\": {\"kind\": \"solid\"}}}"
        var saved: String?
        ThemeAppearance.openProfile(stored: newer, before: .dark) { saved = $0 }
        XCTAssertEqual(ThemeAppearance.preference, .system, "a mode not known here reads as the system's")
        XCTAssertNil(saved, "opening writes nothing back")
        XCTAssertFalse(ThemeAppearance.choose(.system))

        XCTAssertTrue(ThemeAppearance.choose(.dark))
        let document = try XCTUnwrap(AppearanceDocument(json: saved ?? ""))
        XCTAssertEqual(document.mode, .dark)
        XCTAssertEqual(document.object["version"] as? Int, 3)
        XCTAssertEqual(document.object["theme"] as? String, "sand")
        let chat = (document.object["chats"] as? [String: Any])?["0A1B"] as? [String: Any]
        XCTAssertEqual(chat?["kind"] as? String, "solid")

        var unknown = try XCTUnwrap(AppearanceDocument(json: newer))
        unknown.mode = .system
        XCTAssertEqual(unknown.object["mode"] as? String, "dusk", "a value is written only when it reads differently")
    }

    func testProfileSettingsKeepTheAppearance() {
        let settings = ProfileSettings()
        XCTAssertNil(settings.appearance)
        settings.appearance = AppearanceDocument().json
        settings.lockTimeout = .Minute1
        let again = roundTrip(settings)
        XCTAssertEqual(again.appearance, settings.appearance)
        XCTAssertEqual(again.lockTimeout, .Minute1)

        // The settings of a profile from before hold none.
        let before = ProfileSettings()
        before.appearance = nil
        XCTAssertNil(roundTrip(before).appearance)
    }

    /// Written and read as OCTSubmanagerObjects.saveProfileSettings and getProfileSettings do.
    private func roundTrip(_ settings: ProfileSettings) -> ProfileSettings {
        let data = NSMutableData()
        let archiver = NSKeyedArchiver(forWritingWith: data)
        settings.encode(with: archiver)
        archiver.finishEncoding()
        let unarchiver = NSKeyedUnarchiver(forReadingWith: data as Data)
        let read = ProfileSettings(coder: unarchiver)
        unarchiver.finishDecoding()
        return read
    }
}
