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

// MARK: - MSG-47: a text of the person on a link that stood, or that quotes what stands after its second

/**
 KHANDAQ (MSG-47, version 11 of docs/MESSAGE-TIME-AND-EDITS.md 2.4 and 2.4.3): a tester whose clock ran about a minute
 behind ours wrote on a link that had stood for minutes. Each text of theirs came more than 2 s after the second its
 trailer says, so it stood at that second, over the texts of ours written before it, a reply over the message it
 answers, and was dated a minute back. A text that comes while the link to its person has stood for 60 s came live
 whatever second it says, and so does one that quotes a message standing after that second (rule 5): it stands where
 it came. A text that stands where it came is dated by its second, never more than 2 s before it came (rule 2), and
 the head of a reply to a text of the person carries that second.

 The `place` cases of tools/message-time-edit, which every client reads, against objcTox's rule and the moments the
 screens show, on a row as the store writes it. Then objcTox's chats submanager with a profile of the test's own and a
 stand-in for Tox: the link as the loop of Tox keeps it (OCTFriendKeepalive), and the message a reply quotes as the
 app finds it among the latest rows of the chat.
 */
final class PersonTextPlaceTests: XCTestCase {
    private static let ownKey = "0E5F1C2B3A4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7"
    private static let personKey = "5D3A4C619E0A6B2D7C4E8F101F0B8E2C5D3A4C619E0A6B2D7C4E8F101F0B8E2C"
    private static let friendNumber: OCTToxFriendNumber = 5
    private static let own = ChatReplyController.OwnAuthor(name: "Tester", publicKey: ownKey)
    /// The rule with the link and the quote (version 11); a core before it has the rule without them alone.
    private static let ruleWithTheLink = NSSelectorFromString(
        "sortTimestampOfTextWrittenInSecond:arrivedAt:afterALiveRow:linkStoodMs:quotedPlace:")

    private var beds: [PersonTextBed] = []

    override func tearDown() {
        let directories = beds.map { $0.directory }
        autoreleasepool {
            beds = []
        }
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        super.tearDown()
    }

    // MARK: - The cases every client reads

