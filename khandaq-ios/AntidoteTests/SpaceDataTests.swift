// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I8; docs/DESIGN-spaces.md 3.1, F12): the data of the second space. Its folder is outside the
 profiles the sign-in screen lists, out of backups and CompleteUnlessOpen; its files are sealed under its key and read
 through plain copies that go when it closes; what the main space keeps in UserDefaults and objcTox keeps there or in the
 Keychain goes into its own sealed store. Every folder is one of the test's own, and every key of the app's defaults it
 could touch is put back as it was.
 */
final class SpaceDataTests: XCTestCase {
    private var base: URL!
    private var folders: SpaceFolders!
    private let primitives = SodiumLockPrimitives()
    private let routedKey = "user-info/send-read-receipts"
    private var routedBefore: Any?
    private let levelKey = "user-info/notification-level"
    private var levelBefore: Any?
    private var spacesBefore = LockSession.spacesOn
    private let friendKey = "0B1C2D3E4F5061728394A5B6C7D8E9F00112233445566778899AABBCCDDEEF51"

    override func setUp() {
        super.setUp()
        base = FileManager.default.temporaryDirectory.appendingPathComponent("space-data-\(UUID().uuidString)",
                                                                             isDirectory: true)
        try? FileManager.default.createDirectory(at: base, withIntermediateDirectories: true, attributes: nil)
        folders = SpaceFolders(support: base.appendingPathComponent("support", isDirectory: true),
                               temporary: base.appendingPathComponent("tmp", isDirectory: true))
        routedBefore = UserDefaults.standard.object(forKey: routedKey)
        levelBefore = UserDefaults.standard.object(forKey: levelKey)
        spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
    }

    override func tearDown() {
        OpenSpace.current?.close()
        OCTSpaceFiles.closeSpace()
        SpaceDefaults.store = nil
        OCTProfileDefaults.spaceStore = nil
        OCTPushPreview.ownPushRegistered = true
        // Whatever a broken routing wrote into the app's own defaults or Keychain goes back as it was.
        restore(routedKey, routedBefore)
        restore(levelKey, levelBefore)
        OCTPushPreview.forgetFriendPublicKey(friendKey)
        LockSession.spacesOn = spacesBefore
        try? FileManager.default.removeItem(at: base)
        super.tearDown()
    }

    // MARK: - The folder

    func testTheFolderIsOutsideTheProfilesNotBackedUpAndCompleteUnlessOpen() throws {
        let id = primitives.random(SpaceFolders.idSize)
        let folder = try XCTUnwrap(folders.make(id))
        let hex = SpaceFolders.hex(id)
        XCTAssertEqual(hex.count, 32)
        XCTAssertEqual(hex, hex.lowercased())
        XCTAssertEqual(folder.lastPathComponent, hex)
        XCTAssertEqual(folder.deletingLastPathComponent().lastPathComponent, "spaces")
        XCTAssertEqual(folders.ids(), [id])

        // The app's own: Application Support/spaces, never Documents/saves, the folder the sign-in lists.
        let app = SpaceFolders.app
        let saves = ProfileManager().pathForProfileWithName("x")
        XCTAssertFalse(app.folder(id).path.hasPrefix((saves as NSString).deletingLastPathComponent))
        XCTAssertTrue(app.root.path.hasSuffix("Library/Application Support/spaces"))

        for url in [folders.root, folder] {
            let values = try url.resourceValues(forKeys: [.isExcludedFromBackupKey])
            XCTAssertEqual(values.isExcludedFromBackup, true, url.lastPathComponent)
        }
        let protection = try FileManager.default.attributesOfItem(atPath: folder.path)[.protectionKey] as? FileProtectionType
        if let protection = protection {
            XCTAssertEqual(protection, .completeUnlessOpen)
        }

        folders.removeAll()
        XCTAssertFalse(FileManager.default.fileExists(atPath: folders.root.path))
    }

