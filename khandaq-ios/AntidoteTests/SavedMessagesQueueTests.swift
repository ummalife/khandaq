// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 4): what goes into Saved Messages goes in its order, a copy
/// never on the main thread, each whole or not at all; a slow send and failed copies say so.
final class SavedMessagesQueueTests: XCTestCase {
    private var folder: URL!
    private var saved: URL!

    override func setUpWithError() throws {
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("saved-queue-\(UUID().uuidString)")
        saved = folder.appendingPathComponent("KhandaqSaved", isDirectory: true)
        try FileManager.default.createDirectory(at: saved, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: folder)
    }

    private func file(_ name: String, _ text: String) throws -> String {
        let url = folder.appendingPathComponent(name)
        try Data(text.utf8).write(to: url)
        return url.path
    }

    private func contents(_ path: String?) -> String? {
        return path.flatMap { FileManager.default.contents(atPath: $0) }.map { String(decoding: $0, as: UTF8.self) }
    }

    /// The parts left in the folder of Saved files.
    private func parts() -> [String] {
        let names = (try? FileManager.default.contentsOfDirectory(atPath: saved.path)) ?? []
        return names.filter { $0.hasSuffix(".part") }
    }

    func testStepsGoInTheirOrderTheirCopiesOffTheMainThreadTheirMessagesOnIt() throws {
        let first = try file("first.txt", "one")
        let second = try file("second.txt", "two")
        var copiedOnMain: [Bool] = []
        let queue = SavedMessagesQueue(directory: { [saved] in saved }, copy: { source, name, directory in
            copiedOnMain.append(Thread.isMainThread)
            return SavedMessagesQueue.copyWhole(source, fileName: name, into: directory)
        })
        var written: [String] = []
        var writtenOnMain: [Bool] = []
        let ended = expectation(description: "the send ended")
        queue.run([
            .file(.path(first, move: false), named: "first.txt") { path in
                written.append(self.contents(path) ?? "-")
                writtenOnMain.append(Thread.isMainThread)
            },
            .text {
                written.append("caption")
                writtenOnMain.append(Thread.isMainThread)
            },
            .file(.data(Data("three".utf8)), named: "third.txt") { path in
                written.append(self.contents(path) ?? "-")
                writtenOnMain.append(Thread.isMainThread)
            },
            .file(.path(second, move: true), named: "second.txt") { path in
                written.append(self.contents(path) ?? "-")
                writtenOnMain.append(Thread.isMainThread)
            },
        ], done: { files, failed in
            XCTAssertEqual(files, 3)
            XCTAssertEqual(failed, 0)
            ended.fulfill()
        })
        // Nothing of it was written as it was handed over.
        XCTAssertTrue(written.isEmpty)
        wait(for: [ended], timeout: 10)

        XCTAssertEqual(written, ["one", "caption", "three", "two"])
        XCTAssertEqual(writtenOnMain, [true, true, true, true])
        XCTAssertEqual(copiedOnMain, [false, false, false])
        // A file copied stays; one ours to give away was moved.
        XCTAssertTrue(FileManager.default.fileExists(atPath: first))
        XCTAssertFalse(FileManager.default.fileExists(atPath: second))
        XCTAssertTrue(parts().isEmpty)
    }

    func testACopyThatFailsIsCountedAndLeavesNothing() {
        let queue = SavedMessagesQueue(directory: { [saved] in saved })
        var paths: [String?] = []
        let ended = expectation(description: "the send ended")
        queue.run([
            .file(.path(folder.appendingPathComponent("gone.mp4").path, move: false), named: "gone.mp4") { path in
                paths.append(path)
            },
            .file(.data(Data("kept".utf8)), named: "kept.txt") { path in
                paths.append(path)
            },
        ], done: { files, failed in
            XCTAssertEqual(files, 2)
            XCTAssertEqual(failed, 1)
            ended.fulfill()
        })
        wait(for: [ended], timeout: 10)
        // Read only as far as it holds: a test never stops the app it runs in.
        XCTAssertEqual(paths.count, 2)
        if paths.count == 2 {
            XCTAssertNil(paths[0])
            XCTAssertNotNil(paths[1])
        }
        XCTAssertTrue(parts().isEmpty)
        XCTAssertEqual(SavedMessagesQueue.failedText(failed: 1, of: 2), "Could not save 1 of 2 files to Saved Messages")
    }

