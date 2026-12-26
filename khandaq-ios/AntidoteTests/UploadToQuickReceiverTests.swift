// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import ObjectiveC
import XCTest
@testable import Antidote

/// KHANDAQ (task 26, 08.12.2026): a file of ours offered to a friend who takes it at once, as the desktop does within a
/// few milliseconds. The friend's asks for chunks come on the thread of Tox while the offer still writes its row on the
/// main thread: they used to find no upload operation, objcTox cancelled the file itself, and the id it went with was
/// lost with it (a circle came back as an ordinary video that Send again offered under a new id). The Tox of the test
/// is as strict as toxcore: a chunk must be the next one asked for. Its friend asks for the first chunks from another
/// thread as soon as objcTox first speaks to it after the offer, then for each next one as a chunk arrives, while the
/// earlier ones still go.
final class UploadToQuickReceiverTests: XCTestCase {
    private var directory: URL?
    private var realmManager: OCTRealmManager?
    private var chat: OCTChat?
    private var tox: QuickReceiverTox?
    private var dataSource: QuickReceiverDataSource?
    private var files: OCTSubmanagerFilesImpl?
    /// 200 MiB, from which an earlier Android refuses a file at its offer (docs/LARGE-FILES.md section 8).
    private let theirLimitBytes = Int(kOCTLargeFileEarlierAndroidRefusesFromBytes)

    override func setUp() {
        super.setUp()
        continueAfterFailure = false
    }

