// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 The bounds of time of objcTox's queries (23.12.2026). NSPredicate keeps a %f as a float, whose steps are 128 s at
 today's times: as a float 1 764 244 790 is 1 764 244 736 and 1 764 244 860 is 1 764 244 864 (KhandaqCommunityTests).
 The 130 minutes the history serves, the windows in which a group's text is a copy of one here and the day in which a
 group's file is one went to NSPredicate so: they took rows up to a minute outside them or left out rows up to a minute
 inside, and a window of 3 or 45 s shrank to one moment. Every bound goes as an NSNumber now. Each case stands on such
 a moment, with a row on the side of it that a float bound gets wrong.
 */
final class PredicateTimeBoundsTests: XCTestCase {
    /// As a float, 54 s earlier: 1 764 244 736.
    private static let floatEarlier: TimeInterval = 1_764_244_790
    /// As a float, 4 s later: 1 764 244 864.
    private static let floatLater: TimeInterval = 1_764_244_860
    /// A moment a float holds as it is; 45 s before it and 45 s after it are this moment as floats too.
    private static let floatItself: TimeInterval = 1_764_244_736
    private static let historyWindow: TimeInterval = 130 * 60
    private static let day: TimeInterval = 24 * 60 * 60
    private static let groupNumber: UInt32 = 7

    private var directory: URL?
    private var realmManager: OCTRealmManager!
    private var chat: OCTChat!

