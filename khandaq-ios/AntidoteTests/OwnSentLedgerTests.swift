// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/**
 Inbox #74: the keys this profile has had in each group (OCTGroupOwnKeys) and the ledger of the texts it sent there
 (OCTGroupOwnSentLedger), on rows of their own in memory. A text the members hand back after a leave and a rejoin is
 ours only when the four conditions hold together, each of them alone fails it, and the ledger keeps its bounds: the
 newest 2000 entries of a group, 300 groups, 32 keys of a group. The rows are named as Android names them.
 */
final class OwnSentLedgerTests: XCTestCase {
    // Keys and chat ids, 64 hex digits each (named so that gitleaks does not take them for secrets).
    private let chat = String(repeating: "C4A7", count: 16).lowercased()
    private let otherChat = String(repeating: "0C4A", count: 16).lowercased()
    private let oldKey = String(repeating: "01DE", count: 16).lowercased()
    private let olderKey = String(repeating: "0DE1", count: 16).lowercased()
    private let currentKey = String(repeating: "C0DE", count: 16).lowercased()

    // MARK: - The four conditions

    func testATextIsOursWhenAllFourHold() {
        let entry = recordedEntry(text: "Salam", messageId: 0x5A00_0001)

        XCTAssertEqual(verdict(entry: entry, text: "Salam", messageId: 0x5A00_0001), .ours)
    }

    func testATextNotRelayedIsNoneOfTheLedgersBusiness() {
        let entry = recordedEntry(text: "Salam", messageId: 0x5A00_0001)

        XCTAssertEqual(verdict(relayed: false, entry: entry, text: "Salam", messageId: 0x5A00_0001), .notOurs)
    }

    func testATextUnderAKeyThatIsNoPreviousOneOfOursIsNoneOfTheLedgersBusiness() {
        let entry = recordedEntry(text: "Salam", messageId: 0x5A00_0001)

        XCTAssertEqual(verdict(previousOwnKey: false, entry: entry, text: "Salam", messageId: 0x5A00_0001), .notOurs)
    }

    func testATextTheLedgerDoesNotHoldIsNobodys() {
        XCTAssertEqual(verdict(entry: nil, text: "Salam", messageId: 0x5A00_0001), .unproved)
    }

    func testAnEntryOfAnotherGroupProvesNothing() {
        let entry = recordedEntry(text: "Salam", messageId: 0x5A00_0001)

        XCTAssertEqual(verdict(chat: otherChat, entry: entry, text: "Salam", messageId: 0x5A00_0001), .unproved)
    }

    func testAnEntryOfAnotherMessageProvesNothing() {
        let entry = recordedEntry(text: "Salam", messageId: 0x5A00_0001)

        XCTAssertEqual(verdict(entry: entry, text: "Salam", messageId: 0x5A00_0002), .unproved)
    }

    func testAnEntryUnderAnotherOfOurKeysProvesNothing() {
        let entry = recordedEntry(text: "Salam", messageId: 0x5A00_0001)

        XCTAssertEqual(verdict(authorKey: olderKey, entry: entry, text: "Salam", messageId: 0x5A00_0001), .unproved)
    }

    /// Other words under our id are nobody's, and so are the same words in other bytes: a precomposed letter is not
    /// the decomposed one toxcore took.
    func testOtherBytesProveNothing() {
        let entry = recordedEntry(text: "Cafe\u{301}", messageId: 0x5A00_0001)

        XCTAssertEqual(verdict(entry: entry, text: "Cafe\u{301}", messageId: 0x5A00_0001), .ours)
        XCTAssertEqual(verdict(entry: entry, text: "Caf\u{E9}", messageId: 0x5A00_0001), .unproved)
        XCTAssertEqual(verdict(entry: entry, text: "Cafe\u{301} ", messageId: 0x5A00_0001), .unproved)
        XCTAssertFalse(OCTGroupOwnSentLedger.entry(entry, coversTextData: nil))
    }

    // MARK: - The rows

