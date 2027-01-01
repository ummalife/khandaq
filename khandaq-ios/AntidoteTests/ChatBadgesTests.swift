// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 19 B, docs/DESIGN-chatlist-badges.md): the marks of the chat list on iOS. Every case of
/// tools/chatlist-badges/badge_vectors.json through the rules objcTox asks (OCTChatBadgeRules) and the summary the list
/// reads (ChatBadges, ChatBadgeRows); then what lies round them: the store and a restart, a large group, the row, what is
/// seen on the screen and the jump buttons. The pictures go to the folder named by KQ_BADGE_SHOTS when it is set
/// (TEST_RUNNER_KQ_BADGE_SHOTS for xcodebuild).
final class ChatBadgesTests: XCTestCase {
    private var profiles: [BadgeProfile] = []
    private var kept: [AnyObject] = []
    private var appIsActive: (() -> Bool)?
    private var savedLanguage: Any?
    private var savedLanguages: Any?

    override func setUp() {
        super.setUp()
        // English, left to right, whatever language the app on this simulator was left in: the counts are read as
        // Latin digits and the flags as laid out from the left (AirAbsenceTests does the same).
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedLanguages = UserDefaults.standard.object(forKey: AppLanguage.systemLanguagesKey)
        AppLanguage.set("en")
        ChatBadgeBook.installRules()
        appIsActive = ChatBadgeJumps.appIsActive
        ChatBadgeJumps.appIsActive = { true }
    }

