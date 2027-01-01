// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
import MachO
@testable import Antidote

/**
 Task 48: the system ended the app for its memory, at its limit for one app (3.3 GB on the phone), an hour or two after
 each start, while it wrote gigabytes to its storage. A profile's Realm file is encrypted: every part of it the app reads
 is decrypted into memory of the app's own and stays there while the file is open, so the memory follows the parts of
 the file the app has read, and the parts a write puts its new data in. Realm Core 13.4.1 never gives them back on iOS:
 its default target is read from /proc/meminfo, which iOS lacks, and comes out negative (file_mapper.cpp:174/177), then
 divided by an unsigned page size (:435) it becomes a target no file reaches. A target of its own (REALM_PAGE_GOVERNOR_CFG
 is read before main, :207/:219, so only the tests can give one) frees nothing either while the main thread's reader
 lives (a pass needs every reader to have started after the last one, the reader is marked only where its transaction
 starts, transaction.cpp:113, and refresh moves the same transaction on), which is as long as the file is open. The save
 of the Tox profile, with every group's state in it, was written whole at each change of a contact's link and status.

 Measured here, on profiles of the tests' own and the app's copies of objcTox and Realm (GroupTestBed.appClass): the
 memory the system counts (phys_footprint), the bytes Realm keeps decrypted, the size of the file, the versions Realm
 keeps, the write transactions (RealmWrites) and the saves of the Tox profile. Realm's count of decrypted bytes is taken
 from the passes of its page reclaimer, which a governor of the tests' own sees while a test runs (T48ReclaimProbe): it
 gives Realm no target, as Realm's own governor gives none on iOS. The numbers are printed as "T48 ios"
 lines. What changed with task 48, which the tests hold: a file grown large, half of it or more free, is compacted
 before the main thread opens it, off it, when the file fits in three quarters of the memory the app may still take
 (Realm 13 makes a file smaller itself only when more than two thirds of it is free, to one and a half times its data,
 and on the storage at its next open); a text that comes into a group, live or from its history, no longer reads the
 group's history to find a copy of it, and a lookup by time compares 1,000 rows at most; a contact's link, status, name
 and status message ask for a save that waits up to 3 s for the others (once at most a window, at once when the app
 leaves the screen); what toxcore gives again as it was writes nothing; a query of one chat finds its messages by an
 index of their chat, no longer comparing the chat of every message of the history.
 */
final class ProfileMemoryTests: XCTestCase {
    private let password = "profile-memory-test"
    private var profiles: [T48Profile] = []
    private var folders: [URL] = []
    private var kept: [AnyObject] = []
    private var writes: RealmWrites?
    private var ownNode: AirNetworkState = .connecting
    private var chatKeys: [String] = []

    override func setUp() {
        super.setUp()
        ownNode = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        writes = RealmWrites()
        XCTAssertFalse(T48ReclaimProbe.isIn, "a test before left its probe in Realm's page reclaimer")
        if Self.reclaimProbeWanted(ProcessInfo.processInfo.environment), let setter = T48Probe.reclaimGovernorSetter() {
            T48ReclaimProbe.putIn(withSetter: setter)
        }
    }

    override func tearDown() {
        writes?.remove()
        writes = nil
        kept = []
        for profile in profiles {
            profile.close()
            profile.remove()
        }
        profiles = []
        for folder in folders {
            try? FileManager.default.removeItem(at: folder)
        }
        folders = []
        for key in chatKeys {
            UserDefaults.standard.removeObject(forKey: "KhandaqAnnouncedJoins:" + key)
        }
        chatKeys = []
        AirSelfNetwork.update(ownNode)
        T48ReclaimProbe.takeOut()
        super.tearDown()
    }

    /// Whether the probe of Realm's page reclaimer goes in: not where REALM_PAGE_GOVERNOR_CFG names a file of a target
    /// for Realm's own governor, which the probe would put aside.
    static func reclaimProbeWanted(_ environment: [String: String]) -> Bool {
        return environment["REALM_PAGE_GOVERNOR_CFG"] == nil
    }

    // MARK: - What an encrypted profile keeps in memory

    /**
     The history of a chat, 48,000 texts of 2 KB, read whole: Realm keeps the parts of the file it decrypted while the
     file is open, and gives them back when it closes. With REALM_PAGE_GOVERNOR_CFG (a file "target <bytes>") Realm's
     reclaimer has a target on iOS too; what it gives back in 8 s is printed: with the main thread's reader alive, after
     that reader moved on to a newer version, and after it ended.
     */
    func testAnEncryptedProfileKeepsWhatItReadDecryptedWhileItIsOpen() throws {
        let profile = try makeProfile("decrypted")
        try profile.open()
        let chatId = "t48-history"
        try profile.addTexts(48_000, size: 2048, chatId: chatId)
        profile.close()
        let closed = try countedDecryptedBytes("written and closed")

        try profile.open()
        let opened = try countedDecryptedBytes("opened")
        let footprintOpened = T48Probe.footprint()
        let started = CACurrentMediaTime()
        let read = try profile.readTexts(chatId: chatId)
        let readSeconds = CACurrentMediaTime() - started
        XCTAssertEqual(read.count, 48_000)
        let afterRead = try countedDecryptedBytes("read", verdict: true)
        let footprintRead = T48Probe.footprint()
        settle(8)
        let later = T48Probe.decryptedBytes()
        let footprintLater = T48Probe.footprint()
        // The reader of the main thread moved on to a newer version of the file (a write of its own, and a refresh), as
        // the app's moves on at each of its writes: the same transaction of Realm, advanced, not a new one.
        if let realm = profile.realmManager?.realm {
            realm.beginWriteTransaction()
            try realm.commitWriteTransaction()
            realm.refresh()
        }
        settle(8)
        let advanced = T48Probe.decryptedBytes()
        // The reader of the main thread ended (-[RLMRealm invalidate]), the file still open: what the reclaimer gives
        // back then, with no reader of the file left.
        profile.realmManager?.realm.invalidate()
        settle(8)
        let invalidated = T48Probe.decryptedBytes()
        let footprintInvalidated = T48Probe.footprint()
        profile.close()
        let afterClose = try countedDecryptedBytes("closed", verdict: true)
        let footprintClosed = T48Probe.footprint()

        let governor = ProcessInfo.processInfo.environment["REALM_PAGE_GOVERNOR_CFG"] ?? "none"
        report("decrypted", ["governor=\(governor)",
                             "file=\(mb(T48Probe.fileSize(profile.fileURL)))",
                             "texts=\(mb(UInt64(read.bytes)))",
                             "read_s=\(String(format: "%.2f", readSeconds))",
                             "decrypted_closed=\(mb(closed))",
                             "decrypted_opened=\(mb(opened))",
                             "decrypted_read=\(mb(afterRead))",
                             "decrypted_after8s=\(mb(later))",
                             "decrypted_advanced8s=\(mb(advanced))",
                             "decrypted_reader_ended8s=\(mb(invalidated))",
                             "decrypted_closed_again=\(mb(afterClose))",
                             "footprint_opened=\(mb(footprintOpened))",
                             "footprint_read=\(mb(footprintRead))",
                             "footprint_after8s=\(mb(footprintLater))",
                             "footprint_reader_ended8s=\(mb(footprintInvalidated))",
                             "footprint_closed=\(mb(footprintClosed))"])

        guard let readBytes = afterRead, let closedBytes = afterClose else {
            print("T48 ios decrypted: Realm's count of decrypted pages is not reachable in this build")
            return
        }
        // What was read stays decrypted while the file is open; it goes when the file closes.
        XCTAssertGreaterThanOrEqual(readBytes, UInt64(read.bytes) / 2, "the history read was not decrypted into memory")
        XCTAssertLessThan(closedBytes, readBytes / 10, "a closed file kept its decrypted pages")
    }

    // MARK: - Realm's count of decrypted pages, as these tests take it

    /// The count of a step is that of the second pass of Realm's reclaimer seen after it: where the first pass seen after
    /// a read of 2,000 texts shows the count from before the read (a pass the probe kept back from before it, shown as
    /// the count is asked for), the count taken is that of the pass after it, which counted after the read.
    func testTheCountOfAStepIsOfAPassThatCountedAfterIt() throws {
        let (profile, chatId) = try smallHistory("count-after")
        let openedCount = try countedDecryptedBytes("small history, opened", verdict: true)
        let opened = try XCTUnwrap(openedCount)
        try keepBackPasses(1)
        let read = try profile.readTexts(chatId: chatId)
        let readCount = try countedDecryptedBytes("small history, read", verdict: true,
                                                  onStart: { T48ReclaimProbe.releasePasses() })
        let count = try XCTUnwrap(readCount)
        report("count of a step", ["opened=\(mb(opened))", "text_bytes=\(mb(UInt64(read.bytes)))", "read=\(mb(count))"])
        XCTAssertGreaterThanOrEqual(count, opened + UInt64(read.bytes),
                                    "the count of a pass that counted before the read was taken for the read's")
    }

    /// A count below one the step cannot have made less is not taken: where the first two passes seen after a read of
    /// 2,000 texts show the count from before the read (two passes the probe kept back from before it), the count taken
    /// is that of a later pass, which holds the texts read on what the open decrypted.
    func testACountBelowWhatTheStepReadIsNotTaken() throws {
        let (profile, chatId) = try smallHistory("count-least")
        let openedCount = try countedDecryptedBytes("small history, opened", verdict: true)
        let opened = try XCTUnwrap(openedCount)
        try keepBackPasses(2)
        let read = try profile.readTexts(chatId: chatId)
        let least = opened + UInt64(read.bytes)
        let readCount = try countedDecryptedBytes("small history, read", verdict: true, atLeast: least,
                                                  onStart: { T48ReclaimProbe.releasePasses() })
        let count = try XCTUnwrap(readCount)
        report("count at least", ["opened=\(mb(opened))", "text_bytes=\(mb(UInt64(read.bytes)))", "read=\(mb(count))"])
        XCTAssertGreaterThanOrEqual(count, least, "a count below the texts read on what was decrypted before was taken")
    }

    /// The probe gives Realm no target, as Realm's own governor gives none on iOS: the reclaimer gives back nothing a read
    /// of 2,000 texts decrypted, also once the main thread's reader has ended and no reader holds old versions.
    func testTheProbeLetsRealmKeepWhatItDecrypted() throws {
        try requireProbe()
        XCTAssertEqual(T48ReclaimProbe.target(), -1, "the probe gives Realm a target (PageReclaimGovernor::no_match is -1)")
        let (profile, chatId) = try smallHistory("count-kept")
        let openedCount = try countedDecryptedBytes("small history, opened", verdict: true)
        let opened = try XCTUnwrap(openedCount)
        let read = try profile.readTexts(chatId: chatId)
        let readCount = try countedDecryptedBytes("small history, read", verdict: true,
                                                  atLeast: opened + UInt64(read.bytes))
        let afterRead = try XCTUnwrap(readCount)
        profile.realmManager?.realm.invalidate()
        try waitForPasses(4)
        let endedCount = try countedDecryptedBytes("small history, reader ended", verdict: true)
        let later = try XCTUnwrap(endedCount)
        report("count kept", ["opened=\(mb(opened))", "read=\(mb(afterRead))", "reader_ended=\(mb(later))"])
        XCTAssertGreaterThanOrEqual(later, afterRead, "Realm gave back what a read decrypted while the probe set no target")
    }

    /// REALM_PAGE_GOVERNOR_CFG gives Realm's own governor a target: the probe stays out then, and is in otherwise.
    func testTheProbeStaysOutWhereRealmIsGivenATargetOfItsOwn() throws {
        XCTAssertFalse(Self.reclaimProbeWanted(["REALM_PAGE_GOVERNOR_CFG": "/tmp/t48-governor"]),
                       "the probe would put the target of Realm's own governor aside")
        XCTAssertTrue(Self.reclaimProbeWanted([:]), "the probe stays out with no target of Realm's own")
        if Self.reclaimProbeWanted(ProcessInfo.processInfo.environment), T48Probe.reclaimGovernorSetter() != nil {
            XCTAssertTrue(T48ReclaimProbe.isIn, "the probe is not in while a test runs")
        }
    }

    /// A step without two passes of Realm's reclaimer in its time is skipped with its numbers where the test's verdict
    /// rests on its count, and printed and taken as it is otherwise.
    func testAStepWithoutTwoPassesIsSkippedWhereTheVerdictRestsOnIt() throws {
        try requireProbe()
        try keepBackPasses(0)
        defer {
            T48ReclaimProbe.releasePasses()
        }
        var skipped = false
        do {
            _ = try countedDecryptedBytes("no passes", verdict: true, limit: 1.5)
        } catch is XCTSkip {
            skipped = true
        }
        XCTAssertTrue(skipped, "a step whose count a verdict rests on was taken without two passes after it")
        _ = try countedDecryptedBytes("no passes, printed", limit: 1)
    }

    // MARK: - Compaction

    /// A profile's file of 150 MB with a tenth of it in use, compacted off the main thread: smaller, with its texts.
    func testABloatedProfileIsCompactedAndKeepsItsTexts() throws {
        let profile = try makeProfile("bloated")
        try profile.open()
        let chatId = "t48-bloated"
        try profile.addTexts(64_000, size: 2048, chatId: chatId)
        try profile.deleteTexts(keepingPercent: 10, chatId: chatId)
        profile.close()
        let before = T48Probe.fileSize(profile.fileURL)

        guard let compact = T48Probe.compaction() else {
            XCTFail("objcTox compacts no profile (+[OCTRealmManager compactDatabaseIfNeededAtURL:encryptionKey:])")
            return
        }
        let run = compactOffTheMainThread(compact, profile)
        let after = T48Probe.fileSize(profile.fileURL)
        report("compaction", ["file=\(mb(before))->\(mb(after))",
                              "s=\(String(format: "%.2f", run.seconds))",
                              "peak_footprint=\(mb(run.peakFootprint))"])
        XCTAssertTrue(run.compacted, "a file nine tenths free was not compacted")
        XCTAssertLessThanOrEqual(after, before / 4, "the compacted file is not smaller")

        try profile.open()
        let texts = try profile.readTexts(chatId: chatId)
        XCTAssertEqual(texts.count, 6_400, "the compacted file lost texts")
        XCTAssertEqual(texts.first, "0 " + String(repeating: "x", count: 2048), "the compacted file changed a text")
        profile.close()

        // Compacted, it is left as it is.
        XCTAssertFalse(compactOffTheMainThread(compact, profile).compacted, "a compacted file was compacted again")
    }