    /// As Android keeps them in g_opts: the entry found by its key, the ring, the group's numbers, the groups.
    func testAnEntryIsOneRowFoundByItsKeyAsAndroidNamesIt() throws {
        let rows = Rows()
        let ledger = rows.ledger()
        let hash = try XCTUnwrap(OCTGroupOwnSentLedger.sha256HexOfData(Data("Salam".utf8)))

        XCTAssertTrue(ledger.recordTextData(Data("Salam".utf8), messageId: 0x5A00_00FF, authorKey: oldKey.uppercased(),
                                            chatIdHex: chat.uppercased(), sentSeconds: 1_764_480_000))

        XCTAssertEqual(rows.values["kqownsent_\(chat)|5a0000ff"], "0:1764480000:\(oldKey):\(hash)")
        XCTAssertEqual(rows.values["kqownslot_\(chat)|0"], "0:5a0000ff")
        XCTAssertEqual(rows.values["kqownmeta_\(chat)"], "1:1764480000")
        XCTAssertEqual(rows.values["kqowngroups"], chat)
        XCTAssertEqual(rows.values.count, 4)
        XCTAssertEqual(rows.applies, 1, "a text takes one write")

        let entry = try XCTUnwrap(ledger.entry(forChatIdHex: chat, messageId: 0x5A00_00FF))
        XCTAssertEqual(entry.authorKey, oldKey)
        XCTAssertEqual(entry.sentSeconds, 1_764_480_000)
        XCTAssertEqual(entry.sha256Hex, hash)
        XCTAssertNil(ledger.entry(forChatIdHex: chat, messageId: 0x5A00_0100))
        XCTAssertNil(ledger.entry(forChatIdHex: otherChat, messageId: 0x5A00_00FF))

        // Another run reads the rows.
        XCTAssertNotNil(rows.ledger().entry(forChatIdHex: chat, messageId: 0x5A00_00FF))
    }

    /// A text still waiting has no id, and nothing but a key or a chat id names one.
    func testWhatIsNoEntryIsNotRecorded() {
        let rows = Rows()
        let ledger = rows.ledger()

        XCTAssertFalse(ledger.recordTextData(Data("Salam".utf8), messageId: 0, authorKey: oldKey, chatIdHex: chat, sentSeconds: 1))
        XCTAssertFalse(ledger.recordTextData(Data("Salam".utf8), messageId: 1, authorKey: "AZ", chatIdHex: chat, sentSeconds: 1))
        XCTAssertFalse(ledger.recordTextData(Data("Salam".utf8), messageId: 1, authorKey: oldKey, chatIdHex: "group", sentSeconds: 1))
        XCTAssertFalse(ledger.recordTextData(Data("Salam".utf8), messageId: 1, authorKey: oldKey, chatIdHex: chat, sentSeconds: -1))
        XCTAssertTrue(rows.values.isEmpty)
        XCTAssertNil(OCTGroupOwnSentLedger.entry(withChatIdHex: chat, messageIdHex: "00000001", stored: "0:1:\(oldKey)"))
        XCTAssertNil(OCTGroupOwnSentLedger.entry(withChatIdHex: chat, messageIdHex: "00000001", stored: "x:1:\(oldKey):\(String(repeating: "0", count: 64))"))
    }

    // MARK: - Bounds

    func testTheRingKeepsTheNewestEntriesOfAGroup() {
        let rows = Rows()
        let ledger = rows.ledger()
        let max = Int(OCTGroupOwnSentLedger.maxEntriesPerGroup())
        XCTAssertEqual(max, 2000)

        for id in 1 ... UInt32(max + 1) {
            XCTAssertTrue(ledger.recordTextData(Data("text \(id)".utf8), messageId: id, authorKey: oldKey, chatIdHex: chat,
                                                sentSeconds: 1_000 + Int64(id)))
        }

        XCTAssertNil(ledger.entry(forChatIdHex: chat, messageId: 1), "the oldest entry stayed past the bound")
        XCTAssertNotNil(ledger.entry(forChatIdHex: chat, messageId: 2))
        XCTAssertNotNil(ledger.entry(forChatIdHex: chat, messageId: UInt32(max + 1)))
        XCTAssertEqual(rows.count(prefix: "kqownsent_"), max)
        XCTAssertEqual(rows.count(prefix: "kqownslot_"), max)
        XCTAssertEqual(rows.values["kqownmeta_\(chat)"], "\(max + 1):\(1_000 + max + 1)")
    }