    // MARK: - Files under the space's key (F12)

    func testAFileOfTheSpaceIsSealedAndReadInMemoryWithACopyOnlyForAViewer() throws {
        let root = base.appendingPathComponent("space", isDirectory: true)
        let plain = base.appendingPathComponent("tmp/open", isDirectory: true)
        let key = primitives.random(32)
        OCTSpaceFiles.openSpace(withKey: key, root: root.path, plainDirectory: plain.path)
        let stored = root.appendingPathComponent("files/photo.jpg")
        try FileManager.default.createDirectory(at: stored.deletingLastPathComponent(), withIntermediateDirectories: true)
        let words = Data(("The station at 5:45, " + String(repeating: "x", count: 140_000)).utf8)
        try words.write(to: stored)
        XCTAssertTrue(OCTSpaceFiles.isInSpace(stored.path))

        XCTAssertTrue(OCTSpaceFiles.sealInPlace(stored.path))
        let onDisk = try Data(contentsOf: stored)
        XCTAssertEqual(onDisk.prefix(8), Data("KHQFILE1".utf8))
        XCTAssertNil(onDisk.range(of: Data("station".utf8)), "nothing of it in the clear")
        XCTAssertTrue(OCTSpaceFiles.isSealedFile(atPath: stored.path))

        // Read in memory, whole or by ranges across the chunks: nothing plain on the disk.
        XCTAssertEqual(OCTSpaceFiles.data(ofFileAtPath: stored.path), words)
        XCTAssertEqual(OCTSpaceFiles.plainSizeOfFile(atPath: stored.path), Int64(words.count))
        for (offset, length) in [(0, 10), (65_530, 20), (65_536, 65_536), (131_000, 50_000), (words.count - 3, 99)] {
            let expected = words.subdata(in: offset..<min(words.count, offset + length))
            XCTAssertEqual(OCTSpaceFiles.readRangeOfFile(atPath: stored.path, offset: UInt64(offset), length: UInt(length)),
                           expected, "\(offset)+\(length)")
        }
        XCTAssertEqual(plainFiles(in: plain), [], "a read left a plain file")

        // An OCTMessageFile gives the file as it is kept.
        let file = OCTMessageFile()
        file.internalSetFilePath(stored.path)
        XCTAssertEqual(file.storedFilePath(), stored.path)
        XCTAssertEqual(file.filePath(), stored.path)

        // A viewer's copy: made on demand, protected Complete, removed with the viewer.
        let copy = try XCTUnwrap(OCTSpaceFiles.copyPath(forPath: stored.path))
        XCTAssertTrue(copy.hasPrefix(plain.path))
        XCTAssertEqual(try Data(contentsOf: URL(fileURLWithPath: copy)), words)
        XCTAssertEqual((copy as NSString).lastPathComponent, "photo.jpg", "the copy keeps its name")
        if let protection = try FileManager.default.attributesOfItem(atPath: copy)[.protectionKey] as? FileProtectionType {
            XCTAssertEqual(protection, .complete)
        }
        OCTSpaceFiles.removeCopy(ofPath: stored.path)
        XCTAssertFalse(FileManager.default.fileExists(atPath: copy), "the viewer went and its copy stayed")

        _ = OCTSpaceFiles.copyPath(forPath: stored.path)
        OCTSpaceFiles.closeSpace()
        XCTAssertFalse(FileManager.default.fileExists(atPath: plain.path), "the copies go with the space")
        XCTAssertNil(OCTSpaceFiles.data(ofFileAtPath: stored.path).flatMap { $0 == words ? $0 : nil },
                     "closed, nothing opens it")
        XCTAssertTrue(OCTSpaceFiles.isSealedFile(atPath: stored.path))
    }

