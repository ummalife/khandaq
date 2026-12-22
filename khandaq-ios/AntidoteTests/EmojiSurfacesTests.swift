// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 27, docs/DESIGN-emoji.md): what the app offers and draws, against the classes and cases of
/// tools/emoji/emoji_vectors.json: the emoji panel, the quick reactions, the panel of a reaction, the words of a bubble,
/// the reactions under it, the field and the words of a push preview. Written against what the app had before the
/// rules too, so that it runs on the old code. KQ_EMOJI_SHOTS (TEST_RUNNER_KQ_EMOJI_SHOTS) names a folder for pictures.
final class EmojiSurfacesTests: CellSnapshotTest {
    private var vectors: [String: Any] = [:]
    private var kinds: [String: String] = [:]
    private var hidingBefore = false
    private var window: UIWindow?

    override func setUpWithError() throws {
        try super.setUpWithError()
        vectors = try AppearanceCascadeTests.json("tools/emoji/emoji_vectors.json")
        let classes = try XCTUnwrap(vectors["classes"] as? [String: [String]])
        for (kind, items) in classes {
            for item in items {
                kinds[item] = kind
            }
        }
        hidingBefore = UserDefaultsManager().hideLivingEmoji
    }

    override func tearDown() {
        UserDefaultsManager().hideLivingEmoji = hidingBefore
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    private func hide(_ on: Bool) {
        UserDefaultsManager().hideLivingEmoji = on
    }

    /// The class of the emoji in the vectors, in any spelling: the rules read an emoji without its selectors.
    private func kind(_ emoji: String, file: StaticString = #filePath, line: UInt = #line) -> String {
        let bare = String(String.UnicodeScalarView(emoji.unicodeScalars.filter { $0.value != 0xFE0F }))
        guard let kind = kinds[emoji] ?? kinds[bare] ?? kinds[bare + "\u{FE0F}"] else {
            XCTFail("\(emoji) is not among the vectors", file: file, line: line)
            return "shown"
        }
        return kind
    }

    private func put(_ view: UIView, size: CGSize) {
        let window = UIWindow(frame: CGRect(origin: .zero, size: size))
        view.frame = window.bounds
        window.addSubview(view)
        window.isHidden = false
        view.layoutIfNeeded()
        self.window = window
    }

    // MARK: The emoji panel

    /// What the panel shows, as a person goes through its tabs and scrolls each page: every cell's words (22.12.2026:
    /// the pages of the categories; the recents are EmojiPanelTests').
    private func panelItems(hiding: Bool) throws -> [String] {
        hide(hiding)
        let panel = EmojiKeyboardView(theme: theme)
        panel.recents = nil
        put(panel, size: CGSize(width: 390, height: 300))
        var items: [String] = []
        for category in EmojiCategory.ofTheSet {
            panel.show(category)
            let grid = panel.grid(of: category)
            let count = panel.collectionView(grid, numberOfItemsInSection: 0)
            XCTAssertGreaterThan(count, 0, category.name)
            items += (0..<count).compactMap { item in
                let cell = panel.collectionView(grid, cellForItemAt: IndexPath(item: item, section: 0))
                return EmojiSurfacesTests.label(in: cell)?.text
            }
        }
        return items
    }

    private static func label(in view: UIView) -> UILabel? {
        if let label = view as? UILabel {
            return label
        }
        for subview in view.subviews {
            if let found = label(in: subview) {
                return found
            }
        }
        return nil
    }

    func testThePanelOffersNoRemovedEmoji() throws {
        let items = try panelItems(hiding: false)
        XCTAssertGreaterThan(items.count, 100)
        let removed = items.filter { kind($0) == "removed" }
        XCTAssertEqual(removed, [], "removed in the panel")
    }

    func testThePanelOffersNoLivingBeingWhileTheSettingIsOn() throws {
        let items = try panelItems(hiding: true)
        let hidden = items.filter { kind($0) != "shown" }
        XCTAssertEqual(hidden, [], "removed or living in the panel with the setting on")
        for kept in ["👍", "🤲", "🙏", "❤️", "🌹", "🔥"] {
            XCTAssertTrue(items.contains(kept), "\(kept) stays")
        }
    }

    // MARK: Reactions

    func testTheQuickReactionsAreThoseOfTheVectors() throws {
        let quick = try XCTUnwrap(vectors["quick_reactions"] as? [String: [String]])
        XCTAssertEqual(ChatReactionBar.quickReactions(hidingLivingBeings: false), quick["off"])
        XCTAssertEqual(ChatReactionBar.quickReactions(hidingLivingBeings: true), quick["on"])
    }

    /// The expand button of the reaction bar opens our panel, which the rules filter, not the system's emoji keyboard.
    /// KHANDAQ (B2, 12.12.2026): the panel in the place of the bar, not as the keyboard of a hidden field; a pick from it
    /// is the reaction.
    func testAReactionIsPickedFromThePanel() throws {
        hide(true)
        let host = UIView()
        put(host, size: CGSize(width: 390, height: 800))
        let popup = ChatReactionPopup()
        var picked: [String] = []
        popup.present(in: host, aboveRect: CGRect(x: 40, y: 400, width: 200, height: 40), currentEmoji: nil,
                      dark: false, onPick: { picked.append($0) })
        defer {
            popup.dismiss(animated: false)
        }
        let bar = try XCTUnwrap(EmojiSurfacesTests.views(of: ChatReactionBar.self, in: host).first)
        let expand = try XCTUnwrap(EmojiSurfacesTests.views(of: UIButton.self, in: bar).last)
        expand.sendActions(for: .touchUpInside)
        XCTAssertEqual(EmojiSurfacesTests.views(of: UITextField.self, in: host).count, 0, "no field, no keyboard")
        let panel = try XCTUnwrap(EmojiSurfacesTests.views(of: EmojiKeyboardView.self, in: host).first, "the panel")
        XCTAssertFalse(panel.emojis.contains("🍺"))
        XCTAssertEqual(panel.emojis.filter { kind($0) != "shown" }, [], "removed or living in the list with the setting on")
        let page = try XCTUnwrap(EmojiCategory.ofTheSet.first { panel.pages[$0.rawValue].contains("🔥") }, "no 🔥")
        panel.show(page)
        let grid = panel.grid(of: page)
        let fire = try XCTUnwrap(panel.pages[page.rawValue].firstIndex(of: "🔥"))
        grid.delegate?.collectionView?(grid, didSelectItemAt: IndexPath(item: fire, section: 0))
        XCTAssertEqual(picked, ["🔥"])
    }

    private static func views<T: UIView>(of type: T.Type, in view: UIView) -> [T] {
        var found: [T] = []
        for subview in view.subviews {
            if let match = subview as? T {
                found.append(match)
            }
            found.append(contentsOf: views(of: type, in: subview))
        }
        return found
    }

    func testAHiddenReactionIsNotDrawnNorCounted() {
        let json = #"[{"e":"🍺","p":["A","B"]},{"e":"❤️","p":["A"]},{"e":"😂","p":["-OWN-","B"]}]"#
        hide(false)
        XCTAssertEqual(ChatReactionsFormat.chips(from: json).map { $0.emoji }, ["❤️", "😂"])
        XCTAssertEqual(ChatReactionsFormat.ownEmoji(from: json), "😂")
        hide(true)
        XCTAssertEqual(ChatReactionsFormat.chips(from: json).map { $0.emoji }, ["❤️"])
        XCTAssertNil(ChatReactionsFormat.ownEmoji(from: json))
    }

    // MARK: The words of a bubble

    private func bubble(_ message: String, reactions: String? = nil) -> AirEntryTextCell {
        let model = AirEntryTextCellModel()
        model.message = message
        model.timeText = "9:41"
        model.reactionChips = ChatReactionsFormat.chips(from: reactions)
        let cell = AirEntryTextCell()
        cell.setupWithTheme(theme, model: model)
        layoutAsTheLogDoes(cell)
        return cell
    }

    /// Every case of `drawn`: the bubble shows the words as the rules draw them, a large emoji as one, "Emoji hidden" for
    /// a text with nothing visible left.
    func testABubbleDrawsTheWordsAsTheRulesDo() throws {
        let cases = try XCTUnwrap(vectors["drawn"] as? [[String: Any]])
        var checked = 0
        for item in cases {
            let text = try XCTUnwrap(item["text"] as? String)
            guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                continue
            }
            for (on, key) in [(false, "off"), (true, "on")] {
                hide(on)
                let drawn = try XCTUnwrap(item[key] as? String)
                let expected: String
                if let emoji = AirLargeEmoji.emoji(of: drawn) {
                    expected = emoji
                } else if drawn.unicodeScalars.allSatisfy({ CharacterSet.whitespacesAndNewlines.contains($0)
                                                             || [0x200D, 0xFE0F, 0xFE0E].contains($0.value) }) {
                    expected = String(localized: "air_emoji_hidden")
                } else {
                    expected = drawn
                }
                XCTAssertEqual(bubble(text).bubbleView.text, expected, "\(key): \(text)")
                checked += 1
            }
        }
        XCTAssertGreaterThan(checked, 90)
    }