    /// An id written again is the later entry's: the slot of the earlier one does not take it along when it is pushed
    /// out, the later one's does.
    func testAnIdWrittenAgainKeepsItsLaterEntry() throws {
        let rows = Rows()
        let ledger = rows.ledger()
        let max = Int(OCTGroupOwnSentLedger.maxEntriesPerGroup())

        XCTAssertTrue(ledger.recordTextData(Data("first".utf8), messageId: 7, authorKey: oldKey, chatIdHex: chat, sentSeconds: 1))
        XCTAssertTrue(ledger.recordTextData(Data("again".utf8), messageId: 7, authorKey: oldKey, chatIdHex: chat, sentSeconds: 2))
        for id in 100 ..< UInt32(100 + max - 1) {
            XCTAssertTrue(ledger.recordTextData(Data("text".utf8), messageId: id, authorKey: oldKey, chatIdHex: chat, sentSeconds: 3))
        }

        let entry = try XCTUnwrap(ledger.entry(forChatIdHex: chat, messageId: 7), "the later entry went with the earlier slot")
        XCTAssertTrue(OCTGroupOwnSentLedger.entry(entry, coversTextData: Data("again".utf8)))

        XCTAssertTrue(ledger.recordTextData(Data("text".utf8), messageId: 99_999, authorKey: oldKey, chatIdHex: chat, sentSeconds: 4))
        XCTAssertNil(ledger.entry(forChatIdHex: chat, messageId: 7))
        XCTAssertEqual(rows.count(prefix: "kqownsent_"), max)
    }

    /// The backfill writes a group's texts at once: the bound holds within one write as well.
    func testABatchKeepsTheNewestEntriesToo() {
        let rows = Rows()
        let ledger = rows.ledger()
        let max = Int(OCTGroupOwnSentLedger.maxEntriesPerGroup())
        let texts = (1 ... UInt32(max + 1)).map {
            OCTGroupOwnSentLedgerText(textData: Data("text \($0)".utf8), messageId: $0, authorKey: oldKey, sentSeconds: Int64($0))
        }

        XCTAssertEqual(ledger.recordTexts(texts, chatIdHex: chat), UInt(max + 1))

        XCTAssertEqual(rows.applies, 1)
        XCTAssertNil(ledger.entry(forChatIdHex: chat, messageId: 1))
        XCTAssertNotNil(ledger.entry(forChatIdHex: chat, messageId: 2))
        XCTAssertEqual(rows.count(prefix: "kqownsent_"), max)
        XCTAssertEqual(rows.count(prefix: "kqownslot_"), max)
    }

    func testTheGroupWrittenToLeastRecentlyMakesRoom() {
        let rows = Rows()
        let ledger = rows.ledger()
        let maxGroups = Int(OCTGroupOwnSentLedger.maxGroups())
        XCTAssertEqual(maxGroups, 300)
        let groups = (0 ..< maxGroups).map { String(format: "%064lx", $0 + 1) }

        // The first group written to latest of all; the second the longest ago.
        for (index, group) in groups.enumerated() {
            let at = index == 0 ? Int64(9_999) : Int64(1_000 + index)
            XCTAssertTrue(ledger.recordTextData(Data("text".utf8), messageId: 1, authorKey: oldKey, chatIdHex: group, sentSeconds: at))
            XCTAssertTrue(ledger.recordTextData(Data("more".utf8), messageId: 2, authorKey: oldKey, chatIdHex: group, sentSeconds: at))
        }
        XCTAssertEqual(rows.values["kqowngroups"]?.split(separator: ",").count, maxGroups)

        XCTAssertTrue(ledger.recordTextData(Data("text".utf8), messageId: 1, authorKey: oldKey, chatIdHex: chat, sentSeconds: 20_000))

        let kept = rows.values["kqowngroups"]?.split(separator: ",").map(String.init) ?? []
        XCTAssertEqual(kept.count, maxGroups)
        XCTAssertFalse(kept.contains(groups[1]))
        XCTAssertTrue(kept.contains(groups[0]))
        XCTAssertTrue(kept.contains(chat))
        XCTAssertTrue(rows.values.keys.filter { $0.contains(groups[1]) }.isEmpty, "the group dropped left rows behind")
        XCTAssertNotNil(ledger.entry(forChatIdHex: groups[0], messageId: 2))
        XCTAssertNotNil(ledger.entry(forChatIdHex: groups[2], messageId: 1))
        XCTAssertNotNil(rows.ledger().entry(forChatIdHex: chat, messageId: 1))
    }

