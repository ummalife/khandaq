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

    func testTheTextSettingsBelongToTheProfileAndKeepWhatANewerVersionWrote() throws {
        // KHANDAQ (task 16, stage 4): the message size, Heavier and the line spacing are `type` of the document.
        var first: String?
        var second: String?
        ThemeAppearance.openProfile(stored: nil, before: .system) { first = $0 }
        XCTAssertEqual(ThemeAppearance.text, AppearanceText(), "the defaults draw what the app drew before")
        ThemeAppearance.chooseText(AppearanceText(messageSize: 1.25, heavier: true, spacing: .relaxed), announce: false)
        ThemeAppearance.closeProfile()
        XCTAssertEqual(ThemeAppearance.text, AppearanceText(), "the sign-in shows no profile's text settings")
        ThemeAppearance.openProfile(stored: nil, before: .system) { second = $0 }
        ThemeAppearance.chooseText(AppearanceText(messageSize: 0.875, heavier: false, spacing: .compact), announce: false)
        ThemeAppearance.closeProfile()

        ThemeAppearance.openProfile(stored: first, before: .system) { _ in }
        XCTAssertEqual(ThemeAppearance.text, AppearanceText(messageSize: 1.25, heavier: true, spacing: .relaxed))
        ThemeAppearance.closeProfile()
        ThemeAppearance.openProfile(stored: second, before: .system) { _ in }
        XCTAssertEqual(ThemeAppearance.text.messageSize, 0.875)
        XCTAssertEqual(ThemeAppearance.text.spacing, .compact)

        // A newer version's keys of `type` stay; its unknown values read as the defaults and stay stored.
        let newer = #"{"format":"khandaq-appearance","version":3,"type":{"message":1.12,"weight":"black","#
            + #""spacing":"airy","families":{"latin":"plex"},"interface":1.1}}"#
        var document = try XCTUnwrap(AppearanceDocument(json: newer))
        // The interface size is read since this version has one (task 16, 05.12.2026).
        XCTAssertEqual(document.text, AppearanceText(messageSize: 1.125, interfaceSize: 1.1, heavier: false, spacing: .normal))
        var text = document.text
        text.heavier = true
        document.text = text
        let type = try XCTUnwrap(document.object["type"] as? [String: Any])
        XCTAssertEqual(type["weight"] as? String, "heavier")
        XCTAssertEqual(type["spacing"] as? String, "airy", "a value not chosen again stays as a newer version wrote it")
        XCTAssertEqual(type["interface"] as? Double, 1.1)
        XCTAssertNotNil(type["families"])
    }

    func testTheFacesPerScriptBelongToTheProfileAndKeepWhatANewerVersionWrote() throws {
        // KHANDAQ (task 16, stage 4): `type.families` holds the face of Latin and Cyrillic and that of Arabic.
        var stored: String?
        ThemeAppearance.openProfile(stored: nil, before: .system) { stored = $0 }
        XCTAssertEqual(ThemeAppearance.text.latin, "plex")
        XCTAssertEqual(ThemeAppearance.text.arabic, "plex")
        ThemeAppearance.chooseText(AppearanceText(latin: "system", arabic: "naskh"), announce: false)
        ThemeAppearance.closeProfile()
        XCTAssertEqual(ThemeAppearance.text, AppearanceText(), "the sign-in shows no profile's faces")
        ThemeAppearance.openProfile(stored: stored, before: .system) { _ in }
        XCTAssertEqual(ThemeAppearance.text, AppearanceText(latin: "system", arabic: "naskh"))
        ThemeAppearance.closeProfile()

        // A face not known here reads as Plex and stays stored; the families of a newer version stay.
        let newer = #"{"format":"khandaq-appearance","version":3,"type":{"families":{"latin":"serif","arabic":"naskh","#
            + #""cjk":"noto"}}}"#
        var document = try XCTUnwrap(AppearanceDocument(json: newer))
        XCTAssertEqual(document.text.latin, "plex")
        XCTAssertEqual(document.text.arabic, "naskh")
        var text = document.text
        text.arabic = "system"
        document.text = text
        let type = try XCTUnwrap(document.object["type"] as? [String: Any])
        let families = try XCTUnwrap(type["families"] as? [String: Any])
        XCTAssertEqual(families["arabic"] as? String, "system")
        XCTAssertEqual(families["latin"] as? String, "serif", "a face not chosen again stays as a newer version wrote it")
        XCTAssertEqual(families["cjk"] as? String, "noto")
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
