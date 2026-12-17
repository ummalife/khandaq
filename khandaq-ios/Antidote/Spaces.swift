// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/**
 KHANDAQ (task 18, I8; docs/DESIGN-spaces.md 3.1, 5.4): the folders of the second space. Its profile lives in
 `Library/Application Support/spaces/<id>/`, outside `Documents/saves`, so the sign-in screen (ProfileManager) never
 lists it; the folder is excluded from backup and has the file protection CompleteUnlessOpen (open files stay usable
 while the phone locks, nothing new becomes readable then). Its temporary files are in `tmp/spaces/<id>/`, emptied when
 it closes. The id is 16 random bytes, 32 lower case hex characters in a path: nothing derived from a name or a Tox ID.
 */
struct SpaceFolders {
    static let rootName = "spaces"
    static let idSize = 16

    /// Application Support.
    let support: URL
    /// The app's temporary folder.
    let temporary: URL

    static var app: SpaceFolders {
        let manager = FileManager.default
        return SpaceFolders(support: manager.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0],
                            temporary: URL(fileURLWithPath: NSTemporaryDirectory(), isDirectory: true))
    }

    var root: URL {
        return support.appendingPathComponent(SpaceFolders.rootName, isDirectory: true)
    }

    var temporaryRoot: URL {
        return temporary.appendingPathComponent(SpaceFolders.rootName, isDirectory: true)
    }

    func folder(_ id: Data) -> URL {
        return root.appendingPathComponent(SpaceFolders.hex(id), isDirectory: true)
    }

    func temporaryFolder(_ id: Data) -> URL {
        return temporaryRoot.appendingPathComponent(SpaceFolders.hex(id), isDirectory: true)
    }

    /// Where the plain copies of its sealed files are kept while it is open (OCTSpaceFiles).
    func plainFolder(_ id: Data) -> URL {
        return temporaryFolder(id).appendingPathComponent("open", isDirectory: true)
    }

    static func hex(_ id: Data) -> String {
        return id.map { String(format: "%02x", $0) }.joined()
    }

    static func id(fromHex hex: String) -> Data? {
        guard hex.count == idSize * 2, hex == hex.lowercased() else {
            return nil
        }
        var bytes = [UInt8]()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            guard let byte = UInt8(hex[index..<next], radix: 16) else {
                return nil
            }
            bytes.append(byte)
            index = next
        }
        return Data(bytes)
    }

    /// The space's folder made, with the root: excluded from backup, CompleteUnlessOpen. Nil when it cannot be.
    func make(_ id: Data) -> URL? {
        let folder = self.folder(id)
        do {
            for url in [root, folder] {
                try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true,
                                                        attributes: [.protectionKey: FileProtectionType.completeUnlessOpen])
                try? FileManager.default.setAttributes([.protectionKey: FileProtectionType.completeUnlessOpen],
                                                       ofItemAtPath: url.path)
                var marked = url
                var values = URLResourceValues()
                values.isExcludedFromBackup = true
                try marked.setResourceValues(values)
            }
            return folder
        } catch {
            return nil
        }
    }

    /// The ids of the spaces whose folders are there.
    func ids() -> [Data] {
        let names = (try? FileManager.default.contentsOfDirectory(atPath: root.path)) ?? []
        return names.compactMap { SpaceFolders.id(fromHex: $0) }
    }

    /// Every space's folder and temporary folder gone (13.3: making one, the lock off, another format).
    func removeAll() {
        try? FileManager.default.removeItem(at: root)
        try? FileManager.default.removeItem(at: temporaryRoot)
    }

    /**
     The app's temporary folder emptied, the spaces' temporary folders with it: what the app wrote there while the
     second space was open (a photo made ready to send, an export) goes when it closes (3.1).
     */
    func emptyTemporary() {
        let manager = FileManager.default
        for item in (try? manager.contentsOfDirectory(at: temporary, includingPropertiesForKeys: nil)) ?? [] {
            try? manager.removeItem(at: item)
        }
        try? manager.removeItem(at: temporaryRoot)
    }

    /// At a cold start no space is open (3.3): a space's temporary folder still there says the app ended while the
    /// second space was open, and the temporary folder is emptied before anything reads it.
    func cleanAtStart() {
        if FileManager.default.fileExists(atPath: temporaryRoot.path) {
            emptyTemporary()
        }
    }
}

/// The keys a space's SK gives (HKDF-SHA256, as the vault's): each use its own.
enum SpaceKeys {
    static func files(_ sk: Data) -> Data {
        return LockVault.hkdfSha256(sk, info: Data("khandaq space files v1".utf8), length: LockVault.keySize)
    }

    static func settings(_ sk: Data) -> Data {
        return LockVault.hkdfSha256(sk, info: Data("khandaq space settings v1".utf8), length: LockVault.keySize)
    }

