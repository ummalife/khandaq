// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 4): Settings > Chats > Double-tap reaction, row 6, after Mirror video
 messages, on a card of its own with its line as the note: a thumbs up until the person chooses. A tap opens the bar of
 the menu over it, the quick reactions the rules offer now with the chosen one said to be ours and the button of the
 full list named, and under it Off; a pick is kept at once and shown, Off too. Hide emoji of living beings leaves the
 faces out of the choice, and a face chosen gives way to a thumbs up while it hides them. Each space keeps its own. The
 full list of a reaction offers no emoji a reaction packet cannot carry (D13).
 */
final class QuickReactionSettingTests: QuickReactionScreenCase {
    private let keys = ["quick_reaction_setting", "quick_reaction_setting_note", "quick_reaction_off",
                        "quick_reaction_react_with", "quick_reaction_remove"]
    private var keptHiding = false

    override func setUp() {
        super.setUp()
        keptHiding = UserDefaultsManager().hideLivingEmoji
        UserDefaultsManager().hideLivingEmoji = false
    }

    override func tearDown() {
        UserDefaultsManager().hideLivingEmoji = keptHiding
        super.tearDown()
    }

    func testChatsHasTheDoubleTapReactionAfterMirrorVideoMessagesAThumbsUpAtFirst() throws {
        let screen = AirChatsController(submanagerObjects: nil)
        screen.loadViewIfNeeded()
        let order = QuickReactionScreenCase.all(UIView.self, in: screen.view).compactMap { $0.accessibilityIdentifier }
            .filter { ["settings.colored-names", "settings.mirror-video-messages", "settings.double-tap-reaction"].contains($0) }
        XCTAssertEqual(order, ["settings.colored-names", "settings.mirror-video-messages", "settings.double-tap-reaction"])
        let row = try self.row(in: screen)
        XCTAssertEqual(row.accessibilityLabel, "Double-tap reaction")
        XCTAssertEqual(row.accessibilityValue, QuickReactionRules.thumbsUp)
        XCTAssertEqual(row.accessibilityHint, "Double-tap a message to put this reaction on it, and again to remove it.")
        XCTAssertTrue(QuickReactionScreenCase.all(UILabel.self, in: screen.view).contains {
            $0.text == "Double-tap a message to put this reaction on it, and again to remove it."
        }, "the row has no note under its card")
        XCTAssertNotEqual(row.accessibilityTraits & UIAccessibilityTraitButton, 0)
    }

    func testAPickIsKeptAndShownAndOffToo() throws {
        let screen = AirChatsController(submanagerObjects: nil)
        try show(screen)
        let row = try self.row(in: screen)

        row.sendActions(for: .touchUpInside)
        settle(for: 0.3)
        let bar = try XCTUnwrap(reactionBars(in: screen).first, "a tap on the row opened no bar")
        XCTAssertEqual(emojiButtons(of: bar).map { $0.title(for: .normal) ?? "" },
                       ChatReactionBar.quickReactions(hidingLivingBeings: false))
        XCTAssertEqual(chosen(in: bar), [QuickReactionRules.thumbsUp], "the bar does not say a thumbs up is the one")
        XCTAssertFalse(try offRow(in: screen).isChosen, "Off is said to be the one")
        try XCTUnwrap(emojiButtons(of: bar).first { $0.title(for: .normal) == "\u{1F525}" }).sendActions(for: .touchUpInside)
        settle(for: 0.4)
        XCTAssertEqual(SpaceDefaults.string(forKey: QuickReactionRules.key), "\u{1F525}", "the pick was not kept")
        XCTAssertEqual(try QuickReactionRules().now(), "\u{1F525}")
        XCTAssertEqual(row.accessibilityValue, "\u{1F525}")
        XCTAssertTrue(reactionBars(in: screen).isEmpty, "the bar stayed after a pick")

        row.sendActions(for: .touchUpInside)
        settle(for: 0.3)
        XCTAssertEqual(chosen(in: try XCTUnwrap(reactionBars(in: screen).first)), ["\u{1F525}"])
        try offRow(in: screen).button.sendActions(for: .touchUpInside)
        settle(for: 0.4)
        XCTAssertEqual(SpaceDefaults.string(forKey: QuickReactionRules.key), "off", "Off was not kept")
        XCTAssertNil(try QuickReactionRules().now())
        XCTAssertEqual(row.accessibilityValue, "Off")

        row.sendActions(for: .touchUpInside)
        settle(for: 0.3)
        XCTAssertTrue(chosen(in: try XCTUnwrap(reactionBars(in: screen).first)).isEmpty, "with Off an emoji is the one")
        XCTAssertTrue(try offRow(in: screen).isChosen, "Off is not said to be the one")
    }