    override func tearDown() {
        if let appIsActive = appIsActive {
            ChatBadgeJumps.appIsActive = appIsActive
        }
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedLanguages, forKey: AppLanguage.systemLanguagesKey)
        AppLanguage.applyAtLaunch()
        GlobalSearchScrollTarget.pending = nil
        kept.removeAll()
        profiles.forEach { $0.remove() }
        profiles.removeAll()
        super.tearDown()
    }

    // MARK: - The vectors

    func testEveryChatVector() throws {
        let cases = try ChatBadgesTests.section("chat")
        XCTAssertGreaterThanOrEqual(cases.count, 28)
        for vector in cases {
            let name = vector["name"] as? String ?? "?"
            let chat = VectorChat(vector)
            for event in vector["events"] as? [[String: Any]] ?? [] {
                chat.run(event)
            }
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any], name)
            let reactions = try XCTUnwrap(expect["reactions"] as? [String: Any], name)
            let mentions = try XCTUnwrap(expect["mentions"] as? [String: Any], name)
            let summary = chat.badges.summary
            XCTAssertEqual(summary.reactions, reactions["count"] as? Int, "\(name): reactions")
            XCTAssertEqual(summary.reactedMessages, reactions["messages"] as? Int, "\(name): messages")
            XCTAssertEqual(summary.reactionEmoji, reactions["emoji"] as? String, "\(name): emoji")
            XCTAssertEqual(summary.reactionTarget, reactions["target"] as? String, "\(name): reaction target")
            XCTAssertEqual(summary.mentions, mentions["count"] as? Int, "\(name): mentions")
            XCTAssertEqual(summary.mentionTarget, mentions["target"] as? String, "\(name): mention target")
        }
    }

    func testEverySeenVector() throws {
        let cases = try ChatBadgesTests.section("seen")
        XCTAssertGreaterThanOrEqual(cases.count, 7)
        for vector in cases {
            let row = try XCTUnwrap(vector["row"] as? [Double])
            let view = try XCTUnwrap(vector["view"] as? [Double])
            let seen = ChatBadgeRows.rowSeen(rowTop: CGFloat(row[0]), rowBottom: CGFloat(row[1]),
                                             viewTop: CGFloat(view[0]), viewBottom: CGFloat(view[1]),
                                             onScreen: vector["onScreen"] as? Bool ?? false)
            XCTAssertEqual(seen, vector["expect"] as? Bool, vector["name"] as? String ?? "?")
        }
    }

    func testEveryFlagVector() throws {
        let cases = try ChatBadgesTests.section("flags")
        XCTAssertGreaterThanOrEqual(cases.count, 9)
        for vector in cases {
            let row = vector["row"] as? [String: Any] ?? [:]
            let flags = ChatBadgeRows.flags(transit: row["transit"] as? Int ?? 0, reactions: row["reactions"] as? Int ?? 0,
                                            mentions: row["mentions"] as? Int ?? 0, unread: row["unread"] as? Int ?? 0,
                                            pinned: row["pinned"] as? Bool ?? false)
            XCTAssertEqual(flags.map { $0.rawValue }, vector["expect"] as? [String], vector["name"] as? String ?? "?")
        }
    }

    func testEveryOpenVector() throws {
        let cases = try ChatBadgesTests.section("open")
        XCTAssertGreaterThanOrEqual(cases.count, 4)
        for vector in cases {
            let row = vector["row"] as? [String: Any] ?? [:]
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any])
            let at = ChatBadgeRows.openAt(unread: row["unread"] as? Int ?? 0, mentionTarget: row["mentionTarget"] as? String,
                                          reactionTarget: row["reactionTarget"] as? String)
            let wanted: ChatBadgeRows.OpenAt
            switch expect["at"] as? String {
                case "unread"?:
                    wanted = .unread
                case "mention"?:
                    wanted = .mention(expect["msg"] as? String ?? "")
                case "reaction"?:
                    wanted = .reaction(expect["msg"] as? String ?? "")
                default:
                    wanted = .end
            }
            XCTAssertEqual(at, wanted, vector["name"] as? String ?? "?")
        }
    }

    func testEveryCountVector() throws {
        let cases = try ChatBadgesTests.section("count")
        XCTAssertGreaterThanOrEqual(cases.count, 6)
        for vector in cases {
            let count = try XCTUnwrap(vector["count"] as? Int)
            XCTAssertEqual(AirCountBadge.countText(count, language: "en"), vector["expect"] as? String, "count \(count)")
        }
    }

    // MARK: - The store

    /// Marks written as objcTox writes them come back as they were after a start, in a book made again on the profile;
    /// a message deleted, and the history of the chat cleared, take theirs.
    func testTheMarksOfTheChatListComeBackAfterARestart() throws {
        let profile = try makeProfile()
        let first = try profile.addText(at: 100)
        let second = try profile.addText(at: 200)
        let third = try profile.addText(at: 300)
        profile.realmManager.setChatBadgeReaction(on: second, actor: "K_A", emoji: "\u{1F44D}")
        profile.realmManager.setChatBadgeReaction(on: first, actor: "K_B", emoji: "\u{2764}\u{FE0F}")
        profile.realmManager.addChatBadgeMention(on: third, author: "K_C")
        profile.realmManager.addChatBadgeMention(on: second, author: "K_A")

        let reopened = try profile.reopen()
        let objects = OCTSubmanagerObjectsMock(realm: reopened.realm)
        let book = ChatBadgeBook(objects: objects)
        var summary = book.summary(of: profile.chatId)
        XCTAssertEqual(summary.reactions, 2)
        XCTAssertEqual(summary.reactionEmoji, "\u{2764}\u{FE0F}", "the newest reaction gives the emoji")
        XCTAssertEqual(summary.reactionTarget, first.uniqueIdentifier, "the first in the log leads")
        XCTAssertEqual(summary.mentions, 2)
        XCTAssertEqual(summary.mentionTarget, second.uniqueIdentifier)

        let secondAgain = try profile.message(second.uniqueIdentifier)
        reopened.removeMessages([secondAgain])
        book.reload()
        summary = book.summary(of: profile.chatId)
        XCTAssertEqual(summary.reactions, 1)
        XCTAssertEqual(summary.mentions, 1, "a deleted message kept its marks")

        let chatAgain = try profile.currentChat()
        reopened.removeAllMessages(in: chatAgain, removeChat: false)
        book.reload()
        XCTAssertTrue(book.summary(of: profile.chatId).isEmpty, "a cleared history kept its marks")
        XCTAssertEqual(profile.markRows(), 0)
    }

    /// A large group: 10 000 messages and 500 unread mentions. The summary comes from the marks alone (the same with the
    /// messages gone), the first is the oldest, and a row reads the book's memory, not Realm.
    func testALargeGroupCountsFromItsMarksAlone() throws {
        let profile = try makeProfile()
        let messages = try profile.addTexts(10_000)
        var oldest: String?
        for index in stride(from: 9_980, through: 0, by: -20) {
            profile.realmManager.addChatBadgeMention(on: messages[index], author: "K_A")
            oldest = messages[index].uniqueIdentifier
        }
        XCTAssertEqual(profile.markRows(), 500)
        let firstId = messages[0].uniqueIdentifier

        let objects = OCTSubmanagerObjectsMock(realm: profile.realmManager.realm)
        kept.append(objects)
        let started = Date()
        let book = ChatBadgeBook(objects: objects)
        let took = Date().timeIntervalSince(started)
        XCTAssertEqual(book.summary(of: profile.chatId).mentions, 500)
        XCTAssertEqual(book.summary(of: profile.chatId).mentionTarget, messages[0].uniqueIdentifier)
        XCTAssertEqual(oldest, messages[0].uniqueIdentifier)
        XCTAssertLessThan(took, 2.0, "reading 500 marks took \(took) s")

        profile.deleteMessagesBehindTheMarks()
        book.reload()
        XCTAssertEqual(book.summary(of: profile.chatId).mentions, 500, "the summary read the messages")

        // The marks go behind the book's back, with no turn of the loop to tell it: a row still shows what it holds.
        profile.deleteMarksBehindTheBook()
        var entry = ChatBadgesTests.entry(id: profile.chatId, unread: 0)
        book.show(on: &entry)
        XCTAssertEqual(entry.mentionCount, 500, "the row asked Realm")
        XCTAssertEqual(entry.mentionTarget, firstId)
    }

    /// §2.3: a key blocked takes its marks, reactions and mentions, in every chat; the marks of other keys stay.
    func testABlockedKeyLeavesItsMarksInEveryChat() throws {
        let profile = try makeProfile()
        let other = try XCTUnwrap(profile.realmManager.getOrCreateGroupChat(withGroupNumber: 1,
                                                                            chatIdHex: String(repeating: "CD", count: 32),
                                                                            groupName: "Reading circle",
                                                                            privacyState: .private))
        let first = try profile.addText(at: 100)
        let second = try profile.addText(at: 200)
        let elsewhere = try XCTUnwrap(profile.realmManager.addGroupSyncedMessage(withText: "Salam", type: .normal, chat: other,
                                                                                 peerId: 1, peerName: "Amina",
                                                                                 senderPubkeyHex: "K_A", messageId: 0,
                                                                                 dateInterval: 300))
        profile.realmManager.setChatBadgeReaction(on: first, actor: "K_A", emoji: "\u{1F44D}")
        profile.realmManager.setChatBadgeReaction(on: first, actor: "K_B", emoji: "\u{1F525}")
        profile.realmManager.addChatBadgeMention(on: second, author: "K_A")
        profile.realmManager.addChatBadgeMention(on: elsewhere, author: "K_A")
        let objects = OCTSubmanagerObjectsMock(realm: profile.realmManager.realm)
        kept.append(objects)
        let book = ChatBadgeBook(objects: objects)
        XCTAssertEqual(profile.markRows(), 4)

        book.dropMarks(of: "k_a")
        XCTAssertEqual(book.summary(of: profile.chatId).reactions, 1)
        XCTAssertEqual(book.summary(of: profile.chatId).reactionEmoji, "\u{1F525}")
        XCTAssertEqual(book.summary(of: profile.chatId).mentions, 0, "the blocked key kept its mention")
        XCTAssertTrue(book.summary(of: other.uniqueIdentifier).isEmpty, "the blocked key kept its mark in another chat")
        book.reload()
        XCTAssertEqual(profile.markRows(), 1, "the marks of the blocked key were not written away")
    }

    // MARK: - The row

    /// The flags from the start edge: transit, the disc of the newest emoji, the `@`, the count; the pin gives way to
    /// them (D7). Mirrored right to left, the count stays at the end edge. Spoken with their counts.
    func testANewReactionIsADiscBeforeTheMentionAndTheCount() throws {
        var entry = ChatBadgesTests.entry(id: "g1", unread: 3)
        entry.pinOrder = 1
        entry.reactionCount = 2
        entry.reactionEmoji = "\u{2764}\u{FE0F}"
        entry.mentionCount = 1
        for rightToLeft in [false, true] {
            let cell = ChatBadgesTests.row(entry, rightToLeft: rightToLeft, style: .light)
            let flags = try XCTUnwrap(ChatBadgesTests.flagStack(in: cell))
            let shown = flags.arrangedSubviews.filter { !$0.isHidden }
            XCTAssertEqual(shown.map { String(describing: type(of: $0)) }, ["AirReactionDisc", "AirAtFlag", "AirCountBadge"])
            let xs = shown.map { $0.convert($0.bounds, to: cell).midX }
            XCTAssertEqual(xs, rightToLeft ? xs.sorted(by: >) : xs.sorted(), "the flags are out of their order")
        }

        var pinned = ChatBadgesTests.entry(id: "g2", unread: 0)
        pinned.pinOrder = 1
        let quiet = try XCTUnwrap(ChatBadgesTests.flagStack(in: ChatBadgesTests.row(pinned, rightToLeft: false, style: .light)))
        XCTAssertEqual(quiet.arrangedSubviews.filter { !$0.isHidden }.map { String(describing: type(of: $0)) }, ["UIImageView"],
                       "a pinned chat without marks shows its pin")

        let spoken = AirRowCell.accessibilityText(for: entry, reach: "")
        XCTAssertTrue(spoken.contains(String(localized: "air_badge_reactions_a11y", 2)), spoken)
        XCTAssertTrue(spoken.contains(String(localized: "air_badge_mentions_a11y", 1)), spoken)
        let unread = try XCTUnwrap(spoken.range(of: String(localized: "air_unread_a11y", AirCountBadge.countText(3))))
        let reactions = try XCTUnwrap(spoken.range(of: String(localized: "air_badge_reactions_a11y", 2)))
        XCTAssertLessThan(unread.lowerBound, reactions.lowerBound, "the marks come after the unread part")
    }

    /// KHANDAQ (redesign v2, C02, §3): a muted chat shows the kit's bell off after its preview, in the second ink, on
    /// either side, and VoiceOver hears "muted" right after the pinned word; the flags stay as they are.
    func testAMutedChatShowsTheBellOffAfterItsPreviewAndSaysMuted() throws {
        var muted = ChatBadgesTests.entry(id: "g3", unread: 2)
        muted.isMuted = true
        muted.pinOrder = 1
        let loud = ChatBadgesTests.entry(id: "g4", unread: 2)
        for rightToLeft in [false, true] {
            let cell = ChatBadgesTests.row(muted, rightToLeft: rightToLeft, style: .light)
            let bell = try XCTUnwrap(ChatBadgesTests.view(in: cell) { $0.accessibilityIdentifier == "air.row.muted" })
            XCTAssertFalse(bell.isHidden, "no bell off on a muted chat")
            XCTAssertEqual((bell as? UIImageView)?.tintColor, KQColor.ink2)
            XCTAssertEqual(bell.bounds.width, KQSize.iconSmall, accuracy: 0.5)
            let preview = try XCTUnwrap(ChatBadgesTests.view(in: cell) { ($0 as? UILabel)?.text == muted.preview })
            let bellFrame = bell.convert(bell.bounds, to: cell)
            let previewFrame = preview.convert(preview.bounds, to: cell)
            if rightToLeft {
                XCTAssertLessThanOrEqual(bellFrame.maxX, previewFrame.minX + 0.5, "the bell is not after the preview")
            }
            else {
                XCTAssertGreaterThanOrEqual(bellFrame.minX, previewFrame.maxX - 0.5,
                                            "the bell is not after the preview")
            }
            let flags = try XCTUnwrap(ChatBadgesTests.flagStack(in: cell))
            XCTAssertEqual(flags.arrangedSubviews.filter { !$0.isHidden }.map { String(describing: type(of: $0)) },
                           ["AirCountBadge"], "the bell is not one of the flags")
        }
        let quiet = ChatBadgesTests.row(loud, rightToLeft: false, style: .light)
        let silent = ChatBadgesTests.view(in: quiet) { $0.accessibilityIdentifier == "air.row.muted" }
        XCTAssertEqual(silent?.isHidden, true, "a bell off on a chat that is not muted")

        let spoken = AirRowCell.accessibilityText(for: muted, reach: "")
        let pinned = try XCTUnwrap(spoken.range(of: String(localized: "air_pinned_a11y")))
        let word = try XCTUnwrap(spoken.range(of: String(localized: "air_row_muted")), spoken)
        let unread = try XCTUnwrap(spoken.range(of: String(localized: "air_unread_a11y", AirCountBadge.countText(2))))
        XCTAssertLessThan(pinned.lowerBound, word.lowerBound, "muted comes after the pinned word")
        XCTAssertLessThan(word.lowerBound, unread.lowerBound, "muted comes before the unread part")
        XCTAssertFalse(AirRowCell.accessibilityText(for: loud, reach: "").contains(String(localized: "air_row_muted")))
        XCTAssertNotEqual(String(localized: "air_row_muted"), "air_row_muted", "the word is not in the strings")
    }

    /// KHANDAQ (task 59): a mark the row hides gives way to the stack it stands in, which lays a hidden view out at no
    /// width: a row that shows every mark it has, hides them, shows its pin alone and does it all again breaks no
    /// constraint. With the side of a mark required, a stack that hides it asks for a width of 0 against it
    /// ('UISV-hiding'), and the layout stands on whichever of the two UIKit breaks.
    func testARowShowsAndHidesItsMarksBreakingNoConstraint() throws {
        try BrokenConstraintsLog.assertItSeesAConstraintBrokenOnPurpose()
        let plain = ChatBadgesTests.entry(id: "g6", unread: 0)
        var every = ChatBadgesTests.entry(id: "g6", unread: 3, delivery: .transit, transit: 2)
        every.reactionCount = 1
        every.reactionEmoji = "\u{1F44D}"
        every.mentionCount = 1
        every.isMuted = true
        every.isClosedTopic = true
        var pinned = ChatBadgesTests.entry(id: "g6", unread: 0, delivery: .sent)
        pinned.pinOrder = 1
        let cell = ChatBadgesTests.row(plain, rightToLeft: false, style: .light)
        // What the first layout of a row breaks is not counted, as for the list (ChatPinsTests): the changes are.
        let start = Date()
        for entry in [every, plain, pinned, every, pinned, plain] {
            cell.configure(with: entry, photo: nil)
            cell.setNeedsLayout()
            cell.layoutIfNeeded()
        }
        let words = try BrokenConstraintsLog.messages(since: start).prefix(3).joined(separator: "\n\n")
        XCTAssertEqual(try BrokenConstraintsLog.count(since: start), 0,
                       "the marks of the row broke constraints as they came and went: \(words.prefix(4000))")
    }

    /// KHANDAQ (task 59): the list configures its rows inside animations (the band of the network coming or going, a
    /// pinned row's move, a screen's transition), so a row's marks are hidden and shown inside them, hidden again while
    /// hidden already. Shown once more, our delivery mark stands 4 before the words of the line and the flag of messages
    /// in transit 6 before the pin, the mark the side of a small icon and the flag with its count. A screenshot of the
    /// list showed both clocks where the view after them begins: over the first letter of a draft and over the pin
    /// (01.01.2027). A draft has no mark since (docs/CHATLIST-LINE.md rule 14); the line of a message keeps both.
    func testAMarkShownAgainStandsBeforeTheWordsAndTheTransitFlagBeforeThePin() throws {
        var plain = ChatBadgesTests.entry(id: "g7", unread: 0)
        plain.pinOrder = 1
        var waiting = ChatBadgesTests.entry(id: "g7", unread: 0, preview: "and the water", delivery: .transit, transit: 1)
        waiting.pinOrder = 1
        let cell = ChatBadgesTests.row(plain, rightToLeft: false, style: .light)
        for entry in [plain, plain, waiting, plain, plain, waiting] {
            UIView.animate(withDuration: 0.2) {
                cell.configure(with: entry, photo: nil)
                cell.layoutIfNeeded()
            }
        }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.5))
        cell.setNeedsLayout()
        cell.layoutIfNeeded()

        let mark = try XCTUnwrap(ChatBadgesTests.view(in: cell) { $0.accessibilityIdentifier == "air.row.delivery" })
        let words = try XCTUnwrap(ChatBadgesTests.view(in: cell) { ($0 as? UILabel)?.text == waiting.preview })
        let flag = try XCTUnwrap(ChatBadgesTests.view(in: cell) { $0.accessibilityIdentifier == "air.row.transit" })
        let pin = try XCTUnwrap(ChatBadgesTests.view(in: cell) { $0.accessibilityIdentifier == "air.row.pin" })
        for (view, name) in [(mark, "mark"), (words, "words"), (flag, "flag"), (pin, "pin")] {
            XCTAssertFalse(view.isHidden, "the \(name) is hidden")
        }
        let frame = { (view: UIView) in view.convert(view.bounds, to: cell) }
        XCTAssertEqual(frame(mark).width, KQSize.iconSmall, accuracy: 0.5, "the mark is not a small icon wide")
        XCTAssertEqual(frame(words).minX - frame(mark).maxX, KQSpace.x4, accuracy: 0.5, "the mark is not 4 before the words")
        XCTAssertGreaterThan(frame(flag).width, KQSize.iconSmall + KQSpace.x4, "the flag shows no count")
        XCTAssertEqual(frame(pin).minX - frame(flag).maxX, KQSpace.x6, accuracy: 0.5, "the flag is not 6 before the pin")
        XCTAssertEqual(frame(pin).width, KQSize.iconSmall, accuracy: 0.5, "the pin is not a small icon wide")
    }

    /// KHANDAQ (task 59, docs/CHATLIST-LINE.md rule 14): the mark of our last message stands before the words of a
    /// message only. A row whose line shows a draft or typing has none, as on the desktop: nothing of a draft went
    /// anywhere, and typing is theirs; a hint has no message. The entry keeps the delivery of its last message, and
    /// VoiceOver hears the mark the row shows and no other.
    func testNoMarkOfOursStandsBeforeADraftOrTyping() throws {
        let deliveries: [AirDelivery] = [.transit, .sent, .delivered, .seen]
        let others: [AirEntry.PreviewStyle] = [.draft, .typing, .hint]
        for delivery in deliveries {
            XCTAssertEqual(ChatBadgesTests.entry(id: "g8", unread: 0, delivery: delivery).shownDelivery, delivery)
            for style in others {
                let entry = ChatBadgesTests.entry(id: "g8", unread: 0, style: style, delivery: delivery)
                XCTAssertNil(entry.shownDelivery, "the line \(style) shows the mark \(delivery)")
                XCTAssertEqual(entry.lastDelivery, delivery)
            }
        }

        let message = ChatBadgesTests.entry(id: "g8", unread: 0, delivery: .delivered)
        let cell = ChatBadgesTests.row(message, rightToLeft: false, style: .light)
        let mark = try XCTUnwrap(ChatBadgesTests.view(in: cell) { $0.accessibilityIdentifier == "air.row.delivery" })
        let delivered = String(localized: "air_delivery_delivered")
        XCTAssertFalse(mark.isHidden, "the line of a message shows no mark of ours")
        XCTAssertTrue(AirRowCell.accessibilityText(for: message, reach: "").contains(delivered))
        let lines: [(AirEntry.PreviewStyle, String)] = [(.draft, "Draft: and the water"), (.typing, "typing")]
        for (style, words) in lines {
            let entry = ChatBadgesTests.entry(id: "g8", unread: 0, preview: words, style: style, delivery: .delivered)
            cell.configure(with: entry, photo: nil)
            cell.layoutIfNeeded()
            XCTAssertTrue(mark.isHidden, "the line \(style) shows the mark of our last message")
            XCTAssertFalse(AirRowCell.accessibilityText(for: entry, reach: "").contains(delivered),
                           "VoiceOver hears a mark the line \(style) does not show")
        }
        cell.configure(with: message, photo: nil)
        cell.layoutIfNeeded()
        XCTAssertFalse(mark.isHidden, "the mark of a message does not come back after a draft")
    }

    /// The pictures of the row: a group with a new reaction, a mention and unread messages, and one with the mention
    /// alone, in the light and in the dark, left to right and in Arabic right to left.
    func testThePicturesOfTheRow() throws {
        var both = ChatBadgesTests.entry(id: "g1", unread: 12)
        both.reactionCount = 3
        both.reactionEmoji = "\u{1F44D}"
        both.mentionCount = 2
        both.pinOrder = 1
        var mentionOnly = ChatBadgesTests.entry(id: "g2", unread: 0)
        mentionOnly.mentionCount = 1
        mentionOnly.pinOrder = 2
        var arabic = ChatBadgesTests.entry(id: "g3", unread: 4, title: "دروس الجمعة", preview: "نلتقي عند البوابة")
        arabic.reactionCount = 1
        arabic.reactionEmoji = "\u{2764}\u{FE0F}"
        arabic.mentionCount = 1
        for style in [UIUserInterfaceStyle.light, .dark] {
            let name = style == .dark ? "dark" : "light"
            for (entry, rightToLeft, label) in [(both, false, "ltr"), (mentionOnly, false, "ltr-mention"), (arabic, true, "rtl")] {
                let cell = ChatBadgesTests.row(entry, rightToLeft: rightToLeft, style: style)
                XCTAssertNotNil(ChatBadgesTests.flagStack(in: cell))
                try ChatBadgesTests.shoot(cell, name: "row-\(label)-\(name)")
            }
        }
    }

    /// The iPad's list (ChatListCell) shows the same marks: the disc and the `@` before the count, the pin after the name
    /// only where none of them stands; pictures in the light and the dark, left to right and right to left.
    func testThePicturesOfTheIpadRow() throws {
        let model = ChatListCellModel()
        model.nickname = "Book club"
        model.message = "See you at six"
        model.dateText = "18:05"
        model.unreadCount = 12
        model.isUnread = true
        model.isPinned = true
        model.reactionCount = 2
        model.reactionEmoji = "\u{2764}\u{FE0F}"
        model.mentionCount = 1
        for style in [UIUserInterfaceStyle.light, .dark] {
            for rightToLeft in [false, true] {
                let themeName = style == .dark ? "dark-theme" : "default-theme"
                let path = try XCTUnwrap(Bundle.main.path(forResource: themeName, ofType: "yaml"))
                let theme = try Theme(yamlString: try String(contentsOfFile: path, encoding: .utf8))
                let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 420, height: 200))
                window.overrideUserInterfaceStyle = style
                let cell = ChatListCell()
                cell.overrideUserInterfaceStyle = style
                if rightToLeft {
                    cell.forceRightToLeft()
                }
                window.addSubview(cell)
                window.isHidden = false
                cell.setupWithTheme(theme, model: model)
                cell.frame = CGRect(x: 0, y: 0, width: 420, height: 72)
                cell.layoutIfNeeded()
                let disc = try XCTUnwrap(ChatBadgesTests.first(AirReactionDisc.self, in: cell))
                let at = try XCTUnwrap(ChatBadgesTests.first(AirAtFlag.self, in: cell))
                let count = try XCTUnwrap(ChatBadgesTests.label(saying: "12", in: cell), "no unread count")
                XCTAssertFalse(disc.isHidden || at.isHidden || count.isHidden)
                let xs = [disc, at, count].map { $0.convert($0.bounds, to: cell).midX }
                XCTAssertEqual(xs, rightToLeft ? xs.sorted(by: >) : xs.sorted(), "the marks are out of their order")
                XCTAssertFalse(ChatBadgesTests.showsAPin(cell), "the pin did not give way to the marks")
                try ChatBadgesTests.shoot(cell, name: "ipad-\(rightToLeft ? "rtl" : "ltr")-\(style == .dark ? "dark" : "light")")
                window.isHidden = true
            }
        }

        let quiet = ChatListCellModel()
        quiet.nickname = "Book club"
        quiet.message = "See you at six"
        quiet.dateText = "18:05"
        quiet.isPinned = true
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let cell = ChatListCell()
        cell.setupWithTheme(try Theme(yamlString: try String(contentsOfFile: path, encoding: .utf8)), model: quiet)
        XCTAssertTrue(ChatBadgesTests.showsAPin(cell), "a pinned chat without marks lost its pin")
        XCTAssertTrue(try XCTUnwrap(ChatBadgesTests.first(AirReactionDisc.self, in: cell)).isHidden)
    }

    // MARK: - Seen

    /// A row with a mark half on the screen of a conversation in front is seen and leaves the book; one off the screen
    /// stays. Off the screen, or with the app behind, nothing is seen.
    func testAnEntrySeenOnTheScreenLeavesTheBookAndOneAboveStays() throws {
        let (profile, book, log) = try conversation(rows: 40)
        // The newest stands at the foot: the 10 newest are on the screen.
        let visible = profile.messages[38]
        let above = profile.messages[5]
        profile.realmManager.addChatBadgeMention(on: visible, author: "K_A")
        profile.realmManager.addChatBadgeMention(on: above, author: "K_A")
        book.reload()
        let jumps = log.jumps(book: book)

        jumps.isOnScreen = false
        jumps.checkSeen()
        XCTAssertEqual(book.summary(of: profile.chatId).mentions, 2, "a conversation off the screen saw a message")

        ChatBadgeJumps.appIsActive = { false }
        jumps.isOnScreen = true
        jumps.checkSeen()
        XCTAssertEqual(book.summary(of: profile.chatId).mentions, 2, "a conversation behind the app saw a message")

        ChatBadgeJumps.appIsActive = { true }
        jumps.checkSeen()
        XCTAssertEqual(book.summary(of: profile.chatId).mentions, 1)
        XCTAssertEqual(book.summary(of: profile.chatId).mentionTarget, above.uniqueIdentifier)
        book.reload()
        XCTAssertEqual(book.summary(of: profile.chatId).mentions, 1, "the seen mark was not written")
    }

    // MARK: - The buttons

    /// Each button goes to the first of its kind in the log and counts down as they are seen; the reaction button stands
    /// above the `@`; Select hides both; Mark all as read takes its kind alone; a mark whose message the log no longer
    /// shows leaves its button. A button stays hidden while a look is due.
    func testTheButtonsGoToTheFirstOfTheirKindAndCountDown() throws {
        let (profile, book, log) = try conversation(rows: 60)
        // All above the screen, which shows the 10 newest (50 to 59).
        for index in [30, 10, 20] {
            profile.realmManager.addChatBadgeMention(on: profile.messages[index], author: "K_A")
        }
        profile.realmManager.setChatBadgeReaction(on: profile.messages[15], actor: "K_A", emoji: "\u{1F525}")
        profile.realmManager.setChatBadgeReaction(on: profile.messages[25], actor: "K_B", emoji: "\u{2764}\u{FE0F}")
        book.reload()
        let jumps = log.jumps(book: book)
        jumps.isOnScreen = true
        jumps.checkSeen()

        XCTAssertTrue(jumps.stack.arrangedSubviews == [jumps.reactionButton, jumps.mentionButton] as [UIView],
                      "the reaction button stands above the @")
        XCTAssertFalse(jumps.mentionButton.isHidden)
        XCTAssertFalse(jumps.reactionButton.isHidden)
        XCTAssertEqual(jumps.mentionButton.accessibilityLabel, String(localized: "air_badge_next_mention", 3))
        XCTAssertEqual(jumps.reactionButton.glyphText, "\u{2764}\u{FE0F}")

        XCTAssertTrue(jumps.goToNext(.mention))
        XCTAssertEqual(log.jumped, [profile.messages[10].uniqueIdentifier], "the oldest mention is the first")
        book.seen(messages: [profile.messages[10].uniqueIdentifier], in: profile.chatId)
        jumps.goToNext(.mention)
        XCTAssertEqual(log.jumped.last, profile.messages[20].uniqueIdentifier)
        jumps.checkSeen()
        XCTAssertEqual(jumps.mentionButton.accessibilityLabel, String(localized: "air_badge_next_mention", 2))

        log.editing = true
        jumps.refresh()
        XCTAssertTrue(jumps.mentionButton.isHidden && jumps.reactionButton.isHidden, "Select shows a button")
        log.editing = false

        jumps.markAllRead(.reaction)
        XCTAssertEqual(book.summary(of: profile.chatId).reactions, 0)
        XCTAssertEqual(book.summary(of: profile.chatId).mentions, 2, "Mark all as read took the other kind")
        XCTAssertTrue(jumps.reactionButton.isHidden)

        log.gone = [profile.messages[20].uniqueIdentifier]
        XCTAssertTrue(jumps.goToNext(.mention))
        XCTAssertEqual(log.jumped.last, profile.messages[30].uniqueIdentifier, "a mark whose message is gone was not passed")
        XCTAssertEqual(book.summary(of: profile.chatId).mentions, 1)

        jumps.markAllRead(.mention)
        XCTAssertTrue(jumps.stack.isHidden)
        profile.realmManager.addChatBadgeMention(on: profile.messages[59], author: "K_A")
        book.reload()
        jumps.scheduleSeenCheck()
        jumps.refresh()
        XCTAssertTrue(jumps.mentionButton.isHidden, "a button showed for a mark the look was due to see")
        jumps.checkSeen()
        XCTAssertTrue(jumps.mentionButton.isHidden, "a mark on the screen was not seen")
        XCTAssertEqual(profile.markRows(), 0)
    }

    /// The pictures of the buttons: both, in the light and in the dark, left to right and right to left.
    func testThePicturesOfTheButtons() throws {
        let (profile, book, log) = try conversation(rows: 60)
        profile.realmManager.addChatBadgeMention(on: profile.messages[10], author: "K_A")
        for index in [41, 42, 43] {
            profile.realmManager.setChatBadgeReaction(on: profile.messages[index], actor: "K_\(index)", emoji: "\u{1F44D}")
        }
        book.reload()
        let jumps = log.jumps(book: book)
        jumps.isOnScreen = true
        jumps.checkSeen()
        for style in [UIUserInterfaceStyle.light, .dark] {
            for rightToLeft in [false, true] {
                let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 120, height: 200))
                window.overrideUserInterfaceStyle = style
                let ground = UIView(frame: window.bounds)
                ground.overrideUserInterfaceStyle = style
                ground.backgroundColor = KQColor.surface
                window.addSubview(ground)
                let anchor = UIView()
                ground.addSubview(anchor)
                anchor.frame = CGRect(x: 52, y: 196, width: 44, height: 0)
                jumps.stack.removeFromSuperview()
                jumps.install(in: ground, above: anchor)
                if rightToLeft {
                    ground.forceRightToLeft()
                }
                window.isHidden = false
                ground.layoutIfNeeded()
                XCTAssertFalse(jumps.stack.isHidden)
                try ChatBadgesTests.shoot(ground, name: "buttons-\(rightToLeft ? "rtl" : "ltr")-\(style == .dark ? "dark" : "light")")
                window.isHidden = true
            }
        }
    }

    // MARK: - The open

    /// A chat opened from its row with nothing unread stands at its first mention, else at its first reaction; with
    /// unread messages, at the unread line as before.
    func testAChatOpenedWithNothingUnreadStandsAtItsFirstMention() {
        var entry = ChatBadgesTests.entry(id: "c1", unread: 0)
        entry.reactionCount = 1
        entry.reactionTarget = "m1"
        entry.mentionCount = 1
        entry.mentionTarget = "m4"
        ChatBadgeRows.pendOpen(of: entry, chatId: "c1")
        XCTAssertEqual(GlobalSearchScrollTarget.take(forChatId: "c1"), "m4")

        entry.mentionCount = 0
        entry.mentionTarget = nil
        ChatBadgeRows.pendOpen(of: entry, chatId: "c1")
        XCTAssertEqual(GlobalSearchScrollTarget.take(forChatId: "c1"), "m1")

        entry = ChatBadgesTests.entry(id: "c1", unread: 2)
        entry.mentionTarget = "m4"
        ChatBadgeRows.pendOpen(of: entry, chatId: "c1")
        XCTAssertNil(GlobalSearchScrollTarget.take(forChatId: "c1"), "unread messages open at the unread line")
    }

    // MARK: - Helpers

    private func makeProfile() throws -> BadgeProfile {
        let profile = try BadgeProfile()
        profiles.append(profile)
        return profile
    }

    /// A conversation of `rows` rows of 60 points in a log 600 high, newest at the foot as the logs are.
    private func conversation(rows: Int) throws -> (BadgeProfile, ChatBadgeBook, BadgeLog) {
        let profile = try makeProfile()
        profile.messages = try profile.addTexts(rows)
        let objects = OCTSubmanagerObjectsMock(realm: profile.realmManager.realm)
        let book = ChatBadgeBook(objects: objects)
        let log = BadgeLog(ids: profile.messages.map { $0.uniqueIdentifier }, chatId: profile.chatId)
        kept += [objects, log]
        return (profile, book, log)
    }

    static func entry(id: String, unread: Int, title: String = "Book club", preview: String = "See you at six",
                      style: AirEntry.PreviewStyle = .message, delivery: AirDelivery? = nil, transit: Int = 0) -> AirEntry {
        return AirEntry(id: id, kind: .group, title: title, reach: .group(online: 4), preview: preview, previewStyle: style,
                        lastDelivery: delivery, timeText: "18:05", activity: 1, transitCount: transit, unreadCount: unread,
                        isFavorite: false, avatarData: nil, tone: 2)
    }

    static func row(_ entry: AirEntry, rightToLeft: Bool, style: UIUserInterfaceStyle) -> AirRowCell {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 375, height: 200))
        window.overrideUserInterfaceStyle = style
        let cell = AirRowCell(style: .default, reuseIdentifier: nil)
        // On the cell itself as well: a window of a test has no scene to hand its traits down before the picture.
        cell.overrideUserInterfaceStyle = style
        if rightToLeft {
            cell.forceRightToLeft()
        }
        cell.configure(with: entry, photo: nil)
        window.addSubview(cell)
        window.isHidden = false
        cell.frame = CGRect(x: 0, y: 0, width: 375, height: 76)
        cell.layoutIfNeeded()
        return cell
    }

    static func first<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let found = subview as? T {
                return found
            }
            if let found = first(type, in: subview) {
                return found
            }
        }
        return nil
    }

    static func label(saying text: String, in view: UIView) -> UILabel? {
        for subview in view.subviews {
            if let label = subview as? UILabel, label.text == text {
                return label
            }
            if let found = label(saying: text, in: subview) {
                return found
            }
        }
        return nil
    }

    /// Whether the cell shows its pin: a small picture shown outside the photo (the star and the arrow are not shown
    /// here, and the pin is 14 points).
    static func showsAPin(_ view: UIView) -> Bool {
        for subview in view.subviews where !subview.isHidden && !(subview is ImageViewWithStatus) {
            if let picture = (subview as? UIImageView)?.image, picture.size.width <= 16 {
                return true
            }
            if showsAPin(subview) {
                return true
            }
        }
        return false
    }

    /// The first view under `view` that `matches`, depth first.
    static func view(in view: UIView, where matches: (UIView) -> Bool) -> UIView? {
        for subview in view.subviews {
            if matches(subview) {
                return subview
            }
            if let found = self.view(in: subview, where: matches) {
                return found
            }
        }
        return nil
    }

    /// The stack of the flags of a row: the one that holds the unread count.
    static func flagStack(in view: UIView) -> UIStackView? {
        for subview in view.subviews {
            if let stack = subview as? UIStackView, stack.arrangedSubviews.contains(where: { $0 is AirCountBadge }),
               stack.arrangedSubviews.contains(where: { $0 is AirReactionDisc }) {
                return stack
            }
            if let found = flagStack(in: subview) {
                return found
            }
        }
        return nil
    }

    /// Writes the picture of `view` as <name>.png into KQ_BADGE_SHOTS, when it is set.
    static func shoot(_ view: UIView, name: String) throws {
        guard let folder = ProcessInfo.processInfo.environment["KQ_BADGE_SHOTS"], !folder.isEmpty else {
            return
        }
        let renderer = UIGraphicsImageRenderer(bounds: view.bounds)
        let image = renderer.image { _ in
            view.drawHierarchy(in: view.bounds, afterScreenUpdates: true)
        }
        let data = try XCTUnwrap(UIImagePNGRepresentation(image))
        try data.write(to: URL(fileURLWithPath: folder).appendingPathComponent(name + ".png"))
    }

    /// tools/chatlist-badges/badge_vectors.json in the checkout the tests were built from.
    private static func section(_ name: String) throws -> [[String: Any]] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/chatlist-badges/badge_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        let root = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let cases = try XCTUnwrap(root["cases"] as? [String: Any])
        return try XCTUnwrap(cases[name] as? [[String: Any]], "no section \(name)")
    }
}

