// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (C04, 22.12.2026; docs/DESIGN-emoji.md 5): the tabs and the recents of the emoji panel, as the Android
/// picker (vanniktech's EmojiView) has them. The categories are those of its set in their order, without the skin
/// tones. The panel opens on the recents when there are any: the newest first, each once, at most 40, kept in the
/// profile's own settings and nowhere else. What the rules hide (tools/emoji/emoji_vectors.json) stays hidden in both.
final class EmojiPanelTests: XCTestCase {
    private var folder: URL!
    private var hidingBefore = false
    private var kinds: [String: String] = [:]
    private var windows: [UIWindow] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("emoji-panel-\(UUID().uuidString)",
                                                                                isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let vectors = try AppearanceCascadeTests.json("tools/emoji/emoji_vectors.json")
        for (kind, items) in try XCTUnwrap(vectors["classes"] as? [String: [String]]) {
            for item in items {
                kinds[item] = kind
            }
        }
        hidingBefore = UserDefaultsManager().hideLivingEmoji
        UserDefaultsManager().hideLivingEmoji = false
        EmojiRecents.forget()
    }

    override func tearDown() {
        EmojiRecents.forget()
        UserDefaultsManager().hideLivingEmoji = hidingBefore
        windows.forEach { $0.isHidden = true }
        windows = []
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    // MARK: Helpers

    /// A file of the repository, read from the place of this source.
    private static func repositoryFile(_ path: String) throws -> String {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent(path)
        return try String(contentsOf: url, encoding: .utf8)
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

    private func defaultTheme() throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
    }

    /// Recents kept in memory: what a profile's settings would hold.
    private final class Kept {
        var emojis: [String]

        init(_ emojis: [String]) {
            self.emojis = emojis
        }

        /// Recents that hold the store: a test may let it go while a panel reads them.
        var recents: EmojiRecents {
            return EmojiRecents(read: {
                return self.emojis
            }, write: {
                self.emojis = $0
            })
        }
    }

    /// The panel of the composer (or of a reaction) in a window `width` wide, laid out.
    private func panel(_ recents: EmojiRecents?, forReaction: Bool = false, width: CGFloat = 390,
                       rightToLeft: Bool = false) throws -> EmojiKeyboardView {
        let panel = EmojiKeyboardView(theme: try defaultTheme(), forReaction: forReaction)
        panel.recents = recents
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: EmojiKeyboardView.composerHeight))
        panel.frame = window.bounds
        window.addSubview(panel)
        if rightToLeft {
            panel.forceRightToLeft()
        }
        window.isHidden = false
        windows.append(window)
        panel.setNeedsLayout()
        panel.layoutIfNeeded()
        return panel
    }

    /// The first view under `root`, itself included, with the accessibility identifier.
    private func find(_ identifier: String, in root: UIView) -> UIView? {
        if root.accessibilityIdentifier == identifier {
            return root
        }
        for subview in root.subviews {
            if let found = find(identifier, in: subview) {
                return found
            }
        }
        return nil
    }

    /// A tap on `emoji` of the page of `category`, as a finger gives it.
    private func pick(_ emoji: String, of category: EmojiCategory, in panel: EmojiKeyboardView,
                      file: StaticString = #filePath, line: UInt = #line) throws {
        let item = try XCTUnwrap(panel.pages[category.rawValue].firstIndex(of: emoji), "\(emoji) is not on \(category.name)",
                                 file: file, line: line)
        let grid = panel.grid(of: category)
        grid.delegate?.collectionView?(grid, didSelectItemAt: IndexPath(item: item, section: 0))
    }

    /// The profile of a space: a Realm of its own in the test's folder.
    private func profile(_ name: String) throws -> OCTSubmanagerObjectsMock {
        let realmManagerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let realmManager = try XCTUnwrap(unsafeBitCast(realmManagerClass, to: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent(name + ".realm"), encryptionKey: nil))
        return OCTSubmanagerObjectsMock(realm: realmManager.realm)
    }

    // MARK: The set

    /// The categories are the Android picker's, in its order, each emoji as its base without the skin tones
    /// (tools/emoji/sources/android_emoji_google_0.9.0.txt), and each emoji once.
    func testTheCategoriesAreThoseOfTheAndroidPickerInItsOrder() throws {
        var expected: [String: [String]] = [:]
        var order: [String] = []
        for row in try EmojiPanelTests.repositoryFile("tools/emoji/sources/android_emoji_google_0.9.0.txt")
                .split(separator: "\n") where !row.hasPrefix("#") {
            let fields = row.split(separator: "\t").map(String.init)
            XCTAssertEqual(fields.count, 3, String(row))
            guard fields.count == 3, fields[1] == "base" else {
                continue
            }
            if expected[fields[0]] == nil {
                order.append(fields[0])
            }
            var emoji = ""
            emoji.unicodeScalars.append(contentsOf: fields[2].split(separator: " ")
                .compactMap { UInt32($0, radix: 16).flatMap(Unicode.Scalar.init) })
            expected[fields[0], default: []].append(emoji)
        }
        XCTAssertEqual(order, ["SmileysAndPeople", "AnimalsAndNature", "FoodAndDrink", "Activities", "TravelAndPlaces",
                               "Objects", "Symbols", "Flags"])
        XCTAssertEqual(EmojiCategory.ofTheSet.map { $0.name }, order.map { $0.prefix(1).lowercased() + $0.dropFirst() })
        XCTAssertEqual(EmojiCategory.allCases.first, .recent)
        for (index, category) in EmojiCategory.ofTheSet.enumerated() {
            XCTAssertEqual(EmojiSet.all(category), expected[order[index]] ?? [], category.name)
        }
        XCTAssertEqual(EmojiSet.all(.recent), [])
        let all = EmojiCategory.ofTheSet.flatMap { EmojiSet.all($0) }
        XCTAssertEqual(all.count, 1715)
        XCTAssertEqual(Set(all).count, all.count, "an emoji in two places")
    }

    /// Each category offers what the rules offer, with the setting off and on: never a removed emoji, no living being
    /// with the setting on, and something in every category either way.
    func testEachCategoryOffersWhatTheRulesOffer() {
        for hiding in [false, true] {
            for category in EmojiCategory.ofTheSet {
                let offered = EmojiSet.offered(category, hidingLivingBeings: hiding)
                let expected = EmojiSet.all(category).filter { emoji in
                    let kind = self.kind(emoji)
                    return kind == "shown" || (kind == "living" && !hiding)
                }
                XCTAssertEqual(offered, expected, "\(category.name), hiding \(hiding)")
                XCTAssertFalse(offered.isEmpty, "\(category.name) is empty, hiding \(hiding)")
            }
        }
        XCTAssertTrue(EmojiSet.offered(.smileysAndPeople, hidingLivingBeings: false).contains("😀"))
        XCTAssertFalse(EmojiSet.offered(.smileysAndPeople, hidingLivingBeings: true).contains("😀"))
        XCTAssertTrue(EmojiSet.offered(.smileysAndPeople, hidingLivingBeings: true).contains("🤲"))
        XCTAssertFalse(EmojiSet.offered(.foodAndDrink, hidingLivingBeings: false).contains("🍺"))
    }

    // MARK: The recents

    /// A pick comes first, once, and the oldest goes after 40.
    func testARecentComesFirstOnceAndTheyKeepForty() {
        XCTAssertEqual(EmojiRecents.limit, 40)
        XCTAssertEqual(EmojiRecents.adding("🔥", to: []), ["🔥"])
        XCTAssertEqual(EmojiRecents.adding("🌹", to: ["🔥", "👍"]), ["🌹", "🔥", "👍"])
        XCTAssertEqual(EmojiRecents.adding("👍", to: ["🔥", "👍", "🌹"]), ["👍", "🔥", "🌹"])
        let flags = Array(EmojiSet.all(.flags).prefix(45))
        var recents: [String] = []
        for flag in flags {
            recents = EmojiRecents.adding(flag, to: recents)
        }
        XCTAssertEqual(recents, Array(flags.reversed().prefix(40)))
    }

    /// They are kept in the profile's settings (its own database), read back as they were; settings written before
    /// them read as none; nothing of them goes to UserDefaults; and the rest of the settings stays.
    func testTheRecentsAreKeptInTheProfilesOwnSettings() throws {
        let settings = ProfileSettings()
        settings.emojiRecents = ["🔥", "🌹"]
        settings.appearance = "{}"
        let data = NSMutableData()
        let archiver = NSKeyedArchiver(forWritingWith: data)
        settings.encode(with: archiver)
        archiver.finishEncoding()
        let unarchiver = NSKeyedUnarchiver(forReadingWith: data as Data)
        let read = ProfileSettings(coder: unarchiver)
        unarchiver.finishDecoding()
        XCTAssertEqual(read.emojiRecents, ["🔥", "🌹"])
        XCTAssertEqual(read.appearance, "{}")

        let old = NSMutableData()
        let oldArchiver = NSKeyedArchiver(forWritingWith: old)
        oldArchiver.encode("{}", forKey: "AppearanceKey")
        oldArchiver.finishEncoding()
        let oldUnarchiver = NSKeyedUnarchiver(forReadingWith: old as Data)
        let before = ProfileSettings(coder: oldUnarchiver)
        oldUnarchiver.finishDecoding()
        XCTAssertEqual(before.emojiRecents, [], "settings of an older version")
        XCTAssertEqual(before.appearance, "{}")

        let objects = try profile("main")
        let kept = objects.getProfileSettings()
        kept.appearance = "{\"theme\":\"dark\"}"
        objects.saveProfileSettings(kept)
        let defaultsBefore = UserDefaults.standard.dictionaryRepresentation()
        let recents = EmojiRecents.of(objects)
        recents.used("🔥")
        recents.used("🌹")
        recents.used("🔥")
        XCTAssertEqual(recents.emojis, ["🔥", "🌹"])
        XCTAssertEqual(objects.getProfileSettings().emojiRecents, ["🔥", "🌹"])
        XCTAssertEqual(objects.getProfileSettings().appearance, "{\"theme\":\"dark\"}", "the other settings changed")
        for (key, value) in UserDefaults.standard.dictionaryRepresentation() {
            let was = defaultsBefore[key].map({ "\($0)" })
            guard was != "\(value)" else {
                continue
            }
            let text = "\(key) \(value)"
            XCTAssertFalse(text.contains("🔥") || text.contains("🌹") || key.lowercased().contains("emoji"),
                           "UserDefaults got \(key)")
        }
    }

    /// Each space opens its own profile: the panel takes the recents of the profile whose session runs, those of
    /// another stay apart, and none are at hand once the space is closed.
    func testEachSpaceKeepsItsOwnRecents() throws {
        let main = try profile("main")
        let second = try profile("second")
        XCTAssertNil(EmojiRecents.current, "recents with no session")

        EmojiRecents.open(main)
        let mainPanel = try panel(EmojiRecents.current)
        try pick("🌹", of: .animalsAndNature, in: mainPanel)
        XCTAssertEqual(main.getProfileSettings().emojiRecents, ["🌹"])

        EmojiRecents.forget()
        XCTAssertNil(EmojiRecents.current, "the closed space's recents at hand")
        EmojiRecents.open(second)
        let secondPanel = try panel(EmojiRecents.current)
        XCTAssertEqual(secondPanel.current, .smileysAndPeople, "the second space opened on the main one's recents")
        XCTAssertEqual(secondPanel.pages[EmojiCategory.recent.rawValue], [])
        try pick("🔥", of: .travelAndPlaces, in: secondPanel)
        XCTAssertEqual(second.getProfileSettings().emojiRecents, ["🔥"])
        XCTAssertEqual(main.getProfileSettings().emojiRecents, ["🌹"], "the second space wrote into the main one")
    }

    // MARK: The panel

    /// It opens on the recents, or on the first category while there are none (none the rules offer among them).
    func testThePanelOpensOnTheRecentsOrOnTheFirstCategory() throws {
        let none = try panel(nil)
        XCTAssertEqual(none.current, .smileysAndPeople)
        XCTAssertEqual(none.pager.contentOffset.x, 390, accuracy: 0.5)

        let some = try panel(Kept(["🔥", "🍺", "🌹"]).recents)
        XCTAssertEqual(some.current, .recent)
        XCTAssertEqual(some.pages[EmojiCategory.recent.rawValue], ["🔥", "🌹"], "a removed emoji among the recents")
        XCTAssertEqual(some.pager.contentOffset.x, 0, accuracy: 0.5)

        UserDefaultsManager().hideLivingEmoji = true
        let hidden = try panel(Kept(["😀", "🐪"]).recents)
        XCTAssertEqual(hidden.current, .smileysAndPeople, "it opened on recents the rules hide")
        XCTAssertEqual(hidden.pages[EmojiCategory.recent.rawValue], [])
        let mixed = try panel(Kept(["😀", "🤲", "🐪", "🔥"]).recents)
        XCTAssertEqual(mixed.pages[EmojiCategory.recent.rawValue], ["🤲", "🔥"])
        XCTAssertFalse(mixed.emojis.contains("😀"))
    }

    /// While there are none, the recents' page says so, and All emoji goes to the first category.
    func testTheEmptyRecentsLeadToAllTheEmoji() throws {
        let panel = try self.panel(nil)
        let grid = panel.grid(of: .recent)
        panel.show(.recent)
        XCTAssertEqual(panel.current, .recent)
        grid.layoutIfNeeded()
        let size = panel.collectionView(grid, layout: grid.collectionViewLayout, referenceSizeForHeaderInSection: 0)
        XCTAssertGreaterThan(size.height, 100)
        let empty = try XCTUnwrap(find("air.emoji.recent.empty", in: grid), "no empty state")
        let all = try XCTUnwrap(find("air.empty.action", in: empty) as? UIControl)
        XCTAssertEqual(all.accessibilityLabel, String(localized: "air_emoji_all"))
        all.sendActions(for: .touchUpInside)
        XCTAssertEqual(panel.current, .smileysAndPeople)

        let some = try self.panel(Kept(["🔥"]).recents)
        let someGrid = some.grid(of: .recent)
        XCTAssertEqual(some.collectionView(someGrid, layout: someGrid.collectionViewLayout,
                                           referenceSizeForHeaderInSection: 0), .zero)
    }

    /// A pick in the composer goes to the field and first among the recents; one from the list of a reaction is the
    /// reaction and adds nothing, as on Android.
    func testAPickOfTheComposerIsARecentAndOneOfAReactionIsNot() throws {
        let kept = Kept([])
        var typed: [String] = []
        let composer = try panel(kept.recents)
        composer.onPick = { typed.append($0) }
        try pick("👍", of: .smileysAndPeople, in: composer)
        try pick("🍎", of: .foodAndDrink, in: composer)
        XCTAssertEqual(typed, ["👍", "🍎"])
        XCTAssertEqual(kept.emojis, ["🍎", "👍"])
        XCTAssertEqual(composer.pages[EmojiCategory.recent.rawValue], ["🍎", "👍"], "the recents' page is behind")

        var reacted: [String] = []
        let reaction = try panel(kept.recents, forReaction: true)
        reaction.onPick = { reacted.append($0) }
        XCTAssertEqual(reaction.current, .recent, "the list of a reaction shows the recents too")
        try pick("🔥", of: .travelAndPlaces, in: reaction)
        try pick("👍", of: .recent, in: reaction)
        XCTAssertEqual(reacted, ["🔥", "👍"])
        XCTAssertEqual(kept.emojis, ["🍎", "👍"], "a reaction changed the recents")
    }

    /// The recents shown do not move under a finger: a pick there is kept first and shows so once the page is
    /// opened again.
    func testTheRecentsShownDoNotMoveUnderAFinger() throws {
        let kept = Kept(["🔥", "🌹", "👍"])
        let panel = try self.panel(kept.recents)
        XCTAssertEqual(panel.current, .recent)
        try pick("👍", of: .recent, in: panel)
        XCTAssertEqual(kept.emojis, ["👍", "🔥", "🌹"])
        XCTAssertEqual(panel.pages[EmojiCategory.recent.rawValue], ["🔥", "🌹", "👍"], "the recents moved")
        panel.show(.symbols)
        panel.show(.recent)
        XCTAssertEqual(panel.pages[EmojiCategory.recent.rawValue], ["👍", "🔥", "🌹"])
    }

    /// The row of tabs: the recents and the eight categories, each with its name for VoiceOver and the page shown
    /// marked selected, then the backspace in the composer; a tab goes to its page, and a swipe marks its tab.
    func testTheTabsGoToTheirPages() throws {
        var erased = 0
        let panel = try self.panel(nil)
        panel.onBackspace = { erased += 1 }
        for category in EmojiCategory.allCases {
            let tab = try XCTUnwrap(find("air.emoji.tab." + category.name, in: panel) as? UIControl, category.name)
            XCTAssertEqual(tab.accessibilityLabel, category.title)
            XCTAssertEqual(tab.bounds.height, KQSize.targetIos, accuracy: 0.5, category.name)
            tab.sendActions(for: .touchUpInside)
            XCTAssertEqual(panel.current, category)
            XCTAssertEqual(panel.pager.contentOffset.x, CGFloat(category.rawValue) * 390, accuracy: 0.5, category.name)
            XCTAssertNotEqual(tab.accessibilityTraits & UIAccessibilityTraitSelected, 0, category.name)
            XCTAssertEqual(panel.collectionView(panel.grid(of: category), numberOfItemsInSection: 0),
                           panel.pages[category.rawValue].count, "\(category.name) shows nothing")
        }
        let backspace = try XCTUnwrap(find("air.emoji.backspace", in: panel) as? UIControl)
        XCTAssertEqual(backspace.accessibilityLabel, String(localized: "pin_delete"))
        backspace.sendActions(for: .touchUpInside)
        XCTAssertEqual(erased, 1)
        let smileys = try XCTUnwrap(find("air.emoji.tab.smileysAndPeople", in: panel) as? UIControl)
        XCTAssertEqual(smileys.accessibilityTraits & UIAccessibilityTraitSelected, 0, "two tabs marked")

        // A swipe to the page of the animals.
        panel.pager.contentOffset = CGPoint(x: 2 * 390, y: 0)
        XCTAssertEqual(panel.current, .animalsAndNature)
        let animals = try XCTUnwrap(find("air.emoji.tab.animalsAndNature", in: panel) as? UIControl)
        XCTAssertNotEqual(animals.accessibilityTraits & UIAccessibilityTraitSelected, 0)

        let reaction = try self.panel(nil, forReaction: true)
        XCTAssertNil(find("air.emoji.backspace", in: reaction), "the list of a reaction has a backspace")
        XCTAssertNotNil(find("air.emoji.tab.flags", in: reaction))
    }

    /// The emoji across a page: as many of 44 as its width takes between the kit's insets of 10.
    func testTheColumnsFollowTheWidth() throws {
        XCTAssertEqual(EmojiKeyboardView.columns(width: 320), 6)
        XCTAssertEqual(EmojiKeyboardView.columns(width: 375), 8)
        XCTAssertEqual(EmojiKeyboardView.columns(width: 402), 8)
        XCTAssertEqual(EmojiKeyboardView.columns(width: 440), 9)
        XCTAssertEqual(EmojiKeyboardView.columns(width: 30), 1)
        for width: CGFloat in [320, 402, 440] {
            let panel = try self.panel(nil, width: width)
            let grid = panel.grid(of: .smileysAndPeople)
            grid.layoutIfNeeded()
            let columns = EmojiKeyboardView.columns(width: width)
            let rows = (0...columns).compactMap { grid.layoutAttributesForItem(at: IndexPath(item: $0, section: 0))?.frame }
            XCTAssertEqual(rows.count, columns + 1, "\(width)")
            XCTAssertEqual(Set(rows.prefix(columns).map { $0.minY }).count, 1, "the first row of \(width) is broken")
            XCTAssertGreaterThan(rows[columns].minY, rows[0].minY, "more than \(columns) across \(width)")
            XCTAssertEqual(rows[0].minX, 10, accuracy: 0.5)
            XCTAssertEqual(rows[columns - 1].maxX, width - 10, accuracy: 1)
            XCTAssertEqual(rows[0].height, KQSize.targetIos)
        }
    }

    /// Right to left the recents stand at the right, the pages run leftwards, and the emoji of a page start at its
    /// right.
    func testRightToLeftTheRecentsStandAtTheRight() throws {
        let panel = try self.panel(Kept(["🔥"]).recents, rightToLeft: true)
        XCTAssertEqual(panel.current, .recent)
        XCTAssertEqual(panel.grid(of: .recent).frame.minX, 8 * 390, accuracy: 0.5)
        XCTAssertEqual(panel.grid(of: .flags).frame.minX, 0, accuracy: 0.5)
        XCTAssertEqual(panel.pager.contentOffset.x, 8 * 390, accuracy: 0.5)
        let recentTab = try XCTUnwrap(find("air.emoji.tab.recent", in: panel))
        let flagsTab = try XCTUnwrap(find("air.emoji.tab.flags", in: panel))
        XCTAssertGreaterThan(recentTab.convert(recentTab.bounds, to: panel).minX,
                             flagsTab.convert(flagsTab.bounds, to: panel).minX, "the recents' tab is not at the right")
        panel.show(.smileysAndPeople)
        XCTAssertEqual(panel.pager.contentOffset.x, 7 * 390, accuracy: 0.5)
        let grid = panel.grid(of: .smileysAndPeople)
        grid.layoutIfNeeded()
        let first = try XCTUnwrap(grid.layoutAttributesForItem(at: IndexPath(item: 0, section: 0))?.frame)
        XCTAssertEqual(first.maxX, 380, accuracy: 0.5, "the first emoji is not at the right")
        panel.pager.contentOffset = CGPoint(x: 6 * 390, y: 0)
        XCTAssertEqual(panel.current, .animalsAndNature)
    }
}