    override func setUpWithError() throws {
        try super.setUpWithError()
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("predicate-time-bounds-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let profile = directory.appendingPathComponent("profile.realm")
        realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: profile, encryptionKey: nil))
        chat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: Self.groupNumber,
                                                               chatIdHex: String(repeating: "C4", count: 32),
                                                               groupName: "Bounds of time",
                                                               privacyState: .public))
    }

    override func tearDown() {
        chat = nil
        realmManager = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        directory = nil
        super.tearDown()
    }

    // MARK: - The 130 minutes the history serves

    /// The rows of the 130 minutes before the moment, to the second: when they start at a moment a float holds 54 s
    /// earlier, a row half a minute older is not served; when they start at one a float holds 4 s later, a row two
    /// seconds in is.
    func testTheHistoryServesTheRowsOfItsWindowToTheSecond() throws {
        try storeRowsAroundTheStarts()

        let first: [OCTMessageAbstract] = realmManager.groupMessagesForHistorySync(
            in: chat, now: Self.floatEarlier + Self.historyWindow)
        XCTAssertEqual(first.map(wordsOf),
                       ["1 s after the first start", "1 s before the second start", "2 s after the second start"])
        let second: [OCTMessageAbstract] = realmManager.groupMessagesForHistorySync(
            in: chat, now: Self.floatLater + Self.historyWindow)
        XCTAssertEqual(second.map(wordsOf), ["2 s after the second start"])
    }

    /// The packets of the history are of the same rows.
    func testTheHistoryPacketsAreOfTheRowsOfItsWindowToTheSecond() throws {
        try storeRowsAroundTheStarts()

        XCTAssertEqual(packetWords(now: Self.floatEarlier + Self.historyWindow),
                       ["1 s after the first start", "1 s before the second start", "2 s after the second start"])
        XCTAssertEqual(packetWords(now: Self.floatLater + Self.historyWindow), ["2 s after the second start"])
    }

    // MARK: - A group's text that is a copy of one here

    /// Within its window of the moment, to the second. A copy of a storm of resends 24 s after a moment a float holds
    /// as it is, is one: as floats both ends of its window of 45 s were that moment (#88). The same words a minute after
    /// a moment a float holds 54 s earlier are a new text: as floats its window ran from 54 s before it to 74 s after
    /// it. A copy that a restart brings back at its very moment is one within 3 s (#42), which as floats were 54 s
    /// before it.
    func testAGroupTextIsACopyWithinItsWindowToTheSecond() throws {
        try storeText("Salam", at: Self.floatItself + 24)
        XCTAssertTrue(realmManager.groupTextMessageExists(in: chat, text: "Salam",
                                                         nearDateInterval: Self.floatItself, windowSeconds: 45),
                      "the copy 24 s on")
        try storeText("Wa alaykum", at: Self.floatEarlier + 60)
        XCTAssertFalse(realmManager.groupTextMessageExists(in: chat, text: "Wa alaykum",
                                                          nearDateInterval: Self.floatEarlier, windowSeconds: 45),
                       "the same words a minute on")
        // A synced row keeps the moment it was written apart from the one it shows (#60).
        try storeText("Salam again", at: Self.floatItself + 3_600, dedupAt: Self.floatItself + 24)
        XCTAssertTrue(realmManager.groupTextMessageExists(in: chat, text: "Salam again",
                                                         nearDateInterval: Self.floatItself, windowSeconds: 45),
                      "the synced copy written 24 s on")
        try storeText("Jazak Allah", at: Self.floatEarlier)
        XCTAssertTrue(realmManager.groupTextMessageExists(in: chat, text: "Jazak Allah",
                                                         nearDateInterval: Self.floatEarlier, windowSeconds: 3),
                      "the copy at its very moment")
    }

    /// The same, of one author's texts.
    func testAGroupTextOfOneAuthorIsACopyWithinItsWindowToTheSecond() throws {
        try storeText("Salam", at: Self.floatItself + 24, author: "Member A")
        XCTAssertTrue(realmManager.groupTextMessageExists(in: chat, text: "Salam", senderName: "Member A",
                                                         nearDateInterval: Self.floatItself, windowSeconds: 45),
                      "the copy 24 s on")
        try storeText("Wa alaykum", at: Self.floatEarlier + 60, author: "Member A")
        XCTAssertFalse(realmManager.groupTextMessageExists(in: chat, text: "Wa alaykum", senderName: "Member A",
                                                          nearDateInterval: Self.floatEarlier, windowSeconds: 45),
                       "the same words a minute on")
    }

    // MARK: - A group's file that is a copy of one here

    /// Of the same name and size from the last day, to the second: when the day starts at a moment a float holds 54 s
    /// earlier, a file a day and half a minute old is none; when it starts at one a float holds 4 s later, a file two
    /// seconds into the day is one.
    func testAGroupFileIsACopyOfOneOfTheLastDayToTheSecond() throws {
        try storeFile("photo.jpg", size: 6_266, at: Self.floatEarlier - 30)
        XCTAssertFalse(realmManager.groupReadyFileDuplicateExists(in: chat, fileName: "photo.jpg", fileSize: 6_266,
                                                                  now: Self.floatEarlier + Self.day),
                       "a file of a day and half a minute ago")
        try storeFile("voice.m4a", size: 4_096, at: Self.floatLater + 2)
        XCTAssertTrue(realmManager.groupReadyFileDuplicateExists(in: chat, fileName: "voice.m4a", fileSize: 4_096,
                                                                 now: Self.floatLater + Self.day),
                      "a file of two seconds into the day")
    }

    // MARK: - Helpers

    /// Rows on both sides of the two starts of the 130 minutes the cases ask for.
    private func storeRowsAroundTheStarts() throws {
        try storeText("30 s before the first start", at: Self.floatEarlier - 30)
        try storeText("1 s after the first start", at: Self.floatEarlier + 1)
        try storeText("1 s before the second start", at: Self.floatLater - 1)
        try storeText("2 s after the second start", at: Self.floatLater + 2)
    }

    private func packetWords(now: TimeInterval) -> [String] {
        var words: [String] = []
        _ = realmManager.groupHistorySyncPackets(forGroupNumber: Self.groupNumber, now: now,
                                                 packetFromMessage: { message in
                                                     words.append(message?.messageText?.text ?? "?")
                                                     return Data([1])
                                                 })
        return words
    }

    private func wordsOf(_ message: OCTMessageAbstract) -> String {
        return message.messageText?.text ?? "?"
    }

    /// A text of a member of the group, as the group's rows keep one; `dedupAt`, the moment a synced row was written.
    private func storeText(_ words: String, at moment: TimeInterval, author: String = "Member B",
                           dedupAt: TimeInterval = 0) throws {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = true
        text.messageId = 0x0102_0304
        text.groupPeerName = author
        text.groupSenderPubkey = String(repeating: "B2", count: 32)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.groupSenderPeerId = 7
        message.dateInterval = moment
        message.sortTimestamp = moment
        message.groupSyncDedupTimestamp = dedupAt
        message.messageText = text
        realmManager.add(message)
    }

    /// A file of a member of the group, all here.
    private func storeFile(_ name: String, size: UInt64, at moment: TimeInterval) throws {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.fileSize = OCTToxFileSize(size)
        file.fileType = .ready
        file.groupMsgIdHashHex = String(repeating: "8B", count: 32)
        file.groupSenderPubkey = String(repeating: "B2", count: 32)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.groupSenderPeerId = 7
        message.dateInterval = moment
        message.sortTimestamp = moment
        message.messageFile = file
        realmManager.add(message)
    }
}