/// One chat of a vector: its messages in the order the log shows them and the events, put through the rules objcTox asks
/// when it stores a reaction or a message (OCTChatBadgeRules) and the marks the list reads (ChatBadges).
private final class VectorChat {
    private let isGroup: Bool
    private let me: String
    private var blocked: Set<String>
    private var hidden: Set<String>
    private var messages: [String: [String: Any]] = [:]
    private var order: [String] = []
    /// The place of each message in the log: what sortTimestamp is to the app.
    private var places: [String: Double] = [:]
    private var reactions: [String: [String: String]] = [:]
    private var seen = Set<String>()
    private var clock: Double = 0
    private(set) var badges = ChatBadges()

    init(_ vector: [String: Any]) {
        isGroup = vector["kind"] as? String == "group"
        me = vector["me"] as? String ?? "K_ME"
        blocked = Set(vector["blocked"] as? [String] ?? [])
        hidden = Set(vector["hidden"] as? [String] ?? [])
        for message in vector["messages"] as? [[String: Any]] ?? [] {
            add(message, counts: false)
        }
    }

    func run(_ event: [String: Any]) {
        clock += 1
        let message = event["msg"] as? String ?? ""
        switch event["do"] as? String ?? "" {
            case "message":
                var fields = event
                fields["do"] = nil
                add(fields, counts: true)
            case "react":
                react(message, by: event["by"] as? String ?? "", emoji: event["emoji"] as? String)
            case "unreact":
                react(message, by: event["by"] as? String ?? "", emoji: nil)
            case "edit":
                edit(message, mentions: event["mentions"] as? [String] ?? [], replyTo: event["replyTo"] as? String)
            case "seen":
                if messages[message] != nil {
                    seen.insert(message)
                    badges.drop(messages: [message])
                }
            case "delete":
                if messages[message] != nil {
                    messages[message] = nil
                    order.removeAll { $0 == message }
                    badges.drop(messages: [message])
                }
            case "block":
                let key = event["key"] as? String ?? ""
                blocked.insert(key)
                badges.drop(actor: key)
            case "markMentionsRead":
                seen.formUnion(badges.messages(of: .mention))
                badges.drop(kind: .mention)
            case "markReactionsSeen":
                badges.drop(kind: .reaction)
            case "clearHistory":
                messages = [:]
                order = []
                badges.clear()
            default:
                XCTFail("unknown event \(event)")
        }
    }