    /// Every `place` case on a row as the store writes it: where it stands; the moment the bubble, the row of the list,
    /// the history of an edit and objcTox date it by (Attachments and the search by the bubble's); the time the head of
    /// a reply to it carries.
    func testEveryPlaceCaseStandsDatesAndNamesATextOfThePersonAlike() throws {
        let cases = try XCTUnwrap((try Self.vectors()["cases"] as? [String: Any])?["place"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 8)
        for item in cases {
            let name = item["name"] as? String ?? ""
            let facts = try XCTUnwrap(item["facts"] as? [String: Any], name)
            let expect = try XCTUnwrap(item["expect"] as? [String: Any], name)
            let second = UInt32(Self.ms(facts["sentMs"]) / 1000)
            let arrival = TimeInterval(Self.ms(facts["arrivedMs"])) / 1000
            let quotedMs = Self.ms(facts["quotedMs"])
            let quoted: (() -> TimeInterval)? = quotedMs > 0 ? { TimeInterval(quotedMs) / 1000 } : nil
            let place = try Self.place(second: second, arrival: arrival, linkMs: Self.ms(facts["linkMs"]),
                                       quoted: quoted)
            let came = expect["stands"] as? String == "came"
            XCTAssertEqual(place, came ? arrival : TimeInterval(second), accuracy: 0.0001, "\(name): where it stands")

            let row = try Self.personRow(second: second, arrival: arrival, place: place)
            let shown = TimeInterval(Self.ms(expect["shownMs"])) / 1000
            XCTAssertEqual(row.shownDateInterval(), shown, accuracy: 0.0005, "\(name): objcTox's moment")
            XCTAssertEqual(row.shownDate().timeIntervalSince1970, shown, accuracy: 0.0005, "\(name): the bubble")
            XCTAssertEqual(try Self.listDate(of: row), shown, accuracy: 0.0005, "\(name): the row of the list")
            XCTAssertEqual(row.wordsDateInterval(), shown, accuracy: 0.0005, "\(name): the history of an edit")
            let head = try XCTUnwrap(ChatReplyController.replyMeta(for: row, own: Self.own, friend: { _ in nil }), name)
            XCTAssertEqual(Double(head.sortTimestampMs), Double(Self.ms(expect["headMs"])), accuracy: 1,
                           "\(name): the head of a reply to it")
        }
    }

    /// Rule 1 by its numbers: the window of a second, and a link that stood 60 000 ms, of which 59 999 are not enough.
    func testALinkThatStoodAMinuteCarriesATextLiveAndOneThatStoodLessDoesNot() throws {
        let numbers = try XCTUnwrap(try Self.vectors()["place"] as? [String: Any])
        let windowMs = Self.ms(numbers["windowMs"])
        let linkMs = Self.ms(numbers["linkMs"])
        XCTAssertEqual([windowMs, linkMs], [2_000, 60_000])
        let second: UInt32 = 1_797_260_400
        let start = TimeInterval(second)
        let window = TimeInterval(windowMs) / 1000
        XCTAssertEqual(try Self.place(second: second, arrival: start + window, linkMs: 0, quoted: nil), start + window,
                       "at the end of its window")
        XCTAssertEqual(try Self.place(second: second, arrival: start + window + 0.01, linkMs: 0, quoted: nil), start,
                       "just past its window, the link not known")
        XCTAssertEqual(try Self.place(second: second, arrival: start + 61.4, linkMs: linkMs - 1, quoted: nil), start,
                       "on a link that stood a millisecond less than a minute")
        XCTAssertEqual(try Self.place(second: second, arrival: start + 61.4, linkMs: linkMs, quoted: nil), start + 61.4,
                       "on a link that stood a minute")
    }

    /// Rule 5 by its numbers: a text that would come late comes live when the message it quotes stands after the start
    /// of its second, a millisecond after it too, and not at it. Where that message stands is asked of such a text
    /// alone, once, and never of one that came live in its window or on a link that stood.
    func testAQuotedMessageAfterItsSecondCarriesATextLiveAndIsAskedOfALateTextAlone() throws {
        let second: UInt32 = 1_797_260_400
        let start = TimeInterval(second)
        let late = start + 62
        var asked = 0
        let standingAt = { (place: TimeInterval) -> () -> TimeInterval in
            return {
                asked += 1
                return place
            }
        }
        XCTAssertEqual(try Self.place(second: second, arrival: late, linkMs: 10_000, quoted: standingAt(start)), start,
                       "quoting a message that stands at its second")
        XCTAssertEqual(asked, 1, "where the quoted message stands was not asked of a late text once")
        XCTAssertEqual(try Self.place(second: second, arrival: late, linkMs: 10_000, quoted: standingAt(start + 0.001)),
                       late, "quoting a message that stands a millisecond after its second")
        asked = 0
        _ = try Self.place(second: second, arrival: start + 0.7, linkMs: 0, quoted: standingAt(start + 30))
        _ = try Self.place(second: second, arrival: late, linkMs: 60_000, quoted: standingAt(start + 30))
        XCTAssertEqual(asked, 0, "where the quoted message stands was asked of a text that came live")
    }

    /// What version 11 leaves as it was: a text of a group that came live, saying it was written three minutes before
    /// (MSG-35), is dated when it was written; the head of a reply to a text of ours carries when we sent it, to the
    /// millisecond.
    func testATextOfAGroupAndATextOfOursAreDatedAndNamedAsBefore() throws {
        let arrival: TimeInterval = 1_797_260_400.25
        let written: UInt32 = 1_797_260_220
        let group = try Self.personRow(second: written, arrival: arrival, place: arrival)
        group.senderUniqueIdentifier = nil
        group.groupSenderPeerId = 7
        XCTAssertFalse(group.isOutgoing())
        XCTAssertEqual(group.shownDateInterval(), TimeInterval(written), accuracy: 0.0005)
        XCTAssertEqual(group.shownDate().timeIntervalSince1970, TimeInterval(written), accuracy: 0.0005)

        let ours = try Self.personRow(second: 1_797_260_400, arrival: arrival, place: arrival)
        ours.senderUniqueIdentifier = nil
        XCTAssertTrue(ours.isOutgoing())
        let head = try XCTUnwrap(ChatReplyController.replyMeta(for: ours, own: Self.own, friend: { _ in nil }))
        XCTAssertEqual(head.sortTimestampMs, 1_797_260_400_250)
    }

    // MARK: - The chats submanager of objcTox

    /// The report: a text of the person from a clock a minute behind, on a link that has stood for 5 min, stands where
    /// it came, under the text of ours written 30 s before it, and is dated 2 s before it came.
    func testATextFromAClockBehindOnALinkThatStoodStandsWhereItCame() throws {
        let bed = try makeBed()
        let now = Date().timeIntervalSince1970
        try bed.storeOurText("Shall we meet at four?", sentAt: now - 30)
        bed.linkUp(msAgo: 300_000)
        let text = try bed.receive("Yes, at four", writtenIn: UInt32((now - 61).rounded(.down)))

        XCTAssertEqual(text.sortTimestamp, text.dateInterval, accuracy: 0.0001, "it does not stand where it came")
        XCTAssertEqual(try bed.shownWords(), ["Yes, at four", "Shall we meet at four?"])
        XCTAssertEqual(text.shownDate().timeIntervalSince1970, text.dateInterval - 2, accuracy: 0.0005,
                       "it is not dated 2 s before it came")
    }

    /// Rule 5: a reply from a clock a minute behind, 10 s after the link came up, to a text of ours that stands 30 s
    /// before it came. The app finds the message as the quote over the reply finds it, by its words and its author,
    /// though the head dates it a minute and a half away; the reply stands under it.
    func testAReplyToAMessageAfterItsSecondStandsUnderIt() throws {
        let bed = try makeBed()
        let now = Date().timeIntervalSince1970
        try bed.storeOurText("Shall we meet at four?", sentAt: now - 30)
        bed.linkUp(msAgo: 10_000)
        let reply = try bed.receive(Self.reply(to: "Shall we meet at four?", datedMs: Int64((now - 90) * 1000),
                                               words: "Yes, at four"),
                                    writtenIn: UInt32((now - 60).rounded(.down)))

        XCTAssertEqual(reply.sortTimestamp, reply.dateInterval, accuracy: 0.0001,
                       "the reply does not stand where it came")
        XCTAssertEqual(try bed.shownWords(), ["Yes, at four", "Shall we meet at four?"])
    }

    /// The latest rows of the chat are read for a text that would come late and opens with a head, and for it alone:
    /// one that came live in its window or on a link that stood asks nothing, a late one without a head asks for the
    /// time its head names and reads no row.
    func testOnlyALateTextThatOpensWithAHeadReadsTheLatestRows() throws {
        let bed = try makeBed()
        let counting = try CountingFinder(place: try Self.placeClass())
        defer {
            counting.restore()
        }
        let now = Date().timeIntervalSince1970
        try bed.storeOurText("Shall we meet at four?", sentAt: now - 30)
        let replying = { (words: String) -> String in
            return Self.reply(to: "Shall we meet at four?", datedMs: Int64((now - 90) * 1000), words: words)
        }

        try bed.receive(replying("Live"), writtenIn: UInt32(now.rounded(.down)))
        XCTAssertEqual([counting.heads, counting.reads], [0, 0], "a text that came live in its window asked")
        let late = UInt32((now - 600).rounded(.down))
        try bed.receive("Late", writtenIn: late)
        XCTAssertEqual([counting.heads, counting.reads], [1, 0], "a late text without a head")
        try bed.receive(replying("A late reply"), writtenIn: late + 1)
        XCTAssertEqual([counting.heads, counting.reads], [2, 1], "a late text with a head")
        bed.linkUp(msAgo: 300_000)
        try bed.receive(replying("A reply on the link"), writtenIn: late + 2)
        XCTAssertEqual([counting.heads, counting.reads], [2, 1], "a text on a link that stood asked")
    }

    /// The app gives objcTox its finder of the message a text quotes at launch, after the rules of the chat of a group
    /// and before a window or a profile.
    func testTheAppGivesItsFinderOfQuotesAtLaunch() throws {
        let finder = (try Self.placeClass() as AnyObject).perform(NSSelectorFromString("quoteFinder"))
        XCTAssertNotNil(finder?.takeUnretainedValue(), "objcTox has no finder of the message a text quotes")
        let app = try Self.source("Antidote/AppDelegate.swift")
        let launch = try XCTUnwrap(app.components(separatedBy: "didFinishLaunchingWithOptions launchOptions:")
            .dropFirst().first)
        let marks = ["ForumTopicPlacer.install()", "PersonTextQuoteFinder.install()",
                     "pendingLaunchOptions = launchOptions"]
        let found = marks.compactMap { launch.range(of: $0)?.lowerBound }
        XCTAssertEqual(found.count, marks.count, "not all of \(marks) at launch")
        XCTAssertEqual(found, found.sorted(), "\(marks) not in this order")
    }

    // MARK: - Helpers

    private func makeBed() throws -> PersonTextBed {
        let bed = try PersonTextBed(ownKey: Self.ownKey, personKey: Self.personKey, friendNumber: Self.friendNumber)
        beds.append(bed)
        return bed
    }

    private static func vectors() throws -> [String: Any] {
        return try AppearanceCascadeTests.json("tools/message-time-edit/time_edit_vectors.json")
    }

    private static func ms(_ value: Any?) -> Int64 {
        return (value as? NSNumber)?.int64Value ?? 0
    }

    /// Where the store puts a text of the person written in `second` that came at `arrival`, with no text of theirs of
    /// that second standing where it came before it: by objcTox's rule with how long the link had stood and where the
    /// message it quotes stands (version 11), or by the rule of a core before it, which knows neither.
    private static func place(second: UInt32, arrival: TimeInterval, linkMs: Int64,
                              quoted: (() -> TimeInterval)?) throws -> TimeInterval {
        let manager = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        guard class_getClassMethod(manager, ruleWithTheLink) != nil else {
            return manager.sortTimestamp(ofTextWrittenInSecond: second, arrivedAt: arrival, afterALiveRow: false)
        }
        return manager.sortTimestamp(ofTextWrittenInSecond: second, arrivedAt: arrival, afterALiveRow: false,
                                     linkStoodMs: linkMs, quotedPlace: quoted)
    }

    /// A text of the person as the store writes it: written in `second` (0: no trailer), come at `arrival`, standing at
    /// `place`; of the app's copy of the classes.
    private static func personRow(second: UInt32, arrival: TimeInterval,
                                  place: TimeInterval) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "Shall we meet at four?"
        let row = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        row.senderUniqueIdentifier = "the-person"
        row.chatUniqueIdentifier = "the-chat-with-them"
        row.tssent = TimeInterval(second)
        row.dateInterval = arrival
        row.sortTimestamp = place
        row.messageText = text
        return row
    }