    override func tearDown() {
        tox?.endAsks()
        files?.queue.cancelAllOperations()
        files = nil
        dataSource = nil
        tox = nil
        chat = nil
        realmManager = nil
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    func testACircleToAFriendWhoTakesItAtOnceGoesWholeUnderItsTag() throws {
        try makeProfile()
        let tagHex = try circleTag(ms: 3_000, fill: 0x5A)
        let message = try send(name: "circle_5a5a5a5a.mp4", bytes: 3_500, fileIdHex: tagHex)

        let tox = try XCTUnwrap(self.tox)
        try waitUntil("the file is sent") { message.messageFile?.fileType == .ready }
        XCTAssertTrue(tox.askedEarly, "the friend asked before the offer was done, as a quick receiver does")
        XCTAssertEqual(tox.cancels, 0, "nothing of ours called the file off")
        XCTAssertEqual(tox.wrongPositions, [], "no chunk out of its order")
        XCTAssertEqual(tox.sentPositions, [0, 1_000, 2_000, 3_000], "every chunk went, in its order")
        XCTAssertEqual(message.messageFile?.fileIdHex?.lowercased(), tagHex, "the circle keeps its tag")
    }

    func testAPlainFileToAFriendWhoTakesItAtOnceGoesWholeUnderTheIdItWentWith() throws {
        try makeProfile()
        let message = try send(name: "notes.txt", bytes: 2_200, fileIdHex: nil)

        let tox = try XCTUnwrap(self.tox)
        try waitUntil("the file is sent") { message.messageFile?.fileType == .ready }
        XCTAssertTrue(tox.askedEarly)
        XCTAssertEqual(tox.cancels, 0)
        XCTAssertEqual(tox.wrongPositions, [])
        XCTAssertEqual(tox.sentPositions, [0, 1_000, 2_000])
        XCTAssertEqual(message.messageFile?.fileIdHex, tox.offeredIds.first?.hexUpper, "the row knows the id the file went with")
    }

    func testAsksThatKeepComingWhileTheHeldOnesGoAreSentInTheirOrder() throws {
        try makeProfile()
        let tox = try XCTUnwrap(self.tox)
        tox.earlyAsks = 8
        let message = try send(name: "circle_77777777.mp4", bytes: 40_000, fileIdHex: try circleTag(ms: 4_000, fill: 0x77))

        try waitUntil("the file is sent") { message.messageFile?.fileType == .ready }
        XCTAssertEqual(tox.cancels, 0)
        XCTAssertEqual(tox.wrongPositions, [], "toxcore takes only the next chunk asked for")
        XCTAssertEqual(tox.sentPositions, (0 ..< 40).map { OCTToxFileSize($0 * 1_000) })
    }

    func testSendAgainOffersACircleUnderTheTagItFirstWentWith() throws {
        try makeProfile()
        let tagHex = try circleTag(ms: 2_000, fill: 0x3C)
        let tox = try XCTUnwrap(self.tox)
        // The friend asks for the first chunks only, then calls the file off.
        tox.asksAfterEarly = false
        let message = try send(name: "circle_3c3c3c3c.mp4", bytes: 2_500, fileIdHex: tagHex)
        try waitUntil("the asked chunks went") { tox.sentPositions.count == 2 }
        let files = try XCTUnwrap(self.files)
        files.tox(nil, fileReceive: .cancel, friendNumber: QuickReceiverTox.friendNumber, fileNumber: 0)
        try waitUntil("the file stopped") { message.messageFile?.fileType == .canceled }

        files.retrySendingFile(message, failureBlock: nil)

        XCTAssertEqual(tox.offeredIds.count, 2, "Send again made a second offer")
        XCTAssertEqual(tox.offeredIds.last?.hexUpper, tagHex.uppercased(), "Send again offers the circle under its tag")
    }

    func testAFileTheFriendCallsOffBeforeItsUploadIsQueuedIsNeverUploaded() throws {
        try makeProfile()
        let tox = try XCTUnwrap(self.tox)
        tox.cancelsAfterEarlyAsks = true
        let message = try send(name: "circle_11111111.mp4", bytes: 3_000, fileIdHex: try circleTag(ms: 3_000, fill: 0x11))

        try waitUntil("the row says the friend called it off") { message.messageFile?.fileType == .canceled }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertEqual(tox.sentPositions, [], "no chunk of a file called off")
        XCTAssertEqual(try XCTUnwrap(files).queue.operationCount, 0, "no upload queued for it")
        XCTAssertEqual(tox.cancels, 0, "it was the friend's cancel, not ours")
        XCTAssertEqual(message.messageFile?.pausedBy, .userCancel, "as a Cancel of theirs leaves a file of ours")
    }

    // MARK: - An earlier Android's limit (task 14, docs/LARGE-FILES.md section 8)

    /// An earlier Android cancels a file of 200 MiB or more at once, before its upload is even queued: the app is told
    /// their Khandaq's limit, once, with the friend's key.
    func testALargeFileTheFriendCallsOffAtItsOfferSaysTheirLimit() throws {
        try makeProfile()
        let tox = try XCTUnwrap(self.tox)
        tox.earlyAsks = 0
        tox.cancelsAfterEarlyAsks = true
        let notes = try theirLimitNotes()
        let message = try send(name: "course.mp4", bytes: theirLimitBytes, fileIdHex: nil, sparse: true)

        try waitUntil("the row says the friend called it off") { message.messageFile?.fileType == .canceled }
        try waitUntil("their limit is said") { !notes.keys.isEmpty }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertEqual(notes.keys, [QuickReceiverTox.friendKey], "once, for the friend")
        XCTAssertEqual(tox.sentPositions, [], "no chunk of it went")
        XCTAssertEqual(try offersNotTaken().count, 0, "the offer is no longer noted")
        XCTAssertTrue(ToxNotificationBridge.names.contains(.octFileOverTheirLimit),
                      "the app hears it on its own center")
    }

    /// A file every Khandaq takes, called off at once, is the person's own cancel.
    func testASmallerFileTheFriendCallsOffAtItsOfferSaysNothingMore() throws {
        try makeProfile()
        let tox = try XCTUnwrap(self.tox)
        tox.earlyAsks = 0
        tox.cancelsAfterEarlyAsks = true
        let notes = try theirLimitNotes()
        let message = try send(name: "course.mp4", bytes: theirLimitBytes - 1, fileIdHex: nil, sparse: true)

        try waitUntil("the row says the friend called it off") { message.messageFile?.fileType == .canceled }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertEqual(notes.keys, [], "200 MiB less a byte goes to an earlier Android too")
    }

    /// The upload waits for the friend's asks: a cancel within 10 s of the offer, not taken, says their limit.
    func testALargeFileCalledOffWhileItsUploadWaitsSaysTheirLimit() throws {
        try makeProfile()
        try XCTUnwrap(tox).earlyAsks = 0
        let notes = try theirLimitNotes()
        let message = try send(name: "course.mp4", bytes: theirLimitBytes, fileIdHex: nil, sparse: true)
        let files = try XCTUnwrap(self.files)
        try waitUntil("its upload is queued") { files.queue.operationCount == 1 }

        files.tox(nil, fileReceive: .cancel, friendNumber: QuickReceiverTox.friendNumber, fileNumber: 0)
        try waitUntil("their limit is said") { !notes.keys.isEmpty }
        XCTAssertEqual(notes.keys, [QuickReceiverTox.friendKey])
        XCTAssertEqual(message.messageFile?.fileType, .canceled)
    }

    /// A cancel more than 10 s after the offer is the person's own.
    func testALargeFileCalledOffLaterThanTenSecondsAfterItsOfferSaysNothingMore() throws {
        try makeProfile()
        try XCTUnwrap(tox).earlyAsks = 0
        let notes = try theirLimitNotes()
        let message = try send(name: "course.mp4", bytes: theirLimitBytes, fileIdHex: nil, sparse: true)
        let files = try XCTUnwrap(self.files)
        try waitUntil("its upload is queued") { files.queue.operationCount == 1 }
        let offers = try offersNotTaken()
        let key = try XCTUnwrap(offers.allKeys.first as? String)
        let offer = try XCTUnwrap(offers[key] as? [NSNumber])
        offers[key] = [NSNumber(value: offer[0].int64Value - kOCTLargeFileTheirLimitCancelMs - 1), offer[1]]

        files.tox(nil, fileReceive: .cancel, friendNumber: QuickReceiverTox.friendNumber, fileNumber: 0)
        try waitUntil("the row says the friend called it off") { message.messageFile?.fileType == .canceled }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertEqual(notes.keys, [])
    }

    /// A file the friend took (Resume) and then called off is their own cancel, however large and soon.
    func testALargeFileTakenAndThenCalledOffSaysNothingMore() throws {
        try makeProfile()
        try XCTUnwrap(tox).earlyAsks = 0
        let notes = try theirLimitNotes()
        let message = try send(name: "course.mp4", bytes: theirLimitBytes, fileIdHex: nil, sparse: true)
        let files = try XCTUnwrap(self.files)
        try waitUntil("its upload is queued") { files.queue.operationCount == 1 }

        files.tox(nil, fileReceive: .resume, friendNumber: QuickReceiverTox.friendNumber, fileNumber: 0)
        XCTAssertEqual(try offersNotTaken().count, 0, "taken, the offer is no longer noted")
        files.tox(nil, fileReceive: .cancel, friendNumber: QuickReceiverTox.friendNumber, fileNumber: 0)
        try waitUntil("the row says the friend called it off") { message.messageFile?.fileType == .canceled }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        XCTAssertEqual(notes.keys, [])
    }

    func testAnOfferThatGetsNoRowLetsTheAsksGoAndIsCalledOff() throws {
        try makeProfile()
        try giveNoRows()
        let tox = try XCTUnwrap(self.tox)
        var failed: Error?
        let directory = try XCTUnwrap(self.directory)
        let path = directory.appendingPathComponent("notes.txt").path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: Data(count: 2_000)))
        tox.fileSize = 2_000
        try XCTUnwrap(files).sendFile(atPath: path, moveToUploads: false, replyHeader: nil, fileIdHex: nil, to: try XCTUnwrap(chat),
                                      failureBlock: { failed = $0 })

