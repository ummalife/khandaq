// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (wave 1, 30.11.2026): the long-press menu of a message as Telegram has it (owner's screenshots): your own text
 Reply, Edit, Pin, Copy Text, Translate, Forward, Delete, Select; someone else's the same without Edit; in a group
 Report on someone else's before Select. An item a message or the device has no use for is left out.
 */
final class ChatMessageMenuTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The items

    func testYourOwnTextHasTheItemsOfTelegramInTheirOrder() {
        var facts = text("See you at six")
        facts.canEdit = true

        XCTAssertEqual(ChatMessageMenu.items(for: facts),
                       [.reply, .edit, .pin, .copyText, .translate, .forward, .delete, .select])
    }

    func testSomeoneElsesTextHasNoEdit() {
        XCTAssertEqual(ChatMessageMenu.items(for: text("Salam")),
                       [.reply, .pin, .copyText, .translate, .forward, .delete, .select])
    }

    /// Before iOS 17.4 the system has no translation of its own, and the app sends the words nowhere.
    func testWithoutTheSystemsTranslationThereIsNoTranslate() {
        var facts = text("Salam")
        facts.canTranslate = false

        XCTAssertFalse(ChatMessageMenu.items(for: facts).contains(.translate))
        XCTAssertTrue(ChatMessageMenu.items(for: facts).contains(.copyText))
    }

    func testThePinnedMessageOffersUnpin() {
        var facts = text("Salam")
        facts.isPinned = true

        let items = ChatMessageMenu.items(for: facts)
        XCTAssertEqual(items.filter { $0 == .pin || $0 == .unpin }, [.unpin])
        XCTAssertEqual(items.firstIndex(of: .unpin), 1)
    }

    /// A photo without words copies the photo and has nothing to translate; one with a caption copies the caption.
    func testAPhotoCopiesItselfAndItsCaptionCopiesTheWords() {
        var photo = ChatMessageMenuFacts()
        photo.copied = .photo(path: "/tmp/photo.jpg")
        photo.canTranslate = true
        XCTAssertEqual(ChatMessageMenu.items(for: photo), [.reply, .pin, .copyPhoto, .forward, .delete, .select])

        XCTAssertEqual(ChatMessageMenu.items(for: text("From the trip")).filter { $0 == .copyText || $0 == .copyPhoto },
                       [.copyText])
    }

    /// A voice message or a file without words: no Copy and no Translate.
    func testAFileWithoutWordsHasNoCopyAndNoTranslate() {
        var facts = ChatMessageMenuFacts()
        facts.canTranslate = true

        XCTAssertEqual(ChatMessageMenu.items(for: facts), [.reply, .pin, .forward, .delete, .select])
    }

    func testInAGroupReportOnSomeoneElsesMessageStandsBeforeSelect() {
        var facts = text("Salam")
        facts.canReport = true

        XCTAssertEqual(ChatMessageMenu.items(for: facts),
                       [.reply, .pin, .copyText, .translate, .forward, .delete, .report, .select])
    }

    /// A file of Khandaq Community that waits for Accept is not passed on; a private entry of a member who left takes
    /// no reply.
    func testWhatAMessageCannotDoIsLeftOut() {
        var facts = text("Salam")
        facts.canForward = false
        facts.canReply = false

        XCTAssertEqual(ChatMessageMenu.items(for: facts), [.pin, .copyText, .translate, .delete, .select])
    }

    func testTheRowsSayTheirWordsAndOnlyDeleteIsRed() {
        var facts = text("Salam")
        facts.canEdit = true
        facts.canReport = true
        let items = ChatMessageMenu.items(for: facts)
        var picked: [ChatMessageMenuItem] = []
        let actions = ChatMessageMenu.actions(for: items) { picked.append($0) }

        XCTAssertEqual(actions.map { $0.title },
                       ["Reply", "Edit", "Pin", "Copy Text", "Translate", "Forward", "Delete", "Report", "Select"])
        XCTAssertEqual(actions.filter { $0.destructive }.map { $0.title }, ["Delete"])
        XCTAssertEqual(actions.map { $0.systemImageName }, items.map { $0.glyph })
        actions[3].handler()
        actions[6].handler()
        XCTAssertEqual(picked, [.copyText, .delete])
    }

    func testTheRussianWordsAreTheOnesOfTelegram() {
        AppLanguage.set("ru")
        var facts = text("Салам")
        facts.canEdit = true

        XCTAssertEqual(ChatMessageMenu.items(for: facts).map { $0.title },
                       ["Ответить", "Изменить", "Закрепить", "Копировать текст", "Перевести", "Переслать", "Удалить",
                        "Выделить"])
        XCTAssertEqual(ChatMessageMenuItem.copyPhoto.title, "Копировать фото")
        XCTAssertEqual(ChatMessageMenuItem.unpin.title, "Открепить")
    }

    // MARK: - What Copy takes

    func testCopyTakesTheVisibleWordsOfAReply() throws {
        var quoted = MessageReplyHelper.ReplyMeta()
        quoted.localMessageId = 3
        quoted.senderName = "Amina"
        quoted.previewText = "Where?"
        let message = try textMessage(MessageReplyHelper.encode(quoted, bodyText: "  At the library \n"))

        XCTAssertEqual(ChatMessageCopy.of(message, caption: nil, fileUTI: nil), .text("At the library"))
    }

    func testCopyOfAPhotoTakesItsCaptionElseThePhoto() throws {
        let path = FileManager.default.temporaryDirectory.appendingPathComponent("menu-\(UUID().uuidString).jpg").path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Data([0xFF, 0xD8, 0xFF]), attributes: nil))
        defer {
            try? FileManager.default.removeItem(atPath: path)
        }
        let photo = try fileMessage(path: path)

        XCTAssertEqual(ChatMessageCopy.of(photo, caption: try textMessage("From the trip"), fileUTI: "public.jpeg"),
                       .text("From the trip"))
        XCTAssertEqual(ChatMessageCopy.of(photo, caption: nil, fileUTI: "public.jpeg"), .photo(path: path))
        XCTAssertEqual(ChatMessageCopy.of(photo, caption: nil, fileUTI: "public.mpeg-4"), .nothing, "a video copied as a photo")
        XCTAssertEqual(ChatMessageCopy.of(try fileMessage(path: path + ".gone"), caption: nil, fileUTI: "public.jpeg"), .nothing,
                       "a photo that is gone was offered")
        XCTAssertEqual(ChatMessageCopy.of(try textMessage("   "), caption: nil, fileUTI: nil), .nothing)
    }

    // MARK: - Copy Link

    /// KHANDAQ (01.12.2026): words with a link have Copy Link right under Copy Text, as in Telegram; words without one,
    /// a photo and a file have none.
    func testWordsWithALinkHaveCopyLinkUnderCopyText() {
        var facts = text("Join us: https://t.me/+2Mq8Om-abc")
        facts.canEdit = true
        facts.link = facts.copied.link(pressed: nil)

        XCTAssertEqual(facts.link, "https://t.me/+2Mq8Om-abc")
        XCTAssertEqual(ChatMessageMenu.items(for: facts),
                       [.reply, .edit, .pin, .copyText, .copyLink, .translate, .forward, .delete, .select])

        var plain = text("See you at six near the gate, call me at +90 555 000 00 00")
        plain.link = plain.copied.link(pressed: nil)
        XCTAssertNil(plain.link)
        XCTAssertEqual(ChatMessageMenu.items(for: plain), [.reply, .pin, .copyText, .translate, .forward, .delete, .select])

        var photo = ChatMessageMenuFacts()
        photo.copied = .photo(path: "/tmp/photo.jpg")
        photo.link = photo.copied.link(pressed: "https://example.com")
        XCTAssertNil(photo.link)
        XCTAssertFalse(ChatMessageMenu.items(for: photo).contains(.copyLink))
        XCTAssertNil(ChatMessageCopy.nothing.link(pressed: nil))
    }

    /// The links the bubble shows (its data detector) and links written as Markdown, copied as the words write them.
    func testTheLinksOfTheWords() {
        func addresses(_ words: String) -> [String] {
            return ChatMessageLinks.links(in: words).map { $0.address }
        }

        XCTAssertEqual(addresses("https://t.me/+2Mq8Om-abc"), ["https://t.me/+2Mq8Om-abc"])
        XCTAssertEqual(addresses("My profile: https://khandaq.org/u#1A5A1A5A, add me."), ["https://khandaq.org/u#1A5A1A5A"])
        XCTAssertEqual(addresses("The shop is at example.com now"), [], "a domain without a scheme is no link (decision X-4)")
        XCTAssertEqual(addresses("Write to amina@example.com"), ["amina@example.com"])
        XCTAssertEqual(addresses("https://ru.wikipedia.org/wiki/\u{041C}\u{043E}\u{0441}\u{043A}\u{0432}\u{0430}"),
                       ["https://ru.wikipedia.org/wiki/\u{041C}\u{043E}\u{0441}\u{043A}\u{0432}\u{0430}"],
                       "a link in Russian letters is copied readable, not encoded")
        XCTAssertEqual(addresses("Old https://example.com/old and new https://example.org/new"),
                       ["https://example.com/old", "https://example.org/new"])
        XCTAssertEqual(addresses("Salam! See you at six near the gate."), [])

        let markdown = "Read [the plan](https://example.com/plan) first, then https://example.org/map"
        let links = ChatMessageLinks.links(in: markdown)
        XCTAssertEqual(links.map { $0.address }, ["https://example.com/plan", "https://example.org/map"])
        XCTAssertEqual(links.first?.range, (markdown as NSString).range(of: "[the plan](https://example.com/plan)"),
                       "a press on the label of a Markdown link does not take its address")
        XCTAssertEqual(addresses("[not a link](just words)"), [])
    }

    /// KHANDAQ (MSG-17): where a web address in the words starts and ends, against every case of
    /// tools/links/url_end_vectors.json (docs/LINKS.md section 16), as Android and the desktop read them: what the bubble
    /// shows (ChatMessageLinks.shown), what Copy Link takes from (ChatMessageLinks.links) and WebAddress itself. The data
    /// detector still finds an e-mail address and an address of another scheme the words write, cut at the end as an
    /// address is; since decision X-4 (10.12.2026) nothing else: no domain without a scheme, telephone, time or place.
    func testEveryCaseOfWhereAWebAddressEnds() throws {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/links/url_end_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let cases = try XCTUnwrap(vectors["cases"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 126)
        XCTAssertEqual(Set((vectors["ending"] as? String ?? "").unicodeScalars), WebAddress.ending)
        var failures: [String] = []
        for one in cases {
            let text = one["text"] as? String ?? ""
            let expected = one["links"] as? [String] ?? []
            let words = text as NSString
            let shown = ChatMessageLinks.shown(in: text).map { $0.address }
            let copied = ChatMessageLinks.links(in: text).map { $0.address }
            let found = WebAddress.find(in: text).map { words.substring(with: $0) }
            if shown != expected || copied != expected || found != expected {
                failures.append("\(one["id"] ?? ""): \(expected), shown \(shown), copied \(copied), found \(found)")
            }
        }
        XCTAssertEqual(failures, [])

        func shown(_ text: String) -> [String] {
            return ChatMessageLinks.shown(in: text).map { "\($0.address) \($0.url.absoluteString)" }
        }
        XCTAssertEqual(shown("Write to amina@example.com."), ["amina@example.com mailto:amina@example.com"])
        // KHANDAQ (decision X-4): a domain without a scheme is no link, as on Android and the desktop.
        XCTAssertEqual(shown("The shop is at example.com/page: come!"), [])
        XCTAssertEqual(shown("see example.org/q? now"), [])
        XCTAssertEqual(shown("Call +1 555 010 0199 at 19:30 on 12 December, 1 Infinite Loop, Cupertino"), [])
        // Another scheme the words write is still a link, cut at the end as an address is.
        XCTAssertEqual(ChatMessageLinks.shown(in: "Files at ftp://example.com/pub: take them").map { $0.address },
                       ["ftp://example.com/pub"])
        XCTAssertEqual(shown("\u{00AB}www.example.com/news\u{00BB}"), ["www.example.com/news http://www.example.com/news"])
        let russian = try XCTUnwrap(ChatMessageLinks.shown(in: "\u{00AB}https://ru.wikipedia.org/wiki/\u{041C}\u{043E}\u{0441}\u{043A}"
                                                          + "\u{0432}\u{0430}\u{00BB}").first)
        XCTAssertEqual(russian.address, "https://ru.wikipedia.org/wiki/\u{041C}\u{043E}\u{0441}\u{043A}\u{0432}\u{0430}")
        XCTAssertEqual(russian.url.host, "ru.wikipedia.org", "a link in Russian letters opens nothing")
    }

    /// Of several links Copy Link takes the one the long press was on, else the first.
    func testCopyLinkTakesThePressedLinkElseTheFirst() {
        let words = ChatMessageCopy.text("Old site https://example.com/old, new one https://khandaq.org/u#1A5A1A5A")

        XCTAssertEqual(words.link(pressed: "https://khandaq.org/u#1A5A1A5A"), "https://khandaq.org/u#1A5A1A5A")
        XCTAssertEqual(words.link(pressed: "https://example.com/old"), "https://example.com/old")
        XCTAssertEqual(words.link(pressed: nil), "https://example.com/old")
        XCTAssertEqual(words.link(pressed: "https://example.net/elsewhere"), "https://example.com/old",
                       "a link that is not of these words was copied")
    }

    func testCopyLinkSaysItsWordsInEveryLanguageOfTheApp() {
        let titles = ["en": "Copy Link", "ru": "\u{041A}\u{043E}\u{043F}\u{0438}\u{0440}\u{043E}\u{0432}\u{0430}\u{0442}\u{044C} "
                      + "\u{0441}\u{0441}\u{044B}\u{043B}\u{043A}\u{0443}",
                      "ar": "\u{0646}\u{0633}\u{062E} \u{0627}\u{0644}\u{0631}\u{0627}\u{0628}\u{0637}",
                      "zh": "\u{590D}\u{5236}\u{94FE}\u{63A5}"]
        for (code, title) in titles {
            AppLanguage.set(code)
            XCTAssertEqual(ChatMessageMenuItem.copyLink.title, title, code)
        }
        XCTAssertEqual(ChatMessageMenuItem.copyLink.glyph, "link")
        XCTAssertNotNil(UIImage(systemName: ChatMessageMenuItem.copyLink.glyph), "no SF Symbol of the glyph")
    }

    // MARK: - The footer

    func testTheFooterOfAReadMessageSaysWhenItWasRead() {
        let now = date(2026, 11, 30, 18, 0)

        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 30, 15, 32), now: now),
                       ChatMessageMenuFooter(status: .seen, text: "today at 15:32"))
        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 29, 9, 5), now: now)?.text, "yesterday at 09:05")
        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 12, 15, 32), now: now)?.text, "12 Nov at 15:32")
        XCTAssertEqual(footer(.seen, seenAt: date(2025, 11, 12, 15, 32), now: now)?.text, "12 Nov 2025 at 15:32")
    }

    /// Read before this device kept the moments of receipts: read, without a time.
    func testAMessageReadBeforeTheMomentsWereKeptSaysReadWithoutATime() {
        XCTAssertEqual(footer(.seen, seenAt: nil, deliveredAt: date(2026, 11, 30, 15, 0), now: date(2026, 11, 30, 18, 0)),
                       ChatMessageMenuFooter(status: .seen, text: "read"))
    }

    func testTheFooterOfADeliveredMessageSaysWhenItArrived() {
        let now = date(2026, 11, 30, 18, 0)

        XCTAssertEqual(footer(.delivered, deliveredAt: date(2026, 11, 30, 15, 30), now: now),
                       ChatMessageMenuFooter(status: .delivered, text: "delivered at 15:30"))
        XCTAssertEqual(footer(.delivered, deliveredAt: date(2026, 11, 29, 15, 30), now: now)?.text, "delivered yesterday at 15:30")
        XCTAssertEqual(footer(.delivered, seenAt: date(2026, 11, 30, 16, 0), deliveredAt: nil, now: now)?.text, "delivered",
                       "a delivered message took the time of a read receipt")
    }

    func testTheFooterOfAMessageOnItsWay() {
        XCTAssertEqual(footer(.sent), ChatMessageMenuFooter(status: .sent, text: "sent"))
        XCTAssertEqual(footer(.sending), ChatMessageMenuFooter(status: .sending, text: "sending"))
        XCTAssertEqual(footer(.transit), ChatMessageMenuFooter(status: .sending, text: "sending"))
        XCTAssertNil(footer(.failed), "a failed message offers Retry in the log, not a line in the menu")
        XCTAssertNil(footer(.none))
    }

    func testTheFooterInRussian() {
        AppLanguage.set("ru")
        let now = date(2026, 11, 30, 18, 0)
        let russian = Locale(identifier: "ru_RU")

        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 30, 15, 32), now: now, locale: russian)?.text, "сегодня в 15:32")
        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 29, 15, 32), now: now, locale: russian)?.text, "вчера в 15:32")
        XCTAssertEqual(footer(.seen, seenAt: date(2026, 11, 12, 15, 32), now: now, locale: russian)?.text, "12 нояб. в 15:32")
        XCTAssertEqual(footer(.delivered, deliveredAt: date(2026, 11, 30, 15, 30), now: now, locale: russian)?.text,
                       "доставлено в 15:30")
        XCTAssertEqual(footer(.sending, locale: russian)?.text, "отправляется")
        XCTAssertEqual(footer(.seen, locale: russian)?.text, "прочитано")
    }

    // MARK: - Helpers

    private func text(_ words: String) -> ChatMessageMenuFacts {
        var facts = ChatMessageMenuFacts()
        facts.copied = .text(words)
        facts.canTranslate = true
        return facts
    }

    private static var calendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Europe/Istanbul") ?? TimeZone.current
        return calendar
    }()

    private func date(_ year: Int, _ month: Int, _ day: Int, _ hour: Int, _ minute: Int) -> Date {
        let components = DateComponents(year: year, month: month, day: day, hour: hour, minute: minute)
        return ChatMessageMenuTests.calendar.date(from: components) ?? Date.distantPast
    }

    private func footer(_ status: AirEntryStatus,
                        seenAt: Date? = nil,
                        deliveredAt: Date? = nil,
                        now: Date = Date(),
                        locale: Locale = Locale(identifier: "en_GB")) -> ChatMessageMenuFooter? {
        return ChatMessageMenuFooter.make(status: status, seenAt: seenAt, deliveredAt: deliveredAt, now: now,
                                          calendar: ChatMessageMenuTests.calendar, locale: locale)
    }

    /// objcTox is linked into this bundle as well as into the app, and the two copies do not mix
    /// (OwnCaptionOrderTests): every objcTox object of the test is made from the class of its name.
    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    private func textMessage(_ words: String) throws -> OCTMessageAbstract {
        let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = words
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageText = messageText
        return message
    }

    private func fileMessage(path: String) throws -> OCTMessageAbstract {
        let messageFile = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        messageFile.fileName = "photo.jpg"
        messageFile.internalFilePath = path
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageFile = messageFile
        return message
    }
}