    private func isOurs(_ message: [String: Any]) -> Bool {
        return message["author"] as? String == me
    }

    private func isBlocked(_ key: String) -> Bool {
        return blocked.contains(key) || hidden.contains(key)
    }

    private func mentionsUs(_ message: [String: Any]) -> Bool {
        let author = message["author"] as? String ?? ""
        let namesUs = (message["mentions"] as? [String] ?? []).contains(me) || message["replyTo"] as? String == me
        return OCTChatBadgeRules.mentionsUs(inGroup: isGroup, ours: isOurs(message), isPrivate: message["private"] as? Bool ?? false,
                                            authorBlocked: isBlocked(author), namesUs: namesUs)
    }

    private func add(_ message: [String: Any], counts: Bool) {
        guard let id = message["id"] as? String, messages[id] == nil else {
            return
        }
        messages[id] = message
        // What it holds already: a reaction that comes again is no new one (r8).
        reactions[id] = message["reactions"] as? [String: String] ?? [:]
        let at = min(message["at"] as? Int ?? order.count, order.count)
        // A place between its neighbours, as a message the history brings takes its time among the others.
        let before = at > 0 ? places[order[at - 1]] ?? 0 : 0
        let after = at < order.count ? places[order[at]] ?? before + 2 : before + 2
        places[id] = (before + after) / 2
        order.insert(id, at: at)
        if !counts {
            seen.insert(id)
        }
        else if mentionsUs(message) {
            badges.addMention(message: id, order: places[id] ?? 0, author: message["author"] as? String ?? "", came: clock)
        }
    }