        XCTAssertNotNil(failed, "the offer says it failed")
        XCTAssertEqual(tox.cancels, 1, "the file is called off, as an ask that finds no upload makes it")
        let held = try XCTUnwrap(files).value(forKey: "uploadsBeingQueued") as? NSDictionary
        XCTAssertEqual(held?.count, 0, "no ask of the friend is held any more")
    }

    // MARK: - Helpers

    private func circleTag(ms: Int, fill: UInt8) throws -> String {
        let tag = try XCTUnwrap(VideoMessage.writeTag(durationMs: ms, side: 480, random20: Array(repeating: fill, count: 20)))
        return tag.map { String(format: "%02x", $0) }.joined()
    }

    /// A file of `bytes` offered to friend 5; a `sparse` one takes no room on the disk (a large file never read).
    private func send(name: String, bytes: Int, fileIdHex: String?, sparse: Bool = false) throws -> OCTMessageAbstract {
        let directory = try XCTUnwrap(self.directory)
        let path = directory.appendingPathComponent(name).path
        if sparse {
            XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: nil))
            let handle = try FileHandle(forWritingTo: URL(fileURLWithPath: path))
            try handle.truncate(atOffset: UInt64(bytes))
            try handle.close()
        }
        else {
            let content = Data((0 ..< bytes).map { UInt8($0 % 251) })
            XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: content))
        }
        let files = try XCTUnwrap(self.files)
        try XCTUnwrap(tox).fileSize = OCTToxFileSize(bytes)
        files.sendFile(atPath: path, moveToUploads: false, replyHeader: nil, fileIdHex: fileIdHex, to: try XCTUnwrap(chat),
                       failureBlock: nil)
        let messageClass = try appClass("OCTMessageAbstract", as: AnyClass.self)
        let found = try XCTUnwrap(try XCTUnwrap(realmManager).objects(with: messageClass,
                                                                     predicate: NSPredicate(format: "messageFile.fileName == %@", name)))
        XCTAssertEqual(found.count, 1, "one row for the file")
        return unsafeBitCast(found.object(at: 0) as AnyObject, to: OCTMessageAbstract.self)
    }

    private func waitUntil(_ what: String, within seconds: TimeInterval = 10, _ condition: () -> Bool) throws {
        let bound = Date().addingTimeInterval(seconds)
        while !condition(), Date() < bound {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.02))
        }
        XCTAssertTrue(condition(), "never: \(what)")
    }

    /// What objcTox tells the app of an earlier Android's limit, from now on.
    private func theirLimitNotes() throws -> TheirLimitNotes {
        return TheirLimitNotes(center: try XCTUnwrap(dataSource).managerGetNotificationCenter())
    }

    /// The offers of ours the friend has not taken yet, as objcTox keeps them (offersNotTaken).
    private func offersNotTaken() throws -> NSMutableDictionary {
        return try XCTUnwrap(try XCTUnwrap(files).value(forKey: "offersNotTaken") as? NSMutableDictionary)
    }

    private func makeProfile() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("quick-receiver-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory

        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = QuickReceiverTox.friendKey
        friend.friendNumber = QuickReceiverTox.friendNumber
        friend.capabilities2 = ""
        realmManager.add(friend)
        self.chat = realmManager.getOrCreateChat(with: friend)
        self.realmManager = realmManager

        let files = try appClass("OCTSubmanagerFilesImpl", as: NSObject.Type.self).init()
        let tox = QuickReceiverTox()
        let dataSource = QuickReceiverDataSource(tox: tox, realmManager: realmManager)
        files.setValue(dataSource, forKey: "dataSource")
        // The app's copy of the class, which this bundle's Swift does not take for its own (FileReplyPacketTests).
        let typed = unsafeBitCast(files, to: OCTSubmanagerFilesImpl.self)
        tox.files = typed
        self.tox = tox
        self.dataSource = dataSource
        self.files = typed
    }

    /// The profile's Realm manager makes no row for a file from now on (a write that failed): a subclass of the app's
    /// own, made for the test. The file of ours is dated (docs/LONG-TEXTS.md 4.5), and the method without a date goes
    /// through the one with it.
    private func giveNoRows() throws {
        let realmManager = try XCTUnwrap(self.realmManager)
        let base: AnyClass = try appClass("OCTRealmManager", as: AnyClass.self)
        let name = "QuickReceiverNoRowRealmManager"
        let selector = NSSelectorFromString(
            "addMessageWithFileNumber:fileType:fileSize:fileName:filePath:fileUTI:chat:sender:sentDateInterval:")
        var made: AnyClass? = NSClassFromString(name)
        if made == nil, let pair = objc_allocateClassPair(base, name, 0), let method = class_getInstanceMethod(base, selector) {
            let noRow: @convention(block) (AnyObject, UInt32, Int, Int64, NSString?, NSString?, NSString?, AnyObject?,
                                           AnyObject?, Double) -> AnyObject? = { _, _, _, _, _, _, _, _, _, _ in nil }
            class_addMethod(pair, selector, imp_implementationWithBlock(noRow), method_getTypeEncoding(method))
            objc_registerClassPair(pair)
            made = pair
        }
        object_setClass(realmManager, try XCTUnwrap(made))
    }

    /// objcTox and Realm are linked into this test bundle as well as into the app (OwnCaptionOrderTests).
    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }
}