    /// The faces go from the choice while Hide emoji of living beings is on; a face chosen gives way to a thumbs up then,
    /// and comes back when it is turned off, as the row shows at once.
    func testHideEmojiOfLivingBeingsLeavesTheFacesOutOfTheChoice() throws {
        SpaceDefaults.set("\u{1F602}", forKey: QuickReactionRules.key)
        let screen = AirChatsController(submanagerObjects: nil)
        try show(screen)
        let row = try self.row(in: screen)
        XCTAssertEqual(row.accessibilityValue, "\u{1F602}")
        let hide = try XCTUnwrap(QuickReactionScreenCase.all(UISwitch.self, in: screen.view)
            .first { $0.accessibilityIdentifier == "settings.hide-living-emoji" })

        hide.isOn = true
        hide.sendActions(for: .valueChanged)
        XCTAssertEqual(row.accessibilityValue, QuickReactionRules.thumbsUp, "a face hidden is still the reaction")
        XCTAssertEqual(try QuickReactionRules().now(), QuickReactionRules.thumbsUp)
        row.sendActions(for: .touchUpInside)
        settle(for: 0.3)
        let bar = try XCTUnwrap(reactionBars(in: screen).first)
        XCTAssertEqual(emojiButtons(of: bar).map { $0.title(for: .normal) ?? "" },
                       ["\u{2764}\u{FE0F}", "\u{1F44D}", "\u{1F44E}", "\u{1F525}"])

        hide.isOn = false
        hide.sendActions(for: .valueChanged)
        XCTAssertEqual(row.accessibilityValue, "\u{1F602}", "the face chosen did not come back")
        XCTAssertEqual(SpaceDefaults.string(forKey: QuickReactionRules.key), "\u{1F602}", "what was kept was rewritten")
    }

    func testEachSpaceKeepsItsOwn() throws {
        let rules = try QuickReactionRules()
        let keptStore = SpaceDefaults.store
        defer {
            SpaceDefaults.store = keptStore
        }
        let first = QuickSpaceStore()
        let second = QuickSpaceStore()
        SpaceDefaults.store = first
        try rules.keep("\u{1F525}")
        XCTAssertEqual(try rules.now(), "\u{1F525}")
        SpaceDefaults.store = second
        XCTAssertEqual(try rules.now(), QuickReactionRules.thumbsUp, "a space that never chose has another's reaction")
        try rules.keep("off")
        XCTAssertNil(try rules.now())
        SpaceDefaults.store = first
        XCTAssertEqual(try rules.now(), "\u{1F525}")
        XCTAssertEqual(first.values[QuickReactionRules.key] as? String, "\u{1F525}")
        XCTAssertEqual(second.values[QuickReactionRules.key] as? String, "off")
        SpaceDefaults.store = keptStore
        XCTAssertEqual(try rules.now(), QuickReactionRules.thumbsUp, "the main space took the reaction of another")
    }

    /// The bar of the menu says which reaction is ours, as it shows it, and names the button of the full list (D8).
    func testTheBarSaysWhichIsOursAndNamesTheFullList() throws {
        let bar = ChatReactionBar(currentEmoji: "\u{1F525}", dark: false)
        let buttons = QuickReactionScreenCase.all(UIButton.self, in: bar)
        let emoji = emojiButtons(of: bar)
        XCTAssertEqual(emoji.count, ChatReactionBar.quickReactions.count)
        for button in emoji {
            let ours = button.title(for: .normal) == "\u{1F525}"
            XCTAssertEqual(button.accessibilityTraits & UIAccessibilityTraitSelected != 0, ours,
                           "\(button.title(for: .normal) ?? ""): the bar says otherwise of ours")
            XCTAssertNotEqual(button.accessibilityTraits & UIAccessibilityTraitButton, 0)
        }
        let full = try XCTUnwrap(buttons.first { !emoji.contains($0) }, "the bar has no button of the full list")
        XCTAssertEqual(full.accessibilityLabel, String(localized: "air_emoji_all"))
        XCTAssertNotEqual(full.accessibilityLabel, full.title(for: .normal), "the full list is named by its glyph")
        XCTAssertTrue(chosen(in: ChatReactionBar(currentEmoji: nil, dark: true)).isEmpty)
        assertTranslated(["air_emoji_all"])
    }

