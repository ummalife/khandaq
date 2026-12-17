// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/**
 KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a person's file that brings no chunk for a while is paused, not
 cancelled. Its part stays, and the next offer of it goes on from there with a seek; it waits for the connection
 meanwhile, and the grace of the link it stalled on does not end it. A pause of the person's or of the friend's is no
 stall. objcTox's own classes, the app's copies, over a stand-in for Tox.
 */
final class StalledDownloadTests: XCTestCase {
    private var folder: URL!
    private var kept: [AnyObject] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("StalledDownloadTests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        kept.removeAll()
        try? FileManager.default.removeItem(at: folder)
        try super.tearDownWithError()
    }

    func testAStalledFileIsPausedKeepsItsPartAndGoesOnFromItWithASeekWhenOfferedAgain() throws {
        let tox = StallTox()
        let result = folder.appendingPathComponent("clip.mp4").path
        let part = folder.appendingPathComponent(".message-1.part").path
        let bytes = Data((0 ..< 3_000).map { UInt8($0 % 251) })

        let stalled = expectation(description: "the file stalls")
        let first = try download(tox, into: result, owner: "message-1", fileNumber: 7, size: 3_000,
                                 failure: { _, _ in stalled.fulfill() })
        first.stallTimeout = 0.3
        first.start()
        first.receiveChunk(bytes.subdata(in: 0 ..< 1_000), position: 0)
        wait(for: [stalled], timeout: 5)

        XCTAssertTrue(first.stalled)
        XCTAssertEqual(tox.events, ["resume 7", "pause 7"], "a stall called the file off")
        XCTAssertEqual(FileManager.default.contents(atPath: part), bytes.subdata(in: 0 ..< 1_000),
                       "the bytes that came are not kept")
        XCTAssertFalse(FileManager.default.fileExists(atPath: result))

        // The next offer of the file, on another number, goes on from its part.
        let whole = expectation(description: "the file is whole")
        let second = try download(tox, into: result, owner: "message-1", fileNumber: 8, size: 3_000,
                                  success: { _ in whole.fulfill() })
        second.resumePosition = 1_000
        second.start()
        XCTAssertEqual(tox.events, ["resume 7", "pause 7", "seek 8 1000", "resume 8"],
                       "it did not seek before the accept")
        second.receiveChunk(bytes.subdata(in: 1_000 ..< 3_000), position: 1_000)
        second.receiveChunk(nil, position: 3_000)
        wait(for: [whole], timeout: 5)

        XCTAssertFalse(second.stalled)
        XCTAssertEqual(FileManager.default.contents(atPath: result), bytes)
        XCTAssertFalse(FileManager.default.fileExists(atPath: part))
    }

    func testAPauseOfThePersonOrTheFriendIsNoStallAndTheClockStartsAgainWhenItEnds() throws {
        let tox = StallTox()
        var failures = 0
        let operation = try download(tox, into: folder.appendingPathComponent("plan.pdf").path, owner: "message-2",
                                     fileNumber: 9, size: 3_000, failure: { _, _ in failures += 1 })
        operation.stallTimeout = 0.3
        operation.start()
        operation.receiveChunk(Data(repeating: 1, count: 500), position: 0)
        operation.held = true

        RunLoop.current.run(until: Date().addingTimeInterval(0.9))
        XCTAssertFalse(operation.isFinished, "a pause was taken for a stall")
        XCTAssertEqual(tox.events, ["resume 9"])
        XCTAssertEqual(failures, 0)

        operation.held = false
        RunLoop.current.run(until: Date().addingTimeInterval(0.15))
        XCTAssertFalse(operation.isFinished, "the clock of the stall did not start again at the end of the pause")
        waitUntil("the silence after the pause is no stall") { failures == 1 }
        XCTAssertTrue(operation.stalled)
        XCTAssertEqual(tox.events, ["resume 9", "pause 9"])
    }

