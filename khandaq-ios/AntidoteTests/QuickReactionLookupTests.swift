// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
import UIKit
@testable import Antidote

/**
 KHANDAQ (MSG-45, task 52): drawing a row of the log reads nothing of the log for the double tap. The row keeps the
 message a reaction on it goes to as it is drawn (an album's item 0); the action of a screen reader and a touch read
 that, and only a double tap and the action find the message again by its id, once each (PortraitChatController
 .logLookups counts the lookups). Each row drawn looked its message up three to five times, a touch once, and a group
 asked for each row whether we left it. What the double tap does stays as it was: the action follows the setting, a
 row drawn again for another message offers that message's action, an album's goes to its item 0, a message gone from
 the log takes none, and a group we left none from the next turn of the loop on.
 */
final class QuickReactionLookupTests: QuickReactionScreenCase {
    private let thumbsUp = QuickReactionRules.thumbsUp

    // MARK: - A group

    func testAPassOfTheTableOfAGroupLooksNothingUpInTheLog() throws {
        let (realmManager, _, chat, texts) = try groupWithTexts(30)
        let screen = try openGroup(chat, realmManager, groups: OCTSubmanagerGroupsMock())
        let log = try self.log(of: screen)
        let rows = log.visibleCells.compactMap { $0 as? ChatMovableDateCell }.count
        XCTAssertGreaterThan(rows, 5, "the log does not fill the screen")

        let before = screen.logLookups
        for _ in 0 ..< 2 {
            log.reloadData()
            log.layoutIfNeeded()
        }
        XCTAssertEqual(screen.logLookups - before, 0, "two passes of the table over \(rows) rows looked them up in the log")
        let newest = try shownCell(of: try XCTUnwrap(texts.last), in: screen)
        XCTAssertEqual(readerActions(of: newest).first?.name, "React with \(thumbsUp)", "the row lost its action")
    }

    func testATextThatComesInLooksNothingUpInTheLog() throws {
        let (realmManager, _, chat, _) = try groupWithTexts(30)
        let screen = try openGroup(chat, realmManager, groups: OCTSubmanagerGroupsMock())
        let log = try self.log(of: screen)
        let rows = log.numberOfRows(inSection: 0)

        let before = screen.logLookups
        let new = try storeText("Just in", before: 1, in: chat, realmManager, peer: 7, messageId: 500)
        waitFor("the text came in") {
            log.numberOfRows(inSection: 0) == rows + 1
        }
        log.layoutIfNeeded()
        XCTAssertEqual(screen.logLookups - before, 0, "a text that came in looked the rows up in the log")
        XCTAssertEqual(readerActions(of: try shownCell(of: new, in: screen)).first?.name, "React with \(thumbsUp)",
                       "the new row has no action")
    }

    /// What a screen reader reads of the rows looks nothing up; the action still follows the setting as it is now.
    func testWhatAScreenReaderReadsOfTheRowsLooksNothingUpInTheLog() throws {
        let (realmManager, _, chat, texts) = try groupWithTexts(30)
        let screen = try openGroup(chat, realmManager, groups: OCTSubmanagerGroupsMock())
        let log = try self.log(of: screen)
        let newest = try shownCell(of: try XCTUnwrap(texts.last), in: screen)
        let cells = log.visibleCells.compactMap { $0 as? ChatMovableDateCell }

        let before = screen.logLookups
        for cell in cells {
            _ = cell.accessibilityCustomActions
            _ = cell.accessibilityElements
        }
        XCTAssertEqual(screen.logLookups - before, 0, "reading the actions of \(cells.count) rows looked them up in the log")

        SpaceDefaults.set("\u{1F525}", forKey: QuickReactionRules.key)
        XCTAssertEqual(readerActions(of: newest).first?.name, "React with \u{1F525}", "the action is not the setting's")
        SpaceDefaults.set("off", forKey: QuickReactionRules.key)
        XCTAssertFalse(readerActions(of: newest).contains { $0.name.hasPrefix("React with") }, "with Off the action stays")
        XCTAssertEqual(screen.logLookups - before, 0, "the setting read again looked the row up in the log")
    }

