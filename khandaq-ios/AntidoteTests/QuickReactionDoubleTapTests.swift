// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
import UIKit.UIGestureRecognizerSubclass
@testable import Antidote

/**
 KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 2): a double tap on a message puts the reaction of Settings > Chats >
 Double-tap reaction, a thumbs up at first, through the function a pick in the bar of the menu calls, and a second takes
 it back: on the screens of a chat with a person (one packet each), of Saved Messages (none) and of a group, where our
 reactions can go. Nothing in Select, with Off, or on a line that takes no reaction, whose menu has no bar either (D10).
 The words, the bubble around them and a picture take it; a link and a chip keep their own taps. A screen reader has it
 as the first action of the entry. The chip of ours comes in when ours changed, and only then.
 */
final class QuickReactionDoubleTapTests: QuickReactionScreenCase {
    private let textId = String(repeating: "A3", count: 32)

    // MARK: - A chat with a person

    func testADoubleTapOnTheWordsPutsOursAndASecondTakesItBackWithAPacketEach() throws {
        let (realmManager, amina) = try profile()
        let chat = try chatWithAmina(amina, realmManager)
        let theirs = try storeText("Fine by me", before: 10, in: chat, realmManager, theirs: amina, id: textId)
        let (chats, tox) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let log = try self.log(of: screen)

        try doubleTap(at: try point(of: "Fine", in: try shownCell(of: theirs, in: screen), log), on: log)
        XCTAssertEqual(ours(on: theirs), QuickReactionRules.thumbsUp, "the double tap put no thumbs up")
        XCTAssertEqual(chats.toggled.map { $0.emoji }, [QuickReactionRules.thumbsUp])
        XCTAssertEqual(chats.toggled.map { $0.messageId }, [theirs.uniqueIdentifier])
        XCTAssertEqual(tox.packets.count, 1, "the reaction did not go to Amina")
        waitFor("the row shows ours") {
            (try? shownCell(of: theirs, in: screen)).flatMap { plate(of: QuickReactionRules.thumbsUp, in: $0) } != nil
        }

        try doubleTap(at: try point(of: "Fine", in: try shownCell(of: theirs, in: screen), log), on: log)
        XCTAssertNil(ours(on: theirs), "a second double tap did not take ours back")
        XCTAssertEqual(chats.toggled.map { $0.emoji }, [QuickReactionRules.thumbsUp, QuickReactionRules.thumbsUp])
        XCTAssertEqual(tox.packets.count, 2, "taking it back did not go to Amina")
    }

    /// The reaction of the setting, and with Hide emoji of living beings a face gives way to a thumbs up (section 4.2).
    func testADoubleTapPutsTheReactionOfTheSetting() throws {
        let defaults = UserDefaultsManager()
        let hiding = defaults.hideLivingEmoji
        defer {
            defaults.hideLivingEmoji = hiding
        }
        defaults.hideLivingEmoji = false
        let (realmManager, amina) = try profile()
        let chat = try chatWithAmina(amina, realmManager)
        let first = try storeText("Fine by me", before: 20, in: chat, realmManager, theirs: amina, id: textId)
        let second = try storeText("See you there", before: 10, in: chat, realmManager, theirs: amina,
                                   id: String(repeating: "B4", count: 32))
        let (chats, _) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let log = try self.log(of: screen)

        SpaceDefaults.set("\u{1F525}", forKey: QuickReactionRules.key)
        try doubleTap(at: try point(of: "Fine", in: try shownCell(of: first, in: screen), log), on: log)
        XCTAssertEqual(ours(on: first), "\u{1F525}", "the double tap put another than the one of the setting")

        SpaceDefaults.set("\u{1F602}", forKey: QuickReactionRules.key)
        defaults.hideLivingEmoji = true
        try doubleTap(at: try point(of: "See", in: try shownCell(of: second, in: screen), log), on: log)
        XCTAssertEqual(ours(on: second), QuickReactionRules.thumbsUp, "a face hidden went on the message")
    }

    func testWithOffADoubleTapDoesNothingAndTheWordsDoNotTakeIt() throws {
        let (realmManager, amina) = try profile()
        let chat = try chatWithAmina(amina, realmManager)
        let theirs = try storeText("Fine by me", before: 10, in: chat, realmManager, theirs: amina, id: textId)
        let (chats, tox) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let log = try self.log(of: screen)
        SpaceDefaults.set("off", forKey: QuickReactionRules.key)

        let words = try point(of: "Fine", in: try shownCell(of: theirs, in: screen), log)
        XCTAssertFalse(try doubleTapTakes(words, on: log), "with Off the words take the double tap")
        try doubleTap(at: words, on: log)
        XCTAssertNil(ours(on: theirs))
        XCTAssertTrue(chats.toggled.isEmpty, "with Off a double tap toggled")
        XCTAssertEqual(tox.packets.count, 0)
        XCTAssertFalse(readerActions(of: try shownCell(of: theirs, in: screen)).contains {
            $0.name.contains(QuickReactionRules.thumbsUp)
        }, "with Off a screen reader is offered the double-tap reaction")
    }