    /// Of two groups written to in the same second, the one whose chat id sorts first.
    func testATieGoesToTheChatIdThatSortsFirst() {
        XCTAssertEqual(OCTGroupOwnSentLedger.leastRecentlyWritten(of: [otherChat: 5, chat: 5]), otherChat)
        XCTAssertEqual(OCTGroupOwnSentLedger.leastRecentlyWritten(of: [otherChat: 6, chat: 5]), chat)
        XCTAssertNil(OCTGroupOwnSentLedger.leastRecentlyWritten(of: [:]))
    }

    func testAWriteThatDoesNotHoldLeavesNothingBehind() {
        let rows = Rows()
        let ledger = rows.ledger()
        rows.failing = true

        XCTAssertFalse(ledger.recordTextData(Data("Salam".utf8), messageId: 1, authorKey: oldKey, chatIdHex: chat, sentSeconds: 1))
        XCTAssertTrue(rows.values.isEmpty)

        rows.failing = false
        XCTAssertTrue(ledger.recordTextData(Data("Salam".utf8), messageId: 2, authorKey: oldKey, chatIdHex: chat, sentSeconds: 1))
        XCTAssertEqual(rows.values["kqownslot_\(chat)|0"], "0:00000002", "the next text did not take the number again")
        XCTAssertEqual(rows.values["kqowngroups"], chat)
    }

    func testTheBackfillIsMarkedOnce() {
        let rows = Rows()
        let ledger = rows.ledger()

        XCTAssertFalse(ledger.isBackfilled())
        XCTAssertTrue(ledger.markBackfilled())
        XCTAssertTrue(ledger.isBackfilled())
        XCTAssertEqual(rows.values["kqownbackfill"], "1")
        XCTAssertTrue(rows.ledger().isBackfilled())
    }

    // MARK: - Our keys in a group

    func testTheNewest32KeysOfAGroupAreKept() {
        let rows = Rows()
        let keys = rows.ownKeys()
        let all = (1 ... 33).map { String(format: "%064lX", $0) }
        XCTAssertEqual(OCTGroupOwnKeys.maxKeysPerGroup(), 32)

        for key in all {
            XCTAssertTrue(keys.noteKey(key, forChatIdHex: chat.uppercased()))
        }

        let kept = keys.keys(forChatIdHex: chat)
        XCTAssertEqual(kept.count, 32)
        XCTAssertEqual(kept.first, all.last?.lowercased(), "the newest is not first")
        XCTAssertFalse(kept.contains(all[0].lowercased()))
        XCTAssertEqual(rows.values["kqownkeys_\(chat)"], kept.joined(separator: ","))
        XCTAssertEqual(rows.ownKeys().keys(forChatIdHex: chat), kept, "another run reads other keys")
    }

    /// Every refresh of the peers notes our key: once it is the newest, nothing is written.
    func testTheKeyWeHaveIsWrittenOncePerJoin() {
        let rows = Rows()
        let keys = rows.ownKeys()

        XCTAssertTrue(keys.noteKey(oldKey, forChatIdHex: chat))
        XCTAssertTrue(keys.noteKey(oldKey.uppercased(), forChatIdHex: chat))
        XCTAssertTrue(keys.noteKey(currentKey, forChatIdHex: chat))
        XCTAssertTrue(keys.noteKey(currentKey, forChatIdHex: chat))

        XCTAssertEqual(rows.sets, 2)
        XCTAssertEqual(keys.keys(forChatIdHex: chat), [currentKey, oldKey])
        XCTAssertFalse(keys.noteKey("AZ", forChatIdHex: chat))
        XCTAssertFalse(keys.noteKey(currentKey, forChatIdHex: nil))
    }