    /**
     What a file mostly free costs in memory, before its compaction and after it: 64,000 texts of 2 KB, nine tenths of
     them removed, the 6,400 left read whole as a history is read, then 3,000 texts that come in, each its own write,
     while a reader holds the version of the file it began at, as the app's Realm of the main thread and the notifier's
     transaction hold theirs. The texts left lie apart over the whole file, and Realm decrypts a whole page of it for
     each; compacted, they lie together. The file as its texts were removed is copied: one copy is used as it is, the
     other compacted first, as a start compacts it, and then used the same way. Realm 13 makes a file more than two
     thirds free smaller itself once its writes have moved all the data below one and a half times its size and no
     reader holds the places it left: the file used first may be there by its first write with no reader behind, the
     compaction's own open, and the compaction is then not asked about it. The size of the file and of its data (a
     compacted copy) are taken before the compaction decides: a file no more than four times its data is not what this
     test is about, and it is skipped with its numbers; a larger one has to be compacted by the compaction, to a
     quarter of its size at most.
     */
    func testABloatedProfileReadAndWrittenBeforeAndAfterItsCompaction() throws {
        let profile = try makeProfile("bloated-use")
        try profile.open()
        let chatId = "t48-bloated-use"
        try profile.addTexts(64_000, size: 2048, chatId: chatId)
        try profile.deleteTexts(keepingPercent: 10, chatId: chatId)
        let data = try profile.compactedCopySize()
        profile.close()
        let copy = try makeCopy(of: profile, "bloated-use-compacted")
        settle(1.5)

        let bloated = try useOnce(profile, chatId: chatId, step: "bloated")
        guard let compact = T48Probe.compaction() else {
            XCTFail("objcTox compacts no profile (+[OCTRealmManager compactDatabaseIfNeededAtURL:encryptionKey:])")
            return
        }
        let sizeBefore = T48Probe.fileSize(copy.fileURL)
        report("bloated before its compaction", ["file=\(mb(sizeBefore))", "data=\(mb(data))"])
        guard sizeBefore > 4 * data else {
            throw XCTSkip("the file came out of the removal no more than four times its data: \(mb(sizeBefore)) for "
                + "\(mb(data))")
        }
        let compaction = compactOffTheMainThread(compact, copy)
        let sizeAfter = T48Probe.fileSize(copy.fileURL)
        report("bloated compaction", ["compacted=\(compaction.compacted)", "file=\(mb(sizeBefore))->\(mb(sizeAfter))",
                                      "s=\(String(format: "%.2f", compaction.seconds))",
                                      "peak_footprint=\(mb(compaction.peakFootprint))"])
        XCTAssertTrue(compaction.compacted, "a file of \(mb(sizeBefore)) with \(mb(data)) of data was not compacted")
        XCTAssertLessThanOrEqual(sizeAfter * 4, sizeBefore, "the compaction left more than a quarter of the file")
        settle(1.5)
        let compacted = try useOnce(copy, chatId: chatId, step: "compacted")

        XCTAssertEqual(compacted.texts, bloated.texts, "the compacted file lost texts")
        guard let bloatedRead = bloated.decryptedRead, let compactedRead = compacted.decryptedRead else {
            print("T48 ios bloated use: Realm's count of decrypted pages is not reachable in this build")
            return
        }
        XCTAssertLessThanOrEqual(compactedRead * 4, bloatedRead * 3,
                                 "the history of the compacted file decrypted about as much as before")
    }

    /// Opens the profile, reads its history whole, takes 3,000 texts that come in, each its own write, while a reader
    /// (a frozen Realm) holds the version it began at, and closes it: the bytes decrypted, the memory, the file, its
    /// data (the size of a compacted copy) and the texts. The count of the read, which the test's verdict rests on, is
    /// at least the bytes of the texts read on the count of the open: each byte read is in a page decrypted, and the
    /// probe gives Realm no target, so nothing decrypted goes while the file is open.
    private func useOnce(_ profile: T48Profile, chatId: String,
                         step: String) throws -> (decryptedRead: UInt64?, data: UInt64, texts: Int) {
        var opened: UInt64?
        var afterRead: UInt64?
        var afterWrites: UInt64?
        var footprintOpened: UInt64 = 0
        var footprintRead: UInt64 = 0
        var footprintWrites: UInt64 = 0
        var read = (count: 0, bytes: 0, first: String?.none)
        var writeSeconds = 0.0
        var fileWritten: UInt64 = 0
        var data: UInt64 = 0
        var total = 0
        // The pool lets go of every object of the profile before it closes, so that its file closes with it.
        try autoreleasepool {
            let realm: RLMRealm = try profile.open().realm
            opened = try countedDecryptedBytes("\(step), opened", verdict: true)
            footprintOpened = T48Probe.footprint()
            read = try profile.readTexts(chatId: chatId)
            afterRead = try countedDecryptedBytes("\(step), read", verdict: true,
                                                  atLeast: (opened ?? 0) + UInt64(read.bytes))
            footprintRead = T48Probe.footprint()
            let started = CACurrentMediaTime()
            // The reader lets go of its version as this pool ends, after the last write.
            try autoreleasepool {
                let reader = realm.freeze()
                try withExtendedLifetime(reader) {
                    try profile.addTextsOneByOne(3_000, size: 300, chatId: chatId)
                }
            }
            writeSeconds = CACurrentMediaTime() - started
            fileWritten = T48Probe.fileSize(profile.fileURL)
            afterWrites = try countedDecryptedBytes("\(step), written")
            footprintWrites = T48Probe.footprint()
            total = try profile.countTexts(chatId: chatId)
            data = try profile.compactedCopySize()
        }
        profile.close()
        let closed = try countedDecryptedBytes("\(step), closed")
        report("bloated use", [step,
                               "decrypted_closed=\(mb(closed))",
                               "file_written=\(mb(fileWritten))",
                               "file=\(mb(T48Probe.fileSize(profile.fileURL)))",
                               "data=\(mb(data))",
                               "texts_read=\(read.count)",
                               "text_bytes=\(mb(UInt64(read.bytes)))",
                               "decrypted_opened=\(mb(opened))",
                               "decrypted_read=\(mb(afterRead))",
                               "decrypted_after_3000_writes=\(mb(afterWrites))",
                               "footprint_opened=\(mb(footprintOpened))",
                               "footprint_read=\(mb(footprintRead))",
                               "footprint_after_writes=\(mb(footprintWrites))",
                               "writes_s=\(String(format: "%.2f", writeSeconds))"])
        return (afterRead, data, total)
    }

    /// A profile mostly in use is left as it is, and so is one of a schema the open migrates.
    func testAProfileInUseIsLeftAsItIs() throws {
        let profile = try makeProfile("in-use")
        try profile.open()
        try profile.addTexts(40_000, size: 2048, chatId: "t48-in-use")
        profile.close()
        let before = T48Probe.fileSize(profile.fileURL)

        guard let compact = T48Probe.compaction() else {
            XCTFail("objcTox compacts no profile (+[OCTRealmManager compactDatabaseIfNeededAtURL:encryptionKey:])")
            return
        }
        let run = compactOffTheMainThread(compact, profile)
        report("compaction in use", ["file=\(mb(before))->\(mb(T48Probe.fileSize(profile.fileURL)))",
                                     "s=\(String(format: "%.2f", run.seconds))"])
        XCTAssertFalse(run.compacted, "a file in use was compacted")
        XCTAssertGreaterThanOrEqual(T48Probe.fileSize(profile.fileURL), before / 2)
    }

    /**
     A file more than half free and no more than two thirds: Realm 13 never makes it smaller itself, through any writes
     and opens, as it moves the data of a file toward its start only when more than two thirds of it is free; the
     compaction does, to about its data.
     */
    func testAProfileLessThanTwoThirdsFreeIsMadeSmallerOnlyByTheCompaction() throws {
        let profile = try makeProfile("two-thirds")
        try profile.open()
        let chatId = "t48-two-thirds"
        try profile.addTexts(64_000, size: 2048, chatId: chatId)
        try profile.deleteTexts(keepingPercent: 40, chatId: chatId)
        let data = try profile.compactedCopySize()
        let removed = T48Probe.fileSize(profile.fileURL)
        guard removed > 2 * data, removed <= 3 * data else {
            throw XCTSkip("the file is not between half and two thirds free: \(mb(removed)) for \(mb(data))")
        }
        // All Realm does itself: 300 writes with no reader behind, then an open that opens the file first.
        try profile.addTextsOneByOne(300, size: 300, chatId: chatId)
        profile.close()
        try profile.open()
        profile.close()
        let before = T48Probe.fileSize(profile.fileURL)
        guard let compact = T48Probe.compaction() else {
            XCTFail("objcTox compacts no profile (+[OCTRealmManager compactDatabaseIfNeededAtURL:encryptionKey:])")
            return
        }
        let run = compactOffTheMainThread(compact, profile)
        let after = T48Probe.fileSize(profile.fileURL)
        report("two thirds free", ["file=\(mb(removed))", "data=\(mb(data))", "after_writes_and_an_open=\(mb(before))",
                                   "compacted=\(run.compacted)", "file=\(mb(before))->\(mb(after))",
                                   "s=\(String(format: "%.2f", run.seconds))",
                                   "peak_footprint=\(mb(run.peakFootprint))"])
        XCTAssertGreaterThanOrEqual(before, removed, "Realm made a file no more than two thirds free smaller itself")
        XCTAssertTrue(run.compacted, "a file more than half free was not compacted")
        XCTAssertLessThanOrEqual(after * 2, before, "the compaction left more than half of the file")

        try profile.open()
        XCTAssertEqual(try profile.countTexts(chatId: chatId), 25_900, "the compacted file lost texts")
        profile.close()
    }

    /**
     A compaction the app did not live through (the system or the person ended it during one) leaves its mark beside the
     file, the number of them: after one the file is compacted again and the mark goes; after two it is left as it is, so
     a start that is ended in its compaction every time still comes up.
     */
    func testACompactionTheAppDidNotLiveThroughIsTriedOnceMore() throws {
        let profile = try makeProfile("unfinished")
        try profile.open()
        let chatId = "t48-unfinished"
        try profile.addTexts(40_000, size: 2048, chatId: chatId)
        try profile.deleteTexts(keepingPercent: 5, chatId: chatId)
        profile.close()
        let before = T48Probe.fileSize(profile.fileURL)
        guard let compact = T48Probe.compaction() else {
            XCTFail("objcTox compacts no profile (+[OCTRealmManager compactDatabaseIfNeededAtURL:encryptionKey:])")
            return
        }
        let mark = URL(fileURLWithPath: profile.fileURL.path + ".compacting")

        try "2".write(to: mark, atomically: true, encoding: .utf8)
        XCTAssertFalse(compactOffTheMainThread(compact, profile).compacted, "a file two compactions of which ended the app was compacted")
        XCTAssertEqual(T48Probe.fileSize(profile.fileURL), before, "a file two compactions of which ended the app changed")
        XCTAssertTrue(FileManager.default.fileExists(atPath: mark.path), "the mark of two compactions that did not end went")

        try "1".write(to: mark, atomically: true, encoding: .utf8)
        XCTAssertTrue(compactOffTheMainThread(compact, profile).compacted, "a file one compaction of which ended the app was not compacted")
        XCTAssertLessThan(T48Probe.fileSize(profile.fileURL), before / 2)
        XCTAssertFalse(FileManager.default.fileExists(atPath: mark.path), "the mark stayed after a compaction that ended")
    }

    /**
     The app ended after a compacted file took the place of the profile's and before Realm made it whole
     (realm-core#6807: a file no open reads then, which the open moves aside with the whole history). The file as it
     was, kept beside it, is put back at the next start, with its texts, and compacted again.
     */
    func testTheFileOfACompactionThatDidNotEndIsPutBack() throws {
        let profile = try makeProfile("put-back")
        try profile.open()
        let chatId = "t48-put-back"
        try profile.addTexts(40_000, size: 2048, chatId: chatId)
        try profile.deleteTexts(keepingPercent: 5, chatId: chatId)
        profile.close()
        let before = T48Probe.fileSize(profile.fileURL)
        guard let compact = T48Probe.compaction() else {
            XCTFail("objcTox compacts no profile (+[OCTRealmManager compactDatabaseIfNeededAtURL:encryptionKey:])")
            return
        }

        // What such an end leaves: the file as it was beside the profile's, a file no open reads in its place, the mark.
        let original = profile.fileURL.path + ".precompact"
        XCTAssertEqual(link(profile.fileURL.path, original), 0, "the file as it was was not kept beside it")
        let broken = profile.folder.appendingPathComponent("broken")
        try Data(repeating: 0x5A, count: 8192).write(to: broken)
        XCTAssertEqual(rename(broken.path, profile.fileURL.path), 0, "nothing took the place of the profile's file")
        try "1".write(to: URL(fileURLWithPath: profile.fileURL.path + ".compacting"), atomically: true, encoding: .utf8)

        XCTAssertTrue(compactOffTheMainThread(compact, profile).compacted, "the file put back was not compacted")
        XCTAssertFalse(FileManager.default.fileExists(atPath: original), "the file as it was stayed beside the profile's")
        XCTAssertLessThan(T48Probe.fileSize(profile.fileURL), before / 2, "the file put back was not compacted")
        try profile.open()
        XCTAssertEqual(try profile.countTexts(chatId: chatId), 2_000, "the profile put back lost texts")
        profile.close()
    }

    /**
     KHANDAQ (docs/KEEP-HISTORY.md): the start of a profile whose database a newer version wrote (OCTManagerFactory,
     through ToxFactory as the app starts one) stops with its own error before the compaction and the open; the
     database and the files beside it stay as they were.
     */
    func testTheStartOfAProfileANewerVersionWroteStopsAndLeavesItsDatabase() throws {
        let configuration = try makeConfiguration("newer")
        let key = randomKey()
        let sealed = try OCTToxEncryptSave.encryptData(key, withPassphrase: password)
        try sealed.write(to: URL(fileURLWithPath: configuration.fileStorage.pathForDatabaseEncryptionKey))
        let url = URL(fileURLWithPath: configuration.fileStorage.pathForDatabase)
        let profile = try T48Profile(fileURL: url, key: key)
        profiles.append(profile)
        try profile.open()
        profile.close()
        try raiseSchema(of: url, key: key)
        let bytes = try Data(contentsOf: url)
        let name = url.lastPathComponent
        let beside = { () -> [String] in
            ((try? FileManager.default.contentsOfDirectory(atPath: url.deletingLastPathComponent().path)) ?? [])
                .filter { $0.hasPrefix(name) }.sorted()
        }
        let entries = beside()

        let ended = expectation(description: "the start ended")
        var failure: NSError?
        ToxFactory.createToxWithConfiguration(configuration, encryptPassword: password, successBlock: { _ in
            XCTFail("the profile a newer version wrote opened")
            ended.fulfill()
        }, failureBlock: { error in
            failure = error as NSError
            ended.fulfill()
        })
        wait(for: [ended], timeout: 120)
        XCTAssertEqual(failure?.domain, kOCTManagerErrorDomain)
        XCTAssertEqual(failure?.code, OCTManagerInitError.databaseNewerThanApp.rawValue)
        XCTAssertEqual(try Data(contentsOf: url), bytes, "the database a newer version wrote was changed")
        XCTAssertEqual(beside(), entries)
    }

    /**
     The start of a profile (OCTManagerFactory, through ToxFactory as the app starts one) compacts its file before the
     main thread opens it: the file of 150 MB, a tenth of it in use, is smaller when the manager comes, with its texts.
     */
    func testTheStartOfABloatedProfileCompactsItsFile() throws {
        let configuration = try makeConfiguration("start")
        let key = randomKey()
        let sealed = try OCTToxEncryptSave.encryptData(key, withPassphrase: password)
        try sealed.write(to: URL(fileURLWithPath: configuration.fileStorage.pathForDatabaseEncryptionKey))
        let profile = try T48Profile(fileURL: URL(fileURLWithPath: configuration.fileStorage.pathForDatabase), key: key)
        profiles.append(profile)
        try profile.open()
        let chatId = "t48-start"
        try profile.addTexts(64_000, size: 2048, chatId: chatId)
        try profile.deleteTexts(keepingPercent: 10, chatId: chatId)
        profile.close()
        let before = T48Probe.fileSize(profile.fileURL)

        let started = CACurrentMediaTime()
        var manager: OCTManager? = try startManager(configuration)
        let seconds = CACurrentMediaTime() - started
        let after = T48Probe.fileSize(profile.fileURL)
        report("start", ["file=\(mb(before))->\(mb(after))", "start_s=\(String(format: "%.2f", seconds))"])
        XCTAssertLessThanOrEqual(after, before / 4, "the start of the profile left its file as it was")

        let realmManager = unsafeBitCast(try XCTUnwrap((manager as? NSObject)?.value(forKey: "realmManager")) as AnyObject,
                                         to: OCTRealmManager.self)
        let messages = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
            .objects(in: realmManager.realm, with: NSPredicate(format: "chatUniqueIdentifier == %@", chatId))
        XCTAssertEqual(messages.count, 6_400, "the profile lost texts at its start")
        manager = nil
        settle(0.5)
    }