    func testInSelectADoubleTapPutsNothing() throws {
        let (realmManager, amina) = try profile()
        let chat = try chatWithAmina(amina, realmManager)
        let theirs = try storeText("Fine by me", before: 10, in: chat, realmManager, theirs: amina, id: textId)
        let (chats, _) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let log = try self.log(of: screen)
        // The double tap is there, before Select.
        XCTAssertTrue(try doubleTapTakes(try point(of: "Fine", in: try shownCell(of: theirs, in: screen), log), on: log))

        screen.chatMovableDateCellMorePressed(try shownCell(of: theirs, in: screen))
        settle(for: 0.4)
        XCTAssertTrue(log.isEditing, "Select did not begin")
        let words = try point(of: "Fine", in: try shownCell(of: theirs, in: screen), log)
        XCTAssertFalse(try doubleTapTakes(words, on: log), "in Select the words take the double tap")
        try doubleTap(at: words, on: log)
        XCTAssertNil(ours(on: theirs), "in Select a double tap put a reaction")
        XCTAssertTrue(chats.toggled.isEmpty)
    }

    /// A call line takes no reaction (section 2.2): no double tap, no action of a screen reader, and its menu has no bar
    /// (D10), which it had.
    func testACallLineTakesNoReactionAndItsMenuHasNoBar() throws {
        let (realmManager, amina) = try profile()
        let chat = try chatWithAmina(amina, realmManager)
        let call = try storeCall(before: 20, in: chat, realmManager, theirs: amina)
        try storeText("Fine by me", before: 10, in: chat, realmManager, theirs: amina, id: textId)
        let (chats, _) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let log = try self.log(of: screen)
        let cell = try shownCell(of: call, in: screen)
        let middle = log.convert(CGPoint(x: cell.bounds.midX, y: cell.bounds.midY), from: cell)

        let menu = try menuOfALongPress(at: middle, on: screen)
        XCTAssertTrue(menu.opened, "the call line has no menu")
        XCTAssertFalse(menu.hasBar, "the menu of a call line offers the quick reactions")
        XCTAssertFalse(try doubleTapTakes(middle, on: log), "a call line takes the double tap")
        try doubleTap(at: middle, on: log)
        XCTAssertTrue(chats.toggled.isEmpty, "a double tap reacted on a call line")
        XCTAssertFalse(readerActions(of: try shownCell(of: call, in: screen)).contains {
            $0.name.contains(QuickReactionRules.thumbsUp)
        }, "a screen reader is offered the double-tap reaction on a call line")
    }

    /// A text of a person without its id takes no reaction: no other side could match it (section 2.2, D10).
    func testATextOfAPersonWithoutItsIdTakesNoReactionAndItsMenuHasNoBar() throws {
        let (realmManager, amina) = try profile()
        let chat = try chatWithAmina(amina, realmManager)
        let withoutId = try storeText("An old one", before: 20, in: chat, realmManager, theirs: amina)
        let withId = try storeText("Fine by me", before: 10, in: chat, realmManager, theirs: amina, id: textId)
        let (chats, tox) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let log = try self.log(of: screen)

        let old = try point(of: "old", in: try shownCell(of: withoutId, in: screen), log)
        let menu = try menuOfALongPress(at: old, on: screen)
        XCTAssertTrue(menu.opened)
        XCTAssertFalse(menu.hasBar, "the menu of a text without its id offers the quick reactions")
        XCTAssertFalse(try doubleTapTakes(old, on: log))
        try doubleTap(at: old, on: log)
        XCTAssertNil(ours(on: withoutId))
        XCTAssertTrue(chats.toggled.isEmpty)
        XCTAssertEqual(tox.packets.count, 0)

        // A text with its id has the bar, as before.
        let fine = try point(of: "Fine", in: try shownCell(of: withId, in: screen), log)
        XCTAssertTrue(try menuOfALongPress(at: fine, on: screen).hasBar, "the menu of a text with its id lost its bar")
    }