    static func local(_ sk: Data) -> Data {
        return LockVault.hkdfSha256(sk, info: Data("khandaq space local v1".utf8), length: LockVault.keySize)
    }
}

/**
 KHANDAQ (task 18, I8; DESIGN-spaces.md 3.1): what the main space keeps in UserDefaults, for the second space: a
 property list sealed under a key of its SK (XChaCha20-Poly1305, `KHQSSET1`, a nonce, the sealed list; the space id
 bound to it) in `settings.bin` of its folder, written whole on every change. objcTox keeps its own items of the
 profile here too (OCTProfileDefaults).
 */
final class SpaceSettingsStore: NSObject, OCTProfileDefaultsStore, ProfileKeyValues {
    static let fileName = "settings.bin"
    static let magic = Data("KHQSSET1".utf8)

    let url: URL
    private let spaceId: Data
    private var key: [UInt8]
    private let primitives: LockVaultPrimitives
    private var values: [String: Any]
    private let lock = NSLock()

    /// The store of the space in `folder`, read when there is one. Nil when a file is there that does not open: it
    /// is not written over.
    init?(folder: URL, spaceId: Data, key: Data, primitives: LockVaultPrimitives = SodiumLockPrimitives()) {
        self.url = folder.appendingPathComponent(SpaceSettingsStore.fileName)
        self.spaceId = spaceId
        self.key = [UInt8](key)
        self.primitives = primitives
        self.values = [:]
        super.init()
        if let sealed = try? Data(contentsOf: url) {
            guard let read = open(sealed) else {
                return nil
            }
            values = read
        }
    }

    func object(forKey key: String) -> Any? {
        lock.lock()
        defer { lock.unlock() }
        return values[key]
    }

    func set(_ value: Any?, forKey key: String) {
        setObject(value, forKey: key)
    }

    func removeObject(forKey key: String) {
        setObject(nil, forKey: key)
    }

    func setObject(_ value: Any?, forKey key: String) {
        lock.lock()
        defer { lock.unlock() }
        if let value = value {
            values[key] = value
        } else {
            guard values[key] != nil else {
                return
            }
            values.removeValue(forKey: key)
        }
        write()
    }

    /// The key overwritten: the space closed. The store reads and writes nothing after.
    func close() {
        lock.lock()
        defer { lock.unlock() }
        LockVault.wipe(&key)
        key = []
        values = [:]
    }

    private var associated: Data {
        return SpaceSettingsStore.magic + spaceId
    }

    private func open(_ sealed: Data) -> [String: Any]? {
        let magic = SpaceSettingsStore.magic
        guard sealed.count >= magic.count + LockVault.nonceSize + 16, sealed.prefix(magic.count) == magic else {
            return nil
        }
        let nonce = Data(sealed[(sealed.startIndex + magic.count)..<(sealed.startIndex + magic.count + LockVault.nonceSize)])
        let body = Data(sealed[(sealed.startIndex + magic.count + LockVault.nonceSize)...])
        guard let plain = primitives.open(key: Data(key), nonce: nonce, sealed: body, associated: associated),
              let list = try? PropertyListSerialization.propertyList(from: plain, options: [], format: nil),
              let dictionary = list as? [String: Any] else {
            return nil
        }
        return dictionary
    }

    /// Under the lock.
    private func write() {
        guard key.count == LockVault.keySize,
              let plain = try? PropertyListSerialization.data(fromPropertyList: values, format: .binary, options: 0) else {
            return
        }
        let nonce = primitives.random(LockVault.nonceSize)
        guard let sealed = primitives.seal(key: Data(key), nonce: nonce, plain: plain, associated: associated) else {
            return
        }
        try? (SpaceSettingsStore.magic + nonce + sealed).write(to: url, options: [.atomic,
                                                                                  .completeFileProtectionUnlessOpen])
    }
}

/**
 KHANDAQ (task 18, I8): what the stores of a profile's own keys do, UserDefaults and the second space's store alike, so
 that a store can be handed to what keeps a chat's keys (the pins of a chat, the circles played, a reply not sent).
 */
protocol ProfileKeyValues: AnyObject {
    func object(forKey defaultName: String) -> Any?
    func set(_ value: Any?, forKey defaultName: String)
    func removeObject(forKey defaultName: String)
}

extension ProfileKeyValues {
    func string(forKey key: String) -> String? {
        return object(forKey: key) as? String
    }

    func data(forKey key: String) -> Data? {
        return object(forKey: key) as? Data
    }

    func stringArray(forKey key: String) -> [String]? {
        return object(forKey: key) as? [String]
    }
}

extension UserDefaults: ProfileKeyValues {
}