    /// No emoji over 16 bytes in the full list of a reaction, which a packet could not carry (D13); the keyboard of the
    /// field offers them still.
    func testTheFullListOfAReactionOffersNoEmojiAPacketCannotCarry() throws {
        let theme = ThemeAppearance.resolvedTheme()
        let reaction = EmojiKeyboardView(theme: theme, forReaction: true).pages.flatMap { $0 }
        let field = EmojiKeyboardView(theme: theme).pages.flatMap { $0 }
        let long = reaction.filter { $0.utf8.count > 16 }
        XCTAssertTrue(long.isEmpty, "the full list of a reaction offers \(long.count) emoji a packet cannot carry")
        XCTAssertTrue(field.contains { $0.utf8.count > 16 }, "the keyboard of the field lost its long emoji")
        XCTAssertFalse(reaction.isEmpty)
    }

    func testTheWordsOfTheSetting() {
        let expected: [String: [String]] = [
            "en": ["Double-tap reaction", "Double-tap a message to put this reaction on it, and again to remove it.",
                   "Off", "React with %@", "Remove reaction %@"],
            "ru": ["Реакция двойным нажатием",
                   "Дважды нажмите на сообщение, чтобы поставить эту реакцию, и ещё раз, чтобы убрать её.",
                   "Выкл.", "Поставить реакцию %@", "Убрать реакцию %@"],
            "ar": ["التفاعل بالضغط مرتين", "اضغط مرتين على رسالة لوضع هذا التفاعل عليها، وكرّر ذلك لإزالته.",
                   "متوقفة", "تفاعل بـ %@", "إزالة التفاعل %@"],
            "zh": ["双击回应", "双击消息即可添加此回应，再次双击即可取消。", "关闭", "用 %@ 回应", "取消回应 %@"],
        ]
        for (language, words) in expected {
            let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                        forLocalization: language)
            let table = path.flatMap { NSDictionary(contentsOfFile: $0) as? [String: String] } ?? [:]
            XCTAssertEqual(keys.map { table[$0] ?? "" }, words, language)
        }
        assertTranslated(keys)
        // The action of a screen reader puts the emoji in its words.
        XCTAssertEqual(try QuickReactionRules().actionName(emoji: "\u{1F525}", ours: nil), "React with \u{1F525}")
        XCTAssertEqual(try QuickReactionRules().actionName(emoji: "\u{1F525}", ours: "\u{1F525}"), "Remove reaction \u{1F525}")
        XCTAssertEqual(try QuickReactionRules().actionName(emoji: "\u{1F525}", ours: "\u{1F44D}"), "React with \u{1F525}")
    }

    // MARK: - Helpers

    private func row(in screen: AirChatsController) throws -> UIControl {
        return try XCTUnwrap(QuickReactionScreenCase.all(UIControl.self, in: screen.view)
            .first { $0.accessibilityIdentifier == "settings.double-tap-reaction" }, "Settings > Chats has no Double-tap reaction")
    }

    /// The emoji of a bar, without the button of the full list.
    private func emojiButtons(of bar: ChatReactionBar) -> [UIButton] {
        let quick = Set(ChatReactionBar.quickReactions(hidingLivingBeings: false))
        return QuickReactionScreenCase.all(UIButton.self, in: bar).filter { quick.contains($0.title(for: .normal) ?? "") }
    }

    /// The emoji a bar says is ours.
    private func chosen(in bar: ChatReactionBar) -> [String] {
        return emojiButtons(of: bar).filter { $0.accessibilityTraits & UIAccessibilityTraitSelected != 0 }
            .compactMap { $0.title(for: .normal) }
    }

    /// The item Off under the bar, and whether it is said to be the one.
    private func offRow(in screen: UIViewController) throws -> (button: UIButton, isChosen: Bool) {
        let card = try XCTUnwrap(QuickReactionScreenCase.all(UIView.self, in: screen.view)
            .first { $0.accessibilityIdentifier == "chat.menu.card" }, "the bar has no menu under it")
        let off = try XCTUnwrap(QuickReactionScreenCase.all(UIButton.self, in: card).first { $0.accessibilityLabel == "Off" },
                                "the menu has no Off")
        return (off, off.accessibilityTraits & UIAccessibilityTraitSelected != 0)
    }
}

/// The store of a second space, in memory.
final class QuickSpaceStore: NSObject, OCTProfileDefaultsStore {
    var values: [String: Any] = [:]

    func object(forKey key: String) -> Any? {
        return values[key]
    }

    func setObject(_ value: Any?, forKey key: String) {
        values[key] = value
    }
}