    // MARK: The field

    func testTheFieldKeepsNoRemovedEmoji() throws {
        let input = ChatInputView(theme: theme)
        input.text = "Draft 🍺 and 😂"
        XCTAssertEqual(input.text, "Draft  and 😂")
        let field = try XCTUnwrap(EmojiSurfacesTests.views(of: UITextView.self, in: input).first)
        field.text = "Pasted 🏳️‍🌈 ok"
        input.textViewDidChange(field)
        XCTAssertEqual(input.text, "Pasted  ok")
    }

    // MARK: Push previews

    func testAPushPreviewSaysNoRemovedEmoji() {
        func body(_ preview: PushPreview) -> String {
            return PushPreviewText.content(for: preview, showsContent: true, language: "en").body
        }
        XCTAssertEqual(body(PushPreview(kind: .text, body: "Salam 🍺 ok", sentAt: 0)), "Salam ok")
        XCTAssertEqual(body(PushPreview(kind: .text, body: "🍺", sentAt: 0)), "Emoji hidden")
        XCTAssertEqual(body(PushPreview(kind: .reaction, body: "Salam", reactedKind: .text, emoji: "😈", sentAt: 0)),
                       "New reaction")
        XCTAssertEqual(body(PushPreview(kind: .reaction, body: "Salam", reactedKind: .text, emoji: "👍", sentAt: 0)),
                       "Reacted 👍 to \"Salam\"")
    }