    /**
     How long compacting a large profile takes, and the memory it takes, off the main thread. KQ_T48_COMPACT lists the
     files to make: "<MB>:<percent kept>[:<bytes of a text>[:spread]]", for example "1024:10,3072:10,256:25:1024:spread";
     without it the test is skipped. Texts of 16 KB unless said; the texts kept are the first of each hundred, or with
     "spread" one in every 100 / percent, each apart from the next.
     */
    func testHowLongALargeProfileTakesToCompact() throws {
        guard let spec = ProcessInfo.processInfo.environment["KQ_T48_COMPACT"], !spec.isEmpty else {
            throw XCTSkip("KQ_T48_COMPACT lists no file to compact")
        }
        guard let compact = T48Probe.compaction() else {
            XCTFail("objcTox compacts no profile (+[OCTRealmManager compactDatabaseIfNeededAtURL:encryptionKey:])")
            return
        }
        for item in spec.split(separator: ",") {
            let fields = item.split(separator: ":").map { $0.trimmingCharacters(in: .whitespaces) }
            let numbers = fields.prefix(3).compactMap { Int($0) }
            let spread = fields.count == 4 && fields[3] == "spread"
            guard numbers.count == min(fields.count, 3), numbers.count >= 2, fields.count <= 3 || spread,
                  numbers[0] > 0, numbers[1] > 0, numbers[1] <= 100, numbers.count < 3 || numbers[2] >= 64 else {
                XCTFail("KQ_T48_COMPACT: \(item) is not <MB>:<percent kept>[:<bytes of a text>[:spread]]")
                continue
            }
            let parts = [numbers[0], numbers[1]]
            let textBytes = numbers.count == 3 ? numbers[2] : 16 * 1024
            let profile = try makeProfile("large-\(parts[0])-\(parts[1])")
            try profile.open()
            let chatId = "t48-large"
            let made = CACurrentMediaTime()
            try profile.addTexts(parts[0] * 1_048_576 / textBytes, size: textBytes, chatId: chatId)
            try profile.deleteTexts(keepingPercent: parts[1], chatId: chatId, spread: spread)
            profile.close()
            let makeSeconds = CACurrentMediaTime() - made
            settle(1.5)
            let before = T48Probe.fileSize(profile.fileURL)
            let footprintBefore = T48Probe.footprint()
            // The load of the machine around the run, and when it ran (Unix time), to be read with what ran beside it.
            let startedAt = Int(Date().timeIntervalSince1970)
            let loadBefore = loadAverage()
            let run = compactOffTheMainThread(compact, profile)
            let after = T48Probe.fileSize(profile.fileURL)
            report("large compaction", ["mb=\(parts[0])",
                                        "kept_percent=\(parts[1])",
                                        "text_bytes=\(textBytes)",
                                        "spread=\(spread)",
                                        "file=\(mb(before))->\(mb(after))",
                                        "compacted=\(run.compacted)",
                                        "s=\(String(format: "%.2f", run.seconds))",
                                        "footprint_before=\(mb(footprintBefore))",
                                        "peak_footprint=\(mb(run.peakFootprint))",
                                        "make_s=\(String(format: "%.1f", makeSeconds))",
                                        "available=\(mb(T48Probe.availableMemory()))",
                                        "at=\(startedAt)",
                                        "load1=\(loadBefore)->\(loadAverage())"])
            if parts[1] <= 40 {
                XCTAssertTrue(run.compacted, "a file \(100 - parts[1])% free was not compacted")
                XCTAssertLessThan(after, before, "the compacted file is not smaller")
            }
            profile.remove()
            profiles.removeAll { $0 === profile }
        }
    }

    // MARK: - The save of the Tox profile

    /**
     A contact whose link comes and goes 40 times, with their status again each time, as toxcore tells it: the whole Tox
     profile was saved at each of them (60 saves). It is saved once, at the end of its window of 3 s, and what is on
     disk is what toxcore holds.
     */
    func testTheLinkOfAContactThatComesAndGoesSavesTheProfileOnceAWindow() throws {
        let world = try startWorld("flaps")
        let saves = try XCTUnwrap(ToxSaves(of: world.tox), "the saves of the profile cannot be counted")
        defer {
            saves.remove()
        }
        let friendNumber = world.tox.addFriendWithNoRequest(withPublicKey: contactKey(1), error: nil)
        XCTAssertNotEqual(friendNumber, kOCTToxFriendNumberFailure, "toxcore took no contact")

        for _ in 0..<20 {
            world.friends.friendConnectionChanged(tox: world.tox, status: .TCP, friendNumber: friendNumber)
            world.friends.friendStatusChanged(tox: world.tox, status: OCTToxUserStatus.none, friendNumber: friendNumber)
            world.friends.friendConnectionChanged(tox: world.tox, status: OCTToxConnectionStatus.none, friendNumber: friendNumber)
        }
        let atOnce = saves.count
        settle(3.6)
        let afterWindow = saves.count
        report("save flaps", ["callbacks=60", "saves_at_once=\(atOnce)", "saves_after_window=\(afterWindow)"])
        XCTAssertEqual(atOnce, 0, "a contact's link and status saved the whole profile at once")
        XCTAssertEqual(afterWindow, 1, "the window of the saves wrote the profile \(afterWindow) times")
        saves.remove()
        XCTAssertEqual(try savedOnDisk(world), world.tox.save(), "the profile on disk is not what toxcore holds")
    }

    /// What waits for its window is saved at once as the app leaves the screen or goes to the background.
    func testWhatWaitsIsSavedAsTheAppLeavesTheScreen() throws {
        let world = try startWorld("leaving")
        let friendNumber = world.tox.addFriendWithNoRequest(withPublicKey: contactKey(2), error: nil)
        XCTAssertNotEqual(friendNumber, kOCTToxFriendNumberFailure, "toxcore took no contact")
        for name in [Notification.Name.UIApplicationWillResignActive, Notification.Name.UIApplicationDidEnterBackground] {
            let saves = try XCTUnwrap(ToxSaves(of: world.tox), "the saves of the profile cannot be counted")
            world.friends.friendConnectionChanged(tox: world.tox, status: .UDP, friendNumber: friendNumber)
            world.friends.friendConnectionChanged(tox: world.tox, status: OCTToxConnectionStatus.none, friendNumber: friendNumber)
            let atOnce = saves.count
            NotificationCenter.default.post(name: name, object: nil)
            let leaving = saves.count
            NotificationCenter.default.post(name: .UIApplicationWillEnterForeground, object: nil)
            NotificationCenter.default.post(name: .UIApplicationDidBecomeActive, object: nil)
            settle(3.6)
            let afterWindow = saves.count
            saves.remove()
            report("save leaving", [name.rawValue, "saves_at_once=\(atOnce)", "leaving=\(leaving)", "after_window=\(afterWindow)"])
            XCTAssertEqual(atOnce, 0, "a contact's link saved the whole profile at once")
            XCTAssertEqual(leaving, 1, "\(name.rawValue) did not save what waited")
            XCTAssertEqual(afterWindow, 1, "the window saved again what \(name.rawValue) saved")
            XCTAssertEqual(try savedOnDisk(world), world.tox.save(), "the profile on disk is not what toxcore holds")
        }
    }

    /// A save made at once (a change of our own) takes what waits: its window writes nothing more.
    func testASaveAtOnceTakesWhatWaits() throws {
        let world = try startWorld("at-once")
        let saves = try XCTUnwrap(ToxSaves(of: world.tox), "the saves of the profile cannot be counted")
        defer {
            saves.remove()
        }
        let friendNumber = world.tox.addFriendWithNoRequest(withPublicKey: contactKey(3), error: nil)
        XCTAssertNotEqual(friendNumber, kOCTToxFriendNumberFailure, "toxcore took no contact")
        world.friends.friendConnectionChanged(tox: world.tox, status: .TCP, friendNumber: friendNumber)
        let atOnce = saves.count
        try world.manager.user.setUserName("Profile memory")
        let own = saves.count
        settle(3.6)
        let afterWindow = saves.count
        report("save at once", ["saves_at_once=\(atOnce)", "own=\(own)", "after_window=\(afterWindow)"])
        XCTAssertEqual(atOnce, 0, "a contact's link saved the whole profile at once")
        XCTAssertEqual(own, 1, "a change of our own was not saved at once")
        XCTAssertEqual(afterWindow, 1, "the window saved again what a save at once took")
    }

    // MARK: - What toxcore gives again as it was

    /// A member known with its name, role and key, as toxcore gives it again, writes nothing; a new name is written.
    func testAMemberAsItWasWritesNothing() throws {
        let writes = try XCTUnwrap(self.writes, "the writes of the profile cannot be counted")
        let bed = try GroupTestBed(peerName: "AZ iOS")
        kept.append(bed)
        folders.append(bed.directory)
        let chat = bed.chat
        let key = String(repeating: "7a", count: 32)
        let peers = try T48Peers(bed.realmManager)
        peers.upsert(chat: chat, peerId: 4, name: "Bilal", role: .user, key: key)

        writes.count = 0
        for _ in 0..<10 {
            peers.upsert(chat: chat, peerId: 4, name: "Bilal", role: .user, key: key)
            peers.upsert(chat: chat, peerId: 4, name: "", role: .user, key: nil)
        }
        let quiet = writes.count
        peers.upsert(chat: chat, peerId: 4, name: "Bilal K.", role: .user, key: key)
        let renamed = writes.count - quiet
        peers.upsert(chat: chat, peerId: 4, name: "Bilal K.", role: .moderator, key: key)
        let promoted = writes.count - quiet - renamed
        report("quiet member", ["writes_as_it_was=\(quiet)", "renamed=\(renamed)", "promoted=\(promoted)"])
        XCTAssertEqual(quiet, 0, "a member as it was wrote the profile \(quiet) times")
        XCTAssertEqual(renamed, 1)
        XCTAssertEqual(promoted, 1)
        let row = try XCTUnwrap(bed.realmManager.groupPeer(for: chat, peerId: 4))
        XCTAssertEqual(row.peerName, "Bilal K.")
        XCTAssertEqual(row.peerRole, Int32(OCTToxGroupRole.moderator.rawValue))
        XCTAssertEqual(row.peerPublicKeyHex, key)
    }

    /// A contact's status, status message, name and typing as they were write nothing; a change is written.
    func testAContactAsItWasWritesNothing() throws {
        let writes = try XCTUnwrap(self.writes, "the writes of the profile cannot be counted")
        let profile = try makeProfile("quiet-contact")
        let realmManager = try profile.open()
        let tox = T48ContactsTox(real: try GroupTestBed.makeTox(savedData: nil))
        let source = T48Source(tox: tox, realTox: nil, realmManager: realmManager, saveURL: nil)
        let friends = try makeFriends(source)
        try addContact(1, to: realmManager, tox: tox)

        writes.count = 0
        for _ in 0..<10 {
            friends.friendStatusChanged(tox: tox, status: OCTToxUserStatus.none, friendNumber: 1)
            friends.friendStatusMessageChanged(tox: tox, statusMessage: "Here", friendNumber: 1)
            friends.friendNameChanged(tox: tox, name: "Contact 1", friendNumber: 1)
            friends.friendTypingChanged(tox: tox, isTyping: false, friendNumber: 1)
        }
        let quiet = writes.count
        friends.friendStatusChanged(tox: tox, status: .away, friendNumber: 1)
        friends.friendStatusMessageChanged(tox: tox, statusMessage: "Away", friendNumber: 1)
        friends.friendNameChanged(tox: tox, name: "Contact One", friendNumber: 1)
        friends.friendTypingChanged(tox: tox, isTyping: true, friendNumber: 1)
        let changed = writes.count - quiet
        report("quiet contact", ["writes_as_it_was=\(quiet)", "changes=\(changed)"])
        XCTAssertEqual(quiet, 0, "a contact as it was wrote the profile \(quiet) times")
        XCTAssertEqual(changed, 4, "a change of a contact was not written")
        let row = try XCTUnwrap(realmManager.friend(publicKey: contactKey(1)))
        XCTAssertEqual(row.status, .away)
        XCTAssertEqual(row.statusMessage, "Away")
        XCTAssertEqual(row.name, "Contact One")
        XCTAssertEqual(row.nickname, "Contact One", "the nickname that followed the name stopped following it")
        XCTAssertTrue(row.isTyping)
    }

    /// A nickname the person chose stays when the contact's name comes again or changes.
    func testANicknameOfOurOwnStaysAsTheNameComesAgain() throws {
        let profile = try makeProfile("nickname")
        let realmManager = try profile.open()
        let tox = T48ContactsTox(real: try GroupTestBed.makeTox(savedData: nil))
        let source = T48Source(tox: tox, realTox: nil, realmManager: realmManager, saveURL: nil)
        let friends = try makeFriends(source)
        try addContact(1, to: realmManager, tox: tox, nickname: "Brother")
        friends.friendNameChanged(tox: tox, name: "Contact 1", friendNumber: 1)
        friends.friendNameChanged(tox: tox, name: "Contact 1 new", friendNumber: 1)
        let row = try XCTUnwrap(realmManager.friend(publicKey: contactKey(1)))
        XCTAssertEqual(row.name, "Contact 1 new")
        XCTAssertEqual(row.nickname, "Brother")
    }

    // MARK: - A busy hour

    /**
     An hour of a busy profile, sped up: a history of 60,000 texts of 2 KB in a group of 40; 30 rounds, each with 20
     contacts whose link goes and comes back (toxcore giving their name, status message, status and typing again), five
     members who leave and five who come back with their names, ten texts that come in, the last 200 texts read as the
     group's screen opens; a search through the whole history at round 20. Counted: the writes and saves of the contacts,
     the writes of the members' names as they were, and the file, versions, decrypted bytes and memory over the rounds.
     Before the search no round reads the history: what is read stays decrypted while the profile is open.
     */
    func testABusyHourOfAProfile() throws {
        try busyHour(privacy: .private)
    }

    /**
     The same hour in a public group, where a member who comes makes the profile read the group's newest row too
     (GRP-32). Its serve of the 130 minutes gives nothing here: each member who comes is served them, and every member
     once in 30 s (rule 38), of this history 7,800 texts a serve.
     */
    func testABusyHourOfAProfileInAPublicGroup() throws {
        try busyHour(privacy: .public)
    }