    func testADownloadLandsSealedWithNothingPlainAndAnUploadKeepsItsTransferCopy() throws {
        let root = base.appendingPathComponent("space", isDirectory: true)
        let plain = base.appendingPathComponent("tmp/open", isDirectory: true)
        OCTSpaceFiles.openSpace(withKey: primitives.random(32), root: root.path, plainDirectory: plain.path)
        let result = root.appendingPathComponent("files/voice.m4a")
        let partialFolder = try XCTUnwrap(OCTSpaceFiles.partialFolder(forPath: result.path))
        XCTAssertTrue(partialFolder.hasPrefix(base.appendingPathComponent("tmp").path))
        let partial = URL(fileURLWithPath: partialFolder).appendingPathComponent("part")
        let words = Data("a voice note of the second space".utf8)
        try words.write(to: partial)

        XCTAssertTrue(OCTSpaceFiles.sealFile(atPath: partial.path, toPath: result.path, keepPlainCopy: false))
        XCTAssertFalse(FileManager.default.fileExists(atPath: partial.path))
        XCTAssertTrue(OCTSpaceFiles.isSealedFile(atPath: result.path))
        XCTAssertEqual(OCTSpaceFiles.data(ofFileAtPath: result.path), words)
        XCTAssertEqual(plainFiles(in: plain), [], "a download left a plain copy")

        // An upload: sealed where it is, its plain bytes kept as the transfer's copy, which reads as the file did.
        let upload = root.appendingPathComponent("files/sent.txt")
        try words.write(to: upload)
        XCTAssertTrue(OCTSpaceFiles.sealFile(atPath: upload.path, toPath: upload.path, keepPlainCopy: true))
        XCTAssertTrue(OCTSpaceFiles.isSealedFile(atPath: upload.path))
        let transfer = try XCTUnwrap(OCTSpaceFiles.transferPath(forPath: upload.path))
        XCTAssertTrue(transfer.hasPrefix(plain.appendingPathComponent("transfer").path))
        XCTAssertEqual(try Data(contentsOf: URL(fileURLWithPath: transfer)), words)

        // Outside the space (the main space) nothing is sealed: the file is only moved, as before.
        let outside = base.appendingPathComponent("main/files/a.txt")
        try FileManager.default.createDirectory(at: outside.deletingLastPathComponent(), withIntermediateDirectories: true)
        let source = base.appendingPathComponent("main/src.txt")
        try words.write(to: source)
        XCTAssertNil(OCTSpaceFiles.partialFolder(forPath: outside.path))
        XCTAssertTrue(OCTSpaceFiles.sealFile(atPath: source.path, toPath: outside.path, keepPlainCopy: true))
        XCTAssertEqual(try Data(contentsOf: outside), words)
        XCTAssertEqual(OCTSpaceFiles.copyPath(forPath: outside.path), outside.path)
        XCTAssertEqual(OCTSpaceFiles.data(ofFileAtPath: outside.path), words)
    }

    /// A download as objcTox writes it (OCTFilePathOutput): its bytes in the space's temporary folder while they come,
    /// then the file sealed in the space's folder, and nothing plain left anywhere.
    func testADownloadOfObjcToxEndsSealedWithNothingPlain() throws {
        let root = base.appendingPathComponent("space", isDirectory: true)
        let temporary = base.appendingPathComponent("tmp", isDirectory: true)
        let plain = temporary.appendingPathComponent("open", isDirectory: true)
        OCTSpaceFiles.openSpace(withKey: primitives.random(32), root: root.path, plainDirectory: plain.path)
        let result = root.appendingPathComponent("files/clip.mp4")
        try FileManager.default.createDirectory(at: result.deletingLastPathComponent(), withIntermediateDirectories: true)
        let output = try XCTUnwrap(OCTFilePathOutput(resultFilePath: result.path, ownerIdentifier: "message-1"))
        let bytes = primitives.random(150_000)
        XCTAssertTrue(output.prepareToWrite())
        XCTAssertTrue(output.write(bytes.prefix(70_000)))
        XCTAssertTrue(output.write(bytes.suffix(80_000)))
        XCTAssertTrue(output.finishWriting())
        XCTAssertTrue(OCTSpaceFiles.isSealedFile(atPath: result.path))
        XCTAssertEqual(OCTSpaceFiles.data(ofFileAtPath: result.path), bytes)
        XCTAssertEqual(plainFiles(in: temporary), [], "plain bytes of the download left behind")
        XCTAssertEqual(plainFiles(in: root.appendingPathComponent("files")), ["clip.mp4"])
    }

