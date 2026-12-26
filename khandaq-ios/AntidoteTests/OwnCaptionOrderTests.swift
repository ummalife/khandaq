// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 The caption the phone sends with its photo, in the phone's own chat (QA-Live 14.11). A 1:1 chat lists its
 messages by sortTimestamp, the newest first, and merges a caption into the file just older than it. The
 file message is stored the moment the file is offered; the caption only once its send operation has run,
 and it was sorted by its msgV3 timestamp, which has whole seconds. A photo sent a moment earlier in the
 same second sorted by its own fractional time, after the start of that second, so the caption came out
 older than its photo: above it, and not merged.

 The texts go through objcTox's own chats submanager into a Realm of the test's own, with a stand-in for
 Tox that sends every message at once. The file messages are stored as OCTSubmanagerFilesImpl stores them
 when it offers a file.

 The person's side (16.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3, the pass by hand of inbox #146): a photo of
 the desktop came, then its caption, a text whose msgV3 trailer says the whole second it was written in; sorted by
 that second, the caption stood over the photo, a text of its own. Their texts are stored as OCTSubmanagerChatsImpl
 stores one that came, at the moment the test stores it.

 Our caption whose file waits for the person (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): written while the
 person was away, it went from the texts that wait with the second it was written in, after the offer of its file, came
 to them late and stood at that second, over the file. It waits for the offer now, and goes right after it in the second
 it goes in. The resends go through objcTox's own chats submanager; a stand-in for its files submanager offers the files
 that wait as OCTSubmanagerFilesImpl.retrySendingFile does, the caption after each offer that Tox took.
 */
final class OwnCaptionOrderTests: XCTestCase {
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var messageClass: AnyClass?
    private var dataSource: SendingDataSource?
    private var chats: OCTSubmanagerChats?
    private var impl: OCTSubmanagerChatsImpl?
    private var chat: OCTChat?
    private var friend: OCTFriend?

    override func setUp() {
        super.setUp()
        do {
            try makeChat()
        }
        catch {
            XCTFail("no chat to send in: \(error)")
        }
    }

