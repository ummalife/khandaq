// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 The sound sets of docs/SOUNDS.md, rule 9: each set's files, Drops by the names of version 1, an unknown id as Drops,
 the choice stored under its key, and the list that picks a set and plays its notification. Nothing is played aloud:
 the list plays through a player that only takes notes.
 */
final class SoundSetTests: XCTestCase {
    private static let setKey = "user-info/sound-set"
    private var storedSet: Any?
    private var window: UIWindow?

    override func setUp() {
        super.setUp()
        storedSet = UserDefaults.standard.object(forKey: SoundSetTests.setKey)
        UserDefaults.standard.removeObject(forKey: SoundSetTests.setKey)
    }

    override func tearDown() {
        window?.isHidden = true
        window = nil
        UserDefaults.standard.set(storedSet, forKey: SoundSetTests.setKey)
        super.tearDown()
    }

    // MARK: The sets and their files

    func testTheSetsAreListedInTheOrderOfTheContract() {
        XCTAssertEqual(SoundSet.allCases.map { $0.rawValue }, ["drops", "clicks", "wood", "paper", "bubbles"])
    }

    func testDropsKeepsTheNamesOfVersionOne() {
        XCTAssertEqual(KhandaqSound.messageIn.resourceName(in: .drops), "khandaq_message_in")
        XCTAssertEqual(KhandaqSound.messageOut.resourceName(in: .drops), "khandaq_message_out")
        XCTAssertEqual(KhandaqSound.notification.resourceName(in: .drops), "khandaq_notification")
        XCTAssertEqual(KhandaqSound.notification.fileName(in: .drops), KhandaqSound.notification.fileName)
    }

    func testEachSetGivesItsThreeFiles() {
        for set in SoundSet.allCases where set != .drops {
            XCTAssertEqual(KhandaqSound.messageIn.resourceName(in: set), "khandaq_\(set.rawValue)_message_in")
            XCTAssertEqual(KhandaqSound.messageOut.resourceName(in: set), "khandaq_\(set.rawValue)_message_out")
            XCTAssertEqual(KhandaqSound.notification.resourceName(in: set), "khandaq_\(set.rawValue)_notification")
            XCTAssertEqual(KhandaqSound.notification.fileName(in: set), "khandaq_\(set.rawValue)_notification.caf")
        }
    }

    func testTheCallSoundsAreTheSameInEverySet() {
        for set in SoundSet.allCases {
            for sound in KhandaqSound.allCases where !sound.isChatSound {
                XCTAssertEqual(sound.resourceName(in: set), sound.rawValue, "\(sound) in \(set)")
            }
        }
    }

    func testEverySetsFilesAreInTheApp() {
        for set in SoundSet.allCases {
            for sound in [KhandaqSound.messageIn, .messageOut, .notification] {
                let name = sound.resourceName(in: set)
                XCTAssertNotNil(Bundle.main.url(forResource: name, withExtension: KhandaqSound.fileExtension), name)
            }
        }
    }

    func testAnUnknownOrEmptyIdCountsAsDrops() {
        XCTAssertEqual(SoundSet(id: nil), .drops)
        XCTAssertEqual(SoundSet(id: ""), .drops)
        XCTAssertEqual(SoundSet(id: "glass"), .drops, "a set a newer version added")
        XCTAssertEqual(SoundSet(id: "Wood"), .drops, "ids are lower case")
        for set in SoundSet.allCases {
            XCTAssertEqual(SoundSet(id: set.rawValue), set)
        }
    }

    // MARK: The decision names the set's file

    private func decision(_ event: ChatSoundEvent, set: SoundSet, _ change: (inout ChatSoundFacts) -> Void = { _ in }) -> ChatSoundDecision {
        var facts = ChatSoundFacts(event: event)
        facts.soundSet = set
        change(&facts)
        return ChatSoundPolicy.decision(for: facts)
    }

    func testTheSetGivesAllThreeChatSounds() {
        XCTAssertEqual(decision(.message, set: .wood) { $0.chatIsOpen = true }.resourceName, "khandaq_wood_message_in")
        XCTAssertEqual(decision(.message, set: .wood).resourceName, "khandaq_wood_notification")
        XCTAssertEqual(decision(.message, set: .wood).fileName, "khandaq_wood_notification.caf")
        XCTAssertEqual(decision(.sent, set: .wood).resourceName, "khandaq_wood_message_out")
        XCTAssertEqual(decision(.message, set: .drops).fileName, "khandaq_notification.caf")
    }