    /// The words and a picture take the double tap; a link and a chip keep their own taps (section 2.3).
    func testTheWordsAndAPictureTakeTheDoubleTapAndALinkAndAChipDoNot() throws {
        let (realmManager, amina) = try profile()
        let chat = try chatWithAmina(amina, realmManager)
        let hers = try reactionsJSON([(emoji: "\u{2764}\u{FE0F}", actors: [QuickReactionScreenCase.aminaKey])])
        let text = try storeText("Read https://example.com today, then call me", before: 20, in: chat, realmManager,
                                 theirs: amina, id: textId, reactions: hers)
        let photo = try storePhoto(before: 10, in: chat, realmManager, theirs: amina, id: String(repeating: "C5", count: 32))
        let (chats, _) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let log = try self.log(of: screen)

        let cell = try shownCell(of: text, in: screen)
        XCTAssertTrue(try doubleTapTakes(try point(of: "today", in: cell, log), on: log), "the words do not take it")
        XCTAssertFalse(try doubleTapTakes(try point(of: "example.com", in: cell, log), on: log), "a link takes it")
        XCTAssertFalse(try doubleTapTakes(try chipPoint(of: "\u{2764}\u{FE0F}", in: cell, log), on: log),
                       "a chip takes it")

        let photoCell = try shownCell(of: photo, in: screen)
        let picture = try XCTUnwrap(QuickReactionScreenCase.first(LoadingImageView.self, in: photoCell), "no picture")
        let button = try XCTUnwrap(picture.imageButton)
        let onPicture = button.convert(CGPoint(x: button.bounds.midX, y: button.bounds.midY), to: log)
        XCTAssertTrue(try doubleTapTakes(onPicture, on: log), "a picture does not take it")
        try doubleTap(at: onPicture, on: log)
        XCTAssertEqual(ours(on: photo), QuickReactionRules.thumbsUp, "a double tap on a picture put nothing")
    }

    /// A screen reader has the double tap as the first action of the entry (section 2.6): React with the emoji, then,
    /// with ours on it, Remove reaction; each does what the double tap does.
    func testAScreenReaderHasTheDoubleTapAsTheFirstActionOfTheEntry() throws {
        let (realmManager, amina) = try profile()
        let chat = try chatWithAmina(amina, realmManager)
        let theirs = try storeText("Fine by me", before: 10, in: chat, realmManager, theirs: amina, id: textId)
        let (chats, tox) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)

        let react = try XCTUnwrap(readerActions(of: try shownCell(of: theirs, in: screen)).first, "the entry has no action")
        XCTAssertEqual(react.name, "React with \(QuickReactionRules.thumbsUp)")
        XCTAssertEqual(react.actionHandler?(react), true)
        XCTAssertEqual(ours(on: theirs), QuickReactionRules.thumbsUp)
        XCTAssertEqual(tox.packets.count, 1)