    func testTheFormatRefusesAnotherKeyAChangedByteACutAndChunksInAnotherOrder() throws {
        let key = primitives.random(32)
        for size in [0, 1, 65_535, 65_536, 65_537, 200_000] {
            let source = base.appendingPathComponent("plain-\(size)")
            let sealed = base.appendingPathComponent("sealed-\(size)")
            let opened = base.appendingPathComponent("opened-\(size)")
            let bytes = primitives.random(size)
            try bytes.write(to: source)
            XCTAssertTrue(OCTSpaceFiles.sealFile(source.path, into: sealed.path, key: key), "\(size)")
            XCTAssertTrue(OCTSpaceFiles.openFile(sealed.path, into: opened.path, key: key), "\(size)")
            XCTAssertEqual(try Data(contentsOf: opened), bytes, "\(size)")
            XCTAssertFalse(OCTSpaceFiles.openFile(sealed.path, into: opened.path, key: primitives.random(32)), "\(size)")
        }

        let sealed = base.appendingPathComponent("sealed-200000")
        let whole = try Data(contentsOf: sealed)
        let chunk = 65_536 + 16
        let bent = base.appendingPathComponent("bent")
        let out = base.appendingPathComponent("out")

        var flipped = whole
        flipped[100] ^= 1
        try flipped.write(to: bent)
        XCTAssertFalse(OCTSpaceFiles.openFile(bent.path, into: out.path, key: key), "a changed byte")

        // The last chunk cut off: what is left ends on a chunk that was not sealed as the last.
        try whole.prefix(32 + 3 * chunk).write(to: bent)
        XCTAssertFalse(OCTSpaceFiles.openFile(bent.path, into: out.path, key: key), "cut after a whole chunk")

        let first = whole[32..<(32 + chunk)]
        let second = whole[(32 + chunk)..<(32 + 2 * chunk)]
        try (whole.prefix(32) + second + first + whole.suffix(from: 32 + 2 * chunk)).write(to: bent)
        XCTAssertFalse(OCTSpaceFiles.openFile(bent.path, into: out.path, key: key), "two chunks swapped")

        let other = base.appendingPathComponent("sealed-65537")
        let header = try Data(contentsOf: other).prefix(32)
        try (header + whole.suffix(from: 32)).write(to: bent)
        XCTAssertFalse(OCTSpaceFiles.openFile(bent.path, into: out.path, key: key), "another file's header")
    }

    func testTheSweepSealsWhatWasLeftPlainButTheFilesOfTheirOwnEncryption() throws {
        let root = base.appendingPathComponent("space", isDirectory: true)
        OCTSpaceFiles.openSpace(withKey: primitives.random(32), root: root.path,
                                plainDirectory: base.appendingPathComponent("tmp/open").path)
        let plainNames = ["air-local.json", "files/a.jpg", "files/group/x/b.mp4", "wallpapers/c.jpg"]
        let ownNames = ["save.tox", "database", "database.management/x", "key.bin", "settings.bin"]
        for name in plainNames + ownNames {
            let url = root.appendingPathComponent(name)
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            try Data("plain \(name)".utf8).write(to: url)
        }
        let placeholder = root.appendingPathComponent("files/reserved.jpg")
        try Data().write(to: placeholder)

        XCTAssertEqual(OCTSpaceFiles.sweepFolderSkipping(OpenSpace.ownEncryption), UInt(plainNames.count))
        for name in plainNames {
            XCTAssertTrue(OCTSpaceFiles.isSealedFile(atPath: root.appendingPathComponent(name).path), name)
        }
        for name in ownNames {
            XCTAssertFalse(OCTSpaceFiles.isSealedFile(atPath: root.appendingPathComponent(name).path), name)
        }
        XCTAssertEqual(try Data(contentsOf: placeholder).count, 0, "the empty placeholder of a download stays")
        XCTAssertEqual(OCTSpaceFiles.sweepFolderSkipping(OpenSpace.ownEncryption), 0, "a second sweep finds nothing")
    }