    override func tearDown() {
        chats = nil
        impl = nil
        dataSource = nil
        chat = nil
        friend = nil
        messageClass = nil
        realmManager = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    func testACaptionSortsRightAfterThePhotoItWasSentWith() throws {
        waitForTheFirstHalfOfASecond()

        try storeFile("stripes.png")
        try sendAndWait("Stripes from the iPhone")

        XCTAssertEqual(try shownOrder(), ["Stripes from the iPhone", "stripes.png"],
                       "the caption is not the message right after its photo")
    }

    /// The preview sends every photo first and the caption with the last item, a video included.
    func testACaptionSortsAfterTheLastOfSeveralItems() throws {
        waitForTheFirstHalfOfASecond()

        try storeFile("north-exit.jpg")
        try storeFile("stripes.png")
        try storeFile("clip.mov")
        try sendAndWait("Three from the trip")

        XCTAssertEqual(try shownOrder(), ["Three from the trip", "clip.mov", "stripes.png", "north-exit.jpg"])
    }

    /// The other way round: a text is stored only after its send operation has run, after a photo
    /// offered the moment after it, and must still sort before that photo.
    func testATextSentBeforeAPhotoStaysBeforeIt() throws {
        waitForTheFirstHalfOfASecond()

        let stored = try send("Look at this")
        try storeFile("stripes.png")
        wait(for: [stored], timeout: 5)

        XCTAssertEqual(try shownOrder(), ["stripes.png", "Look at this"])
    }

    // MARK: - The person's texts (docs/MESSAGE-TIME-AND-EDITS.md 2.4.3)

    /// His photo, then its caption in the same second: under the photo, the message right after it.
    func testHisCaptionInTheSecondOfHisPhotoStandsUnderIt() throws {
        waitForTheFirstHalfOfASecond()
        let second = wholeSecondNow()

        try storeHisFile("dates.jpg")
        let caption = try storeHisText("Dates from Medina", writtenIn: second)

        XCTAssertEqual(try shownOrder(), ["Dates from Medina", "dates.jpg"], "his caption stands over his photo")
        XCTAssertEqual(caption.sortTimestamp, caption.dateInterval, accuracy: 0.0001, "it stands where it came")
    }

    /// The photo comes late in a second, its caption early in the next, saying the second of the photo (main,
    /// 16.12.2026: 12:00:00.9 and 12:00:01.1 saying 12:00:00): under the photo still.
    func testHisCaptionThatCrossesIntoTheNextSecondStandsUnderHisPhoto() throws {
        while Date().timeIntervalSince1970.truncatingRemainder(dividingBy: 1) < 0.85 {
            usleep(10_000)
        }
        let second = wholeSecondNow()
        try storeHisFile("dates.jpg")
        while Date().timeIntervalSince1970 < TimeInterval(second) + 1.1 {
            usleep(10_000)
        }
        let caption = try storeHisText("Dates from Medina", writtenIn: second)

        XCTAssertGreaterThan(caption.dateInterval - TimeInterval(second), 1, "the caption did not cross the second")
        XCTAssertEqual(try shownOrder(), ["Dates from Medina", "dates.jpg"],
                       "a caption that came in the next second stands over its photo")
    }

    /// #H5, unchanged: a text that came past its window, held on the way, stands at the second it says, before a
    /// photo that came before it, and so does a text he wrote while away, an hour before, among our texts of then.
    func testALateTextStandsAtTheSecondItSays() throws {
        try storeHisFile("dates.jpg")
        let late = try storeHisText("Held on the way", writtenIn: wholeSecondNow() - 5)

        XCTAssertEqual(try shownOrder(), ["dates.jpg", "Held on the way"])
        XCTAssertEqual(late.sortTimestamp, late.tssent, "a late text no longer stands at the second it says")
    }

    func testATextFromWhileHeWasAwayStandsAmongTheTextsOfThen() throws {
        let anHourAgo = wholeSecondNow() - 3_600
        try storeOurText("Before his", sentAt: TimeInterval(anHourAgo) - 60)
        try storeOurText("After his", sentAt: TimeInterval(anHourAgo) + 60)
        try storeOurText("Now", sentAt: Date().timeIntervalSince1970)
        let away = try storeHisText("Written while away", writtenIn: anHourAgo)

        XCTAssertEqual(try shownOrder(), ["Now", "After his", "Written while away", "Before his"])
        XCTAssertEqual(away.sortTimestamp, TimeInterval(anHourAgo))
    }

    /// The parts of his long text say one second; the first came live, the next past the window: in their order.
    func testThePartsOfHisLongTextStayInOrderAcrossTheWindow() throws {
        while Date().timeIntervalSince1970.truncatingRemainder(dividingBy: 1) > 0.7 {
            usleep(10_000)
        }
        let second = wholeSecondNow() - 1
        let first = try storeHisText("Part one", writtenIn: second)
        while Date().timeIntervalSince1970 <= TimeInterval(second) + 2.05 {
            usleep(10_000)
        }
        try storeHisText("Part two", writtenIn: second)

        XCTAssertLessThanOrEqual(first.dateInterval - TimeInterval(second), 2, "the first part did not come live")
        XCTAssertEqual(try shownOrder(), ["Part two", "Part one"])
    }

    /// A text that came live asks the store nothing; only one past the window asks it for a live part of its second,
    /// a pass over all its messages, which it indexes by none of these.
    func testOnlyALateTextAsksTheStoreForALivePartOfItsSecond() throws {
        let lookups = try LiveRowLookups()
        defer { lookups.restore() }

        try storeHisText("Came live", writtenIn: wholeSecondNow())
        XCTAssertEqual(lookups.count, 0, "a live text asked the store")
        try storeHisText("Came late", writtenIn: wholeSecondNow() - 5)
        XCTAssertEqual(lookups.count, 1, "a late text did not ask the store")
        XCTAssertEqual(try shownOrder(), ["Came live", "Came late"])
    }

    /// The rule itself, by its numbers.
    func testWhereATextStandsByWhenItCame() throws {
        let manager = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let second: UInt32 = 1_700_000_000
        let start = TimeInterval(second)
        let cases: [(arrival: TimeInterval, tssent: UInt32, afterALiveRow: Bool, sort: TimeInterval, why: String)] = [
            (start + 0.4, second, false, start + 0.4, "in its second"),
            (start + 1.1, second, false, start + 1.1, "in the next second"),
            (start + 2.0, second, false, start + 2.0, "at the end of the window"),
            (start + 2.01, second, false, start, "just past the window"),
            (start + 3_600, second, false, start, "an hour late"),
            (start + 3_600, second, true, start + 3_600, "after a live part of its second"),
            (start - 30, second, false, start - 30, "an author's clock ahead"),
            (start + 0.4, 0, false, start + 0.4, "no second said"),
        ]
        for one in cases {
            XCTAssertEqual(manager.sortTimestamp(ofTextWrittenInSecond: one.tssent, arrivedAt: one.arrival,
                                                 afterALiveRow: one.afterALiveRow),
                           one.sort, accuracy: 0.0001, one.why)
        }
    }

    // MARK: - Our caption whose file waits for the person (docs/MESSAGE-TIME-AND-EDITS.md 2.4.4)

    /// The report of 23.12.2026, from our side: a video and its caption "\u{1F576}" sent while the person was away. The
    /// caption waits with the part it goes on in while the video waits, goes right after the video's offer in the second
    /// it goes in, the part a second later, and its rows keep their own time. A text written after it goes as before; a
    /// later resend of the caption carries its row's second.
    func testACaptionWaitsForTheOfferOfItsFileAndGoesInTheSecondItGoesIn() throws {
        let dataSource = try XCTUnwrap(self.dataSource)
        dataSource.connected = false
        try storeWaitingFile("clip.mp4")
        let caption = try sendParts(["\u{1F576} at noon", "and the rest of it"], asCaption: true)
        // A part may stand at the moment it was stored when that came within its millisecond after the first (a
        // row stored before 25.12.2026, when OCTRealmManager sorted a text of ours at the sooner of the two,
        // docs/LONG-TEXTS.md 4.5): still a part of the caption.
        let soon = caption[0].sortTimestamp + 0.0004
        try XCTUnwrap(realmManager).update(caption[1], with: { ($0 as AnyObject).setValue(soon, forKey: "sortTimestamp") })
        usleep(20_000)
        let later = try XCTUnwrap(try sendParts(["See you at six"], asCaption: false).first)
        XCTAssertEqual(caption.map { $0.messageText?.messageId }, [-1, -1], "the caption went while the person was away")
        let stamps = caption.map(stamp)
        let places = caption.map { $0.sortTimestamp }
        dataSource.connected = true

        // The person is back and the video still waits: so does its caption; the text written later goes.
        try resend()
        XCTAssertEqual(dataSource.tox.sent, ["See you at six @\(stamp(later))"])

        // The video is offered: the caption right after it, in the second it goes in, and its part a second later.
        try markDelivered(later)
        let offered = wholeSecondNow()
        dataSource.files.offers = true
        try resend()
        let released = Array(dataSource.tox.sent.dropFirst())
        let first = try XCTUnwrap(released.first.flatMap { UInt32($0.components(separatedBy: " @").last ?? "") },
                                  "nothing went after the offer: \(released)")
        XCTAssertEqual(released, ["\u{1F576} at noon @\(first)", "and the rest of it @\(first + 1)"])
        XCTAssertGreaterThanOrEqual(first, offered, "the caption went with the second it was written in")
        XCTAssertNotEqual(first, stamps[0])
        XCTAssertEqual(caption.map(stamp), stamps, "a row of the caption took the second it went in")
        XCTAssertEqual(caption.map { $0.sortTimestamp }, places, "the caption moved in our chat")
        XCTAssertEqual(caption.map { $0.messageText?.messageId }, [1, 1])

        // Not delivered yet, it goes again with its row's second; the person keeps one copy, by its id.
        try resend()
        XCTAssertEqual(Array(dataSource.tox.sent.dropFirst(3)),
                       ["\u{1F576} at noon @\(stamps[0])", "and the rest of it @\(stamps[1])"])
    }

    /// A file called off before its offer lets its caption go as a text, with the second it was written in.
    func testTheCaptionOfAFileCalledOffGoesAsATextInItsOwnSecond() throws {
        let dataSource = try XCTUnwrap(self.dataSource)
        let realmManager = try XCTUnwrap(self.realmManager)
        dataSource.connected = false
        let video = try storeWaitingFile("clip.mp4")
        let caption = try XCTUnwrap(try sendParts(["\u{1F576}"], asCaption: true).first)
        dataSource.connected = true

        try resend()
        XCTAssertEqual(dataSource.tox.sent, [], "the caption went before its file")

        realmManager.update(video, with: {
            ($0 as AnyObject).setValue(OCTMessageFileType.canceled.rawValue, forKeyPath: "messageFile.fileType")
        })
        try resend()
        XCTAssertEqual(dataSource.tox.sent, ["\u{1F576} @\(stamp(caption))"])
    }

    /// An album's caption goes with its tag, by which the person pairs it with the album: it never waits for an item.
    func testAnAlbumsCaptionNeverWaitsForItsItems() throws {
        let dataSource = try XCTUnwrap(self.dataSource)
        dataSource.connected = false
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        try storeWaitingFile("one.jpg")
        try storeWaitingFile("two.jpg")
        let caption = try sendAlbumCaption("Two from the trip", tag: try XCTUnwrap(plan.captionId))
        dataSource.connected = true

        try resend()
        XCTAssertEqual(dataSource.tox.sent, ["Two from the trip @\(stamp(caption))"])
    }

    /// The person's side of a caption that goes twice, right after its file in the second it went in and again by a
    /// resend with its row's second: a text of theirs that comes again with another second is kept once, by its msgV3 id,
    /// with the second of the copy that came first.
    func testTheirTextThatComesAgainWithAnotherSecondIsKeptOnce() throws {
        let impl = try XCTUnwrap(self.impl)
        let friend = try XCTUnwrap(self.friend)
        let second = wholeSecondNow()
        let hash = String(repeating: "5E", count: 32)
        for again in [second, second + 7, second - 60] {
            impl.tox(nil, friendMessage: "\u{1F576}", type: .normal, friendNumber: friend.friendNumber, msgv3HashHex: hash,
                     sendTimestamp: again)
        }

        let theirs = try rows().filter { $0.senderUniqueIdentifier != nil }
        XCTAssertEqual(theirs.map { $0.messageText?.text }, ["\u{1F576}"])
        XCTAssertEqual(theirs.first.map(stamp), second)
    }

    /// objcTox's files submanager sends the caption that waited right after Tox took the offer of its file: after the
    /// reply of the file, before its bytes (Android's start_outgoing_ft does the same).
    func testATakenOfferOfAFileThatWaitedSendsItsCaptionRightAfterIt() throws {
        let files = try Self.source("local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerFilesImpl.m")
        let start = try XCTUnwrap(files.range(of: "- (void)retrySendingFile:(nonnull OCTMessageAbstract *)message"))
        let end = try XCTUnwrap(files.range(of: "\n}\n", range: start.upperBound..<files.endIndex))
        let retry = files[start.upperBound..<end.lowerBound]
        let reply = try XCTUnwrap(retry.range(of: "[self sendFileReplyOfMessage:message friendNumber:friend.friendNumber];"))
        let caption = try XCTUnwrap(retry.range(of: "sendCaptionOfOfferedFile:message];"), "no caption after the offer")
        let bytes = try XCTUnwrap(retry.range(of: "[self queueUploadOperation:operation ofMessage:message];"))
        XCTAssertLessThan(reply.lowerBound, caption.lowerBound)
        XCTAssertLessThan(caption.lowerBound, bytes.lowerBound)
    }

    // MARK: - Helpers

    private func makeChat() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("own-caption-order-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory

        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("chat.realm"),
                                                                encryptionKey: nil))
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "QA Mac"
        friend.publicKey = String(repeating: "A", count: 64)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        self.chat = chat
        self.friend = friend
        let messageClass = try appClass("OCTMessageAbstract", as: AnyClass.self)
        self.messageClass = messageClass
        self.realmManager = realmManager