    private func busyHour(privacy: OCTToxGroupPrivacyState) throws {
        let writes = try XCTUnwrap(self.writes, "the writes of the profile cannot be counted")
        let profile = try makeProfile("busy")
        let realmManager = try profile.open()
        let realTox = try GroupTestBed.makeTox(savedData: nil)
        var error: NSError?
        let group = realTox.groupNew(with: privacy, groupName: "Busy group", peerName: "AZ iOS", error: &error)
        if let error = error {
            throw error
        }
        let chatIdHex = try realTox.groupChatIdHex(forGroupNumber: group).uppercased()
        let chat: OCTChat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: group, chatIdHex: chatIdHex,
                                                                            groupName: "Busy group", privacyState: privacy))
        chatKeys.append(chat.uniqueIdentifier)
        try profile.addTexts(60_000, size: 2048, chatId: chat.uniqueIdentifier)

        func member(_ number: Int) -> MembersTox.Peer {
            return MembersTox.Peer(peerId: UInt32(number), key: String(format: "%064lX", 0x4800 + number),
                                   name: "Member \(number)", role: .user, online: true)
        }
        let members = MembersTox(real: realTox, selfKey: String(repeating: "5E", count: 32), peers: (1...39).map(member))
        let tox = T48ContactsTox(real: members)
        let saveURL = profile.folder.appendingPathComponent("profile.tox")
        let contactsSource = T48Source(tox: tox, realTox: realTox, realmManager: realmManager, saveURL: saveURL)
        let groupsSource = T48Source(tox: tox, realTox: realTox, realmManager: realmManager, saveURL: saveURL)
        let friends = try makeFriends(contactsSource)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(groupsSource, forKey: "dataSource")
        if privacy == .public {
            groups.setupHistSyncIfNeeded()
            let sync = try XCTUnwrap(groups.histSync)
            sync.historySyncPacketsForGroupBlock = { _, _ in [] }
        }
        kept += [members, tox, contactsSource, groupsSource, friends, groups, realTox]
        let contacts = Array(1...20)
        for number in contacts {
            try addContact(number, to: realmManager, tox: tox)
        }
        (groups as AnyObject as! OCTSubmanagerGroups).refreshPeers(for: chat)
        settle(1)
        let decryptedAtStart = try countedDecryptedBytes("busy hour, start", verdict: true)

        writes.count = 0
        let filesAtStart = T48Probe.fileSize(profile.fileURL)
        let writtenAtStart = T48Probe.logicalWrites()
        let footprintAtStart = T48Probe.footprint()
        var contactWrites = 0
        var nameWrites = 0
        var flaps = 0
        var names = 0
        var maxVersions: UInt64 = 0
        var decryptedBeforeSearch: UInt64?
        let started = CACurrentMediaTime()
        let rounds = 30
        for round in 0..<rounds {
            // 1. Contacts whose link goes and comes back.
            var before = writes.count
            for number in contacts {
                let friendNumber = OCTToxFriendNumber(number)
                tox.connections[friendNumber] = OCTToxConnectionStatus.none
                friends.friendConnectionChanged(tox: tox, status: OCTToxConnectionStatus.none, friendNumber: friendNumber)
                tox.connections[friendNumber] = .TCP
                friends.friendConnectionChanged(tox: tox, status: .TCP, friendNumber: friendNumber)
                friends.friendNameChanged(tox: tox, name: "Contact \(number)", friendNumber: friendNumber)
                friends.friendStatusMessageChanged(tox: tox, statusMessage: "Here", friendNumber: friendNumber)
                friends.friendStatusChanged(tox: tox, status: OCTToxUserStatus.none, friendNumber: friendNumber)
                friends.friendTypingChanged(tox: tox, isTyping: false, friendNumber: friendNumber)
                flaps += 1
            }
            contactWrites += writes.count - before

            // 2. Five members leave and five come back.
            for step in 0..<5 {
                let number = 1 + (round * 5 + step) % 39
                members.peers.removeAll { $0.peerId == UInt32(number) }
                groups.tox(tox, groupPeerExitWithGroupNumber: group, peerId: UInt32(number), exitType: .timeout,
                           name: "Member \(number)", partMessage: nil)
            }
            for step in 0..<5 {
                let number = 1 + (round * 5 + step) % 39
                members.peers.append(member(number))
                groups.tox(tox, groupPeerJoinWithGroupNumber: group, peerId: UInt32(number))
            }
            settle(0.35)

            // 3. Their names again, as toxcore gives them after a join.
            before = writes.count
            for step in 0..<5 {
                let number = 1 + (round * 5 + step) % 39
                groups.tox(tox, groupPeerNameUpdate: "Member \(number)", groupNumber: group, peerId: UInt32(number))
                names += 1
            }
            nameWrites += writes.count - before

            // 4. Ten texts come in.
            for step in 0..<10 {
                let number = 1 + (round * 7 + step) % 39
                groups.tox(tox, groupMessage: "Round \(round) text \(step)", type: .normal, groupNumber: group,
                           peerId: UInt32(number), messageId: UInt32(round * 10 + step + 1))
            }

            // 5. The group's screen opens: its last 200 texts; at round 20 a search through the whole history.
            _ = try profile.readTexts(chatId: chat.uniqueIdentifier, newest: 200)
            if round == 20 {
                decryptedBeforeSearch = try countedDecryptedBytes("busy hour, before the search", verdict: true)
                _ = try profile.search("needle", chatId: chat.uniqueIdentifier)
            }
            settle(0.1)

            let versions = T48Probe.versions(of: realmManager.realm) ?? 0
            maxVersions = max(maxVersions, versions)
            if round % 5 == 4 || round == rounds - 1 {
                report("busy round", ["round=\(round + 1)",
                                      "writes=\(writes.count)",
                                      "file=\(mb(T48Probe.fileSize(profile.fileURL)))",
                                      "versions=\(versions)",
                                      "decrypted=\(mb(T48Probe.decryptedBytes()))",
                                      "footprint=\(mb(T48Probe.footprint()))",
                                      "saves_at_once=\(contactsSource.savesAtOnce + groupsSource.savesAtOnce)",
                                      "saves_written=\(contactsSource.savesWritten + groupsSource.savesWritten)"])
            }
        }
        let seconds = CACurrentMediaTime() - started
        settle(3.6)

        let written = T48Probe.logicalWrites().flatMap { end in writtenAtStart.map { end &- $0 } }
        // The rows of the group a text that comes in now has its words compared with, by time (45 s) and by time and
        // sender's name as the history's dedup asks (120 s).
        let now = Date().timeIntervalSince1970
        let windowRows45 = try windowRows(realmManager, chatId: chat.uniqueIdentifier, around: now, seconds: 45)
        let windowRows120 = try windowRows(realmManager, chatId: chat.uniqueIdentifier, around: now, seconds: 120)
        report("busy hour", ["rounds=\(rounds)",
                             "s=\(String(format: "%.1f", seconds))",
                             "writes=\(writes.count)",
                             "contact_writes=\(contactWrites)",
                             "flaps=\(flaps)",
                             "name_writes=\(nameWrites)",
                             "names=\(names)",
                             "contact_saves_at_once=\(contactsSource.savesAtOnce)",
                             "contact_saves_asked=\(contactsSource.savesAsked)",
                             "contact_saves_written=\(contactsSource.savesWritten)",
                             "save_bytes=\(contactsSource.bytesSaved + groupsSource.bytesSaved)",
                             "group_saves_at_once=\(groupsSource.savesAtOnce)",
                             "file=\(mb(filesAtStart))->\(mb(T48Probe.fileSize(profile.fileURL)))",
                             "max_versions=\(maxVersions)",
                             "decrypted=\(mb(decryptedAtStart))->\(mb(T48Probe.decryptedBytes()))",
                             "decrypted_before_search=\(mb(decryptedBeforeSearch))",
                             "footprint=\(mb(footprintAtStart))->\(mb(T48Probe.footprint()))",
                             "logical_writes=\(mb(written))",
                             "window_rows_45s=\(windowRows45)",
                             "window_rows_120s=\(windowRows120)"])

        XCTAssertEqual(contactsSource.savesAtOnce, 0, "contacts coming and going saved the whole profile at once")
        XCTAssertLessThanOrEqual(contactsSource.savesWritten, Int(seconds / 3) + 2,
                                 "contacts coming and going saved the profile more than once a window")
        XCTAssertLessThanOrEqual(contactWrites, 2 * flaps, "a contact coming back wrote what toxcore gave again as it was")
        XCTAssertEqual(nameWrites, 0, "the names of members as they were wrote the profile")
        // A round keeps 2 versions; a version held across the ten texts of a round makes 11. Halfway between them, 6
        // leaves room for a version or two more at the moment of the count and fails a hold across half those texts.
        XCTAssertLessThanOrEqual(maxVersions, 6, "the profile keeps old versions")
        if let start = decryptedAtStart, let beforeSearch = decryptedBeforeSearch {
            XCTAssertLessThanOrEqual(beforeSearch > start ? beforeSearch - start : 0, 24 * 1_048_576,
                                     "twenty rounds without a search read the group's history")
        }
    }

    /**
     The busy hour of a public group where each member who comes back asks for the history since a day ago and is
     served the long part of the catch-up (docs/NETWORK.md C6 rule 36, historyLongPartPacketsForGroupBlock) on the
     queue the sync serves it on, the main one: 10 rounds of five members who leave, come back and are served, and ten
     texts that come in; the versions counted after each round. A serve reads the long part, whose walk stops at its cap
     of 2,000 rows, and the rows of the 130 minutes for the plan of its records (recordPlanOfServeOfGroupNumber). Before
     each read had a pool of its own, what it left with the serve kept its query, and Realm the versions of the file it
     ran at, until the pool of the serve ended: 245 versions after the ten rounds, where a round keeps 2.
     */
    func testABusyHourOfLongServes() throws {
        try longServeHour(privacy: .public)
    }

    /**
     The same hour in a private group, served the private part of rule 74 (historyPrivatePartPacketsForGroupBlock),
     which reads the long part alone: 245 versions after the ten rounds too before that read had a pool of its own.
     */
    func testABusyHourOfPrivateLongServes() throws {
        try longServeHour(privacy: .private)
    }

    private func longServeHour(privacy: OCTToxGroupPrivacyState) throws {
        let profile = try makeProfile("serves")
        let realmManager = try profile.open()
        let realTox = try GroupTestBed.makeTox(savedData: nil)
        var error: NSError?
        let group = realTox.groupNew(with: privacy, groupName: "Busy group", peerName: "AZ iOS", error: &error)
        if let error = error {
            throw error
        }
        let chatIdHex = try realTox.groupChatIdHex(forGroupNumber: group).uppercased()
        let chat: OCTChat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: group, chatIdHex: chatIdHex,
                                                                            groupName: "Busy group", privacyState: privacy))
        chatKeys.append(chat.uniqueIdentifier)
        try profile.addTexts(60_000, size: 2048, chatId: chat.uniqueIdentifier)

        func member(_ number: Int) -> MembersTox.Peer {
            return MembersTox.Peer(peerId: UInt32(number), key: String(format: "%064lX", 0x4800 + number),
                                   name: "Member \(number)", role: .user, online: true)
        }
        let members = MembersTox(real: realTox, selfKey: String(repeating: "5E", count: 32), peers: (1...39).map(member))
        let tox = T48ContactsTox(real: members)
        let saveURL = profile.folder.appendingPathComponent("profile.tox")
        let groupsSource = T48Source(tox: tox, realTox: realTox, realmManager: realmManager, saveURL: saveURL)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(groupsSource, forKey: "dataSource")
        groups.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(groups.histSync)
        // The serve of the 130 minutes gives nothing, as in testABusyHourOfAProfileInAPublicGroup: the hour counts the
        // long serves alone.
        sync.historySyncPacketsForGroupBlock = { _, _ in [] }
        let longPart = try XCTUnwrap(sync.historyLongPartPacketsForGroupBlock)
        let privatePart = try XCTUnwrap(sync.historyPrivatePartPacketsForGroupBlock)
        kept += [members, tox, groupsSource, groups, realTox]
        (groups as AnyObject as! OCTSubmanagerGroups).refreshPeers(for: chat)
        settle(1)

        // Each member first seen online a day ago, so that its long part reads the day of the history before the 130
        // minutes. Read within the write, where Realm keeps nothing of the query after it.
        let dayAgo = Date().timeIntervalSince1970 - 86_400
        let memberClass = try GroupTestBed.appClass("OCTGroupMember", as: OCTGroupMember.Type.self)
        var membersSeen = 0
        try autoreleasepool {
            let realm: RLMRealm = realmManager.realm
            realm.beginWriteTransaction()
            let stored = memberClass.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@",
                                                                          chat.uniqueIdentifier))
            for index in 0..<stored.count {
                (stored.object(at: index) as AnyObject).setValue(dayAgo, forKey: "firstSeenDateInterval")
                membersSeen += 1
            }
            try realm.commitWriteTransaction()
        }
        XCTAssertGreaterThanOrEqual(membersSeen, 39, "the members of the group are not kept by key")
        // The rows the long part of the first of them reads now, as its serve sees the member, in a pool of the test.
        let (firstSeenAtStart, readAtStart) = autoreleasepool { () -> (TimeInterval, Int) in
            let now = Date().timeIntervalSince1970
            let key = member(1).key
            let firstSeen = realmManager.groupMemberFirstSeen(chat: chat, key: key)
            let part: OCTNgcHistoryLongPart = privacy == .public
                ? OCTNgcHistoryLongPart(askerPubHex: key, since: UInt64(dayAgo), now: now, firstSeen: firstSeen)
                : OCTNgcHistoryLongPart(privateAskerPubHex: key, since: UInt64(dayAgo), now: now, firstSeen: firstSeen)
            return (firstSeen, Int(realmManager.groupHistoryLongPart(groupNumber: group, part: part) { _ in true }))
        }
        XCTAssertEqual(firstSeenAtStart, dayAgo, accuracy: 1, "the serve does not see the member first seen a day ago")
        XCTAssertGreaterThan(readAtStart, 0, "the long part reads no row here, so the serves would read no history")

        var maxVersions: UInt64 = 0
        var packets = 0
        var emptyServes = 0
        var serveSeconds = 0.0
        let started = CACurrentMediaTime()
        let rounds = 10
        for round in 0..<rounds {
            // 1. Five members leave and five come back.
            for step in 0..<5 {
                let number = 1 + (round * 5 + step) % 39
                members.peers.removeAll { $0.peerId == UInt32(number) }
                groups.tox(tox, groupPeerExitWithGroupNumber: group, peerId: UInt32(number), exitType: .timeout,
                           name: "Member \(number)", partMessage: nil)
            }
            for step in 0..<5 {
                let number = 1 + (round * 5 + step) % 39
                members.peers.append(member(number))
                groups.tox(tox, groupPeerJoinWithGroupNumber: group, peerId: UInt32(number))
            }
            settle(0.35)

            // 2. Each of them asks for the history since a day ago and is served its long part, from the body of the
            // test, by the block the sync serves a long request with on the main queue.
            for step in 0..<5 {
                let key = member(1 + (round * 5 + step) % 39).key
                let now = Date().timeIntervalSince1970
                let serveStarted = CACurrentMediaTime()
                let served = privacy == .public ? longPart(group, false, key, UInt64(dayAgo), now).count
                                                : privatePart(group, key, UInt64(dayAgo), now).count
                serveSeconds += CACurrentMediaTime() - serveStarted
                packets += served
                emptyServes += served == 0 ? 1 : 0
            }

            // 3. Ten texts come in.
            for step in 0..<10 {
                let number = 1 + (round * 7 + step) % 39
                groups.tox(tox, groupMessage: "Round \(round) text \(step)", type: .normal, groupNumber: group,
                           peerId: UInt32(number), messageId: UInt32(round * 10 + step + 1))
            }
            settle(0.1)

            let versions = T48Probe.versions(of: realmManager.realm) ?? 0
            maxVersions = max(maxVersions, versions)
            report("serve round", ["privacy=\(privacy == .public ? "public" : "private")",
                                   "round=\(round + 1)",
                                   "packets=\(packets)",
                                   "empty_serves=\(emptyServes)",
                                   "file=\(mb(T48Probe.fileSize(profile.fileURL)))",
                                   "versions=\(versions)"])
        }
        let seconds = CACurrentMediaTime() - started
        let firstSeenAtEnd = autoreleasepool { realmManager.groupMemberFirstSeen(chat: chat, key: member(1).key) }
        report("serve hour", ["privacy=\(privacy == .public ? "public" : "private")",
                              "rounds=\(rounds)",
                              "s=\(String(format: "%.1f", seconds))",
                              "serve_s=\(String(format: "%.1f", serveSeconds))",
                              "read_at_start=\(readAtStart)",
                              "first_seen_kept=\(abs(firstSeenAtEnd - dayAgo) < 1)",
                              "packets=\(packets)",
                              "empty_serves=\(emptyServes)",
                              "max_versions=\(maxVersions)"])
        // As in the busy hour: a round keeps 2 versions, and 6 fails a version held across half the texts of a round.
        XCTAssertLessThanOrEqual(maxVersions, 6, "the profile keeps old versions")
    }

    /**
     Texts that come into a group read little of the group's history. To find a copy of a text near its time the profile
     asked Realm for a row of the chat with its words, the words named before the window of time, and Realm checks the
     conditions of a row in their order: it read the text of each row of the chat, and in an encrypted file each page
     read stays decrypted while the profile is open, so the first text after a start decrypted the whole history. With
     40,000 texts of 2 KB in a group (textsComingIn), three texts, a relayed copy and a record of the history grow the
     decrypted bytes by at most 16 MB (a fifth of the texts kept), and the dedup stays as it was: the copy and the record
     of a text kept here are copies, the record of another text is none, the same id with other words is a text of its
     own.
     */
    func testATextThatComesInReadsLittleOfItsGroupsHistory() throws {
        let seen = try textsComingIn(history: 40_000, name: "text-comes-in")
        report("text comes in", seen.steps)

        XCTAssertEqual(seen.stored, [1, 1, 1, 1], "a text that came in was not stored once, or a copy of one was stored")
        XCTAssertFalse(seen.recordTaken, "a record of the history with words of its own was taken for a copy")
        XCTAssertTrue(seen.copyTaken, "a record of the history of a text kept here was not taken for a copy")
        guard let growth = seen.growth else {
            print("T48 ios text comes in: Realm's count of decrypted pages is not reachable in this build")
            return
        }
        XCTAssertLessThanOrEqual(growth, 16 * 1_048_576, "texts that came in read the group's history")
    }

    /**
     The messages of a chat are found without reading the chat of every message of the history (task 48 C1: an
     index of the chat of a message). 100,000 messages in one chat and 200 in another, their chats keyed as the app
     keys them (UUIDs), the file closed and opened again; then, as a text from the contact asks for it, whether the chat
     holds a copy of it (its chat and the hash of its words, OCTSubmanagerChatsImpl), and the chat as its screen asks
     for it (its rows by date, each read). Each grows the decrypted bytes by at most 2 MB; both are printed.
     */
    func testTheMessagesOfAChatAreFoundWithoutReadingTheHistory() throws {
        try requireProbe()
        let profile = try makeProfile("chat-index")
        let history = UUID().uuidString
        let chatId = UUID().uuidString
        try profile.open()
        try profile.addTexts(100_000, size: 16, chatId: history)
        try profile.addTexts(200, size: 16, chatId: chatId)
        profile.close()
        settle(1.5)

        let realm: RLMRealm = try profile.open().realm
        let opened = try countedDecryptedBytes("chat index, opened", verdict: true)
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        var copies = -1
        autoreleasepool {
            let copy = NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText.msgv3HashHex == %@", chatId,
                                   String(repeating: "AB", count: 32))
            copies = Int(messageClass.objects(in: realm, with: copy).count)
        }
        let checked = try countedDecryptedBytes("chat index, a copy of a text", verdict: true, atLeast: opened)

        var found = 0
        let started = CACurrentMediaTime()
        autoreleasepool {
            let rows = messageClass.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@", chatId))
                .sortedResults(usingKeyPath: "dateInterval", ascending: false)
            for index in 0..<Int(rows.count) {
                let message = unsafeBitCast(rows.object(at: UInt(index)) as AnyObject, to: OCTMessageAbstract.self)
                _ = message.dateInterval
                found += 1
            }
        }
        let seconds = CACurrentMediaTime() - started
        let screen = try countedDecryptedBytes("chat index, the chat's screen", verdict: true, atLeast: checked ?? opened)
        report("chat index", ["history=100000",
                              "chat=\(found)",
                              "opened=\(mb(opened))",
                              "copy_of_a_text=\(mb(checked))",
                              "screen=\(mb(screen))",
                              "screen_ms=\(String(format: "%.1f", seconds * 1000))",
                              "file=\(mb(T48Probe.fileSize(profile.fileURL)))"])

        XCTAssertEqual(copies, 0, "a copy of a text nobody sent was found")
        XCTAssertEqual(found, 200, "the chat's messages were not all found")
        func growth(_ from: UInt64?, _ to: UInt64?) -> UInt64? {
            guard let from = from, let to = to else {
                return nil
            }
            return to > from ? to - from : 0
        }
        if let grown = growth(opened, checked) {
            XCTAssertLessThanOrEqual(grown, 2 * 1_048_576, "the copy of a text read the chat of every message of the history")
        }
        if let grown = growth(checked, screen) {
            XCTAssertLessThanOrEqual(grown, 2 * 1_048_576, "the chat's screen read the chat of every message of the history")
        }
    }

    /**
     The notifications hear the messages without sorting the history (task 48): NotificationCoordinator heard every
     message sorted by date, which sorted the whole history again at each write and kept the date of every message
     decrypted. 200,000 texts in one chat and a contact's chat, the file closed and copied; then, each on its own copy
     opened anew, 20 texts of the contact, each a write of its own heard before the next, by an observer of every
     message unsorted alone, as Realm's own share of hearing them, and by the coordinator as the app makes it (at the
     level Off, put back afterwards). The coordinator grows the decrypted bytes from the open to its last text by at
     most 2 MB more than the observer alone (heard sorted, some 11 MB more), and tells of each text; both are printed,
     with what putting each in grew them by.
     */
    func testTheNotificationsHearTheMessagesWithoutSortingTheHistory() throws {
        try requireProbe()
        let keptLevel = notificationsOff()
        defer {
            putBackNotificationLevel(keptLevel)
        }
        let (profile, sender, chatId) = try notificationsHistory("notify-heard")
        let copy = try makeCopy(of: profile, "notify-heard-copy")

        let alone = try textsHeard(profile, coordinator: false, chatId: chatId, sender: sender)
        let coordinator = try textsHeard(copy, coordinator: true, chatId: chatId, sender: sender)
        report("notifications heard", ["history=200000",
                                       "texts=\(T48Heard.textCount)",
                                       "alone_put_in=\(mb(alone.puttingIn))",
                                       "alone_texts=\(mb(alone.byTexts))",
                                       "alone=\(mb(alone.growth))",
                                       "coordinator_put_in=\(mb(coordinator.puttingIn))",
                                       "coordinator_texts=\(mb(coordinator.byTexts))",
                                       "coordinator=\(mb(coordinator.growth))",
                                       "notified=\(coordinator.notified)",
                                       "file=\(mb(T48Probe.fileSize(copy.fileURL)))"])

        XCTAssertEqual(alone.heard, T48Heard.textCount, "the observer alone did not hear every text")
        XCTAssertEqual(coordinator.heard, T48Heard.textCount, "the coordinator did not hear every text")
        XCTAssertEqual(coordinator.notified, T48Heard.textCount, "a text of the contact told of nothing")
        if let grownAlone = alone.growth, let grown = coordinator.growth {
            XCTAssertLessThanOrEqual(grown, grownAlone + 2 * 1024 * 1024,
                                     "the notifications read more of the history than an observer of every message")
        }
    }

    private static let notificationLevelKey = "user-info/notification-level"

    /// The level of the notifications set to Off through the raw key of the app's defaults, as NotifyLevelTests sets
    /// it: a change of the messages still picks the row it tells of, and nothing is shown or rung. What the key held
    /// comes back, for putBackNotificationLevel.
    private func notificationsOff() -> Any? {
        let kept = UserDefaults.standard.object(forKey: ProfileMemoryTests.notificationLevelKey)
        UserDefaults.standard.set(NotifyLevel.off.rawValue, forKey: ProfileMemoryTests.notificationLevelKey)
        return kept
    }

    private func putBackNotificationLevel(_ kept: Any?) {
        if let level = kept {
            UserDefaults.standard.set(level, forKey: ProfileMemoryTests.notificationLevelKey)
        } else {
            UserDefaults.standard.removeObject(forKey: ProfileMemoryTests.notificationLevelKey)
        }
    }

    /// A profile with 200,000 texts of 16 bytes in a chat, and a contact with its chat, closed: the profile, the
    /// contact's uniqueIdentifier and its chat's.
    private func notificationsHistory(_ name: String) throws -> (T48Profile, String, String) {
        let profile = try makeProfile(name)
        var sender = ""
        var chatId = ""
        try autoreleasepool {
            let realmManager = try profile.open()
            try profile.addTexts(200_000, size: 16, chatId: UUID().uuidString)
            let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
            friend.publicKey = contactKey(1)
            friend.nickname = "Contact 1"
            realmManager.add(friend)
            sender = friend.uniqueIdentifier
            chatId = try XCTUnwrap(realmManager.getOrCreateChat(with: friend)).uniqueIdentifier
        }
        profile.close()
        settle(1.5)
        return (profile, sender, chatId)
    }

    /// A text of the contact `sender` in its chat, dated `date`, not yet written.
    private func contactText(_ index: Int, chatId: String, sender: String,
                             at date: Double) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.uniqueIdentifier = UUID().uuidString
        text.text = "\(index) from the contact"
        text.isDelivered = true
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.uniqueIdentifier = UUID().uuidString
        message.chatUniqueIdentifier = chatId
        message.senderUniqueIdentifier = sender
        message.dateInterval = date
        message.messageText = text
        return message
    }

    /// Opens `profile`, puts in an observer of every message unsorted alone, or the notifications as the app makes
    /// them, and writes T48Heard.textCount texts of the contact `sender` into its chat, each in a write of its own,
    /// dated a second apart from a second on, and heard before the next; the decrypted bytes counted at the open, with
    /// the listener in and after the last text; the profile closed again.
    private func textsHeard(_ profile: T48Profile, coordinator: Bool, chatId: String,
                            sender: String) throws -> T48Heard {
        let name = coordinator ? "coordinator" : "observer alone"
        var seen = T48Heard()
        var heard = 0
        var notified = 0
        try autoreleasepool {
            let realm: RLMRealm = try profile.open().realm
            seen.opened = try countedDecryptedBytes("notifications, \(name), opened", verdict: true)
            // The coordinator holds what it reads weakly, as the app's manager keeps its own.
            let objects = OCTSubmanagerObjectsMock(realm: realm)
            try withExtendedLifetime(objects) {
                var token: RLMNotificationToken?
                var notifications: NotificationCoordinator?
                if coordinator {
                    notifications = NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(),
                                                            submanagerObjects: objects)
                    notifications?.messagesHeard = { change in
                        heard += 1
                        notified += change.notified == nil ? 0 : 1
                    }
                } else {
                    let messages = objects.objects(for: .messageAbstract, predicate: nil)
                    token = messages?.addNotificationBlock({ results, change, _ in
                        guard let results = results, let change = change, !change.insertions.isEmpty else {
                            return
                        }
                        for place in change.insertions where place.uintValue < results.count {
                            _ = (results.object(at: place.uintValue) as? OCTMessageAbstract)?.dateInterval
                        }
                        heard += 1
                    }, keyPaths: ["dateInterval"])
                }
                settle(0.5)
                seen.listening = try countedDecryptedBytes("notifications, \(name), listening", verdict: true,
                                                           atLeast: seen.opened)
                let start = Date().timeIntervalSince1970 + 1
                for index in 0..<T48Heard.textCount {
                    try autoreleasepool {
                        let message = try contactText(index, chatId: chatId, sender: sender, at: start + Double(index))
                        realm.beginWriteTransaction()
                        realm.add(message)
                        try realm.commitWriteTransaction()
                    }
                    let written = CACurrentMediaTime()
                    while heard <= index && CACurrentMediaTime() - written < 10 {
                        settle(0.02)
                    }
                }
                seen.written = try countedDecryptedBytes("notifications, \(name), texts heard", verdict: true,
                                                         atLeast: seen.listening)
                token?.invalidate()
                notifications?.messagesHeard = nil
                notifications = nil
            }
        }
        profile.close()
        settle(1)
        seen.heard = heard
        seen.notified = notified
        return seen
    }

    /**
     The copies of a text are found as before: by their exact words, in their own chat, public or private as asked, by
     id, by time and the sender's name, and by the author's key in any case. The words are now compared on the rows the
     other conditions of the lookup leave, no longer by Realm; this holds both ways. Also reported: whether a row 20 s
     after the time asked for is within a window of 45 s (it was not while the bounds went to the predicate as %f).
     */
    func testTheCopiesOfATextAreFoundAsBefore() throws {
        let profile = try makeProfile("copies")
        let realmManager = try profile.open()
        let realm: RLMRealm = realmManager.realm
        let chat: OCTChat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 7,
                                                                            chatIdHex: String(repeating: "AB", count: 32),
                                                                            groupName: "Copies", privacyState: .private))
        let other: OCTChat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 8,
                                                                             chatIdHex: String(repeating: "CD", count: 32),
                                                                             groupName: "Other", privacyState: .private))
        chatKeys += [chat.uniqueIdentifier, other.uniqueIdentifier]
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let textClass = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self)
        // Times a float keeps as they are (multiples of 128 s), as the bounds once went to the predicate as %f.
        let live = 1_766_400_000.0
        let relayed = 1_766_272_000.0
        let author = String(repeating: "AB12", count: 16)
        let privateAuthor = String(repeating: "cd34", count: 16)
        func add(_ words: String, in chat: OCTChat, id: Int32, at date: Double, name: String? = nil,
                 senderKey: String? = nil, historySync: Bool = false, privateFrom: String? = nil) throws {
            let text = textClass.init()
            text.uniqueIdentifier = UUID().uuidString
            text.text = words
            text.messageId = OCTToxMessageId(id)
            text.groupPeerName = name
            text.groupSenderPubkey = senderKey
            let message = messageClass.init()
            message.uniqueIdentifier = UUID().uuidString
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = date
            message.groupSyncDedupTimestamp = historySync ? 0 : date
            message.groupHistorySync = historySync
            message.groupPrivateMessage = privateFrom != nil
            message.groupPrivatePeerPubkey = privateFrom
            message.groupSenderPeerId = 3
            message.messageText = text
            realm.beginWriteTransaction()
            realm.add(message)
            try realm.commitWriteTransaction()
        }
        try add("Same words", in: chat, id: 77, at: live, name: "Member 1")
        try add("Relayed words", in: chat, id: 88, at: relayed, senderKey: author, historySync: true)
        try add("Twenty seconds after", in: chat, id: 66, at: relayed + 20, name: "Member 2")
        try add("Private words", in: chat, id: 99, at: live - 128 * 1_000, privateFrom: privateAuthor)
        try add("Cafe\u{301}", in: chat, id: 55, at: live - 128 * 2_000, name: "Member 1")
        try add("Words of another chat", in: other, id: 44, at: live, name: "Member 1")

        let manager = realmManager as AnyObject
        func method<F>(_ name: String, as type: F.Type) throws -> (Selector, F) {
            let selector = NSSelectorFromString(name)
            let found = try XCTUnwrap(class_getInstanceMethod(object_getClass(manager), selector), "no -\(name)")
            return (selector, unsafeBitCast(method_getImplementation(found), to: type))
        }
        typealias ByIdOfPeer = @convention(c) (AnyObject, Selector, OCTChat, UInt32, UInt32, NSString) -> Bool
        typealias ById = @convention(c) (AnyObject, Selector, OCTChat, UInt32, NSString) -> Bool
        typealias Private = @convention(c) (AnyObject, Selector, OCTChat, NSString, NSString) -> Bool
        typealias Near = @convention(c) (AnyObject, Selector, OCTChat, NSString, Double, Double) -> Bool
        typealias NearByName = @convention(c) (AnyObject, Selector, OCTChat, NSString, NSString?, Double, Double) -> Bool
        typealias First = @convention(c) (AnyObject, Selector, NSPredicate, NSString, NSString?, NSString?) -> AnyObject?
        let (byIdOfPeerSelector, byIdOfPeer) = try method("groupTextMessageExistsInChat:messageId:peerId:text:",
                                                          as: ByIdOfPeer.self)
        let (byIdSelector, byId) = try method("groupTextMessageExistsInChat:messageId:text:", as: ById.self)
        let (privateSelector, privateText) = try method("groupPrivateTextMessageExistsInChat:authorPubkey:text:",
                                                        as: Private.self)
        let (nearSelector, near) = try method("groupTextMessageExistsInChat:text:nearDateInterval:windowSeconds:",
                                              as: Near.self)
        let (nearByNameSelector, nearByName) = try method(
            "groupTextMessageExistsInChat:text:senderName:nearDateInterval:windowSeconds:", as: NearByName.self)

        // By id and words, public rows of the chat only.
        XCTAssertTrue(byId(manager, byIdSelector, chat, 77, "Same words"))
        XCTAssertFalse(byId(manager, byIdSelector, chat, 77, "Same words "))
        XCTAssertFalse(byId(manager, byIdSelector, chat, 77, "same words"))
        XCTAssertFalse(byId(manager, byIdSelector, chat, 78, "Same words"))
        XCTAssertFalse(byId(manager, byIdSelector, other, 77, "Same words"))
        XCTAssertFalse(byId(manager, byIdSelector, chat, 99, "Private words"), "a private row counted as a public copy")
        XCTAssertTrue(byId(manager, byIdSelector, chat, 55, "Cafe\u{301}" as NSString))
        XCTAssertFalse(byId(manager, byIdSelector, chat, 55, "Caf\u{E9}" as NSString), "the words compared as equivalent")
        XCTAssertTrue(byIdOfPeer(manager, byIdOfPeerSelector, chat, 77, 12, "Same words"))
        XCTAssertFalse(byIdOfPeer(manager, byIdOfPeerSelector, chat, 77, 12, "Other words"))
        // A private text of its author.
        XCTAssertTrue(privateText(manager, privateSelector, chat, privateAuthor as NSString, "Private words"))
        XCTAssertTrue(privateText(manager, privateSelector, chat, privateAuthor.uppercased() as NSString, "Private words"))
        XCTAssertFalse(privateText(manager, privateSelector, chat, privateAuthor as NSString, "Same words"))
        XCTAssertFalse(privateText(manager, privateSelector, chat, author.lowercased() as NSString, "Private words"))
        // By words near a time, with or without the sender's name.
        XCTAssertTrue(nearByName(manager, nearByNameSelector, chat, "Same words", "Member 1", live, 45))
        XCTAssertFalse(nearByName(manager, nearByNameSelector, chat, "Same words", "Member 2", live, 45))
        XCTAssertFalse(nearByName(manager, nearByNameSelector, chat, "Other words", "Member 1", live, 45))
        XCTAssertFalse(nearByName(manager, nearByNameSelector, chat, "Same words", "Member 1", live + 128 * 1_000, 45))
        XCTAssertFalse(nearByName(manager, nearByNameSelector, other, "Same words", "Member 1", live, 45))
        XCTAssertTrue(nearByName(manager, nearByNameSelector, chat, "Same words", nil, live, 45))
        XCTAssertTrue(near(manager, nearSelector, chat, "Same words", live, 3))
        XCTAssertFalse(near(manager, nearSelector, chat, "Same word", live, 3))
        XCTAssertFalse(near(manager, nearSelector, chat, "Private words", live - 128 * 1_000, 3), "a private row counted")
        XCTAssertTrue(near(manager, nearSelector, chat, "Relayed words", relayed, 3))
        // The first row of a predicate by its words and its author's key, as the proof of a relayed copy looks for it.
        let (firstSelector, first) = try method("firstRowOfPredicate:withText:senderName:authorKeyHex:", as: First.self)
        let relayedRows = NSPredicate(format: "chatUniqueIdentifier == %@ AND groupHistorySync == YES", chat.uniqueIdentifier)
        XCTAssertNotNil(first(manager, firstSelector, relayedRows, "Relayed words", nil, author.lowercased() as NSString))
        XCTAssertNil(first(manager, firstSelector, relayedRows, "Relayed words", nil, privateAuthor as NSString))
        XCTAssertNil(first(manager, firstSelector, relayedRows, "Same words", nil, nil))
        let liveRows = NSPredicate(format: "chatUniqueIdentifier == %@ AND groupHistorySync == NO", chat.uniqueIdentifier)
        XCTAssertNil(first(manager, firstSelector, liveRows, "Same words", nil, author as NSString),
                     "a row with no author's key matched one")

        let window = nearByName(manager, nearByNameSelector, chat, "Twenty seconds after", "Member 2", relayed, 45)
        report("copies", ["a_row_20s_after_within_45s=\(window)"])
    }

    /**
     A lookup of a text's copy by time compares the words of 1,000 rows of its window at most, the nearest in time first
     (kOCTTextLookupWindowRows in OCTRealmManager): with 1,500 texts within 100 s of the time asked for, as in a flood, a
     copy at that time is found, and one 100 s from it, in the window but beyond its 1,000 nearest texts, is not; asked
     for near its own time it is. Before the words of each row of a window were compared, however many it held.
     */
    func testAFloodHasItsThousandTextsNearestInTimeCompared() throws {
        let profile = try makeProfile("flood")
        let realmManager = try profile.open()
        let realm: RLMRealm = realmManager.realm
        let chat: OCTChat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: 9,
                                                                            chatIdHex: String(repeating: "EF", count: 32),
                                                                            groupName: "Flood", privacyState: .private))
        chatKeys.append(chat.uniqueIdentifier)
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let textClass = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self)
        // A time a float keeps as it is (a multiple of 128 s), as the bounds once went to the predicate as %f.
        let time = 1_766_400_000.0
        let flood = 1_500
        func row(_ words: String, id: Int, at date: Double, name: String) -> OCTMessageAbstract {
            let text = textClass.init()
            text.uniqueIdentifier = UUID().uuidString
            text.text = words
            text.messageId = OCTToxMessageId(id)
            text.groupPeerName = name
            let message = messageClass.init()
            message.uniqueIdentifier = UUID().uuidString
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = date
            message.groupSyncDedupTimestamp = date
            message.messageText = text
            return message
        }
        realm.beginWriteTransaction()
        for index in 0..<flood {
            realm.add(row("Flood \(index)", id: index + 1, at: time - 100 + 200 * Double(index) / Double(flood),
                          name: "Member 3"))
        }
        realm.add(row("At the time", id: 20_001, at: time, name: "Member 1"))
        realm.add(row("Far from the time", id: 20_002, at: time - 99.9, name: "Member 1"))
        try realm.commitWriteTransaction()

        let manager = realmManager as AnyObject
        func method<F>(_ name: String, as type: F.Type) throws -> (Selector, F) {
            let selector = NSSelectorFromString(name)
            let found = try XCTUnwrap(class_getInstanceMethod(object_getClass(manager), selector), "no -\(name)")
            return (selector, unsafeBitCast(method_getImplementation(found), to: type))
        }
        typealias Near = @convention(c) (AnyObject, Selector, OCTChat, NSString, Double, Double) -> Bool
        typealias NearByName = @convention(c) (AnyObject, Selector, OCTChat, NSString, NSString?, Double, Double) -> Bool
        typealias First = @convention(c) (AnyObject, Selector, NSPredicate, NSString, NSString?, NSString?) -> AnyObject?
        let (nearSelector, near) = try method("groupTextMessageExistsInChat:text:nearDateInterval:windowSeconds:",
                                              as: Near.self)
        let (nearByNameSelector, nearByName) = try method(
            "groupTextMessageExistsInChat:text:senderName:nearDateInterval:windowSeconds:", as: NearByName.self)
        let (firstSelector, first) = try method("firstRowOfPredicate:withText:senderName:authorKeyHex:", as: First.self)

        let rows = try windowRows(realmManager, chatId: chat.uniqueIdentifier, around: time, seconds: 120)
        XCTAssertEqual(rows, flood + 2, "the window of 120 s does not hold the flood")
        let window = windowPredicate(chatId: chat.uniqueIdentifier, around: time, seconds: 120)
        XCTAssertNotNil(first(manager, firstSelector, window, "Far from the time", "Member 1", nil),
                        "the window does not hold the copy far from the time")
        XCTAssertTrue(nearByName(manager, nearByNameSelector, chat, "At the time", "Member 1", time, 120))
        XCTAssertTrue(near(manager, nearSelector, chat, "At the time", time, 120))
        let farByName = nearByName(manager, nearByNameSelector, chat, "Far from the time", "Member 1", time, 120)
        let far = near(manager, nearSelector, chat, "Far from the time", time, 120)
        XCTAssertFalse(farByName, "more than 1,000 rows of a window compared")
        XCTAssertFalse(far, "more than 1,000 rows of a window compared")
        XCTAssertTrue(nearByName(manager, nearByNameSelector, chat, "Far from the time", "Member 1", time - 99.9, 120),
                      "a copy asked for near its own time not found")
        report("flood", ["window_rows=\(rows)", "far_copy_found=\(farByName || far)"])
    }

    // MARK: - Helpers

    /**
     What texts that come into a group read of its history: `history` texts of 2 KB in the group, one a second up to
     now, the profile opened again and the group's screen read (its newest 200 texts); then, one step after the other,
     three texts from three members, a copy of the first that a fourth member relays (its id, its words), a record of the
     group's history from a fifth (a text of the middle of the history, as the history's dedup takes it) and a record of
     the second text. The decrypted bytes after each step and the rows of the windows of time the lookups compare.
     */
    private func textsComingIn(history: Int, name: String) throws -> T48TextsComingIn {
        let profile = try makeProfile(name)
        let realTox = try GroupTestBed.makeTox(savedData: nil)
        var error: NSError?
        let group = realTox.groupNew(with: .private, groupName: "Busy group", peerName: "AZ iOS", error: &error)
        if let error = error {
            throw error
        }
        let chatIdHex = try realTox.groupChatIdHex(forGroupNumber: group).uppercased()
        let historyStart = Date().timeIntervalSince1970 - Double(history)
        // The history written, and every object of that open let go, so that the file closes before it opens again.
        let chatId: String = try autoreleasepool { () throws -> String in
            let realmManager = try profile.open()
            let chat: OCTChat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: group, chatIdHex: chatIdHex,
                                                                                groupName: "Busy group",
                                                                                privacyState: .private))
            let chatId: String = chat.uniqueIdentifier
            try profile.addTexts(history, size: 2048, chatId: chatId)
            return chatId
        }
        chatKeys.append(chatId)
        profile.close()
        settle(1.5)

        let realmManager = try profile.open()
        let chat: OCTChat = try XCTUnwrap(realmManager.getOrCreateGroupChat(withGroupNumber: group, chatIdHex: chatIdHex,
                                                                            groupName: "Busy group", privacyState: .private))
        func member(_ number: Int) -> MembersTox.Peer {
            return MembersTox.Peer(peerId: UInt32(number), key: String(format: "%064lX", 0x4800 + number),
                                   name: "Member \(number)", role: .user, online: true)
        }
        let members = MembersTox(real: realTox, selfKey: String(repeating: "5E", count: 32), peers: (1...5).map(member))
        let tox = T48ContactsTox(real: members)
        let source = T48Source(tox: tox, realTox: realTox, realmManager: realmManager,
                               saveURL: profile.folder.appendingPathComponent("profile.tox"))
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        kept += [members, tox, source, groups, realTox]
        (groups as AnyObject as! OCTSubmanagerGroups).refreshPeers(for: chat)
        _ = try profile.readTexts(chatId: chatId, newest: 200)
        settle(1.5)

        var seen = T48TextsComingIn()
        let before = try countedDecryptedBytes("opened with the newest 200", verdict: true)
        seen.steps = ["history=\(mb(UInt64(history * 2048)))", "opened_with_newest_200=\(mb(before))"]
        for number in 1...3 {
            groups.tox(tox, groupMessage: "Text \(number) that comes in", type: .normal, groupNumber: group,
                       peerId: UInt32(number), messageId: UInt32(9_000 + number))
            try seen.steps.append("text\(number)=\(mb(countedDecryptedBytes("text \(number)")))")
        }
        let now = Date().timeIntervalSince1970
        let liveWindowRows = try windowRows(realmManager, chatId: chatId, around: now, seconds: 45)
        seen.steps.append("live_window_rows=\(liveWindowRows)")
        groups.tox(tox, groupMessage: "Text 1 that comes in", type: .normal, groupNumber: group, peerId: 4, messageId: 9_001)
        try seen.steps.append("relayed_copy=\(mb(countedDecryptedBytes("relayed copy")))")

        let histSync = try XCTUnwrap(groups.value(forKey: "histSync") as? NSObject, "the group's history sync is not set up")
        let block = try XCTUnwrap(histSync.value(forKey: "messageExistsBlock"), "the history sync has no dedup")
        let exists = unsafeBitCast(block as AnyObject, to: T48MessageExists.self)
        let recordTime = historyStart + Double(history / 2) + 0.5
        seen.recordTaken = exists(chat, 9_100, 5, String(format: "%064lX", 0x4805) as NSString, "Member 5",
                                  "A text of the history", recordTime)
        try seen.steps.append("history_record=\(mb(countedDecryptedBytes("record of the history")))")
        let recordWindowRows = try windowRows(realmManager, chatId: chatId, around: recordTime, seconds: 120)
        seen.steps.append("record_window_rows=\(recordWindowRows)")
        seen.copyTaken = exists(chat, 9_002, 2, String(format: "%064lX", 0x4802) as NSString, "Member 2",
                                "Text 2 that comes in", now)
        let after = try countedDecryptedBytes("copy of a text kept", verdict: true)

        groups.tox(tox, groupMessage: "Other words", type: .normal, groupNumber: group, peerId: 1, messageId: 9_001)
        settle(0.5)
        seen.stored = try ["Text 1 that comes in", "Text 2 that comes in", "Text 3 that comes in", "Other words"].map {
            try profile.countTexts(chatId: chatId, words: $0)
        }
        seen.steps += ["stored=\(seen.stored.map { String($0) }.joined(separator: "/"))",
                       "footprint=\(mb(T48Probe.footprint()))"]
        if let start = before, let end = after {
            seen.growth = end > start ? end - start : 0
        }
        return seen
    }

    /// The rows of the chat in a window of `seconds` around `time`, whose words a lookup of a text's copy by time
    /// compares: the predicate of -[OCTRealmManager groupTextMessageExistsInChat:text:nearDateInterval:windowSeconds:]
    /// as it goes to Realm, its bounds given as there.
    private func windowPredicate(chatId: String, around time: Double, seconds: Double) -> NSPredicate {
        return NSPredicate(format: "chatUniqueIdentifier == %@ AND groupPrivateMessage == NO AND messageText != nil"
                           + " AND ((dateInterval >= %@ AND dateInterval <= %@) OR (groupSyncDedupTimestamp > 0"
                           + " AND groupSyncDedupTimestamp >= %@ AND groupSyncDedupTimestamp <= %@))",
                           chatId, NSNumber(value: time - seconds), NSNumber(value: time + seconds),
                           NSNumber(value: time - seconds), NSNumber(value: time + seconds))
    }

    private func windowRows(_ realmManager: OCTRealmManager, chatId: String, around time: Double,
                            seconds: Double) throws -> Int {
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let predicate = windowPredicate(chatId: chatId, around: time, seconds: seconds)
        return autoreleasepool {
            Int(messageClass.objects(in: realmManager.realm, with: predicate).count)
        }
    }

    private func makeProfile(_ name: String) throws -> T48Profile {
        let profile = try T48Profile(name: name)
        profiles.append(profile)
        return profile
    }

    /// A profile of its own with a copy of the file of `profile`, which is closed, and its key.
    private func makeCopy(of profile: T48Profile, _ name: String) throws -> T48Profile {
        let copy = try T48Profile(name: name, key: XCTUnwrap(profile.key))
        profiles.append(copy)
        try FileManager.default.copyItem(at: profile.fileURL, to: copy.fileURL)
        return copy
    }

    private func randomKey() -> Data {
        return Data((0..<64).map { _ in UInt8.random(in: 0...255) })
    }

    /// A contact's key toxcore takes (the last byte below 0x80).
    private func contactKey(_ number: Int) -> String {
        return String(format: "%062lX", 0x5A5A00 + number) + "21"
    }

    private func addContact(_ number: Int, to realmManager: OCTRealmManager, tox: T48ContactsTox,
                            nickname: String? = nil) throws {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = contactKey(number)
        friend.name = "Contact \(number)"
        friend.nickname = nickname ?? "Contact \(number)"
        friend.statusMessage = "Here"
        friend.friendNumber = OCTToxFriendNumber(number)
        realmManager.add(friend)
        tox.keys[OCTToxFriendNumber(number)] = contactKey(number)
        tox.names[OCTToxFriendNumber(number)] = "Contact \(number)"
    }

    private func makeFriends(_ source: T48Source) throws -> OCTSubmanagerFriendsImpl {
        let friends = try GroupTestBed.appClass("OCTSubmanagerFriendsImpl", as: OCTSubmanagerFriendsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        friends.setValue(source, forKey: "dataSource")
        kept += [source, friends]
        return friends
    }

    private func compactOffTheMainThread(_ compact: @escaping (URL, Data?) -> Bool,
                                         _ profile: T48Profile) -> (compacted: Bool, seconds: Double, peakFootprint: UInt64) {
        let peak = T48PeakFootprint()
        let done = expectation(description: "compacted")
        var compacted = false
        let started = CACurrentMediaTime()
        DispatchQueue.global(qos: .userInitiated).async {
            compacted = compact(profile.fileURL, profile.key)
            done.fulfill()
        }
        wait(for: [done], timeout: 900)
        let seconds = CACurrentMediaTime() - started
        return (compacted, seconds, peak.stop())
    }

    /// The database at `url`, closed, as a newer build leaves it: the next version of the schema, its rows as they
    /// were, through the configuration of the realm manager (+configurationWithFileURL:encryptionKey:) of the app's
    /// copy.
    private func raiseSchema(of url: URL, key: Data) throws {
        let managerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let configurationSelector = NSSelectorFromString("configurationWithFileURL:encryptionKey:")
        let made = try XCTUnwrap((managerClass as AnyObject).perform(configurationSelector, with: url as NSURL,
                                                                     with: key as NSData))
        let configuration = unsafeBitCast(made.takeUnretainedValue(), to: RLMRealmConfiguration.self)
        configuration.schemaVersion += 1
        configuration.migrationBlock = nil
        let realmClass: AnyClass = try XCTUnwrap(NSClassFromString("RLMRealm"))
        let selector = NSSelectorFromString("realmWithConfiguration:error:")
        let method = try XCTUnwrap(class_getClassMethod(realmClass, selector), "RLMRealm opens no configuration")
        typealias Open = @convention(c) (AnyClass, Selector, RLMRealmConfiguration,
                                         AutoreleasingUnsafeMutablePointer<NSError?>?) -> Unmanaged<RLMRealm>?
        let openRealm = unsafeBitCast(method_getImplementation(method), to: Open.self)
        try autoreleasepool {
            var error: NSError?
            let opened = openRealm(realmClass, selector, configuration, &error)
            let realm = try XCTUnwrap(opened?.takeUnretainedValue(), "the database did not open: \(String(describing: error))")
            realm.invalidate()
        }
    }

    private func makeConfiguration(_ name: String) throws -> OCTManagerConfiguration {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("t48-\(name)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        folders.append(folder)
        let configuration = try XCTUnwrap(OCTManagerConfiguration.configurationWithBaseDirectory(folder.path))
        // A core that never connects: no UDP, no local network, its network held, a proxy nobody listens on.
        configuration.options.udpEnabled = false
        configuration.options.localDiscoveryEnabled = false
        configuration.options.holePunchingEnabled = false
        configuration.options.proxyType = .socks5
        configuration.options.proxyHost = "127.0.0.1"
        let stub = try WakeRouteTests.ProxyStub(.socks5)
        configuration.options.proxyPort = stub.port
        stub.stop()
        configuration.networkHeld = true
        return configuration
    }

    private func startManager(_ configuration: OCTManagerConfiguration) throws -> OCTManager {
        let made = expectation(description: "the manager")
        var manager: OCTManager?
        ToxFactory.createToxWithConfiguration(configuration, encryptPassword: password, successBlock: { created in
            manager = created
            made.fulfill()
        }, failureBlock: { error in
            XCTFail("no manager: \(error)")
            made.fulfill()
        })
        wait(for: [made], timeout: 300)
        return try XCTUnwrap(manager)
    }

    /// A real manager on a profile of the test's own, its Tox and its contacts submanager, reached by their keys (the
    /// bundle of the tests links a copy of objcTox of its own).
    private func startWorld(_ name: String) throws -> T48World {
        let configuration = try makeConfiguration(name)
        let manager = try startManager(configuration)
        let impl = try XCTUnwrap(manager as? NSObject)
        let tox = unsafeBitCast(try XCTUnwrap(impl.value(forKey: "tox")) as AnyObject, to: OCTTox.self)
        let friends = unsafeBitCast(manager.friends as AnyObject, to: OCTSubmanagerFriendsImpl.self)
        kept.append(impl)
        return T48World(manager: manager, tox: tox, friends: friends, configuration: configuration)
    }

    private func savedOnDisk(_ world: T48World) throws -> Data {
        let sealed = try Data(contentsOf: URL(fileURLWithPath: world.configuration.fileStorage.pathForToxSaveFile))
        return try OCTToxEncryptSave.decryptData(sealed, withPassphrase: password)
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 60)
    }

    /// The bytes Realm keeps decrypted, as a pass of its page reclaimer counted them after the step. Realm counts them
    /// only in such a pass, which a timer of a second, with a second of leeway, runs at background priority, and a busy
    /// machine puts such work off for seconds or minutes: the count then stays as an older pass left it (0 MB after a
    /// read of 12.5 MB of texts, held for 1.2 s once a block of background priority had run). The probe, the governor of
    /// Realm's reclaimer while a test runs (T48ReclaimProbe), sees each pass and the bytes it counted, in one hold of
    /// Realm's mutex with the count. The count taken is that of the second pass seen after the step: the first counted
    /// after the step's call returned, the second also holds what Realm finished for the step a pass later (a closed
    /// file's pages go when the last of Realm's references to the file does). Where `atLeast` names a count the step
    /// cannot have made less, a later pass is taken while the second counted less. Without such a pass within 30 s
    /// (120 s where the test's verdict rests on the count) the count is printed ("counter not settled", with the passes,
    /// the counts seen and the machine's load) and taken as it is, and a test whose verdict rests on it is skipped with
    /// those numbers: an old count says nothing of the profile. `limit` gives the tests of this count a shorter time;
    /// `onStart` runs for them once the passes before the step are known. Without the probe (REALM_PAGE_GOVERNOR_CFG, or
    /// no set_page_reclaim_governor in the app's image) the count is read as before (countedDecryptedBytesWithoutProbe).
    /// It is called outside XCTUnwrap and the other assertions: they record what their expression throws, a skip too,
    /// as a failure.
    private func countedDecryptedBytes(_ step: String, verdict: Bool = false, atLeast least: UInt64? = nil,
                                       limit: TimeInterval? = nil, onStart: () -> Void = {},
                                       file: StaticString = #filePath, line: UInt = #line) throws -> UInt64? {
        guard T48ReclaimProbe.isIn else {
            return try countedDecryptedBytesWithoutProbe(step, verdict: verdict, file: file, line: line)
        }
        let before = T48ReclaimProbe.lastPass().number
        onStart()
        let seconds = limit ?? (verdict ? 120 : 30)
        let started = CACurrentMediaTime()
        var counts: [UInt64] = []
        while true {
            let pass = T48ReclaimProbe.lastPass()
            if pass.number >= before + 2 {
                if counts.last != pass.load {
                    counts.append(pass.load)
                }
                if pass.load >= (least ?? 0) {
                    let waited = CACurrentMediaTime() - started
                    if waited > 4 {
                        print("T48 ios counter: \(step) waited \(String(format: "%.1f", waited)) s for two passes of"
                              + " Realm's reclaimer")
                    }
                    return pass.load
                }
            }
            if CACurrentMediaTime() - started >= seconds {
                var message = "counter not settled: \(step): \(pass.number - before) passes of Realm's reclaimer in"
                    + " \(String(format: "%.1f", seconds)) s"
                if !counts.isEmpty {
                    message += ", counted " + counts.map { mb($0) }.joined(separator: " ")
                }
                if let least = least {
                    message += ", at least \(mb(least)) asked"
                }
                message += ", load \(loadAverage())"
                print("T48 ios \(message)")
                if verdict {
                    throw XCTSkip(message, file: file, line: line)
                }
                if pass.number > before {
                    return pass.load
                }
                return T48Probe.decryptedBytes()
            }
            settle(0.1)
        }
    }

    /// The count as it was read before the probe, where the probe is not in: from 2.2 s after the step and once a block
    /// run at background priority has run (within 30 s, or 120 s where the test's verdict rests on the count), every
    /// 0.2 s until it has held for 1.2 s, longer than the reclaimer's passes are apart, within 8 s. A count that did not
    /// settle is printed ("counter not settled", with the counts read), and a test whose verdict rests on it is skipped.
    private func countedDecryptedBytesWithoutProbe(_ step: String, verdict: Bool,
                                                   file: StaticString, line: UInt) throws -> UInt64? {
        settle(2.2)
        let ran = XCTestExpectation(description: "a block of background priority ran")
        let enqueued = CACurrentMediaTime()
        DispatchQueue.global(qos: .background).async {
            ran.fulfill()
        }
        let backgroundLimit = verdict ? 120 : 30
        let background = XCTWaiter.wait(for: [ran], timeout: TimeInterval(backgroundLimit))
        let waited = CACurrentMediaTime() - enqueued
        if waited > 1 {
            print("T48 ios counter: \(step) waited \(String(format: "%.1f", waited)) s for work of background priority")
        }
        guard var count = T48Probe.decryptedBytes() else {
            return nil
        }
        var counts = [count]
        let polled = CACurrentMediaTime()
        var heldSince = polled
        while CACurrentMediaTime() - heldSince < 1.2 {
            if background != .completed || CACurrentMediaTime() - polled >= 8 {
                let message = "counter not settled: \(step) read " + counts.map { mb($0) }.joined(separator: " ")
                    + (background == .completed ? " in 8 s"
                        : ", no work of background priority ran in \(backgroundLimit) s")
                print("T48 ios \(message)")
                if verdict {
                    throw XCTSkip(message, file: file, line: line)
                }
                return count
            }
            settle(0.2)
            guard let now = T48Probe.decryptedBytes() else {
                return nil
            }
            if now != count {
                count = now
                counts.append(now)
                heldSince = CACurrentMediaTime()
            }
        }
        return count
    }

    /// Skips a test of Realm's count that needs the probe where it is not in.
    private func requireProbe() throws {
        guard T48ReclaimProbe.isIn else {
            throw XCTSkip("the probe of Realm's reclaimer is not in: REALM_PAGE_GOVERNOR_CFG is set, or the app's image"
                          + " has no set_page_reclaim_governor")
        }
    }

    /// A profile with 2,000 texts of 2 KB in a chat, closed and opened again, its texts not read since.
    private func smallHistory(_ name: String) throws -> (T48Profile, String) {
        try requireProbe()
        let profile = try makeProfile(name)
        try profile.open()
        let chatId = "t48-\(name)"
        try profile.addTexts(2_000, size: 2048, chatId: chatId)
        profile.close()
        try profile.open()
        return (profile, chatId)
    }

    /// Keeps the next `count` passes of Realm's reclaimer back, and every pass after them out, once the passes are
    /// made (T48ReclaimProbe.keepBackPasses); the test is skipped with the machine's load where they are not made in 30 s.
    private func keepBackPasses(_ count: Int) throws {
        T48ReclaimProbe.keepBackPasses(count)
        try waitForProbe("\(count) passes kept back") {
            T48ReclaimProbe.passesKeptBack >= count
        }
    }

    /// Waits for `count` passes of Realm's reclaimer seen by the probe.
    private func waitForPasses(_ count: UInt64) throws {
        let before = T48ReclaimProbe.lastPass().number
        try waitForProbe("\(count) passes") {
            T48ReclaimProbe.lastPass().number >= before + count
        }
    }

    private func waitForProbe(_ what: String, until done: () -> Bool) throws {
        let started = CACurrentMediaTime()
        while !done() {
            if CACurrentMediaTime() - started >= 30 {
                T48ReclaimProbe.releasePasses()
                throw XCTSkip("Realm's reclaimer did not make \(what) in 30 s, load \(loadAverage())")
            }
            settle(0.1)
        }
    }

    private func mb(_ bytes: UInt64?) -> String {
        guard let bytes = bytes else {
            return "n/a"
        }
        return String(format: "%.1fMB", Double(bytes) / 1_048_576)
    }

    private func report(_ step: String, _ values: [String]) {
        print("T48 ios \(step): " + values.joined(separator: " "))
    }

    /// The load of the machine over the last minute (the simulator runs on the Mac's kernel).
    private func loadAverage() -> String {
        var loads = [Double](repeating: 0, count: 3)
        guard getloadavg(&loads, 3) == 3 else {
            return "n/a"
        }
        return String(format: "%.2f", loads[0])
    }
}