    /**
     KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): what the second space keeps with the history of its database, beside it
     at the top of its folder, is left as it was written by the sweep that runs as the space opens and closes: the
     copies (which the database's key keeps), the clone being taken back and its side files, the count of the tries,
     and the file and the mark of a compaction. A start reads each of them; sealed, a copy would never come back, a
     compaction's file would take the place of the database sealed, and the counts would start again at each opening.
     A file of such a name deeper in the folder, and one that only begins with the database's name, are sealed.
     */
    func testTheSweepLeavesWhatIsKeptWithTheHistoryOfTheDatabase() throws {
        let root = base.appendingPathComponent("space", isDirectory: true)
        OCTSpaceFiles.openSpace(withKey: primitives.random(32), root: root.path,
                                plainDirectory: base.appendingPathComponent("tmp/open").path)
        let keptNames = ["database.corrupt", "database.corrupt.attempts", "database.kept-20270101T102030Z",
                         "database.kept-20270101T102030Z-2", "database.kept-20270101T102030Z-2.attempts",
                         "database.restored-20270101T102030Z", "database.fallback-20270101T102030Z",
                         "database.restoring", "database.restoring.lock", "database.restoring.management/access_control",
                         "database.precompact", "database.compacting"]
        let plainNames = ["files/database.corrupt", "files/database.kept-20270101T102030Z", "database-notes.txt"]
        for name in keptNames + plainNames {
            let url = root.appendingPathComponent(name)
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            try Data("as written \(name)".utf8).write(to: url)
        }

        XCTAssertEqual(OCTSpaceFiles.sweepFolderSkipping(OpenSpace.ownEncryption), UInt(plainNames.count))
        for name in keptNames {
            let url = root.appendingPathComponent(name)
            XCTAssertEqual(try Data(contentsOf: url), Data("as written \(name)".utf8), name)
        }
        for name in plainNames {
            XCTAssertTrue(OCTSpaceFiles.isSealedFile(atPath: root.appendingPathComponent(name).path), name)
        }
    }

    // MARK: - Settings into the profile

    func testTheSpaceKeepsItsSettingsSealedInItsFolderAndNotInUserDefaults() throws {
        let id = primitives.random(SpaceFolders.idSize)
        let folder = try XCTUnwrap(folders.make(id))
        let key = primitives.random(32)
        let store = try XCTUnwrap(SpaceSettingsStore(folder: folder, spaceId: id, key: key))
        SpaceDefaults.store = store

        let defaults = UserDefaultsManager()
        XCTAssertEqual(defaults.notificationLevel, .off, "the second space starts at Off (F9)")
        XCTAssertTrue(defaults.sendReadReceipts, "a setting it never had reads as the default, not the main space's")
        defaults.sendReadReceipts = false
        XCTAssertFalse(defaults.sendReadReceipts)
        XCTAssertEqual(store.object(forKey: routedKey) as? Bool, false)
        XCTAssertTrue(equal(UserDefaults.standard.object(forKey: routedKey), routedBefore), "UserDefaults untouched")
        // The device's own keys are the same whatever space is open.
        XCTAssertTrue(equal(SpaceDefaults.object(forKey: "user-info/last-active-profile"),
                            UserDefaults.standard.object(forKey: "user-info/last-active-profile")))

        let file = try Data(contentsOf: folder.appendingPathComponent(SpaceSettingsStore.fileName))
        XCTAssertEqual(file.prefix(8), Data("KHQSSET1".utf8))
        XCTAssertNil(file.range(of: Data("read-receipts".utf8)), "no key or value in the clear")

        SpaceDefaults.store = nil
        XCTAssertTrue(equal(UserDefaultsManager().sendReadReceipts as Any?,
                            (routedBefore as? Bool) ?? true), "the main space reads its own again")

        let again = try XCTUnwrap(SpaceSettingsStore(folder: folder, spaceId: id, key: key))
        XCTAssertEqual(again.object(forKey: routedKey) as? Bool, false)
        XCTAssertNil(SpaceSettingsStore(folder: folder, spaceId: id, key: primitives.random(32)),
                     "another key opens nothing, and the file is not written over")
        XCTAssertNil(SpaceSettingsStore(folder: folder, spaceId: primitives.random(16), key: key))
    }

