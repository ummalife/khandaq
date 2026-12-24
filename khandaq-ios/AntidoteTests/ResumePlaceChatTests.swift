// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #123): the two chat screens keep the place a chat is left at and open there again
/// (docs/DESIGN-resume-position.md, the glue of section 8): a chat left above its end, another opened, the first opened
/// again stands at the same message at the same offset, 1:1 and a group; the app going to the background keeps it too;
/// a message that went gives its place to the one before; unread messages and a message to go to come first; a group
/// of 10 000 messages opens 5 000 back with its window reaching the place and not the whole history; a chat that goes
/// takes its place along; the down button counts the new messages of others below, says it, and hides in Select and in
/// a search; a message sent from above the end puts the log at its end. A chat and a group of long texts make the cells
/// of the rows in view only, and open at their newest message, at their place, at a quoted text far up and at their
/// first unread text (task 48). Each screen is the app's own, on a profile of the test's own, in a window of the size
/// of a phone.
final class ResumePlaceChatTests: XCTestCase {
    private enum Kind {
        case person
        case group
    }

    private static let ownKey = String(repeating: "A1", count: 28) + "AAAA0001"
    private static let friendKey = String(repeating: "B2", count: 28) + "BBBB0002"
    private static let groupSelf = String(repeating: "C3", count: 32)
    private let start: TimeInterval = 1_800_000_000

    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var chats: [String] = []
    /// How many messages came after the world was made (add).
    private var arrived = 0

    override func setUp() {
        super.setUp()
        UIView.setAnimationsEnabled(false)
    }

    override func tearDown() {
        // The screens go before their managers, and the main loop runs once in between (GroupVideoPollTests).
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        kept = []
        chats.forEach {
            ResumePlaceStore.opened(chat: $0)
            SpaceDefaults.current.removeObject(forKey: ResumePlaceStore.key(forChat: $0))
        }
        chats = []
        GlobalSearchScrollTarget.pending = nil
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        UIView.setAnimationsEnabled(true)
        super.tearDown()
    }

    // MARK: - The place

    func testAChatLeftAboveItsEndOpensThereAgainAfterAnother() throws {
        try leftAboveItsEndOpensThereAgain(.person)
    }

    func testAGroupLeftAboveItsEndOpensThereAgainAfterAnother() throws {
        try leftAboveItsEndOpensThereAgain(.group)
    }

    /// Section 3: the app going to the background keeps the place of the chat on the screen, 1:1 and a group.
    func testTheAppGoingAwayKeepsThePlace() throws {
        for kind in [Kind.person, .group] {
            let world = try self.world(kind, lines: 200)
            let screen = try show(world)
            scroll(screen, by: 3_000)
            let left = place(of: screen)
            XCTAssertFalse(left.atEnd, "\(kind): \(describe(screen))")
            NotificationCenter.default.post(name: .UIApplicationDidEnterBackground, object: nil)
            let kept = ResumePlaceStore.place(forChat: world.chat.uniqueIdentifier)
            XCTAssertEqual(kept.anchor, left.anchor, "\(kind)")
            XCTAssertEqual(kept.offset, left.offset, accuracy: 0.5, "\(kind)")
            try other()
        }
    }

    /// Case o9: the anchor went: the newest message before it, at the same offset.
    func testAPlaceWhoseMessageWentOpensAtTheOneBefore() throws {
        let world = try self.world(.person, lines: 200)
        let first = try show(world)
        scroll(first, by: 3_000)
        let left = place(of: first)
        let anchor = try XCTUnwrap(left.anchor, describe(first))
        let goneWhere = NSPredicate(format: "uniqueIdentifier == %@", anchor)
        let goneAt: Double = try value("dateInterval", in: world, where: goneWhere)
        // The message before it in the log is the one of the minute before.
        let beforeId: String = try value("uniqueIdentifier", in: world,
                                         where: NSPredicate(format: "dateInterval == %lf", goneAt - 60))
        try other()
        world.realm.beginWriteTransaction()
        world.realm.deleteObjects(try messages(in: world, where: goneWhere))
        try world.realm.commitWriteTransaction()

        let again = try show(world)
        let at = place(of: again)
        XCTAssertEqual(at.anchor, beforeId)
        XCTAssertEqual(at.offset, left.offset, accuracy: 1)
    }

    /// Case o10: the anchor went and nothing older is left: the end, and the place goes.
    func testAPlaceWithNothingBeforeItOpensAtTheEndAndGoes() throws {
        let world = try self.world(.person, lines: 60)
        ResumePlaceStore.save(ResumePlace.Place.at("gone", offset: -12, time: start - 3_600), forChat: world.chat.uniqueIdentifier)
        let screen = try show(world)
        XCTAssertTrue(place(of: screen).atEnd, describe(screen))
        XCTAssertNil(SpaceDefaults.current.object(forKey: ResumePlaceStore.key(forChat: world.chat.uniqueIdentifier)))
    }

    /// Case o7 and section 4: unread messages open at the band, and a message to go to (a mention, a reaction, a search
    /// hit, all through GlobalSearchScrollTarget) at that message, whatever place is kept.
    func testUnreadMessagesAndAMessageToGoToComeBeforeThePlace() throws {
        let world = try self.world(.group, lines: 200)
        let line20: String = try value("uniqueIdentifier", in: world,
                                       where: NSPredicate(format: "dateInterval == %lf", start + 20 * 60))
        let line150: String = try value("uniqueIdentifier", in: world,
                                        where: NSPredicate(format: "dateInterval == %lf", start + 150 * 60))
        // Kept at line 20, a message far up; the search hit is line 150.
        ResumePlaceStore.save(ResumePlace.Place.at(line20, offset: 40, time: start + 20 * 60),
                              forChat: world.chat.uniqueIdentifier)
        GlobalSearchScrollTarget.pending = (world.chat.uniqueIdentifier, line150)
        let found = try show(world)
        let shown = visibleIds(of: found)
        XCTAssertTrue(shown.contains(line150), "the search hit is in view")
        XCTAssertFalse(shown.contains(line20), "the place kept does not move the log")
        try other()

        // Three messages not read yet, the place kept: the band.
        world.realm.beginWriteTransaction()
        world.chat.lastReadDateInterval = start + 197 * 60 + 1
        try world.realm.commitWriteTransaction()
        ResumePlaceStore.save(ResumePlace.Place.at(line20, offset: 40, time: start + 20 * 60),
                              forChat: world.chat.uniqueIdentifier)
        let unread = try show(world)
        let line198: String = try value("uniqueIdentifier", in: world,
                                        where: NSPredicate(format: "dateInterval == %lf", start + 198 * 60))
        XCTAssertTrue(visibleIds(of: unread).contains(line198), "the first unread message is in view")
        XCTAssertFalse(visibleIds(of: unread).contains(line20))
    }