/// A real manager of a test and the parts of it the test drives.
struct T48World {
    let manager: OCTManager
    let tox: OCTTox
    let friends: OCTSubmanagerFriendsImpl
    let configuration: OCTManagerConfiguration
}

/// What the tests of task 48 read of the process and of a profile.
enum T48Probe {
    private static let decryptedPagesSymbol = "_ZN5realm4util23get_num_decrypted_pagesEv"
    private static let versionsSymbol = "_ZNK5realm5Realm22get_number_of_versionsEv"
    private static let reclaimGovernorSymbol = "_ZN5realm4util25set_page_reclaim_governorEPNS0_19PageReclaimGovernorE"

    /// The image of the app's code, whose copy of Realm objcTox uses: the bundle of the tests carries a copy of its own.
    /// Khandaq.debug.dylib in a Debug build.
    private static let appImage: UnsafeMutableRawPointer? = {
        for index in 0..<_dyld_image_count() {
            guard let cName = _dyld_get_image_name(index) else {
                continue
            }
            let name = String(cString: cName)
            guard name.contains(".app/"), !name.contains(".xctest/") else {
                continue
            }
            if let handle = dlopen(cName, RTLD_NOLOAD | RTLD_LAZY), dlsym(handle, decryptedPagesSymbol) != nil {
                return handle
            }
        }
        return nil
    }()