    func testADoubleTapLooksItsMessageUpOnceAndATouchNever() throws {
        let (realmManager, _, chat, texts) = try groupWithTexts(30)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try openGroup(chat, realmManager, groups: groups)
        let log = try self.log(of: screen)
        let theirs = try XCTUnwrap(texts.last)
        let words = try point(of: "number 29", in: try shownCell(of: theirs, in: screen), log)

        let before = screen.logLookups
        XCTAssertTrue(try doubleTapTakes(words, on: log), "the words do not take the double tap")
        XCTAssertTrue(try doubleTapTakes(words, on: log), "the words do not take the second touch")
        XCTAssertEqual(screen.logLookups - before, 0, "a touch looked its message up in the log")
        try doubleTap(at: words, on: log)
        XCTAssertEqual(screen.logLookups - before, 1, "a double tap looked its message up other than once")
        XCTAssertEqual(groups.toggledReactions.map { $0.messageId }, [theirs.uniqueIdentifier])
        XCTAssertEqual(groups.toggledReactions.map { $0.emoji }, [thumbsUp])
    }

    func testTheActionOfAScreenReaderLooksItsMessageUpOnce() throws {
        let (realmManager, _, chat, texts) = try groupWithTexts(30)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try openGroup(chat, realmManager, groups: groups)
        let theirs = try XCTUnwrap(texts.last)
        let cell = try shownCell(of: theirs, in: screen)

        let before = screen.logLookups
        let react = try XCTUnwrap(readerActions(of: cell).first, "the entry has no action")
        XCTAssertEqual(react.name, "React with \(thumbsUp)")
        XCTAssertEqual(screen.logLookups - before, 0, "the actions read looked the message up in the log")
        XCTAssertEqual(react.actionHandler?(react), true)
        XCTAssertEqual(screen.logLookups - before, 1, "the action looked its message up other than once")
        XCTAssertEqual(groups.toggledReactions.map { $0.messageId }, [theirs.uniqueIdentifier])
    }

    /// A message that left the log before the table heard of it takes no reaction: the double tap and the action find
    /// it again in the log, and it is not there.
    func testAMessageGoneFromTheLogBeforeItsFrameTakesNoReaction() throws {
        let (realmManager, amina, chat, texts) = try groupWithTexts(30)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try openGroup(chat, realmManager, groups: groups)
        let log = try self.log(of: screen)
        let theirs = try XCTUnwrap(texts.last)
        let cell = try shownCell(of: theirs, in: screen)
        let words = try point(of: "number 29", in: cell, log)
        let react = try XCTUnwrap(readerActions(of: cell).first, "the entry has no action")
        let elsewhere = try chatWithAmina(amina, realmManager)

        // A write on this thread takes it out of the group's log; the table hears of it a frame later.
        try write(realmManager) {
            theirs.chatUniqueIdentifier = elsewhere.uniqueIdentifier
        }
        try doubleTap(at: words, on: log)
        XCTAssertEqual(react.actionHandler?(react), false, "the action reacted on a message gone from the log")
        XCTAssertTrue(groups.toggledReactions.isEmpty, "a reaction went to a message gone from the log")
    }