/**
 KHANDAQ (wave 1, 30.11.2026): the card of the menu as Telegram draws it, on the tokens: the icon before the words, the
 sheet radius and the lift, Delete in the danger colour, the footer under a rule; it comes in the state time on the out
 curve from 0.96, and with Reduce Motion only fades, within 120 ms.
 */
final class ChatMessageMenuCardTests: XCTestCase {
    private var window: UIWindow?
    private var popup: ChatReactionPopup?

    override func tearDown() {
        popup?.dismiss(animated: false)
        popup = nil
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testTheCardDrawsTheIconBeforeTheWordsOnTheTokens() throws {
        let (host, card) = try presentMenu(titles: ["Reply", "Copy Text", "Delete"], footer: nil)

        XCTAssertEqual(card.layer.cornerRadius, KQRadius.sheet)
        XCTAssertEqual(card.layer.shadowOffset, CGSize(width: KQElevation.lift.x, height: KQElevation.lift.y))
        XCTAssertEqual(card.layer.shadowRadius, KQElevation.lift.blur / 2)
        XCTAssertGreaterThan(card.layer.shadowOpacity, 0)
        let rows = card.descendants.compactMap { $0 as? UIButton }
        XCTAssertEqual(rows.map { $0.accessibilityLabel ?? "" }, ["Reply", "Copy Text", "Delete"])
        for row in rows {
            let label = try XCTUnwrap(row.subviews.compactMap { $0 as? UILabel }.first)
            let icon = try XCTUnwrap(row.subviews.compactMap { $0 as? UIImageView }.first)
            let labelFrame = label.convert(label.bounds, to: host)
            let iconFrame = icon.convert(icon.bounds, to: host)
            XCTAssertLessThan(iconFrame.maxX, labelFrame.minX, "\(row.accessibilityLabel ?? ""): the icon is not before the words")
        }
        let delete = try XCTUnwrap(rows.last?.subviews.compactMap { $0 as? UILabel }.first)
        XCTAssertEqual(delete.textColor, ChatReactionPopup.dangerColor(dark: false))
        XCTAssertEqual(ChatReactionPopup.dangerColor(dark: false),
                       KQColor.danger.resolvedColor(with: UITraitCollection(userInterfaceStyle: .light)))
        XCTAssertNotEqual(rows.first?.subviews.compactMap { $0 as? UILabel }.first?.textColor, delete.textColor)
    }

    func testTheFooterStandsUnderTheRows() throws {
        let footer = ChatMessageMenuFooter(status: .seen, text: "today at 15:32")
        let (host, card) = try presentMenu(titles: ["Reply", "Delete"], footer: footer)

        let row = try XCTUnwrap(card.descendants.first { $0.accessibilityIdentifier == "chat.menu.footer" })
        XCTAssertTrue(row.isAccessibilityElement)
        XCTAssertTrue(row.accessibilityLabel?.hasSuffix("today at 15:32") == true, row.accessibilityLabel ?? "")
        XCTAssertNotNil(row.subviews.compactMap { $0 as? UIImageView }.first?.image, "the footer has no mark")
        let lastRow = try XCTUnwrap(card.descendants.compactMap { $0 as? UIButton }.last)
        XCTAssertGreaterThanOrEqual(row.convert(row.bounds, to: host).minY, lastRow.convert(lastRow.bounds, to: host).maxY)
        XCTAssertEqual(card.bounds.height, ChatReactionPopup.menuRowHeight * 2 + ChatReactionPopup.menuFooterHeight)
    }

    /// The parts come in the state time of the tokens on a curve, not on a spring of their own.
    func testTheMenuComesOnTheTokens() throws {
        try XCTSkipIf(UIAccessibilityIsReduceMotionEnabled(), "Reduce Motion is on: testTheMotionOfTheMenu covers it")
        let (_, card) = try presentMenu(titles: ["Reply", "Delete"], footer: nil)

        let animations = (card.layer.animationKeys() ?? []).compactMap { card.layer.animation(forKey: $0) }
        XCTAssertFalse(animations.isEmpty, "the card came without moving")
        for animation in animations {
            XCTAssertFalse(animation is CASpringAnimation, "the card came on a spring")
            XCTAssertEqual(animation.duration, KQMotion.state, accuracy: 0.001)
        }
    }

    func testTheMotionOfTheMenu() {
        let full = ChatMenuMotion.appearing(reduceMotion: false)
        XCTAssertEqual(full.duration, KQMotion.state)
        XCTAssertEqual(full.startScale, 0.96)
        XCTAssertTrue(full.movesMessage)

        let reduced = ChatMenuMotion.appearing(reduceMotion: true)
        XCTAssertLessThanOrEqual(reduced.duration, 0.12)
        XCTAssertEqual(reduced.startScale, 1, "with Reduce Motion the menu grew")
        XCTAssertFalse(reduced.movesMessage, "with Reduce Motion the message moved")

        let going = ChatMenuMotion.going(reduceMotion: false)
        XCTAssertEqual(going.duration, KQMotion.tap)
        XCTAssertEqual(going.startScale, 1)
        XCTAssertFalse(ChatMenuMotion.going(reduceMotion: true).movesMessage)
        XCTAssertLessThanOrEqual(ChatMenuMotion.going(reduceMotion: true).duration, 0.12)
    }

    // MARK: - Helpers

    private func presentMenu(titles: [String], footer: ChatMessageMenuFooter?) throws -> (UIView, UIView) {
        let host = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        let window = UIWindow(frame: host.frame)
        window.addSubview(host)
        window.isHidden = false
        self.window = window
        let actions = titles.map { title in
            ChatContextMenuAction(title: title, systemImageName: title == "Delete" ? "trash" : "doc.on.doc",
                                  destructive: title == "Delete") {}
        }
        let popup = ChatReactionPopup()
        popup.presentMenu(in: host, aroundRect: CGRect(x: 40, y: 300, width: 200, height: 60), currentEmoji: nil,
                          dark: false, actions: actions, footer: footer, onPick: { _ in })
        self.popup = popup
        host.layoutIfNeeded()
        let card = try XCTUnwrap(host.descendants.first { $0.accessibilityIdentifier == "chat.menu.card" }, "no card")
        card.layoutIfNeeded()
        return (host, card)
    }
}

/**
 KHANDAQ (wave 1, 30.11.2026): when a read receipt and a delivery receipt came, kept by objcTox for the footer of the
 menu. A receipt that moves the friend's watermark gives every message it covered its moment, the first that did; a
 message read before these moments were kept has none; a delivery keeps its first moment; removing the chat forgets
 them. The chats submanager of objcTox, on a Realm of the test's own, with a stand-in for Tox.
 */
final class ReceiptMomentsTests: XCTestCase {
    private static let keys = ["KQSeenMoments", "KQDeliveredMoments"]
    private let friendKey = String(repeating: "B7", count: 32)
    private var stored: [String: Any] = [:]
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var chat: OCTChat?
    private var friend: OCTFriend?
    /// The submanager as the app sees it, and as toxcore hands it the receipts.
    private var chats: OCTSubmanagerChats?
    private var receiver: OCTSubmanagerChatsImpl?
    private var kept: [AnyObject] = []