    /// KHANDAQ (redesign v2, MED-29; docs/CHAT-GALLERY.md section 6, item 7): a message to go to (Show in chat of the
    /// gallery, a search hit) that the log no longer holds says This message is not on this device, in a chat and in a
    /// group; one it holds comes into view and says nothing. A group taken back to it with a search open closes the
    /// search.
    func testAMessageToGoToThatWentSaysItIsNotOnThisDevice() throws {
        for kind in [Kind.person, .group] {
            let world = try self.world(kind, lines: 60)
            GlobalSearchScrollTarget.pending = (world.chat.uniqueIdentifier, "gone-\(UUID().uuidString)")
            let gone = try show(world)
            XCTAssertEqual(toastTexts(in: gone.view), [String(localized: "chat_reply_target_missing")], "\(kind)")
            try other()

            let line10: String = try value("uniqueIdentifier", in: world,
                                           where: NSPredicate(format: "dateInterval == %lf", start + 10 * 60))
            GlobalSearchScrollTarget.pending = (world.chat.uniqueIdentifier, line10)
            let found = try show(world)
            XCTAssertTrue(visibleIds(of: found).contains(line10), "\(kind): the message is not in view")
            XCTAssertEqual(toastTexts(in: found.view), [], "\(kind)")
            try other()
        }

        let world = try self.world(.group, lines: 60)
        let screen = try XCTUnwrap(try show(world) as? ChatGroupController)
        let line5: String = try value("uniqueIdentifier", in: world,
                                      where: NSPredicate(format: "dateInterval == %lf", start + 5 * 60))
        screen.messageSearchQuery = "Line 59"
        settle(for: 0.4)
        GlobalSearchScrollTarget.pending = (world.chat.uniqueIdentifier, line5)
        screen.viewDidAppear(false)
        settle(for: 0.8)
        XCTAssertEqual(screen.messageSearchQuery, "", "the search stayed open")
        XCTAssertTrue(visibleIds(of: screen).contains(line5), "the message is not in view")
        XCTAssertEqual(toastTexts(in: screen.view), [])
    }

    /// Glue: a group of 10 000 messages left 5 000 back opens there; its window reaches the place (the anchor and 60
    /// more), not the whole history.
    func testAGroupOfTenThousandOpensFiveThousandBackWithoutItsWholeHistory() throws {
        let world = try self.world(.group, lines: 10_000)
        let targetId: String = try value("uniqueIdentifier", in: world,
                                         where: NSPredicate(format: "dateInterval == %lf", start + 5_000 * 60))
        // At the top of what the log shows, its top cut by 12 points (case o5): the first message row seen.
        ResumePlaceStore.save(ResumePlace.Place.at(targetId, offset: -12, time: start + 5_000 * 60),
                              forChat: world.chat.uniqueIdentifier)

        let screen = try XCTUnwrap(try show(world) as? ChatGroupController)
        let at = place(of: screen)
        XCTAssertEqual(at.anchor, targetId, describe(screen))
        XCTAssertEqual(at.offset, -12, accuracy: 1)
        XCTAssertGreaterThan(screen.visibleMessages, 5_000)
        XCTAssertLessThan(screen.visibleMessages, 5_100, "the window reaches the place, not the whole history")
    }

    /// KHANDAQ (inbox #114, docs/CHAT-SEARCH.md section 4): a search of a conversation of 20 000 messages. What its
    /// messages are searched by is read once on the main thread; the words the bubbles show are taken out of it off that
    /// thread (21.12.2026), and each query is looked through off it (ChatSearchStepper.found), a newer one cancelling an
    /// older one under way. The times go to the log (KQ-SEARCH-TIMING) and to a file.
    func testASearchOfTwentyThousandMessagesIsLookedThroughOffTheMainThread() throws {
        let world = try self.world(.person, lines: 20_000)
        let screen = try XCTUnwrap(try show(world) as? ChatPrivateController)
        let messages = screen.searchMessages
        XCTAssertEqual(messages.count, 20_000)
        var started = CFAbsoluteTimeGetCurrent()
        var searched: [MessageSearchHighlighter.Searched?] = []
        searched.reserveCapacity(messages.count)
        for index in 0..<messages.count {
            searched.append(MessageSearchHighlighter.searched(of: messages[index]))
        }
        let read = (CFAbsoluteTimeGetCurrent() - started) * 1000
        started = CFAbsoluteTimeGetCurrent()
        let words = searched.map { $0.map(MessageSearchHighlighter.words(of:)) }
        let taken = (CFAbsoluteTimeGetCurrent() - started) * 1000
        XCTAssertEqual(words, (0..<messages.count).map { MessageSearchHighlighter.searchedWords(of: messages[$0]) })
        // KHANDAQ (21.12.2026, section 2 rule 2): the words a bubble shows out of 20 000 texts that are all replies, the
        // most a text costs: its header, its quote and the markup around them found and left out.
        var head = MessageReplyHelper.ReplyMeta()
        head.localMessageId = 12
        head.senderPubkeyTail = "1A5A"
        head.sortTimestampMs = 1_800_000_000_000
        head.senderName = "Amina"
        head.previewText = "Where do we meet after maghrib?"
        let replies = (0..<20_000).map { MessageReplyHelper.encode(head, bodyText: "At the hall, door \($0)") }
        started = CFAbsoluteTimeGetCurrent()
        let answers = replies.map { MessageSearchHighlighter.words(of: .text($0)) }
        let takenFromReplies = (CFAbsoluteTimeGetCurrent() - started) * 1000
        XCTAssertEqual(answers.last, "At the hall, door 19999")
        // Longer words, as people write them: 20 000 messages of 40 to 200 letters in five scripts.
        let samples = ["We meet here, at the north exit, after the second prayer",
                       "Привет! Встретимся у северного выхода после второй молитвы",
                       "مرحبا، نلتقي عند المخرج الشمالي بعد الصلاة الثانية",
                       "Merhaba, İkinci namazdan sonra kuzey çıkışında buluşalım",
                       "Γεια σου, θα συναντηθούμε στη βόρεια έξοδο"]
        let long: [String?] = (0..<20_000).map { index in
            "\(samples[index % samples.count]) \(index)" + String(repeating: " ok", count: index % 50)
        }
        var lines = ["read of 20000 messages on the main thread: \(Int(read)) ms",
                     "words of them off it: \(Int(taken)) ms",
                     "words of 20000 replies off it: \(Int(takenFromReplies)) ms"]
        for query in ["exit", "ВЫХОДА", "المخرج", "zzqxj", "Line 19999"] {
            for (name, corpus) in [("log", words), ("long", long)] {
                started = CFAbsoluteTimeGetCurrent()
                let found = ChatSearchStepper.found(in: corpus, query: query, cancelled: { false })
                let took = Int((CFAbsoluteTimeGetCurrent() - started) * 1000)
                lines.append("\(name) \(query): \(found?.count ?? -1) found in \(took) ms")
            }
        }
        // Folded once for the number of messages, then each query against the folded words, as the steps do it.
        for (name, corpus) in [("log", words), ("long", long)] {
            started = CFAbsoluteTimeGetCurrent()
            let folded = corpus.map { $0.map { NSString(string: ChatSearchFolding.fold($0)) } }
            lines.append("\(name) folded once: \(Int((CFAbsoluteTimeGetCurrent() - started) * 1000)) ms")
            for query in ["exit", "ВЫХОДА", "zzqxj", "Line 19999"] {
                started = CFAbsoluteTimeGetCurrent()
                let found = ChatSearchStepper.found(inFolded: folded, query: query, cancelled: { false })
                let took = Int((CFAbsoluteTimeGetCurrent() - started) * 1000)
                XCTAssertEqual(found, ChatSearchStepper.found(in: corpus, query: query, cancelled: { false }), query)
                lines.append("\(name) folded \(query): \(found?.count ?? -1) found in \(took) ms")
            }
        }
        XCTAssertEqual(ChatSearchStepper.found(in: words, query: "Line 19999", cancelled: { false })?.count, 1)
        // A newer query cancels an older one under way: it gives up at its next look at the clock of the work.
        var asked = 0
        XCTAssertNil(ChatSearchStepper.found(in: long, query: "exit", cancelled: {
            asked += 1
            return asked > 2
        }))
        XCTAssertEqual(ChatSearchStepper.typingRest, 0.25)
        print("KQ-SEARCH-TIMING " + lines.joined(separator: " | "))
    }