    /// Down the log a half screen at a time and up again: rows are drawn in cells of other rows, and each offers the
    /// action of the message it shows now, and a double tap goes to that message. Ours is on the newer half of the log
    /// alone, so a cell drawn again for a message of the other half offers the other action (Remove reaction, React
    /// with). What a cell shows is read from its words ("number N"), and the message it was drawn with must be that
    /// one. Each cell is checked against the message it showed last over the whole walk: on a jump from one end of the
    /// log to the other the table drew new cells, and the cells of the first screen again at their own end. The first
    /// cell in full sight drawn again for a message of the other half takes a double tap, which goes to the message
    /// it shows.
    func testARowDrawnAgainForAnotherMessageOffersThatMessagesAction() throws {
        let count = 40
        let (realmManager, _, chat, texts) = try groupWithTexts(count, ours: { $0 >= count / 2 })
        let groups = OCTSubmanagerGroupsMock()
        let screen = try openGroup(chat, realmManager, groups: groups)
        let log = try self.log(of: screen)
        let byWords = Dictionary(texts.map { (noteNumber(in: $0.messageText?.text) ?? "", $0) },
                                 uniquingKeysWith: { first, _ in first })
        var shownLast = [ObjectIdentifier: OCTMessageAbstract]()
        var drawnAgainForTheOtherHalf = 0
        var checked = 0
        var tapped: OCTMessageAbstract?
        func checkTheCells() throws {
            for cell in log.visibleCells.compactMap({ $0 as? ChatMovableDateCell }) {
                let id = screen.drawnMessageId(of: cell)
                let shown = cell.bubble.flatMap { QuickReactionScreenCase.first(UITextView.self, in: $0) }
                    .flatMap { noteNumber(in: $0.text) }
                if id == nil, shown == nil {
                    continue
                }
                guard let words = shown, let message = byWords[words] else {
                    XCTFail("the cell drawn for \(id ?? "no message") shows no note")
                    continue
                }
                XCTAssertEqual(id, message.uniqueIdentifier,
                               "the cell that shows \(words) was drawn for another message")
                let before = shownLast[ObjectIdentifier(cell)]
                shownLast[ObjectIdentifier(cell)] = message
                let expected = ours(on: message) == thumbsUp ? "Remove reaction \(thumbsUp)" : "React with \(thumbsUp)"
                XCTAssertEqual(readerActions(of: cell).first?.name, expected, "the cell that shows \(words)")
                checked += 1
                guard let last = before, last.uniqueIdentifier != message.uniqueIdentifier,
                      ours(on: last) != ours(on: message) else {
                    continue
                }
                drawnAgainForTheOtherHalf += 1
                if tapped == nil, log.bounds.contains(cell.frame) {
                    tapped = message
                    try doubleTap(at: try point(of: words, in: cell, log), on: log)
                    XCTAssertEqual(groups.toggledReactions.map { $0.messageId }, [message.uniqueIdentifier],
                                   "the double tap on the cell that shows \(words) went to another message")
                }
            }
        }
        func scroll(to y: CGFloat) throws {
            log.setContentOffset(CGPoint(x: 0, y: y), animated: false)
            log.layoutIfNeeded()
            try checkTheCells()
        }
        func top() -> CGFloat {
            return -log.adjustedContentInset.top
        }
        func far() -> CGFloat {
            return max(top(), log.contentSize.height - log.bounds.height + log.adjustedContentInset.bottom)
        }
        try checkTheCells()
        let step = max(1, (log.bounds.height / 2).rounded())
        var y = log.contentOffset.y
        var steps = 0
        while y < far(), steps < 100 {
            y = min(y + step, far())
            try scroll(to: y)
            steps += 1
        }
        while y > top(), steps < 200 {
            y = max(y - step, top())
            try scroll(to: y)
            steps += 1
        }
        XCTAssertGreaterThan(drawnAgainForTheOtherHalf, 0, "no cell was drawn again for a message of the other half")
        XCTAssertGreaterThan(checked, 10, "too few rows were checked")
        XCTAssertNotNil(tapped, "no cell in full sight drawn again for a message of the other half took a double tap")
    }

    /// The album is drawn at the row of item 1, which came first; its action reads ours on item 0, and the action and
    /// a double tap go to item 0 (DESIGN-media-albums.md 5.4).
    func testTheActionAndTheDoubleTapOfAnAlbumOfAGroupGoToItsItemZero() throws {
        let (realmManager, _) = try profile()
        let chat = try groupChat(in: realmManager)
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        let item1 = try storeGroupPhoto(before: 30, in: chat, realmManager, id: plan.itemIds[1])
        let item0 = try storeGroupPhoto(before: 29, in: chat, realmManager, id: plan.itemIds[0], reactions: try oursUp())
        try storeGroupPhoto(before: 28, in: chat, realmManager, id: plan.itemIds[2])
        let groups = OCTSubmanagerGroupsMock()
        let screen = try openGroup(chat, realmManager, groups: groups)
        let log = try self.log(of: screen)
        let album = try XCTUnwrap(screen.albumLog.album(anchoredAt: item1), "the album is not drawn at the row of item 1")
        XCTAssertEqual(album.replyTarget.uniqueIdentifier, item0.uniqueIdentifier)

        let cell = try shownCell(of: item1, in: screen)
        XCTAssertTrue(cell is ChatAlbumCell, "the album is not drawn as one")
        let action = try XCTUnwrap(readerActions(of: cell).first, "the album has no action")
        XCTAssertEqual(action.name, "Remove reaction \(thumbsUp)", "the action does not read ours on item 0")
        XCTAssertEqual(action.actionHandler?(action), true)
        XCTAssertEqual(groups.toggledReactions.map { $0.messageId }, [item0.uniqueIdentifier])
        try doubleTap(at: log.convert(CGPoint(x: cell.bounds.midX, y: cell.bounds.midY), from: cell), on: log)
        XCTAssertEqual(groups.toggledReactions.map { $0.messageId }, [item0.uniqueIdentifier, item0.uniqueIdentifier])
    }