        waitFor("the entry offers to take ours back") {
            (try? shownCell(of: theirs, in: screen)).flatMap { readerActions(of: $0).first?.name }
                == "Remove reaction \(QuickReactionRules.thumbsUp)"
        }
        let remove = try XCTUnwrap(readerActions(of: try shownCell(of: theirs, in: screen)).first)
        XCTAssertEqual(remove.actionHandler?(remove), true)
        XCTAssertNil(ours(on: theirs))
        XCTAssertEqual(tox.packets.count, 2)
        XCTAssertEqual(chats.toggled.count, 2)
    }

    // MARK: - Saved Messages

    func testInSavedMessagesADoubleTapPutsAndTakesBackOursAndSendsNothing() throws {
        let (realmManager, _) = try profile()
        let chat = try savedMessages(realmManager)
        let note = try storeText("Buy dates", before: 10, in: chat, realmManager)
        let (chats, tox) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let log = try self.log(of: screen)

        XCTAssertTrue(try menuOfALongPress(at: try point(of: "dates", in: try shownCell(of: note, in: screen), log),
                                           on: screen).hasBar, "the menu of a note has no bar")
        try doubleTap(at: try point(of: "dates", in: try shownCell(of: note, in: screen), log), on: log)
        XCTAssertEqual(ours(on: note), QuickReactionRules.thumbsUp)
        settle(for: 0.3)
        try doubleTap(at: try point(of: "dates", in: try shownCell(of: note, in: screen), log), on: log)
        XCTAssertNil(ours(on: note))
        XCTAssertEqual(chats.toggled.count, 2)
        XCTAssertEqual(tox.packets.count, 0, "a note of Saved Messages sent a packet")
    }

    /// The chip of ours comes in from 0.6 of its size once the row is drawn with it, and the one of ours before goes
    /// with a fade (section 3). A double tap that changes nothing (a thirteenth emoji, which no message takes) moves
    /// nothing. The layers of the window stand still meanwhile, so that a motion stays to be seen.
    func testTheChipOfOursMovesOnlyWhenOursChanged() throws {
        let motion = try QuickReactionMotion()
        let (realmManager, _) = try profile()
        let chat = try savedMessages(realmManager)
        let others = ["\u{1F600}", "\u{1F601}", "\u{1F603}", "\u{1F604}", "\u{1F605}", "\u{1F606}", "\u{1F609}",
                      "\u{1F60A}", "\u{1F60B}", "\u{1F60E}", "\u{1F60D}", "\u{1F618}"]
        let full = try reactionsJSON(others.enumerated().map { index, emoji in
            (emoji: emoji, actors: [String(format: "%064X", index + 1)])
        })
        let crowded = try storeText("Twelve of them", before: 20, in: chat, realmManager, reactions: full)
        let note = try storeText("Buy dates", before: 10, in: chat, realmManager)
        let (chats, _) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let log = try self.log(of: screen)
        let window = try XCTUnwrap(self.window)
        let key = try motion.key()
        window.layer.speed = 0
        defer {
            window.layer.speed = 1
        }

        try doubleTap(at: try point(of: "dates", in: try shownCell(of: note, in: screen), log), on: log)
        XCTAssertEqual(ours(on: note), QuickReactionRules.thumbsUp)
        waitFor("the chip of ours came in") {
            (try? shownCell(of: note, in: screen)).flatMap { plate(of: QuickReactionRules.thumbsUp, in: $0) }?
                .layer.animation(forKey: key) != nil
        }
        let arrival = try XCTUnwrap(plate(of: QuickReactionRules.thumbsUp, in: try shownCell(of: note, in: screen))?
            .layer.animation(forKey: key), "the chip of ours came in with no motion")
        if UIAccessibilityIsReduceMotionEnabled() {
            XCTAssertEqual((arrival as? CABasicAnimation)?.keyPath, "opacity", "with Reduce Motion the chip comes in by more than a fade")
        }
        else {
            let scale = try XCTUnwrap((arrival as? CAAnimationGroup)?.animations?.compactMap { $0 as? CABasicAnimation }
                .first { $0.keyPath == "transform.scale" }, "the chip of ours came in at its size")
            XCTAssertEqual((scale.fromValue as? NSNumber)?.doubleValue ?? 0, Double(try motion.arrivalScale()), accuracy: 0.001)
            XCTAssertEqual((scale.fromValue as? NSNumber)?.doubleValue ?? 0, 0.6, accuracy: 0.001)
        }

        // Ours goes: its chip fades before the row is drawn again without it.
        let cell = try shownCell(of: note, in: screen)
        let going = try XCTUnwrap(plate(of: QuickReactionRules.thumbsUp, in: cell))
        try doubleTap(at: try point(of: "dates", in: cell, log), on: log)
        XCTAssertNil(ours(on: note))
        let departure = try XCTUnwrap(going.layer.animation(forKey: key) as? CABasicAnimation, "the chip went with no fade")
        XCTAssertEqual(departure.keyPath, "opacity")
        XCTAssertEqual((departure.toValue as? NSNumber)?.doubleValue, 0)

        // A thirteenth emoji: ours stays none, and nothing moves.
        let before = crowded.reactionsJSON
        try doubleTap(at: try point(of: "Twelve", in: try shownCell(of: crowded, in: screen), log), on: log)
        XCTAssertNil(ours(on: crowded))
        XCTAssertEqual(QuickReactionScreenCase.reactions(of: crowded.reactionsJSON).count,
                       QuickReactionScreenCase.reactions(of: before).count)
        settle(for: 0.3)
        XCTAssertTrue(plates(in: try shownCell(of: crowded, in: screen)).allSatisfy { $0.layer.animation(forKey: key) == nil },
                      "a double tap that changed nothing moved a chip")
    }

    // MARK: - A group

    func testInAGroupAMemberPutsOursAndAnObserverNothing() throws {
        let (realmManager, _) = try profile()
        let chat = try groupChat(in: realmManager)
        let theirs = try storeText("Fine by me", before: 10, in: chat, realmManager, peer: 7, messageId: 42)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try openGroup(chat, realmManager, groups: groups)
        let log = try self.log(of: screen)

        try doubleTap(at: try point(of: "Fine", in: try shownCell(of: theirs, in: screen), log), on: log)
        XCTAssertEqual(groups.toggledReactions.map { $0.messageId }, [theirs.uniqueIdentifier])
        XCTAssertEqual(groups.toggledReactions.map { $0.emoji }, [QuickReactionRules.thumbsUp])

        groups.selfRoles[chat.groupNumber] = .observer
        screen.refreshGroupAir(animated: false)
        let words = try point(of: "Fine", in: try shownCell(of: theirs, in: screen), log)
        XCTAssertFalse(try doubleTapTakes(words, on: log), "an observer's words take the double tap")
        try doubleTap(at: words, on: log)
        XCTAssertEqual(groups.toggledReactions.count, 1, "an observer's double tap went")
    }

    /// A private message of the group, and a text of ours still in transit, which has no id yet: no double tap, no bar.
    func testInAGroupAPrivateMessageAndOurTextInTransitTakeNoReaction() throws {
        let (realmManager, _) = try profile()
        let chat = try groupChat(in: realmManager)
        let privately = try storeText("Just for you", before: 30, in: chat, realmManager, peer: 7, messageId: 41)
        try write(realmManager) {
            privately.groupPrivateMessage = true
            privately.groupPrivatePeerId = 7
        }
        let waiting = try storeText("On its way", before: 20, in: chat, realmManager)
        let sent = try storeText("Gone out", before: 10, in: chat, realmManager, messageId: 43)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try openGroup(chat, realmManager, groups: groups)
        let log = try self.log(of: screen)

        for (message, words) in [(privately, "Just"), (waiting, "way")] {
            let point = try self.point(of: words, in: try shownCell(of: message, in: screen), log)
            XCTAssertFalse(try menuOfALongPress(at: point, on: screen).hasBar, "\(words): the menu offers the quick reactions")
            XCTAssertFalse(try doubleTapTakes(point, on: log), "\(words): the double tap is taken")
            try doubleTap(at: point, on: log)
        }
        XCTAssertTrue(groups.toggledReactions.isEmpty, "a double tap went where no reaction goes")

        // Ours that went out takes one.
        try doubleTap(at: try point(of: "Gone", in: try shownCell(of: sent, in: screen), log), on: log)
        XCTAssertEqual(groups.toggledReactions.map { $0.messageId }, [sent.uniqueIdentifier])
    }

    /// The action of a screen reader stands first in a group too, before Who reacted (section 2.6, D8).
    func testInAGroupTheActionOfAScreenReaderStandsBeforeWhoReacted() throws {
        let (realmManager, _) = try profile()
        let chat = try groupChat(in: realmManager)
        let hers = try reactionsJSON([(emoji: "\u{2764}\u{FE0F}", actors: [String(repeating: "7B", count: 32)])])
        let theirs = try storeText("Fine by me", before: 10, in: chat, realmManager, peer: 7, messageId: 42, reactions: hers)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try openGroup(chat, realmManager, groups: groups)

        let names = readerActions(of: try shownCell(of: theirs, in: screen)).map { $0.name }
        XCTAssertEqual(names.first, "React with \(QuickReactionRules.thumbsUp)", "the double-tap reaction is not the first action")
        XCTAssertTrue(names.contains(String(localized: "air_reaction_who_reacted")), "the entry lost Who reacted")
    }
}

