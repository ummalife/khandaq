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
 */
final class OwnCaptionOrderTests: XCTestCase {
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var messageClass: AnyClass?
    private var dataSource: SendingDataSource?
    private var chats: OCTSubmanagerChats?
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
        chat = realmManager.getOrCreateChat(with: friend)
        self.friend = friend
        messageClass = try appClass("OCTMessageAbstract", as: AnyClass.self)
        self.realmManager = realmManager

        let dataSource = SendingDataSource(realmManager: realmManager)
        let chats = try appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        chats.setValue(dataSource, forKey: "dataSource")
        self.dataSource = dataSource
        self.chats = try XCTUnwrap(chats as? OCTSubmanagerChats, "OCTSubmanagerChatsImpl sends no chats")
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

/// Stands in for OCTTox: every message goes out at once.
private final class ImmediateTox: NSObject {
    @objc(sendMessageWithFriendNumber:type:message:msgv3HashHex:msgv3tssec:error:)
    func sendMessage(friendNumber: OCTToxFriendNumber, type: OCTToxMessageType, message: String, msgv3HashHex: String?,
                     msgv3tssec: UInt32, error: NSErrorPointer) -> OCTToxMessageId {
        return 1
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager while it sends a text and stores it.
private final class SendingDataSource: NSObject {
    private let tox = ImmediateTox()
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(realmManager: OCTRealmManager) {
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    /// Our own node is online: the text goes to toxcore (UX-1, NET-01: it waits while it is not).
    @objc func managerIsToxConnected() -> Bool {
        return true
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