        let files = WaitingFiles(realmManager: realmManager, chatId: chat.uniqueIdentifier, messageClass: messageClass)
        let dataSource = SendingDataSource(realmManager: realmManager, friend: friend, files: files)
        let chats = try appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        chats.setValue(dataSource, forKey: "dataSource")
        self.dataSource = dataSource
        self.chats = try XCTUnwrap(chats as? OCTSubmanagerChats, "OCTSubmanagerChatsImpl sends no chats")
        // The app's copy of the class, which this bundle's Swift does not take for its own.
        let impl = unsafeBitCast(chats, to: OCTSubmanagerChatsImpl.self)
        files.chats = impl
        self.impl = impl
    }

    /// objcTox and Realm are linked into this test bundle as well as into the app, and the two copies do
    /// not mix: an object of one copy is an invalid value in a Realm query of the other. A class Swift
    /// names here is the bundle's copy, while a class looked up by its name is the one loaded first, the
    /// app's, which the chats submanager uses too; so every objcTox object of the test is made from the
    /// class of its name.
    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        guard let cls = NSClassFromString(name) else {
            throw NSError(domain: "OwnCaptionOrderTests", code: 1, userInfo: [NSLocalizedDescriptionKey: "no class \(name)"])
        }
        return unsafeBitCast(cls, to: type)
    }

    /// Everything a test sends then falls in one second, where a whole-second sort key cannot tell the
    /// messages apart: before the fix the caption then sorted before its photo every time.
    private func waitForTheFirstHalfOfASecond() {
        while Date().timeIntervalSince1970.truncatingRemainder(dividingBy: 1) > 0.5 {
            usleep(10_000)
        }
    }

    /// A file this phone offers, as OCTSubmanagerFilesImpl.sendFileAtPath stores it once Tox took it.
    private func storeFile(_ name: String) throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        let path = try XCTUnwrap(directory).appendingPathComponent(name).path
        _ = realmManager.addMessage(withFileNumber: 0, fileType: .waitingConfirmation, fileSize: 6_266, fileName: name,
                                    filePath: path, fileUTI: nil, chat: chat, sender: nil)
    }

    private func wholeSecondNow() -> UInt32 {
        return UInt32(Date().timeIntervalSince1970.rounded(.down))
    }

    /// A file of his, as OCTSubmanagerFilesImpl stores one he offers.
    private func storeHisFile(_ name: String) throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        let path = try XCTUnwrap(directory).appendingPathComponent(name).path
        _ = realmManager.addMessage(withFileNumber: 0, fileType: .waitingConfirmation, fileSize: 6_266, fileName: name,
                                    filePath: path, fileUTI: nil, chat: chat, sender: try XCTUnwrap(friend))
    }

    /// A text of his that comes now, saying it was written in `second`, as OCTSubmanagerChatsImpl stores it.
    @discardableResult
    private func storeHisText(_ text: String, writtenIn second: UInt32) throws -> OCTMessageAbstract {
        let realmManager = try XCTUnwrap(self.realmManager)
        return try XCTUnwrap(realmManager.addMessage(withText: text, type: .normal, chat: try XCTUnwrap(chat),
                                                     sender: try XCTUnwrap(friend), messageId: 0, msgv3HashHex: nil,
                                                     sentPush: false, tssent: second, tsrcvd: 0))
    }

    /// A text of ours as OCTSubmanagerChatsImpl stores one it sent at `moment`.
    private func storeOurText(_ text: String, sentAt moment: TimeInterval) throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        _ = realmManager.addMessage(withText: text, type: .normal, chat: try XCTUnwrap(chat), sender: nil, messageId: 1,
                                    msgv3HashHex: nil, sentPush: false, tssent: UInt32(moment.rounded(.down)),
                                    tsrcvd: 0, sentDateInterval: moment)
    }

    /// Sends `text` as ChatInputViewManager sends a caption; the expectation is met once it is stored.
    private func send(_ text: String) throws -> XCTestExpectation {
        let chats = try XCTUnwrap(self.chats)
        let chat = try XCTUnwrap(self.chat)
        let stored = expectation(description: "\(text) is stored")
        chats.sendMessage(to: chat, text: text, type: .normal, successBlock: { _ in
            stored.fulfill()
        }, failureBlock: { error in
            XCTFail("\(text) was not sent: \(String(describing: error))")
            stored.fulfill()
        })
        return stored
    }

    private func sendAndWait(_ text: String) throws {
        wait(for: [try send(text)], timeout: 5)
    }

    /// A file of ours that waits for the person, as OCTSubmanagerFilesImpl.sendFileAtPath stores one Tox did not take.
    @discardableResult
    private func storeWaitingFile(_ name: String) throws -> OCTMessageAbstract {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        let path = try XCTUnwrap(directory).appendingPathComponent(name).path
        return try XCTUnwrap(realmManager.addMessage(withFileNumber: kOCTToxFileNumberFailure, fileType: .waitingConfirmation,
                                                     fileSize: 6_266, fileName: name, filePath: path, fileUTI: nil,
                                                     chat: chat, sender: nil))
    }

    /// Sends `parts` as ChatInputViewManager sends a text, the first marked as a caption when `asCaption`, as
    /// sendCaptionMessage marks it once it is stored; returned in their order once all of them are stored.
    private func sendParts(_ parts: [String], asCaption: Bool) throws -> [OCTMessageAbstract] {
        let chats = try XCTUnwrap(self.chats)
        let chat = try XCTUnwrap(self.chat)
        let realmManager = try XCTUnwrap(self.realmManager)
        var stored = [OCTMessageAbstract?](repeating: nil, count: parts.count)
        let done = expectation(description: "\(parts.count) parts are stored")
        done.expectedFulfillmentCount = parts.count
        chats.sendMessageParts(to: chat, parts: parts, type: .normal, successBlock: { message, index in
            if asCaption, index == 0, let message = message {
                realmManager.update(message, with: { ($0 as AnyObject).setValue(true, forKey: "isCaption") })
            }
            stored[index] = message
            done.fulfill()
        }, failureBlock: { error, index in
            XCTFail("part \(index) was not stored: \(String(describing: error))")
            done.fulfill()
        })
        wait(for: [done], timeout: 5)
        return try stored.map { try XCTUnwrap($0) }
    }

    /// Sends the caption of an album with its tag, as ChatInputViewManager does after the items, and marks it.
    private func sendAlbumCaption(_ text: String, tag: String) throws -> OCTMessageAbstract {
        let chats = try XCTUnwrap(self.chats)
        let chat = try XCTUnwrap(self.chat)
        let realmManager = try XCTUnwrap(self.realmManager)
        var stored: OCTMessageAbstract?
        let done = expectation(description: "\(text) is stored")
        chats.sendAlbumCaption(to: chat, text: text, messageIdHex: tag, successBlock: { message in
            if let message = message {
                realmManager.update(message, with: { ($0 as AnyObject).setValue(true, forKey: "isCaption") })
            }
            stored = message
            done.fulfill()
        }, failureBlock: { error in
            XCTFail("\(text) was not stored: \(String(describing: error))")
            done.fulfill()
        })
        wait(for: [done], timeout: 5)
        return try XCTUnwrap(stored)
    }

    /// A resend to the person, as their coming online or the delivery watchdog makes one; returns once what it sent has
    /// gone and is written to its rows (on the main queue, after each send).
    private func resend() throws {
        let impl = try XCTUnwrap(self.impl)
        impl.resendUndeliveredMessages(to: try XCTUnwrap(friend))
        impl.sendMessageQueue.waitUntilAllOperationsAreFinished()
        let written = expectation(description: "what went is written to its rows")
        DispatchQueue.main.async {
            written.fulfill()
        }
        wait(for: [written], timeout: 5)
    }

    /// The person's receipt for a text of ours.
    private func markDelivered(_ message: OCTMessageAbstract) throws {
        try XCTUnwrap(realmManager).update(message, with: {
            ($0 as AnyObject).setValue(true, forKeyPath: "messageText.isDelivered")
        })
    }

    /// The msgV3 second a row of a text keeps.
    private func stamp(_ message: OCTMessageAbstract) -> UInt32 {
        return UInt32(message.tssent)
    }

    /// The rows of the chat, of the app's copy of the class (appClass), in the chat's order.
    private func rows() throws -> [OCTMessageAbstract] {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        let messageClass: AnyClass = try XCTUnwrap(self.messageClass)
        let chatOrder = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).chatOrderSortDescriptors(ascending: true)
        let results = realmManager.objects(with: messageClass,
                                           predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
            .sortedResults(using: chatOrder)
        return (0..<results.count).map { unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
    }

    /// A file of khandaq-ios in the checkout the tests were built from.
    private static func source(_ path: String) throws -> String {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .appendingPathComponent(path)
        return try String(contentsOf: url, encoding: .utf8)
    }

    /// The chat as ChatPrivateController lists it: in the chat's order (sortTimestamp, then dateInterval), the
    /// newest first.
    private func shownOrder() throws -> [String] {
        let realmManager = try XCTUnwrap(self.realmManager)
        let chat = try XCTUnwrap(self.chat)
        let messageClass: AnyClass = try XCTUnwrap(self.messageClass)
        let chatOrder = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).chatOrderSortDescriptors(ascending: false)
        let messages = realmManager.objects(with: messageClass,
                                            predicate: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
            .sortedResults(using: chatOrder)
        return (0..<messages.count).map { index -> String in
            let message = messages.object(at: index) as? NSObject
            return message?.value(forKeyPath: "messageText.text") as? String
                ?? message?.value(forKeyPath: "messageFile.fileName") as? String
                ?? "?"
        }
    }
}

