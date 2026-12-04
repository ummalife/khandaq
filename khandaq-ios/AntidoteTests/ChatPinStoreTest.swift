// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (inbox #110, 04.12.2026; design/DESIGN.md, Pinned messages): several pinned messages in a chat, as in Telegram.
 Cases 1 to 14 are the table every client passes; the pins stay on this device, and an earlier version still finds the
 latest pin where it kept its one pin.
 */
class ChatPinStoreTest: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var suiteName = ""
    private var defaults: UserDefaults!
    private let chatId = "chat-pins-test"

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
        suiteName = "ChatPinStoreTest-\(UUID().uuidString)"
        defaults = UserDefaults(suiteName: suiteName)
    }

    override func tearDown() {
        defaults.removePersistentDomain(forName: suiteName)
        defaults = nil
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The shared cases

    func testCase1PinInAnEmptyChatShowsItUnderTheOnePinTitle() {
        var pins = ChatPins()
        XCTAssertNil(pins.shownId)
        XCTAssertNil(pins.title)

        pins.pin("A")

        XCTAssertEqual(pins.ids, ["A"])
        XCTAssertEqual(pins.shownId, "A")
        XCTAssertEqual(pins.title, "Pinned Message")
    }

    func testCase2ASecondPinComesLastAndIsShown() {
        var pins = ChatPins(ids: ["A"])

        pins.pin("B")

        XCTAssertEqual(pins.ids, ["A", "B"])
        XCTAssertEqual(pins.shownId, "B")
        XCTAssertEqual(pins.title, "Pinned Message 2 of 2")
    }

    func testCase3ATapJumpsToTheShownPinAndMovesOnToTheOneBeforeIt() {
        var pins = ChatPins(ids: ["A", "B"])
        XCTAssertEqual(pins.shownId, "B", "the chat opens on the latest pin")

        XCTAssertEqual(pins.moveOn(), "B")
        XCTAssertEqual(pins.shownId, "A")
        XCTAssertEqual(pins.title, "Pinned Message 1 of 2")

        XCTAssertEqual(pins.moveOn(), "A")
        XCTAssertEqual(pins.shownId, "B", "after the earliest the plate shows the latest again")
        XCTAssertEqual(pins.title, "Pinned Message 2 of 2")
        XCTAssertEqual(pins.ids, ["A", "B"], "a tap unpins nothing")
    }

    func testCase4TheCrossUnpinsTheShownPinAndShowsTheOneBeforeIt() {
        var pins = ChatPins(ids: ["A", "B", "C"])
        XCTAssertEqual(pins.shownId, "C")

        pins.unpinShown()

        XCTAssertEqual(pins.ids, ["A", "B"])
        XCTAssertEqual(pins.shownId, "B")
        XCTAssertEqual(pins.title, "Pinned Message 2 of 2")
    }

    func testCase5TheCrossOnTheEarliestShowsTheLatest() {
        var pins = ChatPins(ids: ["A", "B", "C"])
        _ = pins.moveOn()
        _ = pins.moveOn()
        XCTAssertEqual(pins.shownId, "A")

        pins.unpinShown()

        XCTAssertEqual(pins.ids, ["B", "C"])
        XCTAssertEqual(pins.shownId, "C")
        XCTAssertEqual(pins.title, "Pinned Message 2 of 2")
    }

    func testCase6UnpinInTheMenuOfAnotherMessageKeepsTheShownPin() {
        var pins = ChatPins(ids: ["A", "B", "C"])
        _ = pins.moveOn()
        XCTAssertEqual(pins.shownId, "B")

        pins.unpin("C")

        XCTAssertEqual(pins.ids, ["A", "B"])
        XCTAssertEqual(pins.shownId, "B")
        XCTAssertEqual(pins.title, "Pinned Message 2 of 2")
    }

    func testCase7UnpinInTheMenuOfTheShownMessageShowsTheLatest() {
        var pins = ChatPins(ids: ["A", "B", "C"])
        _ = pins.moveOn()
        XCTAssertEqual(pins.shownId, "B")

        pins.unpin("B")

        XCTAssertEqual(pins.ids, ["A", "C"])
        XCTAssertEqual(pins.shownId, "C")
        XCTAssertEqual(pins.title, "Pinned Message 2 of 2")
    }

    func testCase8ADeletedMessageTakesItsPinWithIt() {
        var pins = ChatPins(ids: ["A", "B", "C"])

        pins.keep { $0 != "C" }

        XCTAssertEqual(pins.ids, ["A", "B"])
        XCTAssertEqual(pins.shownId, "B")
        XCTAssertEqual(pins.title, "Pinned Message 2 of 2")
    }

    func testCase9ASecondPinOfTheSameMessageChangesNothing() {
        var pins = ChatPins()
        pins.pin("A")
        pins.pin("A")
        XCTAssertEqual(pins.ids, ["A"])
        XCTAssertEqual(pins.title, "Pinned Message")

        var several = ChatPins(ids: ["A", "B"])
        _ = several.moveOn()
        several.pin("B")
        XCTAssertEqual(several.ids, ["A", "B"])
        XCTAssertEqual(several.shownId, "A", "the plate stays where it was")
    }

    func testCase10The101stPinTakesThePlaceOfTheEarliest() {
        let hundred = (1...100).map { "P\($0)" }
        var pins = ChatPins(ids: hundred)
        XCTAssertEqual(pins.ids.count, ChatPins.limit)

        pins.pin("X")

        XCTAssertEqual(pins.ids, Array(hundred.dropFirst()) + ["X"])
        XCTAssertEqual(pins.shownId, "X")
        XCTAssertEqual(pins.title, "Pinned Message 100 of 100")
    }

    func testCase11ThePinOfAnEarlierVersionBecomesTheList() {
        defaults.set("A", forKey: oldSlot)

        XCTAssertEqual(ChatPinStore.pins(forChat: chatId, in: defaults), ["A"])
        XCTAssertTrue(ChatPinStore.isPinned(messageId: "A", inChat: chatId, in: defaults))
    }

    func testCase12APinOfAnEarlierVersionAfterADowngradeJoinsAsTheLatest() {
        ChatPinStore.save(["A", "B"], forChat: chatId, in: defaults)
        XCTAssertEqual(defaults.string(forKey: oldSlot), "B")
        // An earlier version pins C: it knows one pin, and puts C in its place.
        defaults.set("C", forKey: oldSlot)

        XCTAssertEqual(ChatPinStore.pins(forChat: chatId, in: defaults), ["A", "B", "C"])
        var pins = ChatPins()
        pins.change(inChat: chatId, in: defaults) { _ in }
        XCTAssertEqual(pins.ids, ["A", "B", "C"])
        XCTAssertEqual(pins.shownId, "C")
        XCTAssertEqual(defaults.string(forKey: oldSlot), "C")
    }

    func testCase13TheOldSlotHoldsTheLatestPinAfterEveryChange() {
        var pins = ChatPins()
        let changes: [(String, (inout ChatPins) -> Void)] = [
            ("pin A", { $0.pin("A") }),
            ("pin B", { $0.pin("B") }),
            ("pin C", { $0.pin("C") }),
            ("tap", { _ = $0.moveOn() }),
            ("unpin C in the menu", { $0.unpin("C") }),
            ("pin D", { $0.pin("D") }),
            ("cross", { $0.unpinShown() }),
            ("delete B", { $0.keep { $0 != "B" } }),
            ("cross", { $0.unpinShown() }),
        ]
        for (name, change) in changes {
            pins.change(inChat: chatId, in: defaults, change)
            XCTAssertEqual(ChatPinStore.pins(forChat: chatId, in: defaults), pins.ids, "after \(name)")
            XCTAssertEqual(defaults.string(forKey: oldSlot), pins.ids.last, "after \(name)")
        }
        XCTAssertTrue(pins.isEmpty)
    }

    func testCase14TheLastPinUnpinnedLeavesNoPlateAndAnEmptyOldSlot() {
        var pins = ChatPins()
        pins.change(inChat: chatId, in: defaults) { $0.pin("A") }
        XCTAssertEqual(defaults.string(forKey: oldSlot), "A")

        pins.change(inChat: chatId, in: defaults) { $0.unpinShown() }

        XCTAssertNil(pins.shownId)
        XCTAssertNil(pins.title)
        XCTAssertNil(defaults.object(forKey: oldSlot))
        XCTAssertEqual(ChatPinStore.pins(forChat: chatId, in: defaults), [])

        pins.change(inChat: chatId, in: defaults) { $0.pin("B") }
        pins.change(inChat: chatId, in: defaults) { $0.unpin("B") }
        XCTAssertNil(pins.shownId)
        XCTAssertNil(defaults.object(forKey: oldSlot))
    }

    // MARK: - The words of the plate

    /// The numbers are in the digits of the app's language (UX-1, CNT-10), the words are the contract's.
    func testTheTitleIsInTheWordsAndDigitsOfTheAppsLanguage() {
        var pins = ChatPins(ids: ["A", "B", "C"])
        _ = pins.moveOn()

        AppLanguage.set("ru")
        XCTAssertEqual(pins.title, "Закреплённое сообщение 2 из 3")
        XCTAssertEqual(ChatPins(ids: ["A"]).title, "Закреплённое сообщение", "one pin keeps the words of the count")
        AppLanguage.set("ar")
        XCTAssertEqual(pins.title, "رسالة مثبتة ٢ من ٣")
        XCTAssertEqual(ChatPins(ids: ["A"]).title, "رسالة مثبتة", "one pin keeps the words of the count")
        AppLanguage.set("zh")
        XCTAssertEqual(pins.title, "置顶消息 2/3")
        XCTAssertEqual(ChatPins(ids: ["A"]).title, "置顶消息", "one pin keeps the words of the count")
    }

    // MARK: - The store

    /// The menu of a pinned message says "Unpin", any other one "Pin"; the pins of one chat are not another's.
    func testOnlyThePinnedMessagesArePinned() {
        XCTAssertFalse(ChatPinStore.isPinned(messageId: "a", inChat: chatId, in: defaults))
        ChatPinStore.save(["a", "b"], forChat: chatId, in: defaults)
        XCTAssertTrue(ChatPinStore.isPinned(messageId: "a", inChat: chatId, in: defaults))
        XCTAssertTrue(ChatPinStore.isPinned(messageId: "b", inChat: chatId, in: defaults))
        XCTAssertFalse(ChatPinStore.isPinned(messageId: "c", inChat: chatId, in: defaults))
        XCTAssertFalse(ChatPinStore.isPinned(messageId: nil, inChat: chatId, in: defaults))
        XCTAssertFalse(ChatPinStore.isPinned(messageId: "a", inChat: chatId + "-other", in: defaults))

        ChatPinStore.clearPins(forChat: chatId, in: defaults)

        XCTAssertFalse(ChatPinStore.isPinned(messageId: "a", inChat: chatId, in: defaults))
        XCTAssertFalse(ChatPinStore.isPinned(messageId: "b", inChat: chatId, in: defaults))
        XCTAssertNil(defaults.object(forKey: oldSlot))
    }

    /// A chat that opens again shows its latest pin; the screen that stays open keeps the pin its plate shows when the
    /// list is read again.
    func testTheShownPinOutlivesAReadOfTheStore() {
        ChatPinStore.save(["A", "B", "C"], forChat: chatId, in: defaults)
        var pins = ChatPins()
        pins.reload(ChatPinStore.pins(forChat: chatId, in: defaults))
        XCTAssertEqual(pins.shownId, "C")
        _ = pins.moveOn()

        pins.reload(ChatPinStore.pins(forChat: chatId, in: defaults))

        XCTAssertEqual(pins.shownId, "B")
        XCTAssertEqual(ChatPins(ids: ChatPinStore.pins(forChat: chatId, in: defaults)).shownId, "C")
    }

    private var oldSlot: String {
        return "khandaq_pinned_msg_\(chatId)"
    }
}