    /// The moment the row of the list of chats says of a chat whose last message is `row` (AirListDataSource).
    private static func listDate(of row: OCTMessageAbstract) throws -> TimeInterval {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.lastMessage = row
        chat.lastActivityDateInterval = row.dateInterval
        return try XCTUnwrap(AirListDataSource.shownDate(of: chat)).timeIntervalSince1970
    }

    /// A reply of the person to a text of ours, as their client writes its head: the tail of our key, the moment their
    /// device dates the text by, its words; then the words of the reply.
    private static func reply(to quoted: String, datedMs: Int64, words: String) -> String {
        var head = MessageReplyHelper.ReplyMeta()
        head.localMessageId = 41
        head.senderPubkeyTail = MessageReplyHelper.pubkeyTail(ownKey)
        head.sortTimestampMs = datedMs
        head.senderName = "Tester"
        head.previewText = quoted
        return MessageReplyHelper.encode(head, bodyText: words)
    }

    /// objcTox's place of a text of the person (OCTPersonTextPlace), the app's copy; a core before version 11 has none.
    private static func placeClass() throws -> AnyClass {
        return try XCTUnwrap(NSClassFromString("OCTPersonTextPlace"), "objcTox has no place of a text of the person")
    }

    /// A file of khandaq-ios in the checkout the tests were built from.
    private static func source(_ path: String) throws -> String {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .appendingPathComponent(path)
        return try String(contentsOf: url, encoding: .utf8)
    }
}