    /// KHANDAQ (task 48): a search open in a group of 20 000 messages while messages come. Opened with its field empty
    /// it reads nothing; its first query reads every message once, and queries typed while another is looked through
    /// read nothing more. A message that comes on top is read alone, as are five, and what the query found moves down
    /// by them; one that comes under the newest (history that arrives) reads the messages whole again, and a run of
    /// such changes reads them whole at most once a second. The steps keep one copy of the words of a message, folded,
    /// off the main thread, and none once the search closes; a look done, or cancelled, holds nothing after it. What
    /// they find is what a whole read of the messages finds.
    func testASearchOpenWhileMessagesComeReadsOnlyWhatCame() throws {
        let lines = 20_000
        let world = try self.world(.group, lines: lines)
        let screen = try XCTUnwrap(try show(world) as? ChatGroupController)
        let stepper = screen.searchStepper
        screen.groupSearchButtonPressed()
        settle(for: 0.8)
        let search = try XCTUnwrap(screen.messageSearchController, "the button opened no search")
        XCTAssertTrue(search.isActive, "the search did not open")
        XCTAssertEqual(stepper.messagesRead, 0, "the search read the messages with its field empty")
        XCTAssertEqual(try wordsKept(by: stepper), 0, "the search took words with its field empty")

        // A query cancelled as its typing rests, one cancelled once the messages were read, then the one looked for.
        type("Line 1", into: search, of: screen)
        weak var cancelledResting: AnyObject?
        cancelledResting = try lookUnderWay(of: stepper)
        type("Line 19", into: search, of: screen)
        weak var cancelledLooking: AnyObject?
        cancelledLooking = try lookUnderWay(of: stepper)
        waitFor("the messages were not read once the typing rested") { stepper.messagesRead >= lines }
        type("Line 1999", into: search, of: screen)
        weak var looked: AnyObject?
        looked = try lookUnderWay(of: stepper)
        expectFound("Line 1999", count: 11, by: stepper, in: screen)
        XCTAssertEqual(stepper.messagesRead, lines, "three queries read the messages more than once")
        XCTAssertEqual(try wordsKept(by: stepper), lines, "the steps keep more than one copy of the words")

        // On top: one message, then five, read alone; what was found moves down by them.
        var read = stepper.messagesRead
        try come(["Line 1999 at the door"], at: [start + TimeInterval(lines + 1) * 60], to: world)
        XCTAssertEqual(stepper.messagesRead - read, 1, "a message that came on top read more than itself")
        expectFound("Line 1999", count: 12, by: stepper, in: screen)
        read = stepper.messagesRead
        try come(["Salam", "Line 1999 again", "Is it at nine?", "Line 1999, yes", "Ok"],
                 at: (2...6).map { start + TimeInterval(lines + $0) * 60 }, to: world)
        XCTAssertEqual(stepper.messagesRead - read, 5, "five messages that came on top read more than themselves")
        expectFound("Line 1999", count: 14, by: stepper, in: screen)
        XCTAssertEqual(try wordsKept(by: stepper), lines + 6, "the steps keep more than one copy of the words")

        // Under the newest, as history that arrives: the messages are read whole again.
        settle(for: ChatSearchStepper.wholeReadRest)
        read = stepper.messagesRead
        try come(["Line 1999 from the history"], at: [start + 30 * 60 + 1], to: world)
        XCTAssertEqual(stepper.messagesRead - read, lines + 7, "history that came was not read with the rest")
        expectFound("Line 1999", count: 15, by: stepper, in: screen)

        // A run of six such changes, a turn of the main loop apart: whole reads at most once a second.
        settle(for: ChatSearchStepper.wholeReadRest)
        read = stepper.messagesRead
        let runStarted = CFAbsoluteTimeGetCurrent()
        for part in 1...6 {
            try come(["Line 1999 from the history, part \(part)"], at: [start + 30 * 60 + 1 + TimeInterval(part)],
                     to: world, settling: 0.05)
        }
        let runTook = CFAbsoluteTimeGetCurrent() - runStarted
        expectFound("Line 1999", count: 21, by: stepper, in: screen)
        let wholeReads = Int((Double(stepper.messagesRead - read) / Double(lines + 10)).rounded())
        XCTAssertLessThanOrEqual(wholeReads, Int(runTook / ChatSearchStepper.wholeReadRest) + 2,
                                 "a run of changes over \(runTook) s read the messages whole \(wholeReads) times")
        XCTAssertEqual(try wordsKept(by: stepper), lines + 13, "the steps keep more than one copy of the words")

        search.isActive = false
        settle(for: 0.6)
        XCTAssertFalse(stepper.isOpen, "the search did not close")
        XCTAssertEqual(try wordsKept(by: stepper), 0, "the words stayed after the search closed")
        XCTAssertNil(cancelledResting, "a look cancelled as its typing rested holds on")
        XCTAssertNil(cancelledLooking, "a look cancelled once the messages were read holds on")
        XCTAssertNil(looked, "a look done holds on")
    }

    /// Section 5: a chat whose history goes, or that is deleted, takes its place along, and its screen, closing after,
    /// writes none; opened again it keeps a place anew.
    func testAChatGoneKeepsNoPlace() throws {
        let world = try self.world(.person, lines: 200)
        let first = try show(world)
        scroll(first, by: 3_000)
        ResumePlaceStore.chatGone(world.chat.uniqueIdentifier)
        try other()
        XCTAssertTrue(ResumePlaceStore.place(forChat: world.chat.uniqueIdentifier).atEnd)

        let again = try show(world)
        scroll(again, by: 3_000)
        try other()
        XCTAssertFalse(ResumePlaceStore.place(forChat: world.chat.uniqueIdentifier).atEnd, "kept anew")

        // Deleted from the list (ChatListTableManager, AirListDataSource, ChatListContent): the same.
        ChatNotifications.chatWillBeDeleted(world.chat)
        XCTAssertTrue(ResumePlaceStore.place(forChat: world.chat.uniqueIdentifier).atEnd)
        ResumePlaceStore.opened(chat: world.chat.uniqueIdentifier)
        ResumePlaceStore.save(ResumePlace.Place.at("m1", offset: 0, time: 1), forChat: world.chat.uniqueIdentifier)
        ChatNotifications.forget(world.chat)
        XCTAssertTrue(ResumePlaceStore.place(forChat: world.chat.uniqueIdentifier).atEnd, "a group left")
    }