    func testWhatObjcToxKeepsOfTheProfileGoesIntoTheSpaceStore() throws {
        let id = primitives.random(SpaceFolders.idSize)
        let folder = try XCTUnwrap(folders.make(id))
        let store = try XCTUnwrap(SpaceSettingsStore(folder: folder, spaceId: id, key: primitives.random(32)))
        OCTProfileDefaults.spaceStore = store
        let presenceKey = "khandaq.groupPresence." + friendKey
        let peerKey = primitives.random(32)

        OCTPushPreview.storeGroupPresence(["00112233445566778899aabbccddeeff"], forFriendPublicKey: friendKey)
        OCTPushPreview.storePeerKey(peerKey, forFriendPublicKey: friendKey)
        XCTAssertEqual(store.object(forKey: presenceKey) as? [String], ["00112233445566778899aabbccddeeff"])
        XCTAssertNil(UserDefaults.standard.object(forKey: presenceKey), "no contact's key in a key of UserDefaults")
        XCTAssertEqual(OCTPushPreview.peerKey(forFriendPublicKey: friendKey), peerKey)
        XCTAssertEqual(OCTPushPreview.groupPresenceHashes(forFriendPublicKey: friendKey),
                       ["00112233445566778899aabbccddeeff"])

        OCTProfileDefaults.spaceStore = nil
        XCTAssertNil(OCTPushPreview.peerKey(forFriendPublicKey: friendKey), "the main space's Keychain never had it")
        XCTAssertTrue(OCTPushPreview.groupPresenceHashes(forFriendPublicKey: friendKey).isEmpty)
    }