/**
 KHANDAQ (task 18, I8; DESIGN-spaces.md 3.1): where the settings of the profile open now are read and written. In the
 main space that is UserDefaults, as before; while the second space is open every key but those of the device goes to
 its store, so nothing of it is in a plain file and nothing of the main space shows in it.
 */
enum SpaceDefaults {
    /// Keys of the device, the same whatever space is open: the main space's sign-in, the build's debug switch.
    static let deviceKeys: Set<String> = ["user-info/last-active-profile", "user-info/logged-out-by-user",
                                          "user-info/debug-mode"]

    private static let lock = NSLock()
    private static var held: OCTProfileDefaultsStore?

    /// The open second space's store; nil in the main space.
    static var store: OCTProfileDefaultsStore? {
        get {
            lock.lock()
            defer { lock.unlock() }
            return held
        }
        set {
            lock.lock()
            held = newValue
            lock.unlock()
        }
    }

    /// Whether the second space is the one open.
    static var inSecondSpace: Bool {
        return store != nil
    }

    /// The store of the profile open now, for what keeps keys of its chats: the second space's, or UserDefaults.
    static var current: ProfileKeyValues {
        return (store as? ProfileKeyValues) ?? UserDefaults.standard
    }

    private static func spaceStore(for key: String) -> OCTProfileDefaultsStore? {
        return deviceKeys.contains(key) ? nil : store
    }

    static func object(forKey key: String) -> Any? {
        if let store = spaceStore(for: key) {
            return store.object(forKey: key)
        }
        return UserDefaults.standard.object(forKey: key)
    }

    static func set(_ value: Any?, forKey key: String) {
        if let store = spaceStore(for: key) {
            store.setObject(value, forKey: key)
            return
        }
        if let value = value {
            UserDefaults.standard.set(value, forKey: key)
        } else {
            UserDefaults.standard.removeObject(forKey: key)
        }
        UserDefaults.standard.synchronize()
    }

    static func removeObject(forKey key: String) {
        set(nil, forKey: key)
    }

    static func string(forKey key: String) -> String? {
        return object(forKey: key) as? String
    }

    static func data(forKey key: String) -> Data? {
        return object(forKey: key) as? Data
    }

    static func stringArray(forKey key: String) -> [String]? {
        return object(forKey: key) as? [String]
    }

    static func dictionary(forKey key: String) -> [String: Any]? {
        return object(forKey: key) as? [String: Any]
    }
}

/**
 KHANDAQ (task 18, I8; DESIGN-spaces.md 3.1, F12): the files the app keeps for the open profile. In the second space
 they are in its folder, sealed under its key (OCTSpaceFiles); in the main space where they always were.
 */
enum SpaceFiles {
    /// Bytes of a file the app keeps; a sealed one of the open second space opened in memory.
    static func read(_ url: URL) -> Data? {
        return OCTSpaceFiles.data(ofFileAtPath: url.path)
    }

    /// Bytes written: in the open second space's folder sealed (written beside, sealed, moved over); elsewhere as
    /// `options` say.
    static func write(_ data: Data, to url: URL, options: Data.WritingOptions) throws {
        guard OCTSpaceFiles.isInSpace(url.path) else {
            try data.write(to: url, options: options)
            return
        }
        try data.write(to: url, options: [.atomic])
        guard OCTSpaceFiles.sealInPlace(url.path) else {
            try? FileManager.default.removeItem(at: url)
            throw CocoaError(.fileWriteUnknown)
        }
    }

    /// A file the app put in the open second space's folder, sealed where it is. Nothing happens elsewhere.
    static func seal(_ url: URL) {
        if OCTSpaceFiles.isInSpace(url.path) {
            _ = OCTSpaceFiles.sealInPlace(url.path)
        }
    }

    /**
     A folder of the app's own (Saved Messages' files, the staging of a voice note or a circle): in Application
     Support for the main space; for the open second space in its folder when it keeps files there, or in its
     temporary folder when it only stages them.
     */
    static func appFolder(_ name: String, staging: Bool) -> URL {
        let manager = FileManager.default
        let base: URL
        if let open = OpenSpace.current {
            base = staging ? open.temporaryFolder : open.folder
        } else {
            base = manager.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
                ?? manager.urls(for: .documentDirectory, in: .userDomainMask)[0]
        }
        let folder = base.appendingPathComponent(name, isDirectory: true)
        try? manager.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        return folder
    }
}

/**
 KHANDAQ (task 18, I8, I9; DESIGN-spaces.md 3.1, 3.3, 5.7): the second space while it is the live space. Opening it
 hands its key to the files (OCTSpaceFiles) and its store to the settings (SpaceDefaults, OCTProfileDefaults), and
 turns its own push off (10: none until R2); closing it seals what was left plain, takes its plain copies and
 temporary files, and overwrites its keys.
 */