/**
 KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 2.4, D11): the double tap of a log is a recognizer of its own. It
 recognizes two taps of one finger close to each other, the second within 300 ms of the first one's lift; and it gives
 up 300 ms after the lift, so what waits for it opens within the limit of 350 ms after the lift. UIKit's tap of two taps
 gives up only after a window of its own, which these tests measure and print.
 */
final class QuickReactionWindowTests: QuickReactionScreenCase {
    func testOurDoubleTapGivesUpWithinTheLimitAfterTheLift() throws {
        let (recognizer, pad) = try freshDoubleTap()
        let rules = try QuickReactionRules()
        XCTAssertEqual(try rules.window(), 0.3, accuracy: 0.0001)
        let finger = QuickFinger(CGPoint(x: 100, y: 100), on: pad)
        let event = QuickTouchesEvent()
        recognizer.touchesBegan([finger], with: event)
        let pressed = finger.moment
        settle(for: 0.05)
        finger.stamp()
        recognizer.touchesEnded([finger], with: event)
        waitFor("the double tap gave up", within: 3) {
            self.failedAt(recognizer) > 0
        }
        let lifted = liftedAt(recognizer)
        let gaveUp = failedAt(recognizer)
        XCTAssertEqual(lifted, finger.moment, accuracy: 0.0001, "the lift was not taken at the finger's time")
        let afterLift = gaveUp - lifted
        print("quick reaction window: ours gives up \(Int((afterLift * 1000).rounded())) ms after the lift, "
            + "\(Int(((gaveUp - pressed) * 1000).rounded())) ms after the press")
        XCTAssertGreaterThanOrEqual(afterLift, 0.3 - 0.001, "it gave up before its window")
        XCTAssertLessThan(afterLift, 0.35, "it gave up after the limit of 350 ms")
    }