    /// Our role read again takes the double tap away at once, in the same turn of the loop as the pass before it; a
    /// pass of the table asks at most once whether we left the group, not for each row.
    func testAPassOfTheTableOfAGroupAsksOnceWhetherWeLeftIt() throws {
        let (realmManager, _, chat, texts) = try groupWithTexts(30)
        let groups = LeftCountingGroups()
        let screen = try openGroup(chat, realmManager, groups: groups)
        let log = try self.log(of: screen)
        let rows = log.visibleCells.compactMap { $0 as? ChatMovableDateCell }.count
        XCTAssertGreaterThan(rows, 5, "the log does not fill the screen")

        let before = groups.leftAsked
        log.reloadData()
        log.layoutIfNeeded()
        XCTAssertLessThanOrEqual(groups.leftAsked - before, 1, "a pass of the table over \(rows) rows asked whether we left")

        groups.selfRoles[chat.groupNumber] = .observer
        screen.refreshGroupAir(animated: false)
        let words = try point(of: "number 29", in: try shownCell(of: try XCTUnwrap(texts.last), in: screen), log)
        XCTAssertFalse(try doubleTapTakes(words, on: log), "an observer's words take the double tap")
        try doubleTap(at: words, on: log)
        XCTAssertTrue(groups.toggledReactions.isEmpty, "an observer's double tap went")
    }

    /// Whether ours can go is read once in a turn of the loop: a group we left takes no double tap from the next turn
    /// on, though our role was not read again.
    func testAGroupWeLeftTakesNoDoubleTapFromTheNextTurnOn() throws {
        let (realmManager, _, chat, texts) = try groupWithTexts(30)
        let groups = OCTSubmanagerGroupsMock()
        let screen = try openGroup(chat, realmManager, groups: groups)
        let log = try self.log(of: screen)
        let newest = try XCTUnwrap(texts.last)
        let words = try point(of: "number 29", in: try shownCell(of: newest, in: screen), log)
        XCTAssertTrue(try doubleTapTakes(words, on: log), "the words do not take the double tap")
        try doubleTap(at: words, on: log)
        XCTAssertEqual(groups.toggledReactions.map { $0.messageId }, [newest.uniqueIdentifier])

        groups.leftChats.insert(chat.uniqueIdentifier)
        settle(for: 0.05)
        XCTAssertFalse(try doubleTapTakes(words, on: log), "the words of a group we left take the double tap")
        try doubleTap(at: words, on: log)
        XCTAssertEqual(groups.toggledReactions.count, 1, "a double tap in a group we left went")
    }

    // MARK: - A chat with a person

    func testAPassOfTheTableOfAChatWithAPersonLooksNothingUpAndADoubleTapOnce() throws {
        let (realmManager, amina) = try profile()
        let chat = try chatWithAmina(amina, realmManager)
        let texts = try (0 ..< 30).map { index in
            try storeText("Note number \(index)", before: TimeInterval(10 * (30 - index)), in: chat, realmManager,
                          theirs: amina, id: String(format: "%064X", 0xA000 + index))
        }
        let (chats, _) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let log = try self.log(of: screen)
        let rows = log.visibleCells.compactMap { $0 as? ChatMovableDateCell }.count
        XCTAssertGreaterThan(rows, 5, "the log does not fill the screen")

        let before = screen.logLookups
        for _ in 0 ..< 2 {
            log.reloadData()
            log.layoutIfNeeded()
        }
        XCTAssertEqual(screen.logLookups - before, 0, "two passes of the table over \(rows) rows looked them up in the log")

        let theirs = try XCTUnwrap(texts.last)
        let words = try point(of: "number 29", in: try shownCell(of: theirs, in: screen), log)
        let atTheTap = screen.logLookups
        XCTAssertTrue(try doubleTapTakes(words, on: log), "the words do not take the double tap")
        try doubleTap(at: words, on: log)
        XCTAssertEqual(screen.logLookups - atTheTap, 1, "a touch and a double tap looked the message up other than once")
        XCTAssertEqual(chats.toggled.map { $0.messageId }, [theirs.uniqueIdentifier])
    }