    private func react(_ id: String, by reactor: String, emoji: String?) {
        guard let message = messages[id] else {
            return
        }
        var held = reactions[id] ?? [:]
        if let emoji = emoji, held[reactor] == emoji {
            return
        }
        held[reactor] = emoji
        reactions[id] = held
        let counts = OCTChatBadgeRules.reactionCounts(onOurs: isOurs(message), fromUs: reactor == me, blocked: isBlocked(reactor))
        badges.setReaction(message: id, order: places[id] ?? 0, actor: reactor, emoji: counts ? emoji : nil, came: clock)
    }

    private func edit(_ id: String, mentions: [String], replyTo: String?) {
        guard var message = messages[id] else {
            return
        }
        message["mentions"] = mentions
        if let replyTo = replyTo {
            message["replyTo"] = replyTo
        }
        messages[id] = message
        let listed = badges.messages(of: .mention).contains(id)
        let unseen = !seen.contains(id)
        switch OCTChatBadgeRules.mention(afterEditListed: listed, unseen: unseen, mentionsUsNow: mentionsUs(message)) {
            case .add:
                badges.addMention(message: id, order: places[id] ?? 0, author: message["author"] as? String ?? "", came: clock)
            case .drop:
                badges.drop(messages: [id])
            case .none:
                break
        }
    }
}