/// A chat with the person in a profile of the test's own, and objcTox's chats submanager, which stores what they send
/// as Tox hands it on, with a stand-in for Tox.
private final class PersonTextBed {
    let directory: URL
    private let realmManager: OCTRealmManager
    private let chat: OCTChat
    private let friendNumber: OCTToxFriendNumber
    private let tox: PlaceTox
    private let dataSource: PlaceDataSource
    private let impl: OCTSubmanagerChatsImpl
    private let keepaliveClass: OCTFriendKeepalive.Type
    private let messageClass: AnyClass

    init(ownKey: String, personKey: String, friendNumber: OCTToxFriendNumber) throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("person-text-place-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("chat.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Tester"
        friend.publicKey = personKey
        friend.friendNumber = friendNumber
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let keepaliveClass = try GroupTestBed.appClass("OCTFriendKeepalive", as: OCTFriendKeepalive.Type.self)
        let tox = PlaceTox(keepalive: keepaliveClass.init(), publicKey: ownKey)
        let dataSource = PlaceDataSource(tox: tox, realmManager: realmManager, friend: friend)
        let impl = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: OCTSubmanagerChatsImpl.Type.self).init()
        // The data source is weak: the bed keeps it.
        impl.setValue(dataSource, forKey: "dataSource")
        let messageClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTMessageAbstract"))
        self.realmManager = realmManager
        self.chat = chat
        self.friendNumber = friendNumber
        self.tox = tox
        self.dataSource = dataSource
        self.impl = impl
        self.keepaliveClass = keepaliveClass
        self.messageClass = messageClass
    }

    /// The link to the person came up `msAgo` ms ago, as the loop of Tox sees it: OCTTox tells the keepalive the status
    /// of their connection.
    func linkUp(msAgo: Int64) {
        let now = keepaliveClass.nowMs()
        tox.keepalive.friendNumber(UInt32(friendNumber), linkUp: false, atMs: now)
        tox.keepalive.friendNumber(UInt32(friendNumber), linkUp: true, atMs: now - msAgo)
    }

    /// A text of the person that comes now, saying it was written in `second`, as Tox hands it on: the row of it.
    @discardableResult
    func receive(_ text: String, writtenIn second: UInt32) throws -> OCTMessageAbstract {
        impl.tox(nil, friendMessage: text, type: .normal, friendNumber: friendNumber, msgv3HashHex: nil,
                 sendTimestamp: second)
        return try XCTUnwrap(try shownRows().first(where: { $0.messageText?.text == text }), "no row of \(text)")
    }

    /// A text of ours as OCTSubmanagerChatsImpl stores one it sent at `moment`.
    @discardableResult
    func storeOurText(_ text: String, sentAt moment: TimeInterval) throws -> OCTMessageAbstract {
        return try XCTUnwrap(realmManager.addMessage(withText: text, type: .normal, chat: chat, sender: nil,
                                                     messageId: 1, msgv3HashHex: nil, sentPush: false,
                                                     tssent: UInt32(moment.rounded(.down)), tsrcvd: 0,
                                                     sentDateInterval: moment))
    }

    /// The rows of the chat in the order the chat shows them, the newest first.
    func shownRows() throws -> [OCTMessageAbstract] {
        let order = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
            .chatOrderSortDescriptors(ascending: false)
        let results = realmManager.objects(with: messageClass, predicate: ofTheChat()).sortedResults(using: order)
        return (0..<results.count).map {
            unsafeBitCast(results.object(at: $0) as AnyObject, to: OCTMessageAbstract.self)
        }
    }

    /// The words of the rows as the chat shows them, the newest first: a reply by its own words.
    func shownWords() throws -> [String] {
        return try shownRows().map { MessageReplyHelper.parse($0.messageText?.text).bodyText }
    }

    private func ofTheChat() -> NSPredicate {
        return NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier)
    }
}