    func testAPreviousKeyIsOneWeHadAndNotTheOneWeHave() {
        let rows = Rows()
        let keys = rows.ownKeys()
        keys.noteKey(olderKey, forChatIdHex: chat)
        keys.noteKey(oldKey, forChatIdHex: chat)
        keys.noteKey(currentKey, forChatIdHex: chat)

        XCTAssertTrue(keys.isPreviousKey(oldKey.uppercased(), inChatIdHex: chat, currentKey: currentKey))
        XCTAssertTrue(keys.isPreviousKey(olderKey, inChatIdHex: chat, currentKey: currentKey))
        XCTAssertFalse(keys.isPreviousKey(currentKey, inChatIdHex: chat, currentKey: currentKey.uppercased()))
        XCTAssertFalse(keys.isPreviousKey(String(repeating: "B0B0", count: 16), inChatIdHex: chat, currentKey: currentKey))
        XCTAssertFalse(keys.isPreviousKey(oldKey, inChatIdHex: otherChat, currentKey: currentKey))
        XCTAssertTrue(keys.isOwnKey(currentKey, inChatIdHex: chat))
        XCTAssertEqual(keys.previousKeys(inChatIdHex: chat, currentKey: currentKey), [oldKey, olderKey])
        // Out of the group, every key we had is a previous one.
        XCTAssertTrue(keys.isPreviousKey(currentKey, inChatIdHex: chat, currentKey: nil))
    }

    // MARK: - Helpers

    private func recordedEntry(text: String, messageId: UInt32) -> OCTGroupOwnSentLedgerEntry? {
        let rows = Rows()
        let ledger = rows.ledger()
        XCTAssertTrue(ledger.recordTextData(Data(text.utf8), messageId: messageId, authorKey: oldKey, chatIdHex: chat,
                                            sentSeconds: 1_764_480_000))
        return ledger.entry(forChatIdHex: chat, messageId: messageId)
    }

    private func verdict(relayed: Bool = true,
                         previousOwnKey: Bool = true,
                         chat: String? = nil,
                         authorKey: String? = nil,
                         entry: OCTGroupOwnSentLedgerEntry?,
                         text: String,
                         messageId: UInt32) -> OCTGroupOwnSentLedgerVerdict {
        return OCTGroupOwnSentLedger.verdict(forRelayed: relayed,
                                             previousOwnKey: previousOwnKey,
                                             entry: entry,
                                             chatIdHex: (chat ?? self.chat).uppercased(),
                                             messageId: messageId,
                                             authorKey: (authorKey ?? oldKey).uppercased(),
                                             textData: Data(text.utf8))
    }
}

/// The rows of the profile's key-value table, in memory; a write all of whose rows hold or none.
private final class Rows {
    var values: [String: String] = [:]
    var failing = false
    private(set) var applies = 0
    private(set) var sets = 0

    func ledger() -> OCTGroupOwnSentLedger {
        return OCTGroupOwnSentLedger(getValueBlock: { [unowned self] key in
            self.values[key]
        }, applyBlock: { [unowned self] written, removed in
            self.applies += 1
            guard !self.failing else {
                return false
            }
            for key in removed where written[key] == nil {
                self.values.removeValue(forKey: key)
            }
            for (key, value) in written {
                self.values[key] = value
            }
            return true
        })
    }

    func ownKeys() -> OCTGroupOwnKeys {
        return OCTGroupOwnKeys(getValueBlock: { [unowned self] key in
            self.values[key]
        }, setValueBlock: { [unowned self] key, value in
            self.sets += 1
            self.values[key] = value
            return true
        })
    }

    func count(prefix: String) -> Int {
        return values.keys.filter { $0.hasPrefix(prefix) }.count
    }
}