/// Counts the asks of the app's OCTRealmManager for a live part of a second (holdsALiveTextInChat:fromSender:
/// writtenInSecond:), each still answered by the store; restore() puts the method back.
private final class LiveRowLookups {
    private typealias Lookup = @convention(c) (AnyObject, Selector, AnyObject, NSString, UInt32) -> Bool
    private typealias CountedLookup = @convention(block) (AnyObject, AnyObject, NSString, UInt32) -> Bool
    private(set) var count = 0
    private let method: Method
    private let original: IMP
    private var counting: IMP?

    init() throws {
        let selector = NSSelectorFromString("holdsALiveTextInChat:fromSender:writtenInSecond:")
        guard let cls = NSClassFromString("OCTRealmManager"), let method = class_getInstanceMethod(cls, selector) else {
            throw NSError(domain: "OwnCaptionOrderTests", code: 2,
                          userInfo: [NSLocalizedDescriptionKey: "no lookup of a live part to count"])
        }
        self.method = method
        original = method_getImplementation(method)
        let answer = unsafeBitCast(original, to: Lookup.self)
        let counted: CountedLookup = { [weak self] store, chat, sender, second in
            self?.count += 1
            return answer(store, selector, chat, sender, second)
        }
        let counting = imp_implementationWithBlock(counted)
        self.counting = counting
        method_setImplementation(method, counting)
    }

