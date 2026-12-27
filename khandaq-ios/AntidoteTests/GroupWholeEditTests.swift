// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 1, docs/MESSAGE-TIME-AND-EDITS.md 3.1 version 10): no row of a
 whole of a group whose map went has an Edit, its first part, a part after it nor a part that waits as its rest, at
 any age; a text that waits whole changes in place, and every other row keeps its way. The rule knows a row of a whole
 by the record of 7.9 (ChatMessageEditRules.isGroupWholeRow). On iOS Edit is offered on messages of ours alone, and iOS
 writes the record of its own wholes from its step I-A3.1, so the rows are made here as it writes them. objcTox edits
 none of them, by 0x41 nor where it waits. The `whole` cases of tools/message-time-edit/time_edit_vectors.json, by the
 rule and on rows, as Android reads them: one of more than one part that went is the row of its first part, one that
 waits a text that waits whole.
 */
final class GroupWholeEditTests: XCTestCase {
    private let now = Date()
    private let hour: TimeInterval = 60 * 60

    private var worlds: [GroupWholeDeleteWorld] = []

    override func tearDown() {
        worlds.forEach { $0.close() }
        worlds = []
        super.tearDown()
    }

    // MARK: - The rule

    /// Each `whole` case says whether Edit is offered and how it goes, by the rule.
    func testEveryWholeCaseSaysWhetherAndHow() throws {
        let cases = try wholeCases()
        for item in cases {
            let name = item["name"] as? String ?? ""
            let facts = try XCTUnwrap(item["facts"] as? [String: Any], name)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any], name)
            XCTAssertEqual(facts["chat"] as? String, "group", name)
            XCTAssertEqual(facts["kind"] as? String, "text", name)
            let state = try XCTUnwrap(ChatMessageEditRules.State(rawValue: facts["state"] as? String ?? ""), name)
            let parts = (facts["parts"] as? NSNumber)?.intValue ?? 1
            let rule = ChatMessageEditRules.Facts(chat: .group,
                                                  ours: facts["ours"] as? Bool ?? true,
                                                  kind: .text,
                                                  state: state,
                                                  whole: state == .sent && parts > 1,
                                                  age: ((facts["ageMs"] as? NSNumber)?.doubleValue ?? 0) / 1000)
            let how = ChatMessageEditRules.how(rule)
            XCTAssertEqual(how != nil, expect["editable"] as? Bool, name)
            XCTAssertEqual(how?.rawValue, expect["how"] as? String, name)
        }
        XCTAssertEqual(cases.count, 4)
    }

    /// Each `whole` case on a row as objcTox keeps it: one that went with the group's id, the first part of its whole
    /// when it has more than one part; one that waits with none.
    func testEveryWholeCaseSaysWhetherAndHowOnItsRow() throws {
        for item in try wholeCases() {
            let name = item["name"] as? String ?? ""
            let facts = try XCTUnwrap(item["facts"] as? [String: Any], name)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any], name)
            let sent = facts["state"] as? String == "sent"
            XCTAssertTrue(sent || facts["state"] as? String == "queued", name)
            let row = try text(id: sent ? 0x0A0B_0C0D : 0, waits: !sent,
                               ago: ((facts["ageMs"] as? NSNumber)?.doubleValue ?? 0) / 1000)
            if facts["ours"] as? Bool == false {
                row.groupSenderPeerId = 7
            }
            if sent && ((facts["parts"] as? NSNumber)?.intValue ?? 1) > 1 {
                row.groupWholeFirst = row.uniqueIdentifier
                row.groupWholeIndex = 1
            }
            let how = ChatMessageEditRules.howInGroup(of: row, now: now)
            XCTAssertEqual(how != nil, expect["editable"] as? Bool, name)
            XCTAssertEqual(how?.rawValue, expect["how"] as? String, name)
            XCTAssertEqual(ChatMessageEditRules.canEditGroupMessage(row, now: now), expect["editable"] as? Bool, name)
        }
    }

    /// Its first part and a part after it that went, and a part that waits as its rest: none has an Edit, a part within
    /// the window of an edit and a rest that waits for days too.
    func testNoRowOfAWholeOfOursWhoseMapWentHasAnEdit() throws {
        // Toxcore refused its rest as the queue sent it, or the group went away after the map: while it waits, the
        // places of the rows of its whole are 0.
        let first = try part(0, id: 0x0A0B_0C0D, ago: 60)
        let second = try part(0, id: 0x0A0B_0C0E, ago: 60)
        let rest = try part(0, id: 0, waits: true, ago: 60)
        for (name, row) in [("first", first), ("second", second), ("rest", rest)] {
            XCTAssertTrue(ChatMessageEditRules.isGroupWholeRow(row), name)
            XCTAssertNil(ChatMessageEditRules.howInGroup(of: row, now: now), name)
            XCTAssertFalse(ChatMessageEditRules.canEditGroupMessage(row, now: now), name)
        }
        XCTAssertNil(ChatMessageEditRules.howInGroup(of: try part(0, id: 0, waits: true, ago: 5 * 24 * hour), now: now),
                     "a rest that waits for days")
        XCTAssertNil(ChatMessageEditRules.howInGroup(of: try part(2, id: 0x0A0B_0C0F, ago: 1), now: now),
                     "a part that went a second ago")
    }

    /// A text of one message, a text that waits whole and the rows of a whole that is one no more keep their way; a
    /// whole of a member has none, as any message of theirs.
    func testARowOfNoWholeKeepsItsWay() throws {
        let one = try text(id: 0x0A0B_0C0D, ago: 60)
        XCTAssertFalse(ChatMessageEditRules.isGroupWholeRow(one))
        XCTAssertEqual(ChatMessageEditRules.howInGroup(of: one, now: now), .packet)
        XCTAssertEqual(ChatMessageEditRules.howInGroup(of: try text(id: 0, waits: true, ago: 60), now: now), .inPlace,
                       "a text that waits whole")
        // As a part of a whole ends (OCTRealmManager unbindGroupWholeOfMessage): a message of its own again.
        let unbound = try part(2, id: 0x0A0B_0C0E, ago: 60)
        unbound.groupWholeFirst = nil
        unbound.groupWholeIndex = 0
        XCTAssertEqual(ChatMessageEditRules.howInGroup(of: unbound, now: now), .packet)
        let theirs = try part(1, id: 0x0A0B_0C0D, ago: 60)
        theirs.groupSenderPeerId = 7
        XCTAssertNil(ChatMessageEditRules.howInGroup(of: theirs, now: now))
    }

    // MARK: - objcTox

    /// objcTox edits no row of a whole of ours whose map went, whoever asks: no 0x41 goes and its words stay; a text of
    /// ours of one message is edited as before.
    func testObjcToxSendsNoEditForARowOfAWhole() throws {
        let world = try make()
        let parts = try world.ours(["Peace be ", "upon you ", "all"], ids: [0x31, 0x32, 0x33])
        let alone = try world.ourText("See you", id: 0x51)
        let count = world.tox.sent.count

        for part in parts {
            world.api.editGroupMessage(part, in: world.bed.chat, newText: "Salam")
        }

        XCTAssertEqual(world.editsSent(since: count), [], "an edit went for a part of a whole")
        XCTAssertEqual(parts.map { $0.messageText?.text }, ["Peace be ", "upon you ", "all"])
        world.api.editGroupMessage(alone, in: world.bed.chat, newText: "See you soon")
        XCTAssertEqual(world.editsSent(since: count), [0x51])
        XCTAssertEqual(alone.messageText?.text, "See you soon")
    }

    /// objcTox changes no part that waits as the rest of a whole of ours where it waits; a text of ours that waits
    /// whole changes there as before.
    func testObjcToxChangesNoRestOfAWholeWhereItWaits() throws {
        let world = try make()
        let parts = try world.ours(["Peace be ", "upon you ", "all"], ids: [0x31, 0x32, nil])
        let waiting = try world.ourText("See you", id: nil)

        XCTAssertFalse(world.api.changeQueuedGroupMessage(parts[2], toText: "everyone"))
        XCTAssertEqual(parts[2].messageText?.text, "all")
        XCTAssertTrue(world.api.changeQueuedGroupMessage(waiting, toText: "See you soon"))
        XCTAssertEqual(waiting.messageText?.text, "See you soon")
    }

    // MARK: - Rows

    private func wholeCases() throws -> [[String: Any]] {
        let vectors = try AppearanceCascadeTests.json("tools/message-time-edit/time_edit_vectors.json")
        return try XCTUnwrap((vectors["cases"] as? [String: Any])?["whole"] as? [[String: Any]])
    }

    /// A text of ours to the group, as objcTox keeps one: with the id toxcore gave it, or waiting for the group with
    /// none; sent `ago` seconds before now.
    private func text(id: OCTToxMessageId, waits: Bool = false, ago: TimeInterval) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "A part of a long text"
        text.messageId = id
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.dateInterval = now.timeIntervalSince1970 - ago
        message.sortTimestamp = message.dateInterval
        message.groupPendingSend = waits
        message.messageText = text
        return message
    }

    /// The row of a part of a whole of ours, as I-A3.1 writes the record of one (7.9): its first, and `index`, the
    /// place of its part from 1, or 0 while a part of its whole waits as its rest.
    private func part(_ index: Int, id: OCTToxMessageId, waits: Bool = false,
                      ago: TimeInterval) throws -> OCTMessageAbstract {
        let row = try text(id: id, waits: waits, ago: ago)
        row.groupWholeFirst = "the first part of the whole"
        row.groupWholeIndex = index
        return row
    }

    private func make() throws -> GroupWholeDeleteWorld {
        let world = try GroupWholeDeleteWorld()
        worlds.append(world)
        return world
    }
}