    override func setUp() {
        super.setUp()
        for key in ReceiptMomentsTests.keys {
            stored[key] = UserDefaults.standard.object(forKey: key)
        }
        do {
            try makeProfile()
        }
        catch {
            XCTFail("no profile: \(error)")
        }
    }

    override func tearDown() {
        chats = nil
        receiver = nil
        kept = []
        chat = nil
        friend = nil
        realmManager = nil
        for key in ReceiptMomentsTests.keys {
            UserDefaults.standard.set(stored[key], forKey: key)
        }
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    func testAReceiptGivesEveryMessageItCoveredTheMomentItCame() throws {
        let first = try storeOwnText(hash: hash(1), sentAt: 1_000)
        let second = try storeOwnText(hash: hash(2), sentAt: 2_000)
        let third = try storeOwnText(hash: hash(3), sentAt: 3_000)
        XCTAssertNil(try chatsImpl().seenDate(ofMessage: first), "a message nobody read has a read time")

        let before = Date()
        try seen(hash(2))
        let after = Date()
        let firstRead = try XCTUnwrap(try chatsImpl().seenDate(ofMessage: first))
        XCTAssertTrue(firstRead >= before.addingTimeInterval(-1) && firstRead <= after.addingTimeInterval(1))
        XCTAssertEqual(try chatsImpl().seenDate(ofMessage: second), firstRead)
        XCTAssertNil(try chatsImpl().seenDate(ofMessage: third), "a message after the receipt took its time")

        Thread.sleep(forTimeInterval: 1.1)
        try seen(hash(3))
        let thirdRead = try XCTUnwrap(try chatsImpl().seenDate(ofMessage: third))
        XCTAssertGreaterThan(thirdRead, firstRead)
        XCTAssertEqual(try chatsImpl().seenDate(ofMessage: first), firstRead, "a later receipt moved an earlier read time")
        XCTAssertEqual(try chatsImpl().seenDate(ofMessage: second), firstRead, "a later receipt moved an earlier read time")
    }

    /// The friend had read up to the second message before this device kept the moments: those say read, no time.
    func testAMessageReadBeforeTheMomentsWereKeptHasNoTime() throws {
        let first = try storeOwnText(hash: hash(1), sentAt: 1_000)
        let second = try storeOwnText(hash: hash(2), sentAt: 2_000)
        let third = try storeOwnText(hash: hash(3), sentAt: 3_000)
        try write { try XCTUnwrap(self.friend).seenWatermark = 2_000 }
        XCTAssertTrue(try XCTUnwrap(friend).hasSeenOutgoingMessage(second))

        try seen(hash(3))

        XCTAssertNil(try chatsImpl().seenDate(ofMessage: first))
        XCTAssertNil(try chatsImpl().seenDate(ofMessage: second))
        XCTAssertNotNil(try chatsImpl().seenDate(ofMessage: third))
    }

    func testADeliveryKeepsItsFirstMoment() throws {
        let waiting = try storeOwnText(hash: hash(1), sentAt: 1_000)
        let old = try storeOwnText(hash: hash(2), sentAt: 900, delivered: true)
        XCTAssertNil(try chatsImpl().deliveredDate(ofMessage: waiting))

        try delivered(hash(1))
        let firstMoment = try XCTUnwrap(try chatsImpl().deliveredDate(ofMessage: waiting))
        XCTAssertEqual(waiting.messageText?.isDelivered, true)
        Thread.sleep(forTimeInterval: 1.1)
        try delivered(hash(1))
        try delivered(hash(2))

        XCTAssertEqual(try chatsImpl().deliveredDate(ofMessage: waiting), firstMoment, "a second receipt moved the delivery")
        XCTAssertNil(try chatsImpl().deliveredDate(ofMessage: old), "a message delivered before took the time of a new receipt")
    }

    func testRemovingTheChatForgetsItsMoments() throws {
        let message = try storeOwnText(hash: hash(1), sentAt: 1_000)
        try seen(hash(1))
        try delivered(hash(1))
        let chatId = try XCTUnwrap(chat?.uniqueIdentifier)
        XCTAssertNotNil(try chatsImpl().seenDate(ofMessage: message))

        try chatsImpl().removeAllMessages(in: try XCTUnwrap(chat), removeChat: true)

        for key in ReceiptMomentsTests.keys {
            XCTAssertNil(UserDefaults.standard.dictionary(forKey: key)?[chatId], "\(key) kept the moments of a removed chat")
        }
    }

    // MARK: - Helpers

    private func hash(_ index: Int) -> String {
        return String(format: "%064X", index)
    }

    private func chatsImpl() throws -> OCTSubmanagerChats {
        return try XCTUnwrap(chats)
    }

    /// The friend's read receipt anchored on our text with `hash`, as toxcore hands it.
    private func seen(_ hash: String) throws {
        try XCTUnwrap(receiver).tox(nil, friendSeenWithAnchorType: 1, anchorHex: hash, seenTime: 0, friendNumber: 5)
    }

    /// The friend's delivery receipt of our text with `hash` (msgV3), as toxcore hands it.
    private func delivered(_ hash: String) throws {
        try XCTUnwrap(receiver).tox(nil, friendHighLevelACK: "", friendNumber: 5, msgv3HashHex: hash, sendTimestamp: 0)
    }

    private func write(_ body: () throws -> Void) throws {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        realm.beginWriteTransaction()
        try body()
        try realm.commitWriteTransaction()
    }

    private func storeOwnText(hash: String, sentAt: TimeInterval, delivered: Bool = false) throws -> OCTMessageAbstract {
        let realmManager = try XCTUnwrap(self.realmManager)
        let message = try XCTUnwrap(realmManager.addMessage(withText: "Salam", type: .normal, chat: try XCTUnwrap(chat), sender: nil,
                                                            messageId: 1, msgv3HashHex: hash, sentPush: false, tssent: 0,
                                                            tsrcvd: 0))
        try write {
            message.dateInterval = sentAt
            message.sortTimestamp = sentAt
            message.messageText?.isDelivered = delivered
        }
        return message
    }

    private func makeProfile() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("receipt-moments-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory

        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = friendKey
        friend.capabilities2 = ""
        realmManager.add(friend)
        self.chat = realmManager.getOrCreateChat(with: friend)
        self.friend = friend
        self.realmManager = realmManager

        let tox = MomentsTox(friendKey: friendKey)
        let dataSource = MomentsDataSource(tox: tox, realmManager: realmManager)
        let chats = try appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        chats.setValue(dataSource, forKey: "dataSource")
        kept += [tox, dataSource, chats]
        self.chats = try XCTUnwrap(chats as? OCTSubmanagerChats, "OCTSubmanagerChatsImpl is no chats submanager")
        // The app's copy of the class, which this bundle's Swift does not take for its own.
        self.receiver = unsafeBitCast(chats, to: OCTSubmanagerChatsImpl.self)
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }
}

/// Stands in for OCTTox: friend 5 is the friend of the test.
private final class MomentsTox: NSObject {
    private let friendKey: String

    init(friendKey: String) {
        self.friendKey = friendKey
        super.init()
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(fromFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return friendNumber == 5 ? friendKey : nil
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager while it takes a receipt or removes a chat.
private final class MomentsDataSource: NSObject {
    private let tox: MomentsTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: MomentsTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }
}

private extension UIView {
    /// Every view under this one, hidden ones included.
    var descendants: [UIView] {
        return subviews + subviews.flatMap { $0.descendants }
    }
}