    func testAStalledFileWaitsForTheConnectionWithItsPartAndTheGraceOfThatLinkLeavesIt() throws {
        let bed = try filesBed()
        let message = try bed.store(fileNumber: 7)
        let stored = try XCTUnwrap(message.messageFile?.storedFilePath())
        let part = (stored as NSString).deletingLastPathComponent + "/.\(message.uniqueIdentifier!).part"

        let operation = try download(bed.tox, into: stored, owner: message.uniqueIdentifier, fileNumber: 7, size: 3_000,
                                     failure: bed.files.fileFailureBlock(with: message, userFailureBlock: nil))
        operation.stallTimeout = 0.3
        operation.start()
        operation.receiveChunk(Data(repeating: 4, count: 1_000), position: 0)
        waitUntil("the stalled file does not wait for the connection") {
            message.messageFile?.fileType == .waitingConfirmation
        }

        let file = try XCTUnwrap(message.messageFile)
        XCTAssertEqual(file.pausedBy, .connection)
        XCTAssertEqual(file.internalFileNumber, Int32(bitPattern: kOCTToxFileNumberFailure))
        XCTAssertEqual(file.transferredBytes, 1_000, "its bar does not keep the bytes that came")
        XCTAssertEqual(FileManager.default.contents(atPath: part)?.count, 1_000)

        // The grace of the link it stalled on, once the friend has been quiet for it, leaves it waiting.
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        bed.files.endReofferGrace(publicKey: bed.friend.publicKey, generation: 0)
        XCTAssertEqual(file.fileType, .waitingConfirmation, "the grace of its link ended a file that stalled")
        XCTAssertTrue(FileManager.default.fileExists(atPath: part))

        // The grace of a later link, which its sender had to offer it again in, ends it as any other.
        bed.files.friendLinkGenerations[bed.friend.publicKey] = 1
        bed.files.endReofferGrace(publicKey: bed.friend.publicKey, generation: 1)
        XCTAssertEqual(file.fileType, .canceled)
        XCTAssertFalse(FileManager.default.fileExists(atPath: part))
    }

    func testThePauseOfThePersonAndOfTheFriendHoldTheClockOfTheStall() throws {
        let bed = try filesBed()
        let message = try bed.store(fileNumber: 7)
        let operation = try download(bed.tox, into: try XCTUnwrap(message.messageFile?.storedFilePath()),
                                     owner: message.uniqueIdentifier, fileNumber: 7, size: 3_000,
                                     userInfo: ["kMessageIdentifierKey": message.uniqueIdentifier!])
        // In the queue, held: it never runs.
        bed.files.queue.addOperation(operation)

        try bed.files.pauseFileTransfer(true, message: message)
        XCTAssertTrue(operation.held, "the person's pause is taken for a stall")
        try bed.files.pauseFileTransfer(false, message: message)
        XCTAssertFalse(operation.held)

        bed.files.tox(nil, fileReceive: .pause, friendNumber: bed.friend.friendNumber, fileNumber: 7)
        XCTAssertTrue(operation.held, "the friend's pause is taken for a stall")
        bed.files.tox(nil, fileReceive: .resume, friendNumber: bed.friend.friendNumber, fileNumber: 7)
        XCTAssertFalse(operation.held)
        XCTAssertEqual(bed.tox.events, ["pause 7", "resume 7"])
    }

    // MARK: - Beds

    private func download(_ tox: StallTox, into result: String, owner: String, fileNumber: OCTToxFileNumber,
                          size: OCTToxFileSize, userInfo: [AnyHashable: Any]? = nil,
                          success: OCTFileBaseOperationSuccessBlock? = nil,
                          failure: OCTFileBaseOperationFailureBlock? = nil) throws -> OCTFileDownloadOperation {
        let output = try XCTUnwrap(OCTFilePathOutput(resultFilePath: result, ownerIdentifier: owner))
        // The app's copy of the class, the one objcTox's files manager knows.
        let operationClass = try GroupTestBed.appClass("OCTFileDownloadOperation",
                                                       as: OCTFileDownloadOperation.Type.self)
        let operation = try XCTUnwrap(operationClass.init(tox: unsafeBitCast(tox, to: OCTTox.self), fileOutput: output,
                                                          friendNumber: 5, fileNumber: fileNumber, fileSize: size,
                                                          userInfo: userInfo, progressBlock: nil, etaUpdate: nil,
                                                          successBlock: success, failureBlock: failure))
        kept.append(operation)
        return operation
    }