    /// The memory the system counts against the app (phys_footprint).
    static func footprint() -> UInt64 {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<natural_t>.size)
        let result = withUnsafeMutablePointer(to: &info) { pointer -> kern_return_t in
            return pointer.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                return task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
            }
        }
        return result == KERN_SUCCESS ? info.phys_footprint : 0
    }

    /// The bytes the app wrote to files since it started (proc_pid_rusage, ri_logical_writes).
    static func logicalWrites() -> UInt64? {
        typealias PidRusage = @convention(c) (Int32, Int32, UnsafeMutableRawPointer?) -> Int32
        guard let symbol = dlsym(UnsafeMutableRawPointer(bitPattern: -2), "proc_pid_rusage") else {
            return nil
        }
        var info = rusage_info_v4()
        let result = withUnsafeMutablePointer(to: &info) { pointer -> Int32 in
            return unsafeBitCast(symbol, to: PidRusage.self)(getpid(), 4, UnsafeMutableRawPointer(pointer))
        }
        return result == 0 ? info.ri_logical_writes : nil
    }

    /// The bytes of the Realm files of the app it keeps decrypted (Realm's count of decrypted pages, which its reclaimer
    /// updates in its passes, about once a second, and a busy machine less often; ProfileMemoryTests.countedDecryptedBytes
    /// takes the count of a pass that began after the step).
    static func decryptedBytes() -> UInt64? {
        guard let image = appImage, let symbol = dlsym(image, decryptedPagesSymbol) else {
            return nil
        }
        typealias Pages = @convention(c) () -> UInt
        return UInt64(unsafeBitCast(symbol, to: Pages.self)()) * UInt64(getpagesize())
    }

    /// realm::util::set_page_reclaim_governor of the app's copy of Realm, whose reclaimer counts the decrypted pages
    /// of the app's files (the bundle of the tests carries a copy of Realm of its own): nil where it is not exported.
    static func reclaimGovernorSetter() -> UnsafeMutableRawPointer? {
        guard let image = appImage else {
            return nil
        }
        return dlsym(image, reclaimGovernorSymbol)
    }

    /// The versions of its file Realm keeps for `realm` and its readers (realm::Realm::get_number_of_versions).
    static func versions(of realm: RLMRealm) -> UInt64? {
        guard let image = appImage, let symbol = dlsym(image, versionsSymbol),
              let ivar = class_getInstanceVariable(object_getClass(realm), "_realm") else {
            return nil
        }
        let object = UnsafeRawPointer(Unmanaged.passUnretained(realm).toOpaque())
        guard let shared = object.load(fromByteOffset: ivar_getOffset(ivar), as: UnsafeRawPointer?.self) else {
            return nil
        }
        typealias Versions = @convention(c) (UnsafeRawPointer) -> UInt64
        return unsafeBitCast(symbol, to: Versions.self)(shared)
    }

    /// What the system still lets the app take before it ends it (os_proc_available_memory): 0 where it sets no limit.
    static func availableMemory() -> UInt64? {
        typealias Available = @convention(c) () -> UInt
        guard let symbol = dlsym(UnsafeMutableRawPointer(bitPattern: -2), "os_proc_available_memory") else {
            return nil
        }
        return UInt64(unsafeBitCast(symbol, to: Available.self)())
    }

    static func fileSize(_ url: URL) -> UInt64 {
        let attributes = try? FileManager.default.attributesOfItem(atPath: url.path)
        return (attributes?[.size] as? NSNumber)?.uint64Value ?? 0
    }

    /// The app's +[OCTRealmManager compactDatabaseIfNeededAtURL:encryptionKey:], nil before task 48.
    static func compaction() -> ((URL, Data?) -> Bool)? {
        guard let cls = NSClassFromString("OCTRealmManager") else {
            return nil
        }
        let selector = NSSelectorFromString("compactDatabaseIfNeededAtURL:encryptionKey:")
        guard let method = class_getClassMethod(cls, selector) else {
            return nil
        }
        typealias Compact = @convention(c) (AnyClass, Selector, NSURL, NSData?) -> Bool
        let compact = unsafeBitCast(method_getImplementation(method), to: Compact.self)
        return { url, key in
            return compact(cls, selector, url as NSURL, key.map { $0 as NSData })
        }
    }
}