    func testASendStillCopyingAfterItsTimeSaysSoOnceAndAQuickOneNever() {
        let slowQueue = SavedMessagesQueue(directory: { [saved] in saved }, slowAfter: 0.05, copy: { source, name, directory in
            Thread.sleep(forTimeInterval: 0.3)
            return SavedMessagesQueue.copyWhole(source, fileName: name, into: directory)
        })
        var told = 0
        let slowEnded = expectation(description: "the slow send ended")
        slowQueue.run([.file(.data(Data("slow".utf8)), named: "slow.txt") { _ in }],
                      slow: { told += 1 },
                      done: { _, _ in slowEnded.fulfill() })
        wait(for: [slowEnded], timeout: 10)
        XCTAssertEqual(told, 1)

        let quickQueue = SavedMessagesQueue(directory: { [saved] in saved }, slowAfter: 0.5)
        var quickTold = 0
        let quickEnded = expectation(description: "the quick send ended")
        quickQueue.run([.file(.data(Data("quick".utf8)), named: "quick.txt") { _ in }],
                       slow: { quickTold += 1 },
                       done: { _, _ in quickEnded.fulfill() })
        wait(for: [quickEnded], timeout: 10)
        // Past the time it would have said it: it ended before.
        let later = expectation(description: "past the time")
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.7) { later.fulfill() }
        wait(for: [later], timeout: 10)
        XCTAssertEqual(quickTold, 0)
    }

    func testAFileSharedByItsURLIsReadAsAStreamWholeOrNotAtAll() throws {
        let source = URL(fileURLWithPath: try file("shared.bin", String(repeating: "x", count: 3 * 1_048_576 + 17)))
        let destination = folder.appendingPathComponent("inbox.bin")
        XCTAssertTrue(ShareInboxStorage.copyStream(from: source, to: destination))
        XCTAssertEqual(FileManager.default.contents(atPath: destination.path),
                       FileManager.default.contents(atPath: source.path))

        let missing = folder.appendingPathComponent("missing.bin")
        let nowhere = folder.appendingPathComponent("nowhere.bin")
        XCTAssertFalse(ShareInboxStorage.copyStream(from: missing, to: nowhere))
        XCTAssertFalse(FileManager.default.fileExists(atPath: nowhere.path))
        let left = (try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? []
        XCTAssertTrue(left.filter { $0.hasSuffix(".part") }.isEmpty)
    }

    /// KHANDAQ (task 14, docs/LARGE-FILES.md section 2): the copies of a send are counted together in their order: one
    /// that finds no room for itself after those before it is refused with the room it needs; a file moved into place
    /// and a caption take none.
    func testACopyWithoutRoomIsRefusedAtOnceWithTheRoomItNeeds() throws {
        let copied = try file("first.txt", String(repeating: "a", count: 1_000))
        let moved = try file("moved.txt", String(repeating: "m", count: 5_000))
        let steps: [SavedMessagesQueue.Step] = [
            .file(.path(copied, move: false), named: "first.txt") { _ in },
            .file(.path(moved, move: true), named: "moved.txt") { _ in },
            .file(.data(Data(count: 1_000)), named: "second.jpg") { _ in },
            .text {},
        ]
        // Room for 1,000 bytes and the margin of 100 MB, not for 2,000.
        let free = LargeFileRules.freeSpaceNeeded(1_000) + 500
        let roomy = SavedMessagesQueue.withRoom(steps, freeBytes: free)
        XCTAssertEqual(roomy.kept.map { $0.fileName }, ["first.txt", "moved.txt", ""])
        let words = try XCTUnwrap(AirFileLimits.noRoomText(name: "second.jpg", sizeBytes: 2_000, freeBytes: free))
        XCTAssertEqual(roomy.refused, [words])

        let room = SavedMessagesQueue.withRoom(steps, freeBytes: LargeFileRules.freeSpaceNeeded(2_000))
        XCTAssertEqual(room.kept.count, 4)
        XCTAssertEqual(room.refused, [])
        XCTAssertEqual(SavedMessagesQueue.withRoom(steps, freeBytes: nil).kept.count, 4, "a room not known keeps all")
    }
}