/// A profile of the test's own: objcTox's realm manager on a file in a folder of its own, one group chat in it.
private final class BadgeProfile {
    let directory: URL
    private(set) var realmManager: OCTRealmManager
    let chat: OCTChat
    var messages: [OCTMessageAbstract] = []

    var chatId: String {
        return chat.uniqueIdentifier
    }

    init() throws {
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("chat-badges-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        realmManager = try BadgeProfile.open(directory)
        chat = realmManager.getOrCreateGroupChat(withGroupNumber: 0, chatIdHex: String(repeating: "AB", count: 32),
                                                 groupName: "Book club", privacyState: .private)
    }

    static func open(_ directory: URL) throws -> OCTRealmManager {
        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        return try XCTUnwrap(managerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
    }

    /// The realm manager made again on the same file, as at a start of the app.
    func reopen() throws -> OCTRealmManager {
        realmManager = try BadgeProfile.open(directory)
        return realmManager
    }

    func addText(at time: TimeInterval) throws -> OCTMessageAbstract {
        return try XCTUnwrap(realmManager.addGroupSyncedMessage(withText: "Salam \(time)", type: .normal, chat: chat, peerId: 1,
                                                                peerName: "Amina", senderPubkeyHex: "K_A", messageId: 0,
                                                                dateInterval: time))
    }

    /// `count` texts in one write, the oldest first: index 0 is the oldest.
    func addTexts(_ count: Int) throws -> [OCTMessageAbstract] {
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let textClass = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self)
        let realm: RLMRealm = realmManager.realm
        var added: [OCTMessageAbstract] = []
        realm.beginWriteTransaction()
        for index in 0..<count {
            let text = textClass.init()
            text.text = "Message \(index)"
            let message = messageClass.init()
            message.dateInterval = 1_000_000 + TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            message.chatUniqueIdentifier = chatId
            message.messageText = text
            realm.add(message)
            added.append(message)
        }
        try realm.commitWriteTransaction()
        return added
    }

    /// A row as the realm manager now reads it (after a reopen, of the realm it opened).
    func message(_ id: String) throws -> OCTMessageAbstract {
        return unsafeBitCast(try XCTUnwrap(row("OCTMessageAbstract", id)), to: OCTMessageAbstract.self)
    }

    func currentChat() throws -> OCTChat {
        return unsafeBitCast(try XCTUnwrap(row("OCTChat", chatId)), to: OCTChat.self)
    }

    private func row(_ className: String, _ id: String) -> AnyObject? {
        guard let rowClass = NSClassFromString(className),
              let rows = realmManager.objects(with: rowClass, predicate: NSPredicate(format: "uniqueIdentifier == %@", id)),
              rows.count > 0 else {
            return nil
        }
        // The app's copy of the class (GroupTestBed says why): the callers read it through the declared interface.
        return rows.object(at: 0) as AnyObject
    }

    func markRows() -> Int {
        guard let badgeClass = NSClassFromString("OCTChatBadge") else {
            return -1
        }
        return Int(realmManager.objects(with: badgeClass, predicate: nil)?.count ?? 0)
    }

    func deleteMessagesBehindTheMarks() {
        deleteAll("OCTMessageAbstract")
    }

    func deleteMarksBehindTheBook() {
        deleteAll("OCTChatBadge")
    }

    private func deleteAll(_ className: String) {
        guard let rowClass = NSClassFromString(className), let rows = realmManager.objects(with: rowClass, predicate: nil) else {
            XCTFail("no \(className)")
            return
        }
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        realm.deleteObjects(rows)
        try? realm.commitWriteTransaction()
    }

    func remove() {
        try? FileManager.default.removeItem(at: directory)
    }
}

/// A log of a conversation: a flipped table of rows of 60 points, newest at the foot, in a window 600 high; what the jump
/// buttons ask of a controller.
private final class BadgeLog: NSObject, UITableViewDataSource {
    let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 600))
    let tableView = UITableView(frame: CGRect(x: 0, y: 0, width: 320, height: 600), style: .plain)
    /// Oldest first; the log shows the newest at row 0.
    let ids: [String]
    let chatId: String
    var jumped: [String] = []
    var gone = Set<String>()
    var editing = false

    init(ids: [String], chatId: String) {
        self.ids = ids
        self.chatId = chatId
        super.init()
        tableView.rowHeight = 60
        tableView.estimatedRowHeight = 60
        tableView.transform = CGAffineTransform(scaleX: 1, y: -1)
        tableView.contentInsetAdjustmentBehavior = .never
        tableView.register(UITableViewCell.self, forCellReuseIdentifier: "row")
        tableView.dataSource = self
        window.addSubview(tableView)
        window.isHidden = false
        tableView.reloadData()
        tableView.layoutIfNeeded()
    }

    func id(at indexPath: IndexPath) -> String {
        return ids[ids.count - 1 - indexPath.row]
    }

    func jumps(book: ChatBadgeBook) -> ChatBadgeJumps {
        return ChatBadgeJumps(chatId: chatId, book: book, tableView: tableView,
                              messageIds: { [unowned self] in [self.id(at: $0)] },
                              jump: { [unowned self] message in
                                  guard !self.gone.contains(message) else {
                                      return false
                                  }
                                  self.jumped.append(message)
                                  return true
                              },
                              suspended: { [unowned self] in self.editing })
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return ids.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        return tableView.dequeueReusableCell(withIdentifier: "row", for: indexPath)
    }
}