    func testOurDoubleTapRecognizesTwoTapsCloseAndInTimeWhereTheFirstWas() throws {
        let (recognizer, pad) = try freshDoubleTap()
        let target = QuickTapTarget()
        recognizer.addTarget(target, action: #selector(QuickTapTarget.fired(_:)))
        let event = QuickTouchesEvent()
        let first = QuickFinger(CGPoint(x: 100, y: 100), on: pad)
        recognizer.touchesBegan([first], with: event)
        recognizer.touchesEnded([first], with: event)
        settle(for: 0.1)
        XCTAssertEqual(failedAt(recognizer), 0, "the double tap gave up before its window")
        let second = QuickFinger(CGPoint(x: 112, y: 104), on: pad)
        recognizer.touchesBegan([second], with: event)
        recognizer.touchesEnded([second], with: event)
        // UIKit hands a recognized one on to its target, then resets it; the state tells it until then.
        waitFor("two taps close and in time made a double tap", within: 3) {
            !target.points.isEmpty || recognizer.state == .ended
        }
        XCTAssertLessThanOrEqual(target.points.count, 1)
        let place = target.points.first ?? recognizer.location(in: pad)
        XCTAssertEqual(place.x, 100, accuracy: 0.5, "the double tap is not where the first tap was")
        XCTAssertEqual(place.y, 100, accuracy: 0.5)
        XCTAssertEqual(failedAt(recognizer), 0)
    }

    func testOurDoubleTapGivesUpOnATapLateOrFarAMoveAHoldAndASecondFinger() throws {
        let event = QuickTouchesEvent()

        // Far: the second tap comes down 60 points away.
        var (recognizer, pad) = try freshDoubleTap()
        let one = QuickFinger(CGPoint(x: 60, y: 60), on: pad)
        recognizer.touchesBegan([one], with: event)
        recognizer.touchesEnded([one], with: event)
        recognizer.touchesBegan([QuickFinger(CGPoint(x: 120, y: 60), on: pad)], with: event)
        XCTAssertGreaterThan(failedAt(recognizer), 0, "a second tap far away is part of a double tap")

        // Late: the first tap went up half a second ago, before the window could close it.
        (recognizer, pad) = try freshDoubleTap()
        let early = QuickFinger(CGPoint(x: 60, y: 60), on: pad)
        early.moment = ProcessInfo.processInfo.systemUptime - 0.5
        recognizer.touchesBegan([early], with: event)
        recognizer.touchesEnded([early], with: event)
        recognizer.touchesBegan([QuickFinger(CGPoint(x: 62, y: 60), on: pad)], with: event)
        XCTAssertGreaterThan(failedAt(recognizer), 0, "a tap after the window is part of a double tap")

        // A move of the first tap.
        (recognizer, pad) = try freshDoubleTap()
        let moving = QuickFinger(CGPoint(x: 60, y: 60), on: pad)
        recognizer.touchesBegan([moving], with: event)
        moving.move(to: CGPoint(x: 60, y: 90))
        recognizer.touchesMoved([moving], with: event)
        XCTAssertGreaterThan(failedAt(recognizer), 0, "a finger that moved is a tap")

        // Two fingers.
        (recognizer, pad) = try freshDoubleTap()
        recognizer.touchesBegan([QuickFinger(CGPoint(x: 60, y: 60), on: pad), QuickFinger(CGPoint(x: 90, y: 60), on: pad)],
                                with: event)
        XCTAssertGreaterThan(failedAt(recognizer), 0, "two fingers are part of a double tap")

        // A hold: a press, which the menu takes at 0.4 s.
        (recognizer, pad) = try freshDoubleTap()
        let holding = QuickFinger(CGPoint(x: 60, y: 60), on: pad)
        recognizer.touchesBegan([holding], with: event)
        let down = ProcessInfo.processInfo.systemUptime
        waitFor("the double tap gave up on a hold", within: 3) {
            self.failedAt(recognizer) > 0
        }
        XCTAssertGreaterThanOrEqual(failedAt(recognizer) - down, 0.35 - 0.001, "a short hold is no tap")
        XCTAssertLessThan(failedAt(recognizer) - down, 0.4, "a hold reached the press of the menu first")
    }

    /// The double tap neither takes from another recognizer nor gives way to one, and every touch reaches the views.
    func testOurDoubleTapOnlyListens() throws {
        let (recognizer, _) = try freshDoubleTap()
        XCTAssertFalse(recognizer.cancelsTouchesInView)
        XCTAssertFalse(recognizer.delaysTouchesBegan)
        XCTAssertFalse(recognizer.delaysTouchesEnded)
        let other = UITapGestureRecognizer()
        XCTAssertFalse(recognizer.canPrevent(other))
        XCTAssertFalse(recognizer.canBePrevented(by: other))
    }

    /// UIKit's tap of two taps as it stands, printed for docs/QUICK-REACTION.md 2.4: its window, read from the
    /// recognizer. Touches given to it by hand never make it fail, so its window is not measured by them.
    func testUIKitsWindowOfTwoTaps() throws {
        let uikit = UITapGestureRecognizer()
        uikit.numberOfTapsRequired = 2
        let selector = NSSelectorFromString("maximumIntervalBetweenSuccessiveTaps")
        if uikit.responds(to: selector) {
            typealias Interval = @convention(c) (AnyObject, Selector) -> Double
            let interval = unsafeBitCast(uikit.method(for: selector), to: Interval.self)(uikit, selector)
            print("quick reaction window: UIKit's two taps, a window of \(Int((interval * 1000).rounded())) ms between them")
        }
        else {
            print("quick reaction window: UIKit's two taps say no window")
        }
    }

    // MARK: - Helpers

    /// A double tap of the kind the log of a screen has, on a view of its own in the window, with no delegate: what the
    /// tests give touches to.
    private func freshDoubleTap() throws -> (UIGestureRecognizer, UIView) {
        if window == nil {
            let (realmManager, _) = try profile()
            let chat = try savedMessages(realmManager)
            try storeText("Buy dates", before: 10, in: chat, realmManager)
            let (chats, _) = try forwardingChats(realmManager)
            _ = try openConversation(chat, realmManager, chats: chats)
        }
        let window = try XCTUnwrap(self.window)
        let log = try XCTUnwrap(QuickReactionScreenCase.first(UITableView.self, in: window))
        let found = try doubleTapRecognizer(of: log)
        let kind = type(of: found)
        let recognizer = kind.init(target: nil, action: nil)
        XCTAssertEqual(recognizer.name, QuickReactionRules.doubleTapName)
        let pad = UIView(frame: CGRect(x: 0, y: 0, width: 300, height: 300))
        window.addSubview(pad)
        pad.addGestureRecognizer(recognizer)
        kept.append(pad)
        return (recognizer, pad)
    }

    private func liftedAt(_ recognizer: UIGestureRecognizer) -> TimeInterval {
        return (recognizer.value(forKey: "liftedAt") as? NSNumber)?.doubleValue ?? 0
    }

    private func failedAt(_ recognizer: UIGestureRecognizer) -> TimeInterval {
        return (recognizer.value(forKey: "failedAt") as? NSNumber)?.doubleValue ?? 0
    }
}

/**
 KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 2.4, MEDIA-BOX.md 7.3): what opens on a tap waits for the double tap
 of its message: the picture, an item of an album, a circle, the row of a file, the map. A finger opens it through a tap
 of its own that the double tap requires to fail; a screen reader, a switch and a keyboard open it at once. The text's
 own double tap, which would choose a word, gives way too; nothing else does.
 */
final class QuickReactionWaitingTapTests: QuickReactionScreenCase {
    func testWhatOpensOnATapWaitsForTheDoubleTap() throws {
        let (doubleTap, asks) = try logsDoubleTap()

        let picture = LoadingImageView(frame: CGRect(x: 0, y: 0, width: 200, height: 150))
        let button = try XCTUnwrap(picture.imageButton)
        let tile = MediaAlbumTileView(frame: CGRect(x: 0, y: 0, width: 100, height: 100))
        let circle = VideoCircleView(frame: CGRect(x: 0, y: 0, width: 200, height: 200))
        let fileCell = ChatGenericFileCell(style: .default, reuseIdentifier: nil)
        // The row stands in the cell's views once a file is drawn; the cell makes it with its views.
        let fileRow = try XCTUnwrap(fileCell.fileRow, "no row of a file")
        let map = BubbleView()
        map.showLocationMapPlaceholder()
        for (name, view) in [("picture", button as UIView), ("album item", tile), ("circle", circle), ("file row", fileRow),
                             ("map", map)] {
            let waiting = try XCTUnwrap((view.gestureRecognizers ?? []).first { $0.name == QuickReactionRules.waitsName },
                                        "the \(name) opens with no wait for the double tap")
            XCTAssertTrue(asks.gestureRecognizer?(doubleTap, shouldBeRequiredToFailBy: waiting) == true,
                          "the \(name) does not wait for the double tap")
        }
        // The press of a picture and of an album item still ends at the lift.
        for (name, view) in [("picture", button as UIView), ("album item", tile)] {
            let waiting = (view.gestureRecognizers ?? []).first { $0.name == QuickReactionRules.waitsName }
            XCTAssertEqual(waiting?.delaysTouchesEnded, false, "the press of the \(name) ends late")
        }

        // The text's own double tap gives way; its single tap, the log's scroll and another view's double tap do not.
        let words = UITextView()
        let chooses = UITapGestureRecognizer()
        chooses.numberOfTapsRequired = 2
        words.addGestureRecognizer(chooses)
        XCTAssertTrue(asks.gestureRecognizer?(doubleTap, shouldBeRequiredToFailBy: chooses) == true)
        let single = UITapGestureRecognizer()
        words.addGestureRecognizer(single)
        XCTAssertFalse(asks.gestureRecognizer?(doubleTap, shouldBeRequiredToFailBy: single) ?? false)
        let elsewhere = UITapGestureRecognizer()
        elsewhere.numberOfTapsRequired = 2
        UIView().addGestureRecognizer(elsewhere)
        XCTAssertFalse(asks.gestureRecognizer?(doubleTap, shouldBeRequiredToFailBy: elsewhere) ?? false)
        let log = try XCTUnwrap(doubleTap.view as? UITableView)
        XCTAssertFalse(asks.gestureRecognizer?(doubleTap, shouldBeRequiredToFailBy: log.panGestureRecognizer) ?? false)
    }