/// The highest footprint while it runs, read every 20 ms off the main thread.
final class T48PeakFootprint {
    private let lock = NSLock()
    private var peak: UInt64 = 0
    private var running = true
    private let finished = DispatchSemaphore(value: 0)

    init() {
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            while let self = self, self.isRunning {
                let now = T48Probe.footprint()
                self.lock.lock()
                self.peak = max(self.peak, now)
                self.lock.unlock()
                usleep(20_000)
            }
            self?.finished.signal()
        }
    }

    private var isRunning: Bool {
        lock.lock()
        defer {
            lock.unlock()
        }
        return running
    }

    func stop() -> UInt64 {
        lock.lock()
        running = false
        lock.unlock()
        _ = finished.wait(timeout: .now() + 2)
        lock.lock()
        defer {
            lock.unlock()
        }
        return max(peak, T48Probe.footprint())
    }
}

/// A profile's Realm file of a test's own and the app's OCTRealmManager on it, encrypted with a key of its own.
final class T48Profile {
    let folder: URL
    let fileURL: URL
    let key: Data?
    private(set) var realmManager: OCTRealmManager?
    private let ownsFolder: Bool

    /// A profile in a folder of its own, with a key of its own unless one is given.
    init(name: String, key: Data = Data((0..<64).map { _ in UInt8.random(in: 0...255) })) throws {
        folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("t48-\(name)-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        fileURL = folder.appendingPathComponent("profile.realm")
        self.key = key
        ownsFolder = true
    }

    init(fileURL: URL, key: Data?) throws {
        folder = fileURL.deletingLastPathComponent()
        self.fileURL = fileURL
        self.key = key
        ownsFolder = false
    }

    @discardableResult
    func open() throws -> OCTRealmManager {
        if let realmManager = realmManager {
            return realmManager
        }
        let made = try autoreleasepool { () -> OCTRealmManager in
            return try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
                .init(databaseFileURL: fileURL, encryptionKey: key))
        }
        realmManager = made
        return made
    }