    /// The store keeps a place across a restart of the app (decision R1), reads nothing damaged, and forgets it at the
    /// end. A second space is a store of its own (ProfileKeyValues).
    func testAPlaceIsKeptAcrossARestart() throws {
        let suite = "resume-place-\(UUID().uuidString)"
        let before = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer {
            before.removePersistentDomain(forName: suite)
        }
        ResumePlaceStore.save(ResumePlace.Place.at("m812", offset: -12.5, time: start + 42), forChat: "chat-1",
                              in: before)
        let after = try XCTUnwrap(UserDefaults(suiteName: suite))
        XCTAssertEqual(ResumePlaceStore.place(forChat: "chat-1", in: after),
                       ResumePlace.Place.at("m812", offset: -12.5, time: start + 42))
        XCTAssertTrue(ResumePlaceStore.place(forChat: "chat-2", in: after).atEnd)
        after.set(["anchor": "m812", "offset": "not a number"], forKey: ResumePlaceStore.key(forChat: "chat-1"))
        XCTAssertTrue(ResumePlaceStore.place(forChat: "chat-1", in: after).atEnd)
        // The end forgets it.
        ResumePlaceStore.save(ResumePlace.Place.at("m812", offset: 0, time: 1), forChat: "chat-1", in: before)
        ResumePlaceStore.save(.end, forChat: "chat-1", in: before)
        XCTAssertNil(before.object(forKey: ResumePlaceStore.key(forChat: "chat-1")))
    }

    // MARK: - The button down