/// Stands in for OCTTox: friend 5 takes every file of ours at once. As strict as toxcore: a chunk must be the next
/// one asked for. Its asks (1000 bytes each) come on a thread of their own, as those of Tox do: the first ones the
/// first time objcTox speaks to it after the offer, each next one once a chunk arrived, and the ask for the end after
/// the last.
private final class QuickReceiverTox: NSObject {
    static let friendNumber: OCTToxFriendNumber = 5
    static let friendKey = String(repeating: "5A", count: 32)
    static let piece: OCTToxFileSize = 1_000

    weak var files: OCTSubmanagerFilesImpl?
    var fileSize: OCTToxFileSize = 0
    /// How many chunks the friend asks for before objcTox is done with the offer.
    var earlyAsks = 2
    /// The friend asks for more once the first ones came; off, it asks for nothing more.
    var asksAfterEarly = true
    /// Right after its first asks, the friend calls the file off.
    var cancelsAfterEarlyAsks = false
    private let lock = NSLock()
    private let thread = DispatchQueue(label: "khandaq.test.quick-receiver.tox")
    private var asksDue = false
    private var stopped = false
    private var cancelled = false
    private var askedEarlyFlag = false
    private var nextAsk: OCTToxFileSize = 0
    private var expected: OCTToxFileSize = 0
    private var positions: [OCTToxFileSize] = []
    private var wrong: [OCTToxFileSize] = []
    private var cancelCount = 0
    private var offered: [Data] = []