    /// As in a group: the album is drawn at the row of item 1, its action and a double tap go to item 0.
    func testTheActionAndTheDoubleTapOfAnAlbumOfAPersonGoToItsItemZero() throws {
        let (realmManager, amina) = try profile()
        let chat = try chatWithAmina(amina, realmManager)
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        let item1 = try storePhoto(before: 30, in: chat, realmManager, theirs: amina, id: plan.itemIds[1])
        let item0 = try storePhoto(before: 29, in: chat, realmManager, theirs: amina, id: plan.itemIds[0])
        try storePhoto(before: 28, in: chat, realmManager, theirs: amina, id: plan.itemIds[2])
        let up = try oursUp()
        try write(realmManager) {
            item0.reactionsJSON = up
        }
        let (chats, _) = try forwardingChats(realmManager)
        let screen = try openConversation(chat, realmManager, chats: chats)
        let log = try self.log(of: screen)

        let cell = try shownCell(of: item1, in: screen)
        XCTAssertTrue(cell is ChatAlbumCell, "the album is not drawn as one at the row of item 1")
        let action = try XCTUnwrap(readerActions(of: cell).first, "the album has no action")
        XCTAssertEqual(action.name, "Remove reaction \(thumbsUp)", "the action does not read ours on item 0")
        XCTAssertEqual(action.actionHandler?(action), true)
        XCTAssertEqual(chats.toggled.map { $0.messageId }, [item0.uniqueIdentifier])
        try doubleTap(at: log.convert(CGPoint(x: cell.bounds.midX, y: cell.bounds.midY), from: cell), on: log)
        XCTAssertEqual(chats.toggled.map { $0.messageId }, [item0.uniqueIdentifier, item0.uniqueIdentifier])
    }

    // MARK: - Helpers

    /// A group with `count` texts of Amina's, each with its id in the group, the newest last; `ours` says which hold
    /// our thumbs up. With the profile and Amina.
    private func groupWithTexts(_ count: Int, ours: (Int) -> Bool = { _ in false }) throws
        -> (OCTRealmManager, OCTFriend, OCTChat, [OCTMessageAbstract]) {
        let (realmManager, amina) = try profile()
        let chat = try groupChat(in: realmManager)
        let up = try oursUp()
        let texts = try (0 ..< count).map { index in
            try storeText("Note number \(index)", before: TimeInterval(10 * (count - index)), in: chat, realmManager,
                          peer: 7, messageId: OCTToxMessageId(100 + index), reactions: ours(index) ? up : nil)
        }
        return (realmManager, amina, chat, texts)
    }

    /// Reactions that hold our thumbs up alone.
    private func oursUp() throws -> String {
        return try reactionsJSON([(emoji: thumbsUp, actors: [ChatReactionsFormat.ownActor])])
    }

    /// The words "number N" of `text`, the number in full; nil for none.
    private func noteNumber(in text: String?) -> String? {
        guard let text = text, let range = text.range(of: "number [0-9]+", options: .regularExpression) else {
            return nil
        }
        return String(text[range])
    }

    /// A photo of Amina's in the group, `second` seconds before `lastRead`, `id` the group's id of its file.
    @discardableResult
    private func storeGroupPhoto(before second: TimeInterval, in chat: OCTChat, _ realmManager: OCTRealmManager,
                                 id: String, reactions: String? = nil) throws -> OCTMessageAbstract {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "photo.jpg"
        file.internalFilePath = "Documents/quick-reaction-tests/photo.jpg"
        file.fileType = .ready
        file.groupMsgIdHashHex = id
        file.groupSenderPubkey = QuickReactionScreenCase.aminaKey.lowercased()
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.groupSenderPeerId = 7
        message.dateInterval = lastRead - second
        message.sortTimestamp = lastRead - second
        message.messageFile = file
        message.reactionsJSON = reactions
        realmManager.add(message)
        return message
    }
}

/// A group that counts how often it is asked whether we left it.
private final class LeftCountingGroups: OCTSubmanagerGroupsMock {
    private(set) var leftAsked = 0

    override func isGroupLeft(for chat: OCTChat!) -> Bool {
        leftAsked += 1
        return super.isGroupLeft(for: chat)
    }
}