    /// Section 6: one of theirs that comes while the end is not in view is counted on the button, which says it; seen
    /// at the end, it goes. Select hides the button.
    func testTheButtonDownCountsWhatCameBelowAndHidesInSelect() throws {
        let world = try self.world(.person, lines: 200)
        let screen = try XCTUnwrap(try show(world) as? ChatPrivateController)
        scroll(screen, by: 3_000)
        let button = try XCTUnwrap(Self.find(AirJumpButton.self, in: screen.view))
        XCTAssertFalse(button.isHidden)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "air_chat_jump_latest"))
        let badge = try XCTUnwrap(Self.find(AirCountBadge.self, in: button))
        XCTAssertTrue(badge.isHidden, "no count at 0")

        try add(["Are you there?", "Hello?"], from: world)
        XCTAssertEqual(button.accessibilityLabel,
                       String(localized: "air_chat_jump_latest_new", AirCountBadge.countText(2)))
        XCTAssertFalse(badge.isHidden)

        // Select, as its toggle tells the button (toggleTableViewEditing).
        let table = try XCTUnwrap(Self.find(UITableView.self, in: screen.view))
        table.setEditing(true, animated: false)
        screen.downButtonStateChanged()
        settle(for: 0.4)
        XCTAssertTrue(button.isHidden || button.alpha == 0, "hidden in Select")
        table.setEditing(false, animated: false)
        screen.downButtonStateChanged()
        settle(for: 0.4)
        XCTAssertFalse(button.isHidden)

        screen.scrollToNewestMessage(animated: false)
        settle(for: 0.6)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "air_chat_jump_latest"))
        XCTAssertTrue(badge.isHidden, "seen at the end, none is new")
    }

    /// The same in a group, and a search that filters the log hides the button and its count.
    func testTheButtonDownOfAGroupCountsAndHidesInASearch() throws {
        let world = try self.world(.group, lines: 200)
        let screen = try XCTUnwrap(try show(world) as? ChatGroupController)
        scroll(screen, by: 3_000)
        // KHANDAQ (redesign v2, C03): the group's button down is the person's AirJumpButton.
        let button = try XCTUnwrap(Self.find(AirJumpButton.self, in: screen.view) {
            $0.accessibilityLabel == String(localized: "air_chat_jump_latest")
        })
        XCTAssertEqual(button.alpha, 1, describe(screen))

        try add(["Salam", "Is the lesson at nine?", "Anyone?"], from: world)
        XCTAssertEqual(button.accessibilityLabel,
                       String(localized: "air_chat_jump_latest_new", AirCountBadge.countText(3)))
        let badges = Self.findAll(AirCountBadge.self, in: screen.view).filter { !$0.isHidden }
        XCTAssertEqual(badges.count, 1, "the count over the button")

        screen.messageSearchQuery = "lesson"
        settle(for: 0.4)
        XCTAssertEqual(button.alpha, 0, "hidden in a search")
        XCTAssertTrue(Self.findAll(AirCountBadge.self, in: screen.view).allSatisfy { $0.isHidden })
        screen.messageSearchQuery = ""
        screen.tableView.reloadData()
        settle(for: 0.4)
        XCTAssertEqual(button.alpha, 1)
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1, Unread): a forwarded file that comes below with its line
    /// counts once on the button, 1:1 and in a group, as the count of unread messages counts it; its line, which the
    /// row of the file shows, is seen with that row, before the text after them is. They counted as two, and the line
    /// stayed counted until the end.
    func testTheButtonDownCountsAForwardedFileWithItsLineOnce() throws {
        for kind in [Kind.person, Kind.group] {
            let world = try self.world(kind, lines: 200)
            let screen = try show(world)
            scroll(screen, by: 3_000)
            let button = try XCTUnwrap(jumpButton(of: screen), "\(kind)")
            try addForwardedFile(from: world, then: ["Salam", "Did you see it?", "Tomorrow?", "At nine", "Fine"])
            let six = String(localized: "air_chat_jump_latest_new", AirCountBadge.countText(6))
            let five = String(localized: "air_chat_jump_latest_new", AirCountBadge.countText(5))
            XCTAssertEqual(button.accessibilityLabel, six, "\(kind): \(describe(screen))")
            let salam: String = try value("uniqueIdentifier", in: world,
                                          where: NSPredicate(format: "messageText.text == %@", "Salam"))
            // Down a little at a time, as a slow drag: the first count less is the file's, the text after it unseen.
            let first = try firstChange(of: button, from: six, in: screen, seeing: salam)
            XCTAssertEqual(first?.label, five, "\(kind): \(describe(screen))")
            XCTAssertEqual(first?.seen, false, "\(kind): the line counted after its file was seen")
        }
    }

    /// KHANDAQ (16.12.2026, DESIGN-media-albums.md 5.5): an album that comes below with its caption counts once on the
    /// button, 1:1 and in a group, as the count of unread messages counts it; its items and its caption, which the row
    /// of the album shows, are seen with that row, before the text after them is. They counted one by one, and the
    /// rows the album hides stayed counted until the end.
    func testTheButtonDownCountsAnAlbumWithItsCaptionOnce() throws {
        for kind in [Kind.person, Kind.group] {
            let world = try self.world(kind, lines: 200)
            let screen = try show(world)
            scroll(screen, by: 3_000)
            let button = try XCTUnwrap(jumpButton(of: screen), "\(kind)")
            try addAlbum(from: world, caption: "The garden", then: ["Salam", "Did you see it?", "Tomorrow?", "At nine",
                                                                     "Fine"])
            let six = String(localized: "air_chat_jump_latest_new", AirCountBadge.countText(6))
            let five = String(localized: "air_chat_jump_latest_new", AirCountBadge.countText(5))
            XCTAssertEqual(button.accessibilityLabel, six, "\(kind): \(describe(screen))")
            let salam: String = try value("uniqueIdentifier", in: world,
                                          where: NSPredicate(format: "messageText.text == %@", "Salam"))
            // Down a little at a time, as a slow drag: the first count less is the album's, the text after it unseen.
            let first = try firstChange(of: button, from: six, in: screen, seeing: salam)
            XCTAssertEqual(first?.label, five, "\(kind): \(describe(screen))")
            XCTAssertEqual(first?.seen, false, "\(kind): the rows of the album counted after its row was seen")
        }
    }

    /// Section 3: a message sent from above the end puts the log at its end, 1:1 and a group; the button goes.
    func testAMessageSentFromAboveTheEndPutsTheLogAtItsEnd() throws {
        for kind in [Kind.person, .group] {
            let world = try self.world(kind, lines: 200)
            let screen = try show(world)
            scroll(screen, by: 3_000)
            XCTAssertFalse(place(of: screen).atEnd, "\(kind): \(describe(screen))")
            // As in the app, with motion: a group reloads its log for the message and brings it down in a scroll that
            // settles on the newest message once it is over (UITableView.scrollToNewestRow).
            UIView.setAnimationsEnabled(true)
            try add(["On my way"], from: world, ours: true)
            settle(for: 1.2)
            UIView.setAnimationsEnabled(false)
            XCTAssertTrue(place(of: screen).atEnd, "\(kind): \(describe(screen))")
            try other()
        }
    }

    // MARK: - Long texts (task 48)

    /// A chat and a group of texts of 2 000 characters open with the cells made of the rows in view, two more at most:
    /// the log guesses the height of a row by its words (AirRowHeights). With one guess for all, of a line of text, it
    /// made fifteen of them and more as it opened, each as tall as its words, though one or two filled the screen.
    func testALogOfLongTextsMakesTheCellsOfTheRowsInViewOnly() throws {
        for kind in [Kind.person, .group] {
            let world = try self.world(kind, lines: 120, words: longWords)
            let screen = try show(world)
            let table = try XCTUnwrap(log(of: screen))
            let inView = table.indexPathsForVisibleRows?.count ?? 0
            XCTAssertGreaterThan(inView, 0, "\(kind): \(describe(screen))")
            XCTAssertLessThanOrEqual(textCellsMade(by: screen), inView + 2, "\(kind): \(describe(screen))")
            try other()
        }
    }

    /// A chat and a group of long texts open at their newest message, and stand there.
    func testALogOfLongTextsOpensAtItsNewestMessageAndStaysThere() throws {
        for kind in [Kind.person, .group] {
            let world = try self.world(kind, lines: 120, words: longWords)
            let newest: String = try value("uniqueIdentifier", in: world,
                                           where: NSPredicate(format: "dateInterval == %lf", start + 120 * 60))
            let screen = try show(world)
            let table = try XCTUnwrap(log(of: screen))
            XCTAssertTrue(place(of: screen).atEnd, "\(kind): \(describe(screen))")
            XCTAssertTrue(visibleIds(of: screen).contains(newest), "\(kind): \(describe(screen))")
            XCTAssertEqual(table.contentOffset.y, -table.adjustedContentInset.top, accuracy: 0.5,
                           "\(kind): \(describe(screen))")
            let opened = table.contentOffset.y
            settle(for: 1.0)
            XCTAssertEqual(table.contentOffset.y, opened, accuracy: 0.5, "\(kind): the log moved: \(describe(screen))")
            try other()
        }
    }

    /// Section 3 with long texts: a chat and a group left above their end open there again.
    func testALogOfLongTextsLeftAboveItsEndOpensThereAgain() throws {
        try leftAboveItsEndOpensThereAgain(.person, words: longWords)
        try leftAboveItsEndOpensThereAgain(.group, words: longWords)
    }

    /// The quote of a long text sixty rows up, tapped in a chat and in a group of long texts, brings that text into
    /// view: the rows between are guessed by their words, and the one jump of the log lands on its row. With one guess
    /// for all, the rows the jump came to grew from a line to their words and pushed the text out of view.
    func testATapOnTheQuoteOfALongTextFarUpBringsItIntoView() throws {
        for kind in [Kind.person, .group] {
            let world = try self.world(kind, lines: 120, words: longWords)
            let quoted = start + 60 * 60
            let target: String = try value("uniqueIdentifier", in: world,
                                           where: NSPredicate(format: "dateInterval == %lf", quoted))
            var meta = MessageReplyHelper.ReplyMeta()
            meta.sortTimestampMs = Int64(quoted * 1000)
            meta.previewText = longWords(60)
            try add([MessageReplyHelper.encode(meta, bodyText: "Thank you for this")], from: world)
            let screen = try show(world)
            XCTAssertFalse(visibleIds(of: screen).contains(target), "\(kind): \(describe(screen))")

            try tapQuote(over: "Thank you for this", in: screen)
            settle(for: 0.6)
            XCTAssertTrue(visibleIds(of: screen).contains(target),
                          "\(kind): the text is not brought up: \(describe(screen))")
            try other()
        }
    }

    /// A chat and a group of long texts, thirty of them not read yet, open at the first of those, under the band.
    func testALogOfLongTextsOpensAtItsFirstUnreadText() throws {
        for kind in [Kind.person, .group] {
            let world = try self.world(kind, lines: 120, words: longWords)
            world.realm.beginWriteTransaction()
            // Half a minute past text 90, which is read: the band takes the read date AirUnreadBand.creationLead
            // earlier, and a second past it left text 90 unread.
            world.chat.lastReadDateInterval = start + 90 * 60 + 30
            try world.realm.commitWriteTransaction()
            let firstUnread: String = try value("uniqueIdentifier", in: world,
                                                where: NSPredicate(format: "dateInterval == %lf", start + 91 * 60))
            let screen = try show(world)
            XCTAssertTrue(visibleIds(of: screen).contains(firstUnread),
                          "\(kind): the first unread text is not in view: \(describe(screen))")
            try other()
        }
    }

    // MARK: - The steps

    private func leftAboveItsEndOpensThereAgain(_ kind: Kind, words: (Int) -> String = { "Line \($0)" }) throws {
        let world = try self.world(kind, lines: 200, words: words)
        let first = try show(world)
        XCTAssertTrue(place(of: first).atEnd, "a chat opens at its end with nothing kept")
        scroll(first, by: 3_000)
        let left = place(of: first)
        XCTAssertFalse(left.atEnd, describe(first))
        XCTAssertGreaterThan(left.time, 0)

        // Another chat opens: the first one is left, and keeps its place.
        try other()
        let kept = ResumePlaceStore.place(forChat: world.chat.uniqueIdentifier)
        XCTAssertEqual(kept.anchor, left.anchor)
        XCTAssertEqual(kept.offset, left.offset, accuracy: 0.5)

        // Opened again: the same message at the same offset, with no motion.
        let again = try show(world)
        let at = place(of: again)
        XCTAssertEqual(at.anchor, left.anchor, describe(again))
        XCTAssertEqual(at.offset, left.offset, accuracy: 1)

        // At the end, nothing is kept.
        if let person = again as? ChatPrivateController {
            person.scrollToNewestMessage(animated: false)
        }
        else if let group = again as? ChatGroupController {
            group.scrollToNewestMessage(animated: false)
        }
        settle(for: 0.6)
        try other()
        XCTAssertTrue(ResumePlaceStore.place(forChat: world.chat.uniqueIdentifier).atEnd)
    }

    /// How the log stands, for a failure to say.
    private func describe(_ screen: UIViewController) -> String {
        guard let table = log(of: screen) else {
            return "no log"
        }
        let rows = (table.indexPathsForVisibleRows ?? []).map { $0.row }
        return "offset \(table.contentOffset.y) of \(table.contentSize.height) in \(table.bounds.height), "
            + "rows \(table.numberOfRows(inSection: 0)), visible \(rows.min() ?? -1)...\(rows.max() ?? -1); "
            + moved.joined(separator: " | ")
    }

    private func log(of screen: UIViewController) -> UITableView? {
        return (screen as? ChatGroupController)?.tableView ?? Self.find(UITableView.self, in: screen.view)
    }

    private func place(of screen: UIViewController) -> ResumePlace.Place {
        if let person = screen as? ChatPrivateController {
            return person.readingPlace()
        }
        if let group = screen as? ChatGroupController {
            return group.readingPlace()
        }
        return .end
    }

    /// KHANDAQ (task 48): how many cells of texts the log of `screen` made, the ones it keeps to use again among them:
    /// the screen keeps the id of the message it drew into each cell for as long as the cell lives
    /// (PortraitChatController.noteDrawn).
    private func textCellsMade(by screen: UIViewController) -> Int {
        var mirror: Mirror? = Mirror(reflecting: screen)
        while let one = mirror {
            let field = one.children.first { $0.label == "drawnMessageIds" }
            if let drawn = field?.value as? NSMapTable<UITableViewCell, NSString> {
                return drawn.keyEnumerator().allObjects.filter { $0 is AirEntryTextCell }.count
            }
            mirror = one.superclassMirror
        }
        XCTFail("the screen keeps no ids of the messages it drew")
        return 0
    }

    /// KHANDAQ (task 48): taps the quote over the reply whose own words are `body` in the log of `screen`.
    private func tapQuote(over body: String, in screen: UIViewController) throws {
        let table = try XCTUnwrap(log(of: screen))
        for row in 0..<table.numberOfRows(inSection: 0) {
            let message = (screen as? ChatPrivateController)?.messageEntryIfPresent(atDisplayIndex: row)?.message
                ?? (screen as? ChatGroupController)?.messageEntryIfPresent(atDisplayIndex: row)?.message
            guard let reply = message, MessageReplyHelper.plainBody(for: reply) == body else {
                continue
            }
            let path = IndexPath(row: row, section: 0)
            let cell = try XCTUnwrap(table.cellForRow(at: path)
                ?? table.dataSource?.tableView(table, cellForRowAt: path))
            let quote = try XCTUnwrap(Self.find(ChatReplyQuoteView.self, in: cell), "the reply shows no quote")
            let tap = try XCTUnwrap(quote.onTap, "the quote takes no tap")
            tap()
            return
        }
        XCTFail("the log has no reply \(body)")
    }

    /// The ids of the messages whose rows the log shows now.
    private func visibleIds(of screen: UIViewController) -> Set<String> {
        guard let table = log(of: screen) else {
            return []
        }
        var ids = Set<String>()
        for path in table.indexPathsForVisibleRows ?? [] {
            if let person = screen as? ChatPrivateController,
               let entry = person.messageEntryIfPresent(atDisplayIndex: path.row) {
                ids.insert(entry.message.uniqueIdentifier)
            }
            else if let group = screen as? ChatGroupController,
                    let entry = group.messageEntryIfPresent(atDisplayIndex: path.row) {
                ids.insert(entry.message.uniqueIdentifier)
            }
        }
        return ids
    }

    /// KHANDAQ (16.12.2026): whether the row of the message `id` stands seen now, at least half in view, as the count
    /// over the down button reads it.
    private func isSeen(_ id: String, in screen: UIViewController) -> Bool {
        guard let table = log(of: screen) else {
            return false
        }
        let view = ResumePlaceTable.visibleRect(of: table)
        for path in table.indexPathsForVisibleRows ?? [] {
            let message = (screen as? ChatPrivateController)?.messageEntryIfPresent(atDisplayIndex: path.row)?.message
                ?? (screen as? ChatGroupController)?.messageEntryIfPresent(atDisplayIndex: path.row)?.message
            guard message?.uniqueIdentifier == id,
                  let rect = ResumePlaceTable.messageRect(ofRow: path.row, in: table) else {
                continue
            }
            return ResumePlace.isSeen(rowTop: Double(rect.minY), rowBottom: Double(rect.maxY),
                                      viewTop: Double(view.minY), viewBottom: Double(view.maxY))
        }
        return false
    }

    /// KHANDAQ (16.12.2026): the down button of the screen, while it says nothing came below.
    private func jumpButton(of screen: UIViewController) -> UIView? {
        if screen is ChatPrivateController {
            return Self.find(AirJumpButton.self, in: screen.view)
        }
        // KHANDAQ (redesign v2, C03): the group's is an AirJumpButton too, found by its name.
        return Self.find(AirJumpButton.self, in: screen.view) {
            $0.accessibilityLabel == String(localized: "air_chat_jump_latest")
        }
    }

    /// KHANDAQ (16.12.2026): the log moved down 15 points at a time, as a slow drag, until `button` says something else
    /// than `label`: what it says then, and whether the row of the message `id` is seen by then; nil when the end came
    /// first.
    private func firstChange(of button: UIView, from label: String, in screen: UIViewController,
                             seeing id: String) throws -> (label: String?, seen: Bool)? {
        let table = try XCTUnwrap(log(of: screen))
        for _ in 0..<600 {
            let lowest = -table.adjustedContentInset.top
            guard table.contentOffset.y > lowest + 0.5 else {
                break
            }
            table.setContentOffset(CGPoint(x: 0, y: max(lowest, table.contentOffset.y - 15)), animated: false)
            table.layoutIfNeeded()
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
            if button.accessibilityLabel != label {
                return (button.accessibilityLabel, isSeen(id, in: screen))
            }
        }
        return nil
    }

    /// The person scrolls the log up by `points` (the log is flipped: up is a larger offset), as a drag that ends.
    /// What moved the log after, if anything did, is kept for a failure to say (`moved`).
    private func scroll(_ screen: UIViewController, by points: CGFloat) {
        guard let table = log(of: screen) else {
            XCTFail("no log")
            return
        }
        // As a drag does it: in steps, the log laid out and the main loop run after each, so a log that loads more
        // history as it nears its top does so on the way.
        table.layoutIfNeeded()
        let goal = table.contentOffset.y + points
        for _ in 0..<12 where table.contentOffset.y < goal - 0.5 {
            let highest = table.contentSize.height - table.bounds.height + table.adjustedContentInset.bottom
            let step = min(goal, table.contentOffset.y + points / 10, highest)
            guard step > table.contentOffset.y + 0.5 else {
                break
            }
            table.setContentOffset(CGPoint(x: 0, y: step), animated: false)
            table.layoutIfNeeded()
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
        let wanted = table.contentOffset.y
        moved = ["scrolled to \(wanted) of \(table.contentSize.height)"]
        var mover: [String] = []
        let watch = table.observe(\.contentOffset, options: [.new]) { _, change in
            if mover.isEmpty, let y = change.newValue?.y, abs(y - wanted) > 200 {
                mover = ["moved to \(y)"] + Thread.callStackSymbols.prefix(14).map { String($0.suffix(100)) }
            }
        }
        settle(for: 0.6)
        watch.invalidate()
        moved += mover
        waitStill(screen)
    }

    /// A log that loaded more measures its rows a few frames more, and a place put back is held a moment: the place is
    /// read once it stands.
    private func waitStill(_ screen: UIViewController) {
        for _ in 0..<10 {
            let before = place(of: screen)
            settle(for: 0.25)
            if place(of: screen) == before {
                return
            }
            moved.append("still moving")
        }
    }

    /// What moved the log after the last scroll, for a failure to say.
    private var moved: [String] = []

    // MARK: - The search (task 48)

    /// `query` typed into the field of the search of `screen`, as the field reports it, with no turn of the main loop.
    private func type(_ query: String, into search: UISearchController, of screen: ChatGroupController) {
        search.searchBar.text = query
        screen.updateSearchResults(for: search)
    }

    /// What the steps keep under `name`, read as the test reads it (Mirror): what they keep is not theirs to report.
    private func kept(_ name: String, by stepper: ChatSearchStepper) throws -> Any {
        let child = Mirror(reflecting: stepper).children.first { $0.label == name }
        return try XCTUnwrap(child, "the steps keep no \(name)").value
    }

    /// The look the steps have under way: the object its work holds, for a weak reference to follow.
    private func lookUnderWay(of stepper: ChatSearchStepper) throws -> AnyObject {
        let pending = Mirror(reflecting: try kept("pending", by: stepper))
        let look = try XCTUnwrap(pending.children.first, "no look under way")
        return look.value as AnyObject
    }

    /// How many words the steps keep once the work under way off the main thread is done: the words in every list of
    /// their stored properties (what a message is searched by, its words, the same folded), through optionals and
    /// tuples.
    private func wordsKept(by stepper: ChatSearchStepper) throws -> Int {
        let matcher = try XCTUnwrap(try kept("matcher", by: stepper) as? DispatchQueue, "the steps have no matcher")
        matcher.sync {}
        return Mirror(reflecting: stepper).children.reduce(0) { $0 + Self.words(in: $1.value) }
    }

    private static func words(in value: Any) -> Int {
        let mirror = Mirror(reflecting: value)
        switch mirror.displayStyle {
        case .optional?, .tuple?:
            return mirror.children.reduce(0) { $0 + words(in: $1.value) }
        case .collection?:
            return mirror.children.filter {
                $0.value is String || $0.value is NSString || $0.value is MessageSearchHighlighter.Searched
            }.count
        default:
            return 0
        }
    }

    /// The main loop runs until `condition` holds, for 20 seconds at most.
    private func waitFor(_ what: String, file: StaticString = #filePath, line: UInt = #line,
                         _ condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(20)
        while !condition() {
            guard Date() < deadline else {
                XCTFail(what, file: file, line: line)
                return
            }
            RunLoop.main.run(until: Date().addingTimeInterval(0.01))
        }
    }

    /// The steps say what a whole read of the messages of `screen` finds for `query`, `count` messages: the rows of
    /// their list are its messages, the newest first.
    private func expectFound(_ query: String, count: Int, by stepper: ChatSearchStepper, in screen: ChatGroupController,
                             file: StaticString = #filePath, line: UInt = #line) {
        let messages = screen.searchMessages
        let words = (0..<messages.count).map { MessageSearchHighlighter.searchedWords(of: messages[$0]) }
        let whole = (ChatSearchStepper.found(in: words, query: query, cancelled: { false }) ?? []).map { words[$0] }
        XCTAssertEqual(whole.count, count, "a whole read finds another number for \(query)", file: file, line: line)
        waitFor("the steps did not find \(whole.count) for \(query)", file: file, line: line) {
            !stepper.steps.mayFindOlder && stepper.steps.count == whole.count
        }
        let rows = (0..<stepper.steps.count).map { stepper.list.row?($0)?.words }
        XCTAssertEqual(rows, whole, "the steps found other messages than a whole read finds", file: file, line: line)
    }

    /// Texts of a member that come to the group of `world` in one write, at `dates`; the main loop runs `seconds`
    /// after.
    private func come(_ words: [String], at dates: [TimeInterval], to world: World,
                      settling seconds: TimeInterval = 0.8) throws {
        let messages = try zip(words, dates).map {
            try text($0.0, at: $0.1, in: world.chat, from: world.person, kind: world.kind)
        }
        world.realm.beginWriteTransaction()
        messages.forEach { world.realm.add($0) }
        try world.realm.commitWriteTransaction()
        settle(for: seconds)
    }

    // MARK: - The world

    private struct World {
        let realmManager: OCTRealmManager
        let realm: RLMRealm
        let chat: OCTChat
        let person: OCTFriend?
        let kind: Kind
    }

    /// A chat or a group of `lines` texts of a person or a member, a minute apart, read to their end; the line `line`
    /// says `words(line)`.
    private func world(_ kind: Kind, lines: Int, words: (Int) -> String = { "Line \($0)" }) throws -> World {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("resume-place-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let chat: OCTChat
        var person: OCTFriend?
        switch kind {
        case .group:
            chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isGroup = true
            chat.groupNumber = 12
            chat.groupName = "Book club"
            chat.groupPeerCount = 4
            realmManager.add(chat)
        case .person:
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.nickname = "Amina"
            friend.publicKey = Self.friendKey
            friend.capabilities2 = ""
            realmManager.add(friend)
            person = friend
            chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        }
        chats.append(chat.uniqueIdentifier)
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        // Read to its end: the chat opens with nothing unread.
        chat.lastReadDateInterval = start + 10_000_000
        for line in 1...lines {
            let message = try text(words(line), at: start + TimeInterval(line) * 60, in: chat, from: person, kind: kind)
            realm.add(message)
        }
        try realm.commitWriteTransaction()
        return World(realmManager: realmManager, realm: realm, chat: chat, person: person, kind: kind)
    }

    /// KHANDAQ (task 48): a text of about 2 000 characters in four paragraphs, its line `line` first.
    private func longWords(_ line: Int) -> String {
        let sentence = "The lesson of the week is on patience, on kindness to neighbours and on the care of the old. "
        let paragraph = String(repeating: sentence, count: 5)
        return "Line \(line). " + Array(repeating: paragraph, count: 4).joined(separator: "\n\n")
    }

    /// Messages that come now, theirs or ours, one a second; the main loop runs until the log has heard them.
    private func add(_ words: [String], from world: World, ours: Bool = false) throws {
        world.realm.beginWriteTransaction()
        world.chat.lastReadDateInterval = start + 20_000_000
        for one in words {
            arrived += 1
            // After every line of the world (a line a minute from `start`), a minute apart.
            let date = start + 1_000_000 + TimeInterval(arrived) * 60
            let message = try text(one, at: date, in: world.chat, from: ours ? nil : world.person, kind: world.kind,
                                   ours: ours)
            world.realm.add(message)
        }
        try world.realm.commitWriteTransaction()
        settle(for: 0.8)
    }

    /// KHANDAQ (16.12.2026): a file of the person or a member, forwarded, that comes now with its line (to a person
    /// under the tag of its line, in a group the next text, a second after it), then `words`, a second apart; the main
    /// loop runs until the log has heard them.
    private func addForwardedFile(from world: World, then words: [String]) throws {
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        world.realm.beginWriteTransaction()
        world.chat.lastReadDateInterval = start + 20_000_000
        arrived += 1
        let date = start + 1_000_000 + TimeInterval(arrived) * 60
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "sea.pdf"
        file.fileType = .ready
        let tag = ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = world.chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.senderUniqueIdentifier = world.person?.uniqueIdentifier
        if world.kind == .group {
            file.groupMsgIdHashHex = tag
            message.groupSenderPeerId = 7
        }
        else {
            file.fileIdHex = tag
        }
        message.messageFile = file
        world.realm.add(message)
        let line = try text(ForwardHeaders.mark + "Forwarded from Bilal\nThe sea", at: date + 1, in: world.chat,
                            from: world.person, kind: world.kind)
        if world.kind == .person {
            line.messageText?.msgv3HashHex = ForwardLine.tagHex(forwardId: forward, index: ForwardLine.lineIndex)
        }
        world.realm.add(line)
        for (index, one) in words.enumerated() {
            world.realm.add(try text(one, at: date + 2 + TimeInterval(index), in: world.chat, from: world.person,
                                     kind: world.kind))
        }
        try world.realm.commitWriteTransaction()
        settle(for: 0.8)
    }

    /// KHANDAQ (16.12.2026): an album of three photos of the person or a member that comes now, a second apart, with
    /// its caption `caption` (to a person under the album's caption id, in a group the next text, a second after its
    /// last item), then `words`, a second apart; the main loop runs until the log has heard them.
    private func addAlbum(from world: World, caption: String, then words: [String]) throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        world.realm.beginWriteTransaction()
        world.chat.lastReadDateInterval = start + 20_000_000
        arrived += 1
        let date = start + 1_000_000 + TimeInterval(arrived) * 60
        for (index, id) in plan.itemIds.enumerated() {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = "garden_\(index).jpg"
            file.fileType = .ready
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = world.chat.uniqueIdentifier
            message.dateInterval = date + TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            message.senderUniqueIdentifier = world.person?.uniqueIdentifier
            if world.kind == .group {
                file.groupMsgIdHashHex = id
                message.groupSenderPeerId = 7
            }
            else {
                file.fileIdHex = id
            }
            message.messageFile = file
            world.realm.add(message)
        }
        let last = date + TimeInterval(plan.itemIds.count - 1)
        let said = try text(caption, at: last + 1, in: world.chat, from: world.person, kind: world.kind)
        if world.kind == .person {
            said.messageText?.msgv3HashHex = plan.captionId
        }
        world.realm.add(said)
        for (index, one) in words.enumerated() {
            world.realm.add(try text(one, at: last + 2 + TimeInterval(index), in: world.chat, from: world.person,
                                     kind: world.kind))
        }
        try world.realm.commitWriteTransaction()
        settle(for: 0.8)
    }

    /// The chat's screen, as the app makes it on each open, in a window of its own.
    private func show(_ world: World) throws -> UIViewController {
        let screen: UIViewController
        switch world.kind {
        case .group:
            let groups = OCTSubmanagerGroupsMock()
            groups.realm = world.realm
            groups.selfPublicKey = Self.groupSelf
            let objects = OCTSubmanagerObjectsMock(realm: world.realm)
            let friends = OCTSubmanagerFriendsMock()
            let chats = OCTSubmanagerChatsMock(realm: world.realm)
            let user = OCTSubmanagerUserMock()
            let delegate = QuietGroup()
            kept += [groups, objects, friends, chats, user, delegate]
            screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(), chat: world.chat,
                                         submanagerGroups: groups, submanagerObjects: objects,
                                         submanagerFriends: friends, submanagerChats: chats, submanagerUser: user,
                                         delegate: delegate)
        case .person:
            let chats = OCTSubmanagerChatsMock(realm: world.realm)
            let objects = OCTSubmanagerObjectsMock(realm: world.realm)
            let files = OCTSubmanagerFilesMock()
            let user = OCTSubmanagerUserMock()
            user.publicKey = Self.ownKey
            let delegate = QuietPerson()
            kept += [chats, objects, files, user, delegate]
            screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: world.chat,
                                           submanagerChats: chats, submanagerObjects: objects, submanagerFiles: files,
                                           submanagerUser: user, delegate: delegate)
        }
        try put(screen)
        waitStill(screen)
        return screen
    }

    /// Another screen in the window: the chat shown goes, as when another chat opens or the list comes back.
    private func other() throws {
        try put(UIViewController())
    }

    private func put(_ screen: UIViewController) throws {
        if window == nil {
            let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                      "the app has no scene")
            let window = UIWindow(windowScene: scene)
            window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            window.isHidden = false
            self.window = window
        }
        window?.rootViewController = UINavigationController(rootViewController: screen)
        window?.layoutIfNeeded()
        settle(for: 0.8)
    }

    /// The messages of the profile, as the app's own classes hold them (the test bundle has copies of the classes,
    /// Realm's among them, so a message is read by its keys).
    private func messages(in world: World, where predicate: NSPredicate) throws -> RLMResults<AnyObject> {
        return try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
            .objects(in: world.realm, with: predicate)
    }

    private func value<Value>(_ key: String, in world: World, where predicate: NSPredicate) throws -> Value {
        let first = try messages(in: world, where: predicate).firstObject() as AnyObject?
        let object = try XCTUnwrap(first as? NSObject, "no message where \(predicate)")
        return try XCTUnwrap(object.value(forKey: key) as? Value, "no \(key) where \(predicate)")
    }

    /// A text of a member (a group), of `person` or ours, delivered, at `date`.
    private func text(_ words: String, at date: TimeInterval, in chat: OCTChat, from person: OCTFriend?, kind: Kind,
                      ours: Bool = false) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = true
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.senderUniqueIdentifier = ours ? nil : person?.uniqueIdentifier
        if kind == .group && !ours {
            // A member's: a message of ours that comes takes the group to its end (scrollToNewestIfOwnOutgoing).
            message.groupSenderPeerId = 7
            text.groupPeerName = "Bilal"
        }
        message.messageText = text
        return message
    }

    private func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    /// The words of the toasts shown in `view`.
    private func toastTexts(in view: UIView) -> [String] {
        return Self.findAll(AirToast.self, in: view).flatMap { toast in
            Self.findAll(UILabel.self, in: toast).compactMap { $0.text }
        }
    }

    private static func find<T: UIView>(_ type: T.Type, in view: UIView?, where wanted: (T) -> Bool = { _ in true }) -> T? {
        return findAll(type, in: view).first(where: wanted)
    }

    private static func findAll<T: UIView>(_ type: T.Type, in view: UIView?) -> [T] {
        guard let view = view else {
            return []
        }
        var found: [T] = []
        if let one = view as? T {
            found.append(one)
        }
        for child in view.subviews {
            found += findAll(type, in: child)
        }
        return found
    }
}

private final class QuietGroup: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

private final class QuietPerson: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}