    func restore() {
        method_setImplementation(method, original)
        if let counting = counting {
            imp_removeBlock(counting)
            self.counting = nil
        }
    }
}

/// Stands in for OCTTox: every message goes out at once. What went, in order, as "text @msgV3 stamp".
private final class ImmediateTox: NSObject {
    private let lock = NSLock()
    private var went: [String] = []

    var sent: [String] {
        lock.lock()
        defer { lock.unlock() }
        return went
    }

    @objc(sendMessageWithFriendNumber:type:message:msgv3HashHex:msgv3tssec:error:)
    func sendMessage(friendNumber: OCTToxFriendNumber, type: OCTToxMessageType, message: String, msgv3HashHex: String?,
                     msgv3tssec: UInt32, error: NSErrorPointer) -> OCTToxMessageId {
        lock.lock()
        went.append("\(message) @\(msgv3tssec)")
        lock.unlock()
        return 1
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager while it sends a text and stores it, resends what waits and stores
/// a text that came.
private final class SendingDataSource: NSObject {
    let tox = ImmediateTox()
    let files: WaitingFiles
    private let friends: OneFriend
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()
    /// Whether our own node is online: a text goes to toxcore; while it is not, it waits on this device, as one to a
    /// person who is away does (UX-1, NET-01).
    var connected = true

    init(realmManager: OCTRealmManager, friend: OCTFriend, files: WaitingFiles) {
        self.realmManager = realmManager
        friends = OneFriend(friend: friend)
        self.files = files
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return connected
    }

    @objc func managerGetFriends() -> NSObject {
        return friends
    }

    @objc func managerGetFiles() -> NSObject {
        return files
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }
}

/// Stands in for objcTox's friends submanager: a text that comes is from the person of the chat.
private final class OneFriend: NSObject {
    private let friend: OCTFriend

    init(friend: OCTFriend) {
        self.friend = friend
        super.init()
    }

    @objc(ensureFriendForFriendNumber:)
    func ensureFriend(forFriendNumber number: OCTToxFriendNumber) -> OCTFriend? {
        return friend
    }
}

/// Stands in for objcTox's files submanager in a resend, which offers the files that wait before the texts: with
/// `offers`, Tox takes the offer of every file of ours that waits for the person, and the caption that waited for it
/// goes right after, as OCTSubmanagerFilesImpl.retrySendingFile sends it.
private final class WaitingFiles: NSObject {
    var offers = false
    weak var chats: OCTSubmanagerChatsImpl?
    private let realmManager: OCTRealmManager
    private let chatId: String
    private let messageClass: AnyClass

    init(realmManager: OCTRealmManager, chatId: String, messageClass: AnyClass) {
        self.realmManager = realmManager
        self.chatId = chatId
        self.messageClass = messageClass
        super.init()
    }

    @objc func resendPendingOutgoingFilesToAllOnlineFriends() {
        offerWaitingFiles()
    }

    @objc(resendPendingOutgoingFilesToFriend:)
    func resendPendingOutgoingFiles(to friend: OCTFriend) {
        offerWaitingFiles()
    }

    private func offerWaitingFiles() {
        guard offers else {
            return
        }
        // objects(with:predicate:) comes to Swift as an implicitly unwrapped optional.
        guard let ours = realmManager.objects(with: messageClass, predicate: NSPredicate(
            format: "chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil AND messageFile != nil", chatId)) else {
            return
        }
        let waiting = (0..<ours.count)
            .map { unsafeBitCast(ours.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
            .filter { $0.messageFile?.fileType == .waitingConfirmation
                && $0.messageFile?.internalFileNumber == Int32(bitPattern: kOCTToxFileNumberFailure) }
        for file in waiting {
            realmManager.update(file, with: { ($0 as AnyObject).setValue(3, forKeyPath: "messageFile.internalFileNumber") })
            chats?.sendCaption(ofOfferedFile: file)
        }
    }
}
