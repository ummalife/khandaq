// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
import UIKit
@testable import Antidote

/**
 KHANDAQ (MSG-45, task 52): the message a row of the log was drawn with is found again in the messages of the log by
 its key, and no query of the log is run for it (PortraitChatController.loggedEntry(withId:)). Whether it is of the log,
 and where it stands in it, the search of it in them tells, as before: a message of another chat is no entry of the
 log, nor one deleted, and a new text moves the older ones on by one. The log of a test counts the queries run on it
 (QueryCountingMessages, made in the app, whose copies of the classes of objcTox Realm gives its objects as).
 */
final class LogEntryByKeyTests: QuickReactionScreenCase {
    func testTheMessageOfARowIsFoundByItsKeyWithNoQueryOfTheLog() throws {
        let (realmManager, _, chat, texts) = try textsOfAGroup(5)
        let log = counted(chat, realmManager)
        let screen = LogOfTheTest()
        screen.log = log
        let row = UITableViewCell()
        screen.noteDrawn(row, as: texts[1].uniqueIdentifier)

        let entry = try XCTUnwrap(screen.drawnEntry(of: row), "the message of the row is not found")
        XCTAssertEqual(entry.message.uniqueIdentifier, texts[1].uniqueIdentifier)
        // The newest first, as the screens keep their log.
        XCTAssertEqual(entry.storageIndex, 3)
        XCTAssertEqual(log.queries, 0, "the message of the row was looked for by a query of the log")
    }

    func testAMessageOfAnotherChatIsNoEntryOfTheLog() throws {
        let (realmManager, amina, chat, _) = try textsOfAGroup(5)
        let elsewhere = try chatWithAmina(amina, realmManager)
        let other = try storeText("Not of the group", before: 3, in: elsewhere, realmManager, theirs: amina,
                                  id: String(format: "%064X", 0xB001))
        let screen = LogOfTheTest()
        screen.log = counted(chat, realmManager)
        let row = UITableViewCell()
        screen.noteDrawn(row, as: other.uniqueIdentifier)

        XCTAssertNil(screen.drawnEntry(of: row), "a message of another chat is an entry of the group's log")
    }

    func testADeletedMessageIsNoEntryOfTheLog() throws {
        let (realmManager, _, chat, texts) = try textsOfAGroup(5)
        let log = counted(chat, realmManager)
        let screen = LogOfTheTest()
        screen.log = log
        let row = UITableViewCell()
        screen.noteDrawn(row, as: texts[2].uniqueIdentifier)
        XCTAssertNotNil(screen.drawnEntry(of: row), "the message of the row is not found")

        realmManager.delete(texts[2])
        waitFor("the log still holds the deleted text") { log.count == 4 }
        XCTAssertNil(screen.drawnEntry(of: row), "a deleted message is an entry of the log")
    }

    func testANewTextMovesTheEntryOfARowOnByOne() throws {
        let (realmManager, _, chat, texts) = try textsOfAGroup(5)
        let log = counted(chat, realmManager)
        let screen = LogOfTheTest()
        screen.log = log
        let row = UITableViewCell()
        screen.noteDrawn(row, as: texts[1].uniqueIdentifier)
        XCTAssertEqual(screen.drawnEntry(of: row)?.storageIndex, 3)

        try storeText("Just now", before: 1, in: chat, realmManager, peer: 7, messageId: 200)
        waitFor("the log does not hold the new text") { log.count == 6 }
        let entry = try XCTUnwrap(screen.drawnEntry(of: row), "the message of the row is not found")
        XCTAssertEqual(entry.message.uniqueIdentifier, texts[1].uniqueIdentifier)
        XCTAssertEqual(entry.storageIndex, 4, "the new text did not move the entry on by one")
    }

    // MARK: - Helpers

    /// A group with `count` texts of Amina's, each with its id in the group, the newest last; with the profile and
    /// Amina.
    private func textsOfAGroup(_ count: Int) throws -> (OCTRealmManager, OCTFriend, OCTChat, [OCTMessageAbstract]) {
        let (realmManager, amina) = try profile()
        let chat = try groupChat(in: realmManager)
        let texts = try (0 ..< count).map { index in
            try storeText("Note number \(index)", before: TimeInterval(10 * (count - index)), in: chat, realmManager,
                          peer: 7, messageId: OCTToxMessageId(100 + index))
        }
        return (realmManager, amina, chat, texts)
    }

    /// The messages of `chat`, newest first as the screens keep their log, counting the queries run on them.
    private func counted(_ chat: OCTChat, _ realmManager: OCTRealmManager) -> QueryCountingMessages {
        let realm: RLMRealm = realmManager.realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        kept.append(objects)
        return objects.countedMessages(predicate: NSPredicate(format: "chatUniqueIdentifier == %@",
                                                              chat.uniqueIdentifier))
    }
}

/// A screen whose log is the test's.
private final class LogOfTheTest: PortraitChatController {
    var log: Results<OCTMessageAbstract>?

    override var logMessages: Results<OCTMessageAbstract>? {
        return log
    }
}
