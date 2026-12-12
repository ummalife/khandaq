// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (PRF-02, 12.12.2026, docs/PROFILE-BACKUP.md 4.7): a row a backup restored is never first-hand. The history
/// of a group never serves it: not in the last 130 minutes (`01 02`, `01 03`), not in a new member's history, not when a
/// member asks for it by its id, and it is not the oldest first-hand row either. A row that came live, of the same time,
/// is served as before. The restore marks every row it writes.
final class ProfileBackupHistoryTests: XCTestCase {
    private var bed: GroupTestBed?

    override func tearDown() {
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    private func row(_ words: String, restored: Bool, at date: TimeInterval, in bed: GroupTestBed) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = true
        text.messageId = restored ? 0x0A0B0C0D : 0x01020304
        text.groupSenderPubkey = String(repeating: "B", count: 64)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = bed.chat.uniqueIdentifier
        message.groupSenderPeerId = 7
        message.dateInterval = date
        message.sortTimestamp = date
        message.messageText = text
        message.restoredFromBackup = restored
        bed.realmManager.add(message)
        return message
    }

    func testARestoredRowIsNeverServedByTheHistory() throws {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Restored history", privacy: .public)
        self.bed = bed
        let recently = Date().timeIntervalSince1970 - 600
        let restored = try row("From the backup", restored: true, at: recently - 1, in: bed)
        let live = try row("Came live", restored: false, at: recently, in: bed)

        var served: [String] = []
        _ = bed.realmManager.groupHistorySyncPackets(forGroupNumber: UInt32(bed.group), packetFromMessage: { message in
            served.append(message?.messageText?.text ?? "?")
            return Data([1])
        })
        XCTAssertEqual(served, ["Came live"])
        XCTAssertEqual(bed.realmManager.groupMessagesForHistorySync(in: bed.chat).map { $0.messageText?.text ?? "?" }, ["Came live"])

        let newMember = bed.realmManager.groupNewMemberHistoryRows(forGroupNumber: UInt32(bed.group), since: recently - 100,
                                                                    rowFromMessage: { $0.messageText?.text })
        XCTAssertEqual(newMember as? [String], ["Came live"])
        XCTAssertEqual(bed.realmManager.oldestFirstHandGroupMessageDate(forGroupNumber: UInt32(bed.group)), recently,
                       accuracy: 0.001)

        let packet: (OCTMessageAbstract) -> [Data] = { _ in [Data([1])] }
        let asked: [Data] = bed.realmManager.historyPackets(ofMessage: restored.uniqueIdentifier, packets: packet)
        XCTAssertTrue(asked.isEmpty)
        let askedLive: [Data] = bed.realmManager.historyPackets(ofMessage: live.uniqueIdentifier, packets: packet)
        XCTAssertEqual(askedLive.count, 1)
    }

    func testTheRestoreMarksEveryRowItWrites() throws {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        for (kind, ours) in [(ProfileBackup.ChatKind.group, false), (.group, true), (.person, false), (.saved, true)] {
            var row = ProfileBackupRow(content: .text("Words", action: false), timeMs: 1765500000000, ours: ours,
                                       author: ours ? nil : String(repeating: "C", count: 64))
            row.state = ours ? "delivered" : nil
            let made = ProfileBackupRestore.messageObject(of: row, chat: chat, kind: kind, friend: nil, keyOfHash: { _ in nil })
            XCTAssertTrue(made.restoredFromBackup, "\(kind) ours \(ours)")
        }
    }
}