    /// The file closed: the manager and its Realm let go of.
    func close() {
        autoreleasepool {
            realmManager?.realm.invalidate()
            realmManager = nil
        }
    }

    func remove() {
        close()
        if ownsFolder {
            try? FileManager.default.removeItem(at: folder)
        }
    }

    /// `count` texts of `size` bytes in the chat, a thousand to a write, as a history the app stored: the n-th, the n-th
    /// oldest, says "n " and its letters.
    func addTexts(_ count: Int, size: Int, chatId: String) throws {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let textClass = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self)
        let letters = String(repeating: "x", count: size)
        let start = Date().timeIntervalSince1970 - Double(count)
        var index = 0
        while index < count {
            try autoreleasepool {
                realm.beginWriteTransaction()
                let end = min(count, index + 1000)
                while index < end {
                    let text = textClass.init()
                    text.uniqueIdentifier = UUID().uuidString
                    text.text = "\(index) " + letters
                    text.isDelivered = true
                    let message = messageClass.init()
                    message.uniqueIdentifier = UUID().uuidString
                    message.chatUniqueIdentifier = chatId
                    message.dateInterval = start + Double(index)
                    message.messageText = text
                    realm.add(message)
                    index += 1
                }
                try realm.commitWriteTransaction()
            }
        }
    }

    /// The data the file holds: the size of a copy of it that Realm writes compacted, as a compaction leaves it.
    func compactedCopySize() throws -> UInt64 {
        let copy = folder.appendingPathComponent("compacted-copy.realm")
        try? FileManager.default.removeItem(at: copy)
        defer {
            try? FileManager.default.removeItem(at: copy)
        }
        try XCTUnwrap(realmManager).realm.writeCopy(to: copy, encryptionKey: key)
        return T48Probe.fileSize(copy)
    }

    /// `count` texts of `size` bytes that come in one by one, each its own write, after the texts the chat has.
    func addTextsOneByOne(_ count: Int, size: Int, chatId: String) throws {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let textClass = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self)
        let letters = String(repeating: "y", count: size)
        let start = Date().timeIntervalSince1970
        for index in 0..<count {
            try autoreleasepool {
                realm.beginWriteTransaction()
                let text = textClass.init()
                text.uniqueIdentifier = UUID().uuidString
                text.text = "in \(index) " + letters
                let message = messageClass.init()
                message.uniqueIdentifier = UUID().uuidString
                message.chatUniqueIdentifier = chatId
                message.dateInterval = start + Double(index)
                message.messageText = text
                realm.add(message)
                try realm.commitWriteTransaction()
            }
        }
    }

    /// The number of texts of the chat. The pool lets go of the results, which hold the file open, before the caller
    /// closes the profile.
    func countTexts(chatId: String) throws -> Int {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        return autoreleasepool {
            Int(messageClass.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@", chatId)).count)
        }
    }

    /// The number of texts of the chat with exactly these words.
    func countTexts(chatId: String, words: String) throws -> Int {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        return autoreleasepool {
            Int(messageClass.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText.text == %@",
                                                                  chatId, words)).count)
        }
    }

    /// Removes the texts of the chat but `percent` of them: of each hundred by date, the first `percent` stay; `spread`,
    /// one in every 100 / `percent` stays, each apart from the next as a file grown by its free space holds them.
    func deleteTexts(keepingPercent percent: Int, chatId: String, spread: Bool = false) throws {
        guard percent < 100 else {
            return
        }
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        let every = max(1, 100 / percent)
        try autoreleasepool {
            let messages = messageClass.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@", chatId))
                .sortedResults(usingKeyPath: "dateInterval", ascending: true)
            var doomed: [RLMObject] = []
            for index in 0..<messages.count where spread ? Int(index) % every != 0 : Int(index % 100) >= percent {
                let message = unsafeBitCast(messages.object(at: index) as AnyObject, to: OCTMessageAbstract.self)
                if let text = message.messageText {
                    doomed.append(text)
                }
                doomed.append(message)
            }
            realm.beginWriteTransaction()
            realm.deleteObjects(doomed as NSArray)
            try realm.commitWriteTransaction()
        }
    }

    /// The texts of the chat read, newest first (`newest` of them, or all): their number, their bytes, the oldest one.
    func readTexts(chatId: String, newest: Int = Int.max) throws -> (count: Int, bytes: Int, first: String?) {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        var count = 0
        var bytes = 0
        var first: String?
        autoreleasepool {
            let messages = messageClass.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@", chatId))
                .sortedResults(usingKeyPath: "dateInterval", ascending: false)
            let total = Int(messages.count)
            let limit = min(total, newest)
            var index = 0
            while index < limit {
                autoreleasepool {
                    let end = min(limit, index + 2000)
                    while index < end {
                        let message = unsafeBitCast(messages.object(at: UInt(index)) as AnyObject, to: OCTMessageAbstract.self)
                        let text = message.messageText?.text ?? ""
                        bytes += text.utf8.count
                        count += 1
                        if index == total - 1 {
                            first = text
                        }
                        index += 1
                    }
                }
            }
        }
        return (count, bytes, first)
    }

    /// A search through every text of the chat, as the search of a conversation runs it.
    func search(_ words: String, chatId: String) throws -> Int {
        let realm: RLMRealm = try XCTUnwrap(realmManager).realm
        let messageClass = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self)
        return autoreleasepool { () -> Int in
            let found = messageClass.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@ AND messageText.text CONTAINS[c] %@",
                                                                          chatId, words))
            return Int(found.count)
        }
    }
}

/// What ProfileMemoryTests.textsComingIn(history:name:) saw: its steps as printed, the bytes decrypted from the first
/// text to the last record, the rows kept of each text, and whether the history's dedup took the record of a text of
/// its own (it should not) and the record of a text kept here (it should) for copies.
struct T48TextsComingIn {
    var steps: [String] = []
    var growth: UInt64?
    var stored: [Int] = []
    var recordTaken = false
    var copyTaken = false
}

/// What ProfileMemoryTests.textsHeard saw: the decrypted bytes at the open, with the listener in and after the texts,
/// the changes the listener heard and the texts the coordinator told of.
struct T48Heard {
    static let textCount = 20
    var opened: UInt64?
    var listening: UInt64?
    var written: UInt64?
    var heard = 0
    var notified = 0

    /// From the open to the last text heard.
    var growth: UInt64? {
        return T48Heard.grown(opened, written)
    }

    /// What putting the listener in grew the bytes by.
    var puttingIn: UInt64? {
        return T48Heard.grown(opened, listening)
    }

    /// What the texts grew them by.
    var byTexts: UInt64? {
        return T48Heard.grown(listening, written)
    }

    private static func grown(_ from: UInt64?, _ to: UInt64?) -> UInt64? {
        guard let from = from, let to = to else {
            return nil
        }
        return to > from ? to - from : 0
    }
}

/// The dedup of the group's history (OCTNgcGroupHistSyncMessageExistsBlock): chat, message id, peer, author's key, name,
/// words, time.
typealias T48MessageExists = @convention(block) (OCTChat, UInt32, UInt32, NSString?, NSString?, NSString?, Double) -> Bool

/// OCTRealmManager's upsert of a group's peer, as the groups submanager calls it.
final class T48Peers {
    private let realmManager: OCTRealmManager
    private let selector = NSSelectorFromString("upsertGroupPeerForChat:peerId:peerName:peerRole:peerPublicKeyHex:")
    private typealias Upsert = @convention(c) (AnyObject, Selector, AnyObject, UInt32, NSString?, Int, NSString?) -> Void
    private let upsertPeer: Upsert

    init(_ realmManager: OCTRealmManager) throws {
        self.realmManager = realmManager
        let method = try XCTUnwrap(class_getInstanceMethod(object_getClass(realmManager), selector),
                                   "OCTRealmManager has no upsertGroupPeerForChat:peerId:peerName:peerRole:peerPublicKeyHex:")
        upsertPeer = unsafeBitCast(method_getImplementation(method), to: Upsert.self)
    }

    func upsert(chat: OCTChat, peerId: UInt32, name: String, role: OCTToxGroupRole, key: String?) {
        upsertPeer(realmManager, selector, chat, peerId, name as NSString, role.rawValue, key.map { $0 as NSString })
    }
}

/// Counts the saves of a Tox profile (-[OCTTox save]) of one Tox while it is installed, in both copies of the class.
final class ToxSaves {
    private let lock = NSLock()
    private var counted = 0
    private var installed: [(method: Method, original: IMP)] = []

    var count: Int {
        lock.lock()
        defer {
            lock.unlock()
        }
        return counted
    }

    init?(of tox: OCTTox) {
        let selector = NSSelectorFromString("save")
        var classes: [AnyClass] = [OCTTox.self]
        if let app = NSClassFromString("OCTTox"), app !== OCTTox.self {
            classes.append(app)
        }
        typealias Save = @convention(c) (AnyObject, Selector) -> AnyObject?
        let watched = ObjectIdentifier(tox)
        for cls in classes {
            guard let method = class_getInstanceMethod(cls, selector) else {
                continue
            }
            let original = method_getImplementation(method)
            let save = unsafeBitCast(original, to: Save.self)
            let counting: @convention(block) (AnyObject) -> AnyObject? = { [weak self] saved in
                if let self = self, ObjectIdentifier(saved) == watched {
                    self.lock.lock()
                    self.counted += 1
                    self.lock.unlock()
                }
                return save(saved, selector)
            }
            method_setImplementation(method, imp_implementationWithBlock(counting))
            installed.append((method, original))
        }
        guard !installed.isEmpty else {
            return nil
        }
    }

    /// Puts the methods back as they were.
    func remove() {
        for (method, original) in installed {
            method_setImplementation(method, original)
        }
        installed = []
    }
}

/// Stands in for OCTTox where the contacts submanager asks it about contacts: their keys, names and links, and the
/// packets that go as one comes online, which are taken. Everything else goes to `real`: a Tox, or a group's MembersTox.
final class T48ContactsTox: NSObject {
    var keys: [OCTToxFriendNumber: String] = [:]
    var names: [OCTToxFriendNumber: String] = [:]
    var connections: [OCTToxFriendNumber: OCTToxConnectionStatus] = [:]
    private let real: NSObject

    init(real: NSObject) {
        self.real = real
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return real
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || real.responds(to: aSelector)
    }

    @objc(publicKeyFromFriendNumber:error:)
    func key(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return keys[friendNumber]
    }

    @objc(friendConnectionStatusWithFriendNumber:error:)
    func connection(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> OCTToxConnectionStatus {
        return connections[friendNumber] ?? OCTToxConnectionStatus.none
    }

    @objc func friendsArray() -> [NSNumber] {
        return keys.keys.sorted().map { NSNumber(value: $0) }
    }

    @objc(friendNameWithFriendNumber:error:)
    func name(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> String? {
        return names[friendNumber]
    }

    @objc(friendGetCapabilitiesWithFriendNumber:)
    func capabilities(ofFriendNumber friendNumber: OCTToxFriendNumber) -> OCTToxCapabilities {
        return 0
    }

    @objc(friendGetLastOnlineWithFriendNumber:error:)
    func lastOnline(ofFriendNumber friendNumber: OCTToxFriendNumber, error: NSErrorPointer) -> Date? {
        return Date()
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(toFriendNumber friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        return true
    }

    @objc(sendLosslessPacketWithFriendNumber:pktid:data:error:)
    func sendLosslessPacket(toFriendNumber friendNumber: OCTToxFriendNumber, pktid: UInt8, data: String, error: NSErrorPointer) -> Bool {
        return true
    }
}

/// What the submanagers ask their manager for (OCTSubmanagerDataSource), counting the saves of the Tox profile they ask
/// for: at once (-managerSaveTox) and the ones that may wait (-managerSaveToxSoon), which are written as OCTManagerImpl
/// writes them, once at the end of a window of 3 s. A save writes the real Tox's profile to `saveURL`.
final class T48Source: NSObject {
    private let tox: NSObject
    private let realTox: OCTTox?
    private let realmManager: OCTRealmManager
    private let saveURL: URL?
    let center = NotificationCenter()
    private(set) var savesAtOnce = 0
    private(set) var savesAsked = 0
    private(set) var savesWritten = 0
    private(set) var bytesSaved = 0
    private var waiting = false

    init(tox: NSObject, realTox: OCTTox?, realmManager: OCTRealmManager, saveURL: URL?) {
        self.tox = tox
        self.realTox = realTox
        self.realmManager = realmManager
        self.saveURL = saveURL
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return false
    }

    @objc func managerSaveTox() {
        savesAtOnce += 1
        write()
    }

    @objc func managerSaveToxSoon() {
        savesAsked += 1
        guard !waiting else {
            return
        }
        waiting = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 3) { [weak self] in
            guard let self = self, self.waiting else {
                return
            }
            self.write()
        }
    }

    private func write() {
        waiting = false
        savesWritten += 1
        guard let realTox = realTox, let saveURL = saveURL else {
            return
        }
        guard let data = realTox.save() else {
            return
        }
        bytesSaved += data.count
        try? data.write(to: saveURL, options: .atomic)
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return center
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }

    @objc func managerGetChats() -> NSObject? {
        return nil
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFileStorage() -> NSObject? {
        return nil
    }
}