    /// A finger's own action of the picture and of an album item is dropped: the tap that waits sends it. A screen
    /// reader's activation, and an action of no touch, act at once.
    func testAFingerOpensThroughTheTapThatWaitsAndAScreenReaderAtOnce() throws {
        let picture = LoadingImageView(frame: CGRect(x: 0, y: 0, width: 200, height: 150))
        var opened = 0
        picture.pressedHandle = {
            opened += 1
        }
        let button = try XCTUnwrap(picture.imageButton)
        XCTAssertTrue((button.gestureRecognizers ?? []).contains { $0.name == QuickReactionRules.waitsName },
                      "the picture has no tap that waits")
        button.sendAction(#selector(LoadingImageView.imageButtonPressed), to: picture, for: QuickTouchesEvent())
        XCTAssertEqual(opened, 0, "the picture opened at the lift, before the window of a double tap")
        button.sendActions(for: .touchUpInside)
        XCTAssertEqual(opened, 1, "the action of the tap that waits did not open the picture")
        XCTAssertTrue(button.accessibilityActivate(), "a screen reader's activation is left to a touch")
        XCTAssertEqual(opened, 2, "a screen reader did not open the picture at once")
        XCTAssertEqual(button.accessibilityTraits & UIAccessibilityTraitButton, UIAccessibilityTraitButton)

        let tile = MediaAlbumTileView(frame: CGRect(x: 0, y: 0, width: 100, height: 100))
        let counter = QuickCounter()
        tile.addTarget(counter, action: #selector(QuickCounter.hit), for: .touchUpInside)
        XCTAssertTrue((tile.gestureRecognizers ?? []).contains { $0.name == QuickReactionRules.waitsName },
                      "the album item has no tap that waits")
        tile.sendAction(#selector(QuickCounter.hit), to: counter, for: QuickTouchesEvent())
        XCTAssertEqual(counter.hits, 0, "the album item opened at the lift")
        tile.sendActions(for: .touchUpInside)
        XCTAssertEqual(counter.hits, 1)
        XCTAssertTrue(tile.accessibilityActivate(), "a screen reader's activation of the album item is left to a touch")
    }

    // MARK: - Helpers

    /// The double tap of the log of Saved Messages, and its delegate.
    private func logsDoubleTap() throws -> (UIGestureRecognizer, UIGestureRecognizerDelegate) {
        let (realmManager, _) = try profile()
        let chat = try savedMessages(realmManager)
        try storeText("Buy dates", before: 10, in: chat, realmManager)
        let (chats, _) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let recognizer = try doubleTapRecognizer(of: try log(of: screen))
        return (recognizer, try XCTUnwrap(recognizer.delegate, "the double tap has no delegate"))
    }
}