    func testTheSetDecidesTheFileNotWhetherOnePlays() {
        XCTAssertNil(decision(.message, set: .paper) { $0.isOwn = true }.sound)
        XCTAssertNil(decision(.message, set: .paper) { $0.isOwn = true }.fileName)
        XCTAssertNil(decision(.reaction, set: .paper).fileName)
        XCTAssertNil(decision(.sent, set: .bubbles) { $0.chatSoundsEnabled = false }.fileName)
    }

    // MARK: The setting

    func testTheSetIsStoredUnderItsKeyAndIsDropsUntilPicked() {
        XCTAssertEqual(UserDefaultsManager().soundSet, .drops)
        UserDefaultsManager().soundSet = .paper
        XCTAssertEqual(UserDefaults.standard.string(forKey: SoundSetTests.setKey), "paper")
        XCTAssertEqual(UserDefaultsManager().soundSet, .paper)
        UserDefaults.standard.set("glass", forKey: SoundSetTests.setKey)
        XCTAssertEqual(UserDefaultsManager().soundSet, .drops)
    }

    // MARK: The list

    func testTheListMarksTheChosenSetAndATapPicksStoresAndPlaysIt() {
        UserDefaultsManager().soundSet = .wood
        let player = NotingPlayer()
        let list = AirSoundChoiceController.soundSetList(player: player)
        host(list)
        XCTAssertEqual(list.choices.map { $0.id }, SoundSet.allCases.map { $0.rawValue })
        XCTAssertEqual(list.choices.map { $0.title }, SoundSet.allCases.map { $0.localizedName })
        XCTAssertTrue(list.isMarked("wood"))
        XCTAssertFalse(list.isMarked("drops"))

        list.pick("bubbles")
        XCTAssertEqual(UserDefaultsManager().soundSet, .bubbles)
        XCTAssertTrue(list.isMarked("bubbles"))
        XCTAssertFalse(list.isMarked("wood"))
        XCTAssertEqual(player.previews, [.bubbles])

        // The chosen set plays again.
        list.pick("bubbles")
        XCTAssertEqual(player.previews, [.bubbles, .bubbles])
    }

    func testAPreviewPlaysEvenWithSoundsInChatOff() {
        let key = "user-info/chat-sounds"
        let stored = UserDefaults.standard.object(forKey: key)
        defer {
            UserDefaults.standard.set(stored, forKey: key)
        }
        UserDefaultsManager().chatSoundsEnabled = false
        let player = NotingPlayer()
        let list = AirSoundChoiceController.soundSetList(player: player)
        host(list)
        list.pick("clicks")
        XCTAssertEqual(player.previews, [.clicks])
    }

    func testLeavingTheListStopsAPreviewThatStillPlays() {
        let player = NotingPlayer()
        let list = AirSoundChoiceController.soundSetList(player: player)
        host(list)
        list.pick("paper")
        XCTAssertEqual(player.stops, 0)
        list.beginAppearanceTransition(false, animated: false)
        list.endAppearanceTransition()
        XCTAssertEqual(player.stops, 1)
    }

    func testTheSoundsScreenNamesTheChosenSet() {
        UserDefaultsManager().soundSet = .paper
        let screen = AirSoundsController()
        host(screen)
        XCTAssertEqual(screen.soundSetRow.valueLabel.text, SoundSet.paper.localizedName)
        XCTAssertEqual(screen.soundSetRow.titleLabel.text, String(localized: "air_settings_sound_set"))
        // KHANDAQ (redesign v2, C11 `sounds`): Sounds in chat stands on a card of its own, its line under it.
        func rows(_ view: UIView) -> [UIView] {
            return view.subviews.flatMap { [$0] + rows($0) }
        }
        let chatSounds = rows(screen.view).compactMap { $0 as? AirSettingRow }
            .first { $0.accessorySwitch?.accessibilityIdentifier == "settings.chat-sounds" }
        XCTAssertNotNil(chatSounds)
        XCTAssertFalse(chatSounds?.superview === screen.soundSetRow.superview, "Sounds in chat shares the card of the set")
    }

    func testTheWordsAreTranslated() {
        assertTranslated(["air_settings_sounds", "air_settings_sound_set", "air_settings_sound_set_note",
                          "sound_set_drops", "sound_set_clicks", "sound_set_wood", "sound_set_paper", "sound_set_bubbles"])
    }

    // MARK: Helpers

    private func host(_ controller: UIViewController) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 640))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        self.window = window
    }
}

/// Takes notes of what a list would play, and plays nothing.
final class NotingPlayer: SoundPreviewing {
    private(set) var previews: [SoundSet] = []
    private(set) var stops = 0

    func preview(_ set: SoundSet) {
        previews.append(set)
    }

    func stopPreview() {
        stops += 1
    }
}