    // MARK: Pictures

    /// The panel, the reaction bar and a conversation's bubbles and reactions with the setting off and on, for a person
    /// to look at (KQ_EMOJI_SHOTS).
    func testPicturesOfThePanelTheReactionsAndTheBubbles() throws {
        guard let folder = ProcessInfo.processInfo.environment["KQ_EMOJI_SHOTS"], !folder.isEmpty else {
            return
        }
        for (on, name) in [(false, "off"), (true, "on")] {
            hide(on)
            let panel = EmojiKeyboardView(theme: theme)
            panel.recents = nil
            put(panel, size: CGSize(width: 390, height: 420))
            try shoot(panel, folder: folder, name: "panel-\(name)")

            let bar = ChatReactionBar(currentEmoji: nil, dark: false)
            let holder = UIView()
            holder.backgroundColor = .white
            holder.addSubview(bar)
            put(holder, size: CGSize(width: 390, height: 80))
            bar.frame = CGRect(x: 8, y: 14, width: ChatReactionBar.barWidth(), height: ChatReactionBar.barHeight)
            try shoot(holder, folder: folder, name: "reactions-\(name)")

            let log = UIStackView()
            log.axis = .vertical
            log.backgroundColor = KQColor.bg
            let words = ["Salam 🤲 Jumu'a mubaraka 😊", "Cheers 🍺🥂 to the team 🏳️‍🌈", "😈", "🐪🌴 in the desert 🇦🇱🇹🇷",
                         "👍❤️🔥"]
            for text in words {
                let cell = bubble(text, reactions: #"[{"e":"🍺","p":["A","B"]},{"e":"😂","p":["-OWN-"]},{"e":"❤️","p":["A","B","C"]}]"#)
                cell.heightAnchor.constraint(equalToConstant: cell.frame.height).isActive = true
                log.addArrangedSubview(cell)
            }
            put(log, size: CGSize(width: 320, height: 640))
            try shoot(log, folder: folder, name: "bubbles-\(name)")
        }
    }

    private func shoot(_ view: UIView, folder: String, name: String) throws {
        view.layoutIfNeeded()
        let renderer = UIGraphicsImageRenderer(bounds: view.bounds)
        let image = renderer.image { _ in
            view.drawHierarchy(in: view.bounds, afterScreenUpdates: true)
        }
        let data = try XCTUnwrap(UIImagePNGRepresentation(image))
        try data.write(to: URL(fileURLWithPath: folder).appendingPathComponent(name + ".png"))
    }
}