    /// objcTox's files manager over a profile of its own with Amina, friend 5, online over TCP.
    private func filesBed() throws -> StallBed {
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(
            databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "5A1A", count: 16)
        friend.capabilities2 = ""
        friend.friendNumber = 5
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))

        let tox = StallTox()
        let dataSource = StallDataSource(tox: tox, realmManager: realmManager)
        let made = try GroupTestBed.appClass("OCTSubmanagerFilesImpl", as: NSObject.Type.self).init()
        made.setValue(dataSource, forKey: "dataSource")
        let files = unsafeBitCast(made as AnyObject, to: OCTSubmanagerFilesImpl.self)
        files.queue.isSuspended = true
        files.reofferGraceInterval = 0.2
        kept += [realmManager, dataSource, made, files.queue]
        return StallBed(files: files, tox: tox, friend: friend, chat: chat, realmManager: realmManager,
                        folder: folder.appendingPathComponent("files", isDirectory: true))
    }

    private func waitUntil(_ what: String, within seconds: TimeInterval = 5, _ condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !condition() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
        XCTAssertTrue(condition(), what)
    }
}

private struct StallBed {
    let files: OCTSubmanagerFilesImpl
    let tox: StallTox
    let friend: OCTFriend
    let chat: OCTChat
    let realmManager: OCTRealmManager
    let folder: URL

    /// A file of Amina's of 3,000 bytes on its way here, on `fileNumber`; nothing of it is on disk yet.
    func store(fileNumber: OCTToxFileNumber) throws -> OCTMessageAbstract {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let path = folder.appendingPathComponent("clip-\(fileNumber).mp4").path
        let message = try XCTUnwrap(realmManager.addMessage(withFileNumber: fileNumber, fileType: .loading,
                                                            fileSize: 3_000, fileName: "clip.mp4", filePath: path,
                                                            fileUTI: "public.mpeg-4", chat: chat, sender: friend))
        XCTAssertNotNil(message.uniqueIdentifier)
        return message
    }
}

/// Stands in for OCTTox: the controls and seeks of files it is given, in their order, as "pause 7" or "seek 8 1000".
/// The watchdog of a stall sends its control off the main thread.
private final class StallTox: NSObject {
    private let lock = NSLock()
    private var recorded: [String] = []

    var events: [String] {
        lock.lock()
        defer { lock.unlock() }
        return recorded
    }

    private func record(_ event: String) {
        lock.lock()
        recorded.append(event)
        lock.unlock()
    }

    @objc(fileSendControlForFileNumber:friendNumber:control:error:)
    func fileSendControl(fileNumber: OCTToxFileNumber, friendNumber: OCTToxFriendNumber, control: OCTToxFileControl,
                         error: NSErrorPointer) -> Bool {
        let name = control == .resume ? "resume" : control == .pause ? "pause" : "cancel"
        record("\(name) \(fileNumber)")
        return true
    }

    @objc(fileSeekForFileNumber:friendNumber:position:error:)
    func fileSeek(fileNumber: OCTToxFileNumber, friendNumber: OCTToxFriendNumber, position: OCTToxFileSize,
                  error: NSErrorPointer) -> Bool {
        record("seek \(fileNumber) \(position)")
        return true
    }

    @objc(friendConnectionStatusWithFriendNumber:error:)
    func connection(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> OCTToxConnectionStatus {
        return OCTToxConnectionStatus.TCP
    }
}

/// What OCTSubmanagerFilesImpl asks of OCTManager here.
private final class StallDataSource: NSObject {
    private let tox: StallTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: StallTox, realmManager: OCTRealmManager) {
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
}