/// Stands in for OCTTox as a text of the person comes: the link to them as the loop of Tox keeps it (the app's
/// OCTFriendKeepalive), and our own key.
private final class PlaceTox: NSObject {
    @objc let keepalive: OCTFriendKeepalive
    @objc let publicKey: String

    init(keepalive: OCTFriendKeepalive, publicKey: String) {
        self.keepalive = keepalive
        self.publicKey = publicKey
        super.init()
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager as it stores a text that came.
private final class PlaceDataSource: NSObject {
    private let tox: PlaceTox
    private let friends: OneFriend
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: PlaceTox, realmManager: OCTRealmManager, friend: OCTFriend) {
        self.tox = tox
        self.realmManager = realmManager
        friends = OneFriend(friend: friend)
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return true
    }

    @objc func managerGetFriends() -> NSObject {
        return friends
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

/// Stands in for the finder of quotes the app gave objcTox (OCTPersonTextPlace quoteFinder) until restore(), and
/// counts what objcTox asks of it: the time a head names, and the message among the latest rows of the chat, which it
/// reads for it. The finder it stands in for answers both.
private final class CountingFinder: NSObject {
    private typealias HeadTime = @convention(c) (AnyObject, Selector, NSString?) -> Int64
    private typealias Quoted = @convention(c) (AnyObject, Selector, NSString, NSString?, NSString?, NSArray)
        -> AnyObject?
    private static let headTime = NSSelectorFromString("quotedTimeMsOfText:")
    private static let quoted = NSSelectorFromString("messageQuotedByText:ownPublicKey:personPublicKey:among:")
    private let place: AnyObject
    private let finder: NSObject
    private let headTimeOfFinder: HeadTime
    private let quotedOfFinder: Quoted
    private(set) var heads = 0
    private(set) var reads = 0

    init(place: AnyClass) throws {
        let place = place as AnyObject
        guard let finder = place.perform(NSSelectorFromString("quoteFinder"))?.takeUnretainedValue() as? NSObject,
              let headTime = class_getInstanceMethod(type(of: finder), Self.headTime),
              let quoted = class_getInstanceMethod(type(of: finder), Self.quoted) else {
            throw NSError(domain: "PersonTextPlaceTests", code: 1,
                          userInfo: [NSLocalizedDescriptionKey: "objcTox has no finder of quotes to count"])
        }
        self.place = place
        self.finder = finder
        headTimeOfFinder = unsafeBitCast(method_getImplementation(headTime), to: HeadTime.self)
        quotedOfFinder = unsafeBitCast(method_getImplementation(quoted), to: Quoted.self)
        super.init()
        _ = place.perform(NSSelectorFromString("setQuoteFinder:"), with: self)
    }

    func restore() {
        _ = place.perform(NSSelectorFromString("setQuoteFinder:"), with: finder)
    }

    @objc(quotedTimeMsOfText:)
    func quotedTimeMs(ofText text: NSString?) -> Int64 {
        heads += 1
        return headTimeOfFinder(finder, Self.headTime, text)
    }

    @objc(messageQuotedByText:ownPublicKey:personPublicKey:among:)
    func message(quotedByText text: NSString, ownPublicKey: NSString?, personPublicKey: NSString?,
                 among rows: NSArray) -> AnyObject? {
        reads += 1
        return quotedOfFinder(finder, Self.quoted, text, ownPublicKey, personPublicKey, rows)
    }
}