    var askedEarly: Bool { locked { askedEarlyFlag } }
    var cancels: Int { locked { cancelCount } }
    var sentPositions: [OCTToxFileSize] { locked { positions } }
    var wrongPositions: [OCTToxFileSize] { locked { wrong } }
    var offeredIds: [Data] { locked { offered } }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer {
            lock.unlock()
        }
        return body()
    }

    func endAsks() {
        locked {
            stopped = true
        }
        thread.sync {}
    }

    /// The next ask, from where the friend asked last; the end once all was asked. Nil when none is due.
    private func takeAsk() -> (OCTToxFileSize, Int)? {
        return locked {
            guard !stopped, !cancelled else {
                return nil
            }
            if nextAsk < fileSize {
                let length = min(QuickReceiverTox.piece, fileSize - nextAsk)
                defer {
                    nextAsk += length
                }
                return (nextAsk, Int(length))
            }
            if nextAsk == fileSize {
                nextAsk += 1
                return (fileSize, 0)
            }
            return nil
        }
    }

    private func ask(_ position: OCTToxFileSize, _ length: Int) {
        files?.receiveChunkRequest(tox: nil, fileNumber: 0, friendNumber: QuickReceiverTox.friendNumber, position: position,
                                   length: length)
    }

    /// The friend's first asks, on the thread of this Tox, done before the call that let them come returns.
    private func askIfDue() {
        let due: Bool = locked {
            let was = asksDue
            asksDue = false
            if was {
                askedEarlyFlag = true
            }
            return was
        }
        guard due, let files = files else {
            return
        }
        thread.sync {
            for _ in 0 ..< earlyAsks {
                guard let (position, length) = takeAsk(), length > 0 else {
                    break
                }
                ask(position, length)
            }
            if cancelsAfterEarlyAsks {
                locked {
                    stopped = true
                }
                files.tox(nil, fileReceive: .cancel, friendNumber: QuickReceiverTox.friendNumber, fileNumber: 0)
            }
        }
    }

    @objc(fileSendWithFriendNumber:kind:fileSize:fileId:fileName:error:)
    func fileSend(friendNumber: OCTToxFriendNumber, kind: OCTToxFileKind, fileSize: OCTToxFileSize, fileId: Data?, fileName: String?,
                  error: NSErrorPointer) -> OCTToxFileNumber {
        let id = fileId ?? Data((0 ..< 32).map { _ in UInt8.random(in: 0 ... 255) })
        locked {
            offered.append(id)
            asksDue = true
            cancelled = false
            nextAsk = 0
            expected = 0
            positions = []
        }
        return 0
    }

    @objc(fileGetFileIdForFileNumber:friendNumber:error:)
    func fileId(fileNumber: OCTToxFileNumber, friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> Data? {
        askIfDue()
        // A file called off is gone from Tox, and its id with it.
        return locked { cancelled ? nil : offered.last }
    }

    @objc(fileSendControlForFileNumber:friendNumber:control:error:)
    func fileSendControl(fileNumber: OCTToxFileNumber, friendNumber: OCTToxFriendNumber, control: OCTToxFileControl,
                         error: NSErrorPointer) -> Bool {
        if control == .cancel {
            locked {
                cancelCount += 1
                cancelled = true
            }
        }
        return true
    }

    @objc(fileSendChunkForFileNumber:friendNumber:position:data:error:)
    func fileSendChunk(fileNumber: OCTToxFileNumber, friendNumber: OCTToxFriendNumber, position: OCTToxFileSize, data: Data,
                       error: NSErrorPointer) -> Bool {
        let taken: Bool = locked {
            guard !cancelled, position == expected else {
                wrong.append(position)
                return false
            }
            positions.append(position)
            expected += OCTToxFileSize(data.count)
            return true
        }
        guard taken else {
            // As toxcore says TOX_ERR_FILE_SEND_CHUNK_WRONG_POSITION (any code but "send queue full" ends the upload).
            error?.pointee = NSError(domain: "QuickReceiverTox", code: 4_242)
            return false
        }
        if locked({ asksAfterEarly }) {
            // The next ask comes on the thread of Tox, while objcTox may still send the chunks asked before.
            thread.async { [weak self] in
                guard let self = self, let (next, length) = self.takeAsk() else {
                    return
                }
                self.ask(next, length)
            }
        }
        return true
    }

    @objc(publicKeyFromFriendNumber:error:)
    func publicKey(fromFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        askIfDue()
        return friendNumber == QuickReceiverTox.friendNumber ? QuickReceiverTox.friendKey : nil
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        askIfDue()
        return true
    }
}

/// The friends' keys of kOCTFileOverTheirLimitNotification, in the order it came, while it lives.
private final class TheirLimitNotes {
    private(set) var keys: [String] = []
    private let center: NotificationCenter
    private var token: NSObjectProtocol?

    init(center: NotificationCenter) {
        self.center = center
        token = center.addObserver(forName: .octFileOverTheirLimit, object: nil, queue: nil) { [weak self] note in
            self?.keys.append(note.userInfo?[kOCTFileOverTheirLimitPublicKeyKey] as? String ?? "")
        }
    }

    deinit {
        if let token = token {
            center.removeObserver(token)
        }
    }
}

/// What OCTSubmanagerFilesImpl asks of OCTManager while it offers a file.
private final class QuickReceiverDataSource: NSObject {
    private let tox: QuickReceiverTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: QuickReceiverTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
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

private extension Data {
    var hexUpper: String {
        return map { String(format: "%02X", $0) }.joined()
    }
}