    func testOpeningTheSpaceHandsItsKeysOverAndClosingTakesThemBack() throws {
        let id = primitives.random(SpaceFolders.idSize)
        let sk = primitives.random(32)
        let space = try XCTUnwrap(OpenSpace.open(id: id, sk: sk, folders: folders))
        XCTAssertTrue(OpenSpace.current === space)
        XCTAssertTrue(SpaceDefaults.inSecondSpace)
        XCTAssertTrue(OpenSpace.objcToxState.files)
        XCTAssertTrue(OpenSpace.objcToxState.store)
        XCTAssertFalse(OpenSpace.objcToxState.ownPush, "no push for the second space until R2")

        // The app's own folders of the space: Saved Messages in its folder, the staging in its temporary folder.
        let saved = try XCTUnwrap(ChatInputViewManager.savedFilesDirectory())
        XCTAssertTrue(saved.path.hasPrefix(space.folder.path))
        XCTAssertTrue(VideoMessageRecorder.directory().path.hasPrefix(space.temporaryFolder.path))
        let kept = saved.appendingPathComponent("note.txt")
        try Data("kept in Saved Messages".utf8).write(to: kept)

        // air-local.json of the space: sealed whole, its secrets under a key of the SK.
        let store = AirLocalStore(sealing: FailingSealing())
        store.attach(directory: space.folder, spaceSealing: AirSpaceSealing(key: space.localKey))
        store.block(publicKey: friendKey)
        store.flush()
        let local = space.folder.appendingPathComponent(AirLocalStore.fileName)
        XCTAssertTrue(OCTSpaceFiles.isSealedFile(atPath: local.path))
        let again = AirLocalStore(sealing: FailingSealing())
        again.attach(directory: space.folder, spaceSealing: AirSpaceSealing(key: space.localKey))
        XCTAssertTrue(again.isBlocked(publicKey: friendKey), "read back through the space's keys alone")

        let temporary = space.temporaryFolder
        let madeReady = folders.temporary.appendingPathComponent("photo-ready-to-send.jpg")
        try Data("a photo of the second space".utf8).write(to: madeReady)
        space.close()
        XCTAssertFalse(FileManager.default.fileExists(atPath: madeReady.path), "the app's temporary files go too")
        XCTAssertNil(OpenSpace.current)
        XCTAssertFalse(SpaceDefaults.inSecondSpace)
        XCTAssertFalse(OpenSpace.objcToxState.files)
        XCTAssertFalse(OpenSpace.objcToxState.store)
        XCTAssertTrue(OpenSpace.objcToxState.ownPush)
        XCTAssertFalse(FileManager.default.fileExists(atPath: temporary.path), "its temporary files go")
        XCTAssertTrue(OCTSpaceFiles.isSealedFile(atPath: kept.path), "what was left plain is sealed as it closes")
    }

    func testAColdStartAfterTheSecondSpaceEmptiesTheTemporaryFolderOnlyThen() throws {
        let left = folders.temporary.appendingPathComponent("left.jpg")
        try FileManager.default.createDirectory(at: folders.temporary, withIntermediateDirectories: true)
        try Data("main".utf8).write(to: left)
        folders.cleanAtStart()
        XCTAssertTrue(FileManager.default.fileExists(atPath: left.path), "nothing of a space: the folder stays")
        try FileManager.default.createDirectory(at: folders.temporaryFolder(primitives.random(16)),
                                                withIntermediateDirectories: true)
        folders.cleanAtStart()
        XCTAssertFalse(FileManager.default.fileExists(atPath: left.path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: folders.temporaryRoot.path))
    }

    func testWithTheSwitchOffNoSpaceOpens() {
        LockSession.spacesOn = false
        XCTAssertNil(OpenSpace.open(id: primitives.random(16), sk: primitives.random(32), folders: folders))
        XCTAssertFalse(SpaceDefaults.inSecondSpace)
        XCTAssertFalse(OpenSpace.objcToxState.files)
        XCTAssertFalse(FileManager.default.fileExists(atPath: folders.root.path))
    }

    // MARK: - Helpers

    private func plainFiles(in folder: URL) -> [String] {
        var out: [String] = []
        let walk = FileManager.default.enumerator(at: folder, includingPropertiesForKeys: [.isRegularFileKey])
        while let url = walk?.nextObject() as? URL {
            if (try? url.resourceValues(forKeys: [.isRegularFileKey]))?.isRegularFile == true {
                out.append(url.lastPathComponent)
            }
        }
        return out
    }

    private func restore(_ key: String, _ value: Any?) {
        if let value = value {
            UserDefaults.standard.set(value, forKey: key)
        } else {
            UserDefaults.standard.removeObject(forKey: key)
        }
    }

    private func equal(_ a: Any?, _ b: Any?) -> Bool {
        switch (a, b) {
            case (nil, nil):
                return true
            case let (x?, y?):
                return (x as AnyObject).isEqual(y)
            default:
                return false
        }
    }
}

/// A sealing that never seals: the space's own must be the one used.
private final class FailingSealing: AirSealing {
    func seal(_ data: Data, keyId: String) -> Data? {
        return nil
    }

    func open(_ data: Data, keyId: String) -> AirUnsealed {
        return .lost
    }
}
