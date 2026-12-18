// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C06, the kit's group conversation): the top of a group's log as the mockup draws it, for a look
 beside it: the pinned line (pin, title in the action colour, the words after it), then runs of other members with their
 names alone in their tones and their tiles of 32 at 34 %, a reaction inside a bubble, a reply with its quote (radius 8,
 the reply glyph before the name), one of ours. English light and dark, Arabic light right to left, on a phone of 390.
 */
final class GroupConversationSnapshotTest: CellSnapshotTest {
    private var windows: [UIWindow] = []
    private var languageBefore: Any?
    private var directionBefore: [UISemanticContentAttribute] = []

    override func setUp() {
        super.setUp()
        languageBefore = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        directionBefore = [TestViewDirection.views, TestViewDirection.tables, TestViewDirection.collections]
    }

    override func tearDown() {
        for window in windows {
            window.isHidden = true
        }
        windows = []
        Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
        UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        if directionBefore.count == 3 {
            TestViewDirection.views = directionBefore[0]
            TestViewDirection.tables = directionBefore[1]
            TestViewDirection.collections = directionBefore[2]
        }
        super.tearDown()
    }

    func testTheTopOfAGroupsLog() {
        for (language, style) in [("en", UIUserInterfaceStyle.light), ("en", .dark), ("ar", .light)] {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
            let arabic = language == "ar"
            let direction: UISemanticContentAttribute = arabic ? .forceRightToLeft : .forceLeftToRight
            TestViewDirection.views = direction
            TestViewDirection.tables = direction
            TestViewDirection.collections = direction
            let words = arabic ? GroupConversationSnapshotTest.arabic : GroupConversationSnapshotTest.english
            let log = self.log(words, style: style, rightToLeft: arabic)
            FBSnapshotVerifyView(log, identifier: "\(language)-\(style == .dark ? "dark" : "light")")
        }
    }

    // MARK: - Helpers

    private struct Words {
        let pinned: String
        let amina, omar, yusuf, zaid: String
        let gear, firstAid, tent, mine, takeMe: String
    }

    private static let english = Words(pinned: "Gear list", amina: "Amina", omar: "Omar", yusuf: "Yusuf", zaid: "Zaid",
                                       gear: "Gear list pinned, check your own", firstAid: "Samir, please take the first-aid kit",
                                       tent: "I take the tent and the stove", mine: "The first-aid kit is mine", takeMe: "Take me too!")
    private static let arabic = Words(pinned: "قائمة المعدات", amina: "أمينة", omar: "عمر", yusuf: "يوسف", zaid: "زيد",
                                      gear: "ثبّتُّ قائمة المعدات، ليراجع كل منكم أغراضه", firstAid: "سمير، خذ حقيبة الإسعافات من فضلك",
                                      tent: "سآخذ الخيمة والموقد", mine: "سأتولى حقيبة الإسعافات", takeMe: "خذوني معكم!")

    /// The pinned line over the rows of the log, laid out as the log lays them out, at the width of a phone of 390.
    private func log(_ words: Words, style: UIUserInterfaceStyle, rightToLeft: Bool) -> UIView {
        let width: CGFloat = 390
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 1200))
        window.overrideUserInterfaceStyle = style
        window.isHidden = false
        windows.append(window)
        let ground = UIView()
        ground.backgroundColor = KQColor.chatGround
        window.addSubview(ground)

        // The strip as the conversation stacks it under the bar: the width of the screen, its own height.
        ground.frame = CGRect(x: 0, y: 0, width: width, height: 1200)
        let strip = AirPinnedStripView()
        strip.configure(title: String(localized: "chat_pinned_banner_title"), text: words.pinned)
        strip.isHidden = false
        strip.translatesAutoresizingMaskIntoConstraints = false
        ground.addSubview(strip)
        NSLayoutConstraint.activate([
            strip.topAnchor.constraint(equalTo: ground.topAnchor),
            strip.leadingAnchor.constraint(equalTo: ground.leadingAnchor),
            strip.trailingAnchor.constraint(equalTo: ground.trailingAnchor),
        ])
        if rightToLeft {
            strip.forceRightToLeft()
        }
        ground.layoutIfNeeded()
        let stripHeight = strip.bounds.height

        let gear = member(words.gear, time: "12:10", name: words.amina, tone: 2, initials: "A")
        gear.reactionChips = [AirReactionChip(emoji: "❤️", count: 2, own: true)]
        let firstAid = member(words.firstAid, time: "12:15", name: words.omar, tone: 4, initials: "O")
        let tent = member(words.tent, time: "12:18", name: words.yusuf, tone: 1, initials: "Y")
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = words.amina
        meta.knownAuthorKey = String(repeating: "A2", count: 32)
        meta.previewText = words.pinned
        tent.replyMeta = meta
        let mine = AirEntryTextCellModel()
        mine.message = words.mine
        mine.timeText = "12:21"
        mine.status = .delivered
        mine.isOutgoing = true
        let takeMe = member(words.takeMe, time: "12:22", name: words.zaid, tone: 5, initials: "Z")

        var top = stripHeight + KQSpace.x8
        for model in [gear, firstAid, tent, mine, takeMe] {
            let cell = AirEntryTextCell()
            cell.setupWithTheme(theme, model: model)
            ground.addSubview(cell)
            if rightToLeft {
                cell.forceRightToLeft()
            }
            layoutAsTheLogDoes(cell, width: width)
            cell.frame.origin.y = top
            top += cell.bounds.height + AirBubbleMetrics.gapBetweenRuns
        }
        ground.frame = CGRect(x: 0, y: 0, width: width, height: top)
        ground.layoutIfNeeded()
        return ground
    }

    /// Another member's entry alone in its run: the name alone in its tone over the words, the tile beside it.
    private func member(_ text: String, time: String, name: String, tone: Int, initials: String) -> AirEntryTextCellModel {
        let model = AirEntryTextCellModel()
        model.message = text
        model.timeText = time
        model.authorText = name
        model.authorColor = AirTone.color(at: tone)
        model.authorTile = AirAuthorTile(style: .person(initials: initials, tone: tone), shows: true, onTap: nil)
        return model
    }
}