final class OpenSpace {
    /// The names in its folder that their own encryption keeps (the save, the database, key.bin, the settings):
    /// the sweep leaves them as they are.
    static let ownEncryption: Set<String> = ["save.tox", "database", "database.lock", "database.note",
                                             "database.management", "database.encryptionkey", "key.bin",
                                             SpaceSettingsStore.fileName]

    private(set) static var current: OpenSpace?

    /**
     KHANDAQ (task 18, decision 12 of S2; DESIGN-spaces.md 3.1, 13.3): what of a profile only the main space offers:
     Profile transfer (the export of its file, the import of another), its password, Log out and Delete profile. The
     second space's secret is random and kept only under its key, a file of it would carry its contacts out of the
     space, and it is left by its lock and erased by Delete this space; a Log out or an import there would also change
     what the main space keeps on this device (its stored password, "logged out by user").
     */
    static var offersProfileActions: Bool {
        return current == nil
    }

    /// What objcTox holds for the open space, read in the app's own copy of objcTox (a test bundle links one of its
    /// own): its files' key, its store, the push of its own.
    static var objcToxState: (files: Bool, store: Bool, ownPush: Bool) {
        return (OCTSpaceFiles.isActive(), OCTProfileDefaults.spaceStore != nil, OCTPushPreview.ownPushRegistered)
    }

    let id: Data
    let folders: SpaceFolders
    let settings: SpaceSettingsStore
    /// KHANDAQ (task 18, I10): a random tag of this opening, on its notifications: nothing of the space in it.
    let tag = SpaceFolders.hex(SodiumLockPrimitives().random(8))
    private var fileKey: Data
    /// The key of what the app seals inside its own files of the space (AirLocalStore's secrets).
    private(set) var localKey: Data

    var folder: URL {
        return folders.folder(id)
    }

    var temporaryFolder: URL {
        return folders.temporaryFolder(id)
    }

    private init(id: Data, folders: SpaceFolders, settings: SpaceSettingsStore, fileKey: Data, localKey: Data) {
        self.id = id
        self.folders = folders
        self.settings = settings
        self.fileKey = fileKey
        self.localKey = localKey
    }

    /// The second space opened with its SK: nil when its settings do not open.
    static func open(id: Data, sk: Data, folders: SpaceFolders = .app) -> OpenSpace? {
        guard LockSession.spacesOn else {
            return nil
        }
        current?.close()
        guard let folder = folders.make(id),
              let settings = SpaceSettingsStore(folder: folder, spaceId: id, key: SpaceKeys.settings(sk)) else {
            return nil
        }
        let space = OpenSpace(id: id, folders: folders, settings: settings, fileKey: SpaceKeys.files(sk),
                              localKey: SpaceKeys.local(sk))
        try? FileManager.default.createDirectory(at: folders.plainFolder(id), withIntermediateDirectories: true,
                                                 attributes: [.protectionKey: FileProtectionType.completeUnlessOpen])
        OCTSpaceFiles.openSpace(withKey: space.fileKey, root: folder.path, plainDirectory: folders.plainFolder(id).path)
        SpaceDefaults.store = settings
        OCTProfileDefaults.spaceStore = settings
        OCTPushPreview.ownPushRegistered = false
        // KHANDAQ (SEC-05, R2 I4): it registers push by route ids while neither its level nor the main space's is Off.
        OCTPushPreview.secondPushRegistered = UserDefaultsManager().notificationLevel != .off
            && !OCTPushPreview.ownPushOff
        OCTPushPreview.forgetHeld()
        // Anything a run cut short left plain in its folder is sealed before the space is used.
        _ = OCTSpaceFiles.sweepFolderSkipping(ownEncryption)
        current = space
        return space
    }

    /// The space closed: what is plain in its folder sealed, its plain copies and temporary files gone, its keys
    /// overwritten; the main space's settings and push are in force again.
    func close() {
        guard OpenSpace.current === self else {
            return
        }
        _ = OCTSpaceFiles.sweepFolderSkipping(OpenSpace.ownEncryption)
        OCTSpaceFiles.closeSpace()
        SpaceDefaults.store = nil
        OCTProfileDefaults.spaceStore = nil
        OCTPushPreview.ownPushRegistered = true
        OCTPushPreview.secondPushRegistered = false
        OCTPushPreview.forgetHeld()
        settings.close()
        fileKey.resetBytes(in: fileKey.startIndex..<fileKey.endIndex)
        fileKey = Data()
        localKey.resetBytes(in: localKey.startIndex..<localKey.endIndex)
        localKey = Data()
        folders.emptyTemporary()
        OpenSpace.current = nil
    }
}
