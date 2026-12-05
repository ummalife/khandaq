// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import XCTest
@testable import Antidote

/// KHANDAQ (inbox #137): a member asked for the history of a new member (docs/DESIGN-history-new-members.md, sections 2
/// and 3), as OCTNewMemberHistoryServer answers and serves it, over a group of the test's own: the verdict of rules 17
/// and 22, the rows oldest first and the end of the serve, the serves it counts, and the preview of a picture (rule 9).
final class NewMemberHistoryServeTests: XCTestCase {
    private let group = String(repeating: "5A", count: 32)
    private let asker = String(repeating: "10", count: 32)

    private var rows: [String: String] = [:]
    private var directory: URL?

    override func tearDown() {
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    // MARK: - The serve

    /// KHANDAQ (#713, 5 December 2026): every build serves, Release and TestFlight as this one: nothing switches the serve
    /// by configuration any more. Neither the pod's settings nor the server name a configuration or a macro of the serve,
    /// so the build of any configuration is the one these tests run; they ran so in Release too (NewMemberHistoryServe
    /// in the Release configuration, with testability, on 5 December).
    func testEveryBuildServesTheHistoryOfNewMembers() throws {
        XCTAssertTrue(OCTNewMemberHistoryServer.servesInThisBuild())
        let objcTox = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("local_pod_repo/objcTox")
        let podspec = try String(contentsOf: objcTox.appendingPathComponent("objcTox.podspec"), encoding: .utf8)
        XCTAssertFalse(podspec.contains("[config="), "a setting of the pod depends on the configuration")
        XCTAssertFalse(podspec.contains("KQ_SERVE_NEW_MEMBER_HISTORY"))
        let server = try String(contentsOf: objcTox
            .appendingPathComponent("Classes/Private/Manager/Groups/OCTNewMemberHistoryServer.m"), encoding: .utf8)
        XCTAssertFalse(server.contains("KQ_SERVE_NEW_MEMBER_HISTORY"))
        XCTAssertFalse(server.contains("#if"), "the server compiles differently in some build")
    }

    func testAVisibleGroupIsServedOldestFirstThenTheEnd() throws {
        let world = makeWorld(setting: .visible)

        let packets = try serve(in: world, session: 0x1A2B_3C4D)

        let first = try XCTUnwrap(OCTNewMemberHistory.readAnswer(packets.first), "no answer came first")
        XCTAssertEqual(first.session, 0x1A2B_3C4D)
        XCTAssertEqual(first.verdict, .serving)
        XCTAssertEqual(first.rows, 3)
        XCTAssertEqual(first.bytes, 3 * 5)
        XCTAssertEqual(first.coverFrom, world.store.joinedAt(chatId: group), "coverFrom is when this device joined (rule 21)")
        XCTAssertEqual(first.coverFrom, UInt64(world.now) - 10 * 86_400)
        XCTAssertEqual(packets.dropFirst().dropLast().map { String(decoding: $0, as: UTF8.self) },
                       ["row-1", "row-2", "row-3"], "the rows went oldest first, as the history sends them")
        let end = try XCTUnwrap(OCTNewMemberHistory.readEnd(packets.last), "the serve did not end with 02 65")
        XCTAssertEqual(end.status, .complete)
        XCTAssertEqual(end.rows, 3)
        XCTAssertEqual(end.newest, UInt64(world.now) - 3_600)
        XCTAssertEqual(world.store.servesInLastHour(at: Date().timeIntervalSince1970), 1)
        XCTAssertTrue(world.store.served(member: asker, chatId: group, at: Date().timeIntervalSince1970))
        XCTAssertFalse(world.server.isServing)

        // The same member within a day: busy (rule 22).
        let again = try answer(in: world, session: 77)
        XCTAssertEqual(again.verdict, .busy)
        XCTAssertEqual(again.rows, 0)
    }

    func testTheFoundersHiddenAndASettingNeverHeardServeNothing() throws {
        XCTAssertEqual(try answer(in: makeWorld(setting: .hidden), session: 5).verdict, .hidden)
        XCTAssertEqual(try answer(in: makeWorld(setting: .unknown), session: 6).verdict, .unknown)
    }

    func testAPhoneOnALowBatteryOrSavingItIsBusyUnlessItCharges() throws {
        let low = OCTNewMemberHistoryBattery()
        low.percent = 29
        XCTAssertEqual(try answer(in: makeWorld(setting: .visible, battery: low), session: 8).verdict, .busy)

        let saving = OCTNewMemberHistoryBattery()
        saving.saver = true
        XCTAssertEqual(try answer(in: makeWorld(setting: .visible, battery: saving), session: 9).verdict, .busy)

        let charging = OCTNewMemberHistoryBattery()
        charging.percent = 5
        charging.saver = true
        charging.charging = true
        XCTAssertEqual(try answer(in: makeWorld(setting: .visible, battery: charging), session: 10).verdict, .serving)
    }

    func testAnObserverAnswersNothing() {
        let world = makeWorld(setting: .visible)
        world.server.selfIsObserverBlock = { _ in true }
        world.server.handleRequest(requestPacket(session: 11), groupNumber: 3, peerId: 4)
        RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        XCTAssertEqual(world.sent.packets, [])
    }

    /// KHANDAQ (05.12.2026, #713): the profile's Realm lives on the main thread (OCTRealmManager opens it there). The server
    /// read the store, the rows and the packets on its own queues, and the first 02 60 a new member sent ended the app with
    /// "Realm accessed from incorrect thread" (a desktop asked an iOS founder, 04.12). A request that comes on another
    /// queue is answered and served with every read of a real Realm on its thread. Each read checks its thread first, as
    /// Realm does, and is counted instead of made off it: the exception would be raised inside the queue of the realm
    /// manager, where libdispatch ends the process before any @catch around the call sees it.
    func testARequestFromAnotherQueueReadsTheRealmOnItsThread() throws {
        let folder = try makeDirectory()
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realm = try XCTUnwrap(realmManagerClass.init(databaseFileURL: folder.appendingPathComponent("profile.realm"),
                                                         encryptionKey: nil))
        let offThread = OffThreadReads()
        func onRealmThread<T>(_ what: String, _ fallback: T, _ read: () -> T) -> T {
            guard Thread.isMainThread else {
                offThread.add(what)
                return fallback
            }
            return read()
        }
        let store = OCTNewMemberHistoryStore(get: { key in onRealmThread("get", nil) { realm.ngcValue(forKey: key) } },
                                             set: { key, value in
                                                 onRealmThread("set", false) { realm.setNgcValue(value, forKey: key) }
                                             },
                                             remove: { key in onRealmThread("remove", ()) { realm.removeNgcValue(forKey: key) } },
                                             prefix: { prefix in
                                                 onRealmThread("prefix", [:]) { realm.ngcValues(withKeyPrefix: prefix) }
                                             })
        let now = floor(Date().timeIntervalSince1970)
        store.joined(chatId: group, at: now - 10 * 86_400, newMember: false)
        store.choose(visible: true, chatId: group)

        let server = OCTNewMemberHistoryServer(store: store)
        let sent = SentPackets()
        let group = self.group
        let asker = self.asker
        let charged = OCTNewMemberHistoryBattery()
        charged.charging = true
        server.chatIdForGroupNumberBlock = { _ in group }
        server.peerKeyBlock = { _, _ in asker }
        server.selfIsObserverBlock = { _ in false }
        server.batteryBlock = { charged }
        server.rowsBlock = { _, _ in
            onRealmThread("rows", []) {
                _ = realm.ngcValue(forKey: "kqnmh_probe_rows")
                return (1...2).map { n in
                    let item = OCTNewMemberHistoryServeItem()
                    item.messageId = "row-\(n)"
                    item.ts = UInt64(now) - UInt64(3 - n) * 3_600
                    return OCTNewMemberHistoryRow(ts: item.ts, text: true, bytes: 5, filename: nil, preview: -1,
                                                  firstHand: true, privateRow: false, deleted: false, pending: false,
                                                  hasAuthor: true, tag: item)
                }
            }
        }
        server.oldestFirstHandBlock = { _ in onRealmThread("oldest", 0) { 0 } }
        server.prepareBlock = { _ in onRealmThread("prepare", ()) { _ = realm.ngcValue(forKey: "kqnmh_probe_prepare") } }
        server.packetsBlock = { _, item in
            onRealmThread("packets", []) {
                _ = realm.ngcValue(forKey: "kqnmh_probe_packets")
                return [Data(item.messageId.utf8)]
            }
        }
        server.sendBlock = { _, _, packet in
            sent.add(packet)
            return true
        }
        server.presentBlock = { _, _ in true }
        server.retryDelay = 0.01

        let request = requestPacket(session: 0x5150_0713)
        DispatchQueue.global(qos: .utility).async {
            server.handleRequest(request, groupNumber: 3, peerId: 4)
        }
        let deadline = Date().addingTimeInterval(10)
        while Date() < deadline, !(sent.packets.last.map { OCTNewMemberHistory.readEnd($0) != nil } ?? false) {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        RunLoop.current.run(until: Date().addingTimeInterval(0.2))

        XCTAssertEqual(offThread.reads, [], "the server read the Realm off the thread it lives on")
        let packets = sent.packets
        let first = try XCTUnwrap(OCTNewMemberHistory.readAnswer(packets.first), "no answer came first")
        XCTAssertEqual(first.verdict, .serving)
        XCTAssertEqual(first.rows, 2)
        XCTAssertEqual(first.coverFrom, UInt64(now) - 10 * 86_400)
        XCTAssertEqual(packets.dropFirst().dropLast().map { String(decoding: $0, as: UTF8.self) }, ["row-1", "row-2"])
        XCTAssertEqual(OCTNewMemberHistory.readEnd(packets.last)?.status, .complete)
        // The serve is kept in the profile, on its thread (rule 22).
        XCTAssertTrue(store.served(member: asker, chatId: group, at: Date().timeIntervalSince1970))
        XCTAssertFalse(server.isServing)
    }

    // MARK: - The preview of a picture

    func testAPictureShrinksToAJPEGOfThreeHundredTwentyAndUnderTheBound() throws {
        let png = try picture(width: 1_200, height: 900, name: "big.png") { UIImagePNGRepresentation($0) }
        var width = 0
        var height = 0
        let jpeg = try XCTUnwrap(OCTNewMemberHistoryServer.previewJPEG(path: png.path, width: &width, height: &height))
        XCTAssertEqual(Array(jpeg.prefix(3)), [0xFF, 0xD8, 0xFF])
        XCTAssertLessThanOrEqual(jpeg.count, Int(kOCTNewMemberHistoryPreviewMax))
        XCTAssertEqual(width, 320)
        XCTAssertEqual(height, 240)

        let tall = try picture(width: 600, height: 2_400, name: "tall.jpg") { UIImageJPEGRepresentation($0, 0.95) }
        XCTAssertNotNil(OCTNewMemberHistoryServer.previewJPEG(path: tall.path, width: &width, height: &height))
        XCTAssertEqual(width, 80)
        XCTAssertEqual(height, 320)

        // What the reader of 02 62 takes.
        let preview = OCTNewMemberHistoryPreview(session: 1, msgId: Data(repeating: 0xA1, count: 32), author: asker, ts: 1,
                                                 name: "Amina", filename: "big.png", size: 400_000, width: width,
                                                 height: height, jpeg: jpeg)
        XCTAssertNotNil(OCTNewMemberHistory.readPreview(OCTNewMemberHistory.previewPacket(preview)))
    }

    func testAFileThatIsNoPictureHasNoPreview() throws {
        let folder = try makeDirectory()
        let text = folder.appendingPathComponent("notes.jpg")
        try Data("not a picture".utf8).write(to: text)
        XCTAssertNil(OCTNewMemberHistoryServer.previewJPEG(path: text.path, width: nil, height: nil))
        XCTAssertNil(OCTNewMemberHistoryServer.previewJPEG(path: folder.appendingPathComponent("none.jpg").path,
                                                           width: nil, height: nil))
    }

    // MARK: - Helpers

    private struct World {
        let now: TimeInterval
        let store: OCTNewMemberHistoryStore
        let server: OCTNewMemberHistoryServer
        let sent: SentPackets
    }

    /// A server whose profile holds `setting` for the group, three texts of the last day, and a join 10 days ago.
    private func makeWorld(setting: OCTNewMemberHistorySetting, battery: OCTNewMemberHistoryBattery? = nil) -> World {
        rows = [:]
        let store = OCTNewMemberHistoryStore(get: { [unowned self] key in self.rows[key] },
                                             set: { [unowned self] key, value in
                                                 self.rows[key] = value
                                                 return true
                                             },
                                             remove: { [unowned self] key in self.rows[key] = nil },
                                             prefix: { [unowned self] prefix in self.rows.filter { $0.key.hasPrefix(prefix) } })
        let now = floor(Date().timeIntervalSince1970)
        store.joined(chatId: group, at: now - 10 * 86_400, newMember: false)
        if setting != .unknown {
            store.choose(visible: setting == .visible, chatId: group)
        }

        let server = OCTNewMemberHistoryServer(store: store)
        let sent = SentPackets()
        let group = self.group
        let asker = self.asker
        let charged = OCTNewMemberHistoryBattery()
        charged.charging = true
        server.chatIdForGroupNumberBlock = { _ in group }
        server.peerKeyBlock = { _, _ in asker }
        server.selfIsObserverBlock = { _ in false }
        server.batteryBlock = { battery ?? charged }
        server.rowsBlock = { _, _ in
            return (1...3).map { n in
                let item = OCTNewMemberHistoryServeItem()
                item.messageId = "row-\(n)"
                item.ts = UInt64(now) - UInt64(4 - n) * 3_600
                return OCTNewMemberHistoryRow(ts: item.ts, text: true, bytes: 5, filename: nil, preview: -1, firstHand: true,
                                              privateRow: false, deleted: false, pending: false, hasAuthor: true, tag: item)
            }
        }
        server.packetsBlock = { _, item in [Data(item.messageId.utf8)] }
        server.sendBlock = { chatId, key, packet in
            XCTAssertEqual(chatId, group)
            XCTAssertEqual(key, asker)
            sent.add(packet)
            return true
        }
        server.presentBlock = { _, _ in true }
        server.retryDelay = 0.01
        return World(now: now, store: store, server: server, sent: sent)
    }

    private func requestPacket(session: UInt32) -> Data {
        let now = UInt64(Date().timeIntervalSince1970)
        return OCTNewMemberHistory.requestPacket(session: session, since: now - 604_800, until: 0, most: 500, flags: 0)
    }

    /// Asks the server and waits for its serve to end (02 65); every packet it sent, in order.
    private func serve(in world: World, session: UInt32) throws -> [Data] {
        world.server.handleRequest(requestPacket(session: session), groupNumber: 3, peerId: 4)
        let deadline = Date().addingTimeInterval(10)
        while Date() < deadline {
            if let last = world.sent.packets.last, OCTNewMemberHistory.readEnd(last) != nil {
                // The flag of the serve goes right after its last packet.
                RunLoop.current.run(until: Date().addingTimeInterval(0.2))
                return world.sent.packets
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTFail("the serve did not end in 10 s")
        return world.sent.packets
    }

    /// Asks the server and gives its answer (02 61).
    private func answer(in world: World, session: UInt32) throws -> OCTNewMemberHistoryAnswer {
        let before = world.sent.packets.count
        world.server.handleRequest(requestPacket(session: session), groupNumber: 3, peerId: 4)
        let deadline = Date().addingTimeInterval(5)
        while Date() < deadline {
            if let answer = world.sent.packets.dropFirst(before).compactMap({ OCTNewMemberHistory.readAnswer($0) }).first {
                XCTAssertEqual(answer.session, session)
                return answer
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        throw NSError(domain: "NewMemberHistoryServeTests", code: 1, userInfo: [NSLocalizedDescriptionKey: "no answer in 5 s"])
    }

    private func makeDirectory() throws -> URL {
        if let directory = directory {
            return directory
        }
        let made = FileManager.default.temporaryDirectory.appendingPathComponent("nmh-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: made, withIntermediateDirectories: true, attributes: nil)
        directory = made
        return made
    }

    /// A picture of noise, so that it does not shrink to nothing, written as `encode` gives it.
    private func picture(width: Int, height: Int, name: String, encode: (UIImage) -> Data?) throws -> URL {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format).image { context in
            var generator = SystemRandomNumberGenerator()
            for y in stride(from: 0, to: height, by: 20) {
                for x in stride(from: 0, to: width, by: 20) {
                    UIColor(red: CGFloat(generator.next() % 256) / 255, green: CGFloat(generator.next() % 256) / 255,
                            blue: CGFloat(generator.next() % 256) / 255, alpha: 1).setFill()
                    context.fill(CGRect(x: x, y: y, width: 20, height: 20))
                }
            }
        }
        let url = try makeDirectory().appendingPathComponent(name)
        try XCTUnwrap(encode(image)).write(to: url)
        return url
    }
}

/// The packets the server sent, from its queues.
/// KHANDAQ (05.12.2026, #713): the reads of the Realm asked off its thread, by what asked them.
private final class OffThreadReads {
    private let lock = NSLock()
    private var entries: [String] = []

    var reads: [String] {
        lock.lock()
        defer { lock.unlock() }
        return entries
    }

    func add(_ what: String) {
        lock.lock()
        entries.append(what)
        lock.unlock()
    }
}

private final class SentPackets {
    private let lock = NSLock()
    private var entries: [Data] = []

    var packets: [Data] {
        lock.lock()
        defer { lock.unlock() }
        return entries
    }

    func add(_ packet: Data) {
        lock.lock()
        entries.append(packet)
        lock.unlock()
    }
}
