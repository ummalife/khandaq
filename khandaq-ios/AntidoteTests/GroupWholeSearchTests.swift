// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4, the search): both searches look in the words of a whole as in one
/// text: a word in any of its parts finds the whole, and so does a word a cut went through; the whole is found once, at
/// its first part, and shows its words. The search of all chats (GlobalChatSearch) and the search in a chat, as its
/// steps read the log (ChatSearchStepper over MessageSearchHighlighter.searched), play the vectors wholeSearch of
/// tools/long-texts/long_text_vectors.json, each of its cases a whole of Amina's bound in a profile of the test's own.
final class GroupWholeSearchTests: XCTestCase {
    private struct Case {
        let name: String
        let parts: [String]
        let query: String
        let found: Bool
    }

    private var beds: [GroupWholeBed] = []
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    private func cases() throws -> [Case] {
        let read = try LongTextVectors.cases("wholeSearch").map { one in
            Case(name: try LongTextVectors.string(one["name"]), parts: try LongTextVectors.strings(one["parts"]),
                 query: try LongTextVectors.string(one["query"]), found: try LongTextVectors.bool(one["found"]))
        }
        XCTAssertEqual(read.map { $0.name }, ["s01", "s02", "s03"])
        return read
    }

    /// A profile of the test's own with the whole of `parts`, of their words put together, and a text of Yusuf's
    /// before it and after it that no case looks for.
    private func bed(with parts: [String], words: String? = nil) throws -> (GroupWholeBed, [OCTMessageAbstract]) {
        let bed = try GroupWholeBed()
        beds.append(bed)
        try bed.text("Lessons at nine", at: 0, by: GroupWholeBed.yusuf, peer: 8)
        let rows = try bed.whole(parts, words: words ?? parts.joined(), at: 1)
        try bed.text("See you there", at: 9, by: GroupWholeBed.yusuf, peer: 8)
        return (bed, rows)
    }

    /// What the search of all chats finds for `query`: each row its id and its snippet, the newest first.
    private func foundInAllChats(_ query: String, in bed: GroupWholeBed) throws -> [String] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let messages = bed.realmManager.objects(with: messageClass,
                                                predicate: GlobalChatSearch.messagesPredicate(query))
        return (GlobalChatSearch.messageRows(of: messages, query: query) ?? []).map { "\($0.messageId) \($0.snippet)" }
    }

    /// What the search in the chat finds for `query`, the newest first, as its steps find it: the words of each
    /// message of the log as it is searched, folded, the query looked for in them.
    private func foundInTheChat(_ query: String, in bed: GroupWholeBed) -> [String] {
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        kept.append(objects)
        let log = ChatGroupController.makeMessagesResults(for: bed.chat, submanagerObjects: objects,
                                                          showSystemMessages: true, hiddenKeys: [])
        let folded: [NSString?] = (0..<log.count).map { index in
            MessageSearchHighlighter.searched(of: log[index]).map {
                NSString(string: ChatSearchFolding.fold(MessageSearchHighlighter.words(of: $0)))
            }
        }
        let found = ChatSearchStepper.found(inFolded: folded, query: query, cancelled: { false }) ?? []
        return found.map { log[$0].uniqueIdentifier ?? "" }
    }

    func testTheSearchOfAllChatsFindsAWholeOnceAtItsFirstPartWithItsWords() throws {
        for one in try cases() {
            let (bed, rows) = try self.bed(with: one.parts)
            let first = try XCTUnwrap(rows.first?.uniqueIdentifier)
            XCTAssertEqual(try foundInAllChats(one.query, in: bed), one.found ? ["\(first) Peace be upon you all"] : [],
                           "\(one.name): \(one.query)")
        }
    }

    func testTheSearchInAChatFindsAWholeOnceAtItsFirstPart() throws {
        for one in try cases() {
            let (bed, rows) = try self.bed(with: one.parts)
            let first = try XCTUnwrap(rows.first?.uniqueIdentifier)
            XCTAssertEqual(foundInTheChat(one.query, in: bed), one.found ? [first] : [], "\(one.name): \(one.query)")
        }
    }

    /// docs/DESIGN-group-topics.md 12.2 rule 5: a whole of a topic is found by its words, never by its block alone,
    /// whose words the first part holds, and so does every later part.
    func testAWholeOfATopicIsFoundByItsWordsNeverByItsBlock() throws {
        let block = "[KQ|t|91afa260d5159acd]\n"
        let (bed, rows) = try self.bed(with: [block + "Peace be up", block + "on you all"],
                                  words: block + "Peace be upon you all")
        let first = try XCTUnwrap(rows.first?.uniqueIdentifier)

        XCTAssertEqual(try foundInAllChats("upon", in: bed), ["\(first) Peace be upon you all"])
        XCTAssertEqual(try foundInAllChats("91afa260d5159acd", in: bed), [])
        XCTAssertEqual(try foundInAllChats("KQ|t", in: bed), [])
        XCTAssertEqual(foundInTheChat("UPON", in: bed), [first])
        XCTAssertEqual(foundInTheChat("91afa260d5159acd", in: bed), [])
    }
}
