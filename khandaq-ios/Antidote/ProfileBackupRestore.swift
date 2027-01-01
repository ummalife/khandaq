// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import UIKit
import UniformTypeIdentifiers

// KHANDAQ (PRF-02, 12.12.2026): restoring a backup of version 2 (docs/PROFILE-BACKUP.md section 6, 10.3). The file is
// read to its end and staged in a folder of its own beside `saves` (`restore-staging/<id>`), laid out as objcTox keeps a
// profile: the save under the new profile's password or this iPhone's key, the database with a key of its own (objcTox's
// restoreDatabase) filled with the chats and their rows, air-local.json (block list, hidden members, mutes, sounds,
// verified, texts that were not sent), the files of chats under `files`, the photos of wallpapers under `wallpapers`,
// the look and the person's picture in the settings of the database. Only then is it moved in as a profile of its own,
// or in place of the profile of the same ID, whose folder is set aside and put back when the move fails. The pins and
// stars, which iOS keeps in UserDefaults by the chat's unique identifier, are written once the folder is in. A refusal,
// Cancel or a failure leaves the device as it was; the backup's password is never kept.

enum ProfileBackupRestore {
    /// What the backup says of itself, read before Restore (W21, W22).
    struct Summary {
        var madeMs: Int64 = 0
        var client = ""
        var app = ""
        var name = ""
        var counts = ProfileBackup.Counts()
        /// The Tox ID of the save (76 hexadecimal digits) and the name in it.
        var address = ""
        var selfName = ""
        var fileBytes: Int64 = 0

        var publicKey: String {
            return String(address.prefix(64)).uppercased()
        }
    }

    enum Secret {
        case password(String)
        case deviceKey
    }

    struct Request {
        var url: URL
        var backupPassword: String
        /// The folder the profile goes into: a new one, or the one of the profile it replaces.
        var folder: String
        var secret: Secret
        var replace: Bool
    }

    struct Outcome {
        /// The secret the restored profile opens with: its password, or this iPhone's key.
        var secret = ""
        var lookNewer = false
        var filesLeftOut = false
        var newerMessages = 0
        /// KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the messages of the backup not written, their end past.
        var autoDeleted = 0
    }

    // MARK: - Before the password

    /// The refusal the first bytes of a file give (2.1); nil for a backup of version 2.
    static func refusalOfHead(_ head: Data) -> ProfileBackup.Refusal? {
        guard let scheme = ProfileBackup.schemeOf(head) else {
            return ProfileBackup.Refusal(.notBackup)
        }
        if scheme == ProfileBackup.schemeV1 {
            return ProfileBackup.Refusal(.androidV1)
        }
        return scheme == ProfileBackup.schemeV2 ? nil : ProfileBackup.Refusal(.newer, "scheme")
    }

    static func firstBytes(of url: URL, count: Int = 16) -> Data {
        guard let handle = try? FileHandle(forReadingFrom: url) else {
            return Data()
        }
        defer {
            try? handle.close()
        }
        let read: Data?? = try? handle.read(upToCount: count)
        if let maybe = read, let data = maybe {
            return data
        }
        return Data()
    }

    // MARK: - The password and the summary

    private struct SummaryRead: Error {}

    private final class SummaryReader: ProfileBackupVisitor {
        var summary = Summary()

        func meta(_ meta: KQJSONObject) throws {
            summary.madeMs = Int64(ProfileBackup.numberOf(meta["made"]) ?? 0)
            summary.client = meta["client"]?.string ?? ""
            summary.app = meta["app"]?.string ?? ""
            summary.name = meta["name"]?.string ?? ""
            if let counts = meta["counts"]?.object {
                summary.counts = ProfileBackup.Counts(chats: Int64(ProfileBackup.numberOf(counts["chats"]) ?? 0),
                                                      messages: Int64(ProfileBackup.numberOf(counts["messages"]) ?? 0),
                                                      files: Int64(ProfileBackup.numberOf(counts["files"]) ?? 0),
                                                      fileBytes: Int64(ProfileBackup.numberOf(counts["fileBytes"]) ?? 0))
            }
        }

        func identity(_ save: Data) throws {
            guard case .preview(let preview) = ProfileFileReader.read(save, password: nil) else {
                throw ProfileBackup.Refusal(.damaged, "identity: the save does not load")
            }
            summary.address = preview.address
            summary.selfName = preview.name
            // Nothing past the identity is read before Restore.
            throw SummaryRead()
        }
    }

    /// The header, the password and the first two sections (W20 to W22). Runs Argon2id: never on the main thread.
    static func openBackup(_ url: URL, password: String) throws -> Summary {
        if let refusal = refusalOfHead(firstBytes(of: url)) {
            throw refusal
        }
        guard let handle = try? FileHandle(forReadingFrom: url) else {
            throw ProfileBackup.Refusal(.notWritten, "open")
        }
        defer {
            try? handle.close()
        }
        let reader = ProfileBackup.FileReader(ProfileBackup.FileSource(handle))
        try reader.readHeader()
        try reader.unlock(password: password)
        let visitor = SummaryReader()
        do {
            try ProfileBackup.readContent(reader, visitor)
        }
        catch is SummaryRead {
        }
        guard !visitor.summary.address.isEmpty else {
            throw ProfileBackup.Refusal(.damaged, "no identity")
        }
        var summary = visitor.summary
        summary.fileBytes = fileSize(url.path)
        return summary
    }

    static func fileSize(_ path: String) -> Int64 {
        guard let attributes = try? FileManager.default.attributesOfItem(atPath: path),
              let size = attributes[.size] as? NSNumber else {
            return 0
        }
        return size.int64Value
    }

    /// Sixteen lower case hexadecimal digits: a photo's id, nothing that could name another path.
    static func isPhotoId(_ text: String) -> Bool {
        return text.utf8.count == 16 && text.utf8.allSatisfy { ($0 >= 0x30 && $0 <= 0x39) || ($0 >= 0x61 && $0 <= 0x66) }
    }

    // MARK: - The words before Restore

    /// The profile Settings > Import profile came from: its folder and key, which only it can say without its password.
    static var origin: (folder: String, publicKey: String)?

    /// The folder of the profile of this ID here, where one can say so (6.5): the profile the import came from, or one
    /// opened by this iPhone's key. A profile with a password says nothing of its ID without it.
    static func folderOfProfile(withKey key: String, profiles: ProfileManager = ProfileManager()) -> String? {
        let names = profiles.allProfileNames
        if let origin = origin, origin.publicKey.uppercased() == key, names.contains(origin.folder) {
            return origin.folder
        }
        for name in names {
            let path = profiles.pathForProfileWithName(name)
            guard let deviceKey = ProfileDeviceKey.key(profilePath: path),
                  let configuration = OCTManagerConfiguration.configurationWithBaseDirectory(path),
                  let data = FileManager.default.contents(atPath: configuration.fileStorage.pathForToxSaveFile) else {
                continue
            }
            if case .preview(let preview) = ProfileFileReader.read(data, password: deviceKey),
               String(preview.address.prefix(64)).uppercased() == key {
                return name
            }
        }
        return nil
    }

    /// W22: "Made Friday, 12 December 2025 on Android: 3 chats, 2 files (5 KB)."
    static func summaryLine(_ summary: Summary, locale: Locale = AppLanguage.locale) -> String {
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.dateStyle = .full
        formatter.timeStyle = .none
        let day = formatter.string(from: Date(timeIntervalSince1970: Double(summary.madeMs) / 1000))
        let device: String
        switch summary.client {
            case "android":
                device = "Android"
            case "ios":
                device = "iPhone"
            default:
                device = String(localized: "air_restore_on_computer")
        }
        return String(localized: "air_restore_summary_format", day, device,
                      String(localized: "air_restore_chats", Int(summary.counts.chats)),
                      String(localized: "air_restore_files", Int(summary.counts.files)),
                      AirByteSize.text(summary.fileBytes))
    }

    /// W26 and W27, once the restored profile is open, over the app's window (KHANDAQ, DESIGN-spaces.md 7.1: never over
    /// a lock's, which can be the key window by then).
    static func announce(_ outcome: Outcome) {
        var lines = [String(localized: "air_restore_done")]
        if outcome.lookNewer {
            lines.append(String(localized: "air_restore_look_newer"))
        }
        if outcome.filesLeftOut {
            lines.append(String(localized: "air_restore_no_files"))
        }
        if outcome.newerMessages > 0 {
            lines.append(String(localized: "air_restore_newer_messages", outcome.newerMessages))
        }
        if outcome.autoDeleted > 0 {
            lines.append(String(localized: "air_autodelete_restored", outcome.autoDeleted))
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.8) {
            guard var top = AppDelegate.shared.window?.rootViewController else {
                return
            }
            while let presented = top.presentedViewController {
                top = presented
            }
            let alert = UIAlertController(title: nil, message: lines.joined(separator: "\n\n"), preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .default, handler: nil))
            top.present(alert, animated: true, completion: nil)
        }
    }

    /// Whether `need` bytes fit where `folder` is; nil when they do, else the refusal with both sizes ("need:free").
    static func spaceRefusal(need: Int64, at folder: URL) -> ProfileBackup.Refusal? {
        let values = try? folder.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey])
        guard let free = values?.volumeAvailableCapacityForImportantUsage, free < need else {
            return nil
        }
        return ProfileBackup.Refusal(.space, "\(need):\(free)")
    }

    // MARK: - The restore

    /// The folder of the staging folders, beside `saves`: never listed as a profile.
    static func stagingRoot(profiles: ProfileManager = ProfileManager()) -> URL {
        // The folder of a profile is in `saves`; the staging folders stand beside `saves`.
        return URL(fileURLWithPath: profiles.pathForProfileWithName("profile"), isDirectory: true)
            .deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("restore-staging", isDirectory: true)
    }

    /// Reads the whole backup into a staging folder, then moves it in (section 6). `progress` gets the share read and
    /// says whether to go on. Runs Argon2id and writes the database on the calling thread: never the main thread.
    static func restore(_ request: Request, screenLongest: Int, profiles: ProfileManager = ProfileManager(),
                        progress: @escaping (Double) -> Bool = { _ in true }) throws -> Outcome {
        let target = URL(fileURLWithPath: profiles.pathForProfileWithName(request.folder), isDirectory: true)
        return try restore(request, target: target, root: stagingRoot(profiles: profiles), screenLongest: screenLongest,
                           progress: progress)
    }

    /// As `restore`, into `target` with its staging under `root`; `sealing` seals the secrets of air-local.json (the
    /// tests give one of their own, as the second space does).
    static func restore(_ request: Request, target: URL, root: URL, screenLongest: Int,
                        sealing: AirSealing = AirKeychainSealing(), writeMarks: Bool = true,
                        progress: @escaping (Double) -> Bool = { _ in true }) throws -> Outcome {
        let files = FileManager.default
        // A staging folder an earlier run left (an end of the app in the middle) goes first: one restore at a time.
        try? files.removeItem(at: root)
        try files.createDirectory(at: root, withIntermediateDirectories: true)
        let staging = root.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try files.createDirectory(at: staging, withIntermediateDirectories: true)
        defer {
            try? files.removeItem(at: root)
        }
        guard let handle = try? FileHandle(forReadingFrom: request.url) else {
            throw ProfileBackup.Refusal(.notWritten, "open")
        }
        defer {
            try? handle.close()
        }
        // The space first, before anything is read (6.3): the content as large as the file, and room to spare.
        if let refusal = spaceRefusal(need: fileSize(request.url.path) + 64 * 1024 * 1024, at: root) {
            throw refusal
        }
        let reader = ProfileBackup.FileReader(ProfileBackup.FileSource(handle))
        try reader.readHeader()
        try reader.unlock(password: request.backupPassword)

        // The secret first: this iPhone's key is made in the staging folder, so it moves in with it.
        let secret: String
        switch request.secret {
            case .password(let password):
                secret = password
            case .deviceKey:
                guard let key = ProfileDeviceKey.create(profilePath: staging.path) else {
                    throw ProfileBackup.Refusal(.notWritten, "device key")
                }
                secret = key
        }
        let fileBytes = fileSize(request.url.path)
        let stager = Stager(staging: staging, target: target, secret: secret, screenLongest: screenLongest,
                            total: max(1, fileBytes), sealing: sealing, progress: progress)
        do {
            try ProfileBackup.readContent(reader, stager)
            try stager.finish()
        }
        catch {
            stager.abandon()
            if case .deviceKey = request.secret, let identifier = ProfileDeviceKey.identifier(profilePath: staging.path) {
                KeychainManager().setDeviceKey(nil, forIdentifier: identifier)
            }
            throw error
        }
        try swapIn(staging: staging, target: target, replace: request.replace, root: root)
        if writeMarks {
            stager.marks.write()
        }
        var outcome = stager.outcome
        outcome.secret = secret
        return outcome
    }

    /// The staging folder in place of `target`: a new folder, or in place of a profile, whose folder is set aside
    /// first and put back when the move fails, and goes (with this iPhone's key it held) once the new one is in.
    private static func swapIn(staging: URL, target: URL, replace: Bool, root: URL) throws {
        let files = FileManager.default
        let exists = files.fileExists(atPath: target.path)
        guard replace || !exists else {
            throw ProfileBackup.Refusal(.notWritten, "the folder is taken")
        }
        guard exists else {
            do {
                try files.moveItem(at: staging, to: target)
            }
            catch {
                throw ProfileBackup.Refusal(.notWritten, "swap")
            }
            return
        }
        let aside = root.appendingPathComponent("replaced-" + UUID().uuidString, isDirectory: true)
        let oldKey = ProfileDeviceKey.identifier(profilePath: target.path)
        do {
            try files.moveItem(at: target, to: aside)
        }
        catch {
            throw ProfileBackup.Refusal(.notWritten, "set aside")
        }
        do {
            try files.moveItem(at: staging, to: target)
        }
        catch {
            try? files.moveItem(at: aside, to: target)
            throw ProfileBackup.Refusal(.notWritten, "swap")
        }
        try? files.removeItem(at: aside)
        if let identifier = oldKey, identifier != ProfileDeviceKey.identifier(profilePath: target.path) {
            KeychainManager().setDeviceKey(nil, forIdentifier: identifier)
        }
    }

    // MARK: - Marks of UserDefaults

    /// What iOS keeps in UserDefaults by a chat's unique identifier, written once the profile is in.
    struct Marks {
        var pinnedChats: [String] = []
        var favourites: [String] = []
        var messagePins: [String: [String]] = [:]

        func write(defaults: UserDefaultsManager = UserDefaultsManager()) {
            if !pinnedChats.isEmpty {
                var keys = defaults.pinnedChatKeys.filter { !pinnedChats.contains($0) }
                keys.insert(contentsOf: pinnedChats.prefix(ChatPinsStore.limit), at: 0)
                defaults.pinnedChatKeys = keys
            }
            if !favourites.isEmpty {
                defaults.favoriteChatKeys = defaults.favoriteChatKeys.union(favourites)
            }
            for (chat, ids) in messagePins {
                ChatPinStore.save(ids, forChat: chat)
            }
        }
    }

    // MARK: - The staging

    /// Writes what the backup holds into the staging folder as it is read.
    final class Stager: ProfileBackupVisitor {
        private let staging: URL
        private let target: URL
        private let secret: String
        private let screenLongest: Int
        private let total: Int64
        private let progress: (Double) -> Bool
        private let files = FileManager.default
        private(set) var realm: RLMRealm?
        let local: AirLocalStore
        private var avatar: Data?
        private var document: [String: Any] = [:]
        private var looks: [String: [String: Any]] = [:]
        private var hidden: [String] = []
        private var chat: OCTChat?
        private var chatKind = ProfileBackup.ChatKind.person
        private var friend: OCTFriend?
        private var pinnedRows: [String] = []
        private var inWrite = 0
        /// The rows of each file's hash, waiting for its bytes.
        private var waiting: [String: [String]] = [:]
        private var fileHandle: FileHandle?
        private var filePath: String?
        private var fileHash: String?
        /// A key by its hash, for the actors of reactions: every key the backup named so far.
        private var keyOfHash: [String: String] = [:]
        /// KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the timers of the backup, by their key-value key, written at the end.
        private var autoDeleteTimers: [String: String] = [:]
        /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9 rule 1): who sees that the person is online, as the backup
        /// has it; nil when it left it out.
        private var onlineSeenBy: OnlineSeenBy?
        private let nowMs: () -> Int64
        /// KHANDAQ (GRP-37 level 2, docs/PROFILE-BACKUP.md 4.7): the switch of the fields: while it is on, the way of the
        /// caption of each group's file of ours and the mark of the rows of such a caption are written as the lines say.
        private let captionWayOn: Bool
        /// KHANDAQ (GRP-37 level 2): in the group's chat read now, the first file of ours of each id of a line, and the
        /// rows of our caption with the id of the line each names; marked at its end (chatEnd), as a row may come before
        /// its file.
        private var captionFiles: [String: OCTMessageAbstract] = [:]
        private var captionRows: [(row: OCTMessageAbstract, file: String)] = []
        private(set) var marks = Marks()
        private(set) var outcome = Outcome()

        init(staging: URL, target: URL, secret: String, screenLongest: Int, total: Int64,
             sealing: AirSealing = AirKeychainSealing(),
             nowMs: @escaping () -> Int64 = { Int64((Date().timeIntervalSince1970 * 1000).rounded(.down)) },
             captionWayOn: Bool = LargeFileRules.groupCaptionFieldsSend,
             progress: @escaping (Double) -> Bool) {
            self.local = AirLocalStore(sealing: sealing)
            self.nowMs = nowMs
            self.captionWayOn = captionWayOn
            self.staging = staging
            self.target = target
            self.secret = secret
            self.screenLongest = screenLongest
            self.total = total
            self.progress = progress
            local.attach(directory: staging)
            // A restored profile is not a new one: Khandaq Community is among its groups when it was there (the save
            // holds them), and it never joins by itself once more (SPEC-community B).
            local.setCommunityAutoJoinDone()
            // KHANDAQ (task 32, docs/COMMUNITY-HINT.md section 6; PROFILE-BACKUP.md section 6, rule 11): and the lift
            // of the mute of the auto-join of 0.2.57 (KhandaqCommunity.restoreSound) never runs on it: a mute for good
            // the backup gave the Community is the person's. Without this mark the first start turned its sound on.
            local.setCommunitySoundRestored()
        }

        private var configuration: OCTManagerConfiguration? {
            return OCTManagerConfiguration.configurationWithBaseDirectory(staging.path)
        }

        func identity(_ save: Data) throws {
            guard let configuration = configuration else {
                throw ProfileBackup.Refusal(.notWritten, "configuration")
            }
            let sealed: Data
            do {
                sealed = try OCTToxEncryptSave.encryptData(save, withPassphrase: secret)
            }
            catch {
                throw ProfileBackup.Refusal(.notWritten, "passkey")
            }
            do {
                try sealed.write(to: URL(fileURLWithPath: configuration.fileStorage.pathForToxSaveFile), options: .atomic)
            }
            catch {
                throw ProfileBackup.Refusal(.notWritten, "save")
            }
            do {
                realm = try OCTManagerFactory.restoreDatabase(with: configuration, password: secret)
            }
            catch {
                throw ProfileBackup.Refusal(.notWritten, "database")
            }
        }

        func profile(_ profile: KQJSONObject) throws {
            if case .array(let keys)? = profile["blocked"] {
                for key in keys.compactMap({ $0.string }) {
                    local.block(publicKey: key)
                    note(key)
                }
            }
            let period = ProfileBackup.autoDeletePeriod(from: profile["autoDeleteDefault"])
            if period > 0 {
                autoDeleteTimers[kOCTAutoDeleteDefaultKey] = String(period)
            }
            // KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it on the card of Khandaq Community, never cleared.
            if case .bool(true)? = profile["communityHintSeen"] {
                local.setCommunityHintSeen()
            }
            if case .string(let setting)? = profile[OnlineSeenBy.backupKey] {
                onlineSeenBy = OnlineSeenBy(rawValue: setting)
            }
        }

        func avatar(_ picture: Data, kind: String) throws {
            avatar = picture
        }

        func appearance(_ file: Data) throws {
            switch KQExchange.readFile(file) {
                case .look(let look, let picture):
                    var photo: (id: String, samples: [String])?
                    if let picture = picture, let image = ChatWallpaperPhotos.decode(picture, screenLongest: screenLongest),
                       let samples = ChatWallpaperPhotos.samples(image), let jpeg = ChatWallpaperPhotos.encode(image) {
                        let id = ChatWallpaperPhotos.newId()
                        try writePhoto(jpeg, id: id)
                        photo = (id, samples)
                    }
                    document = KQExchange.applyLook(document, look, photo: photo)
                case .refused(let code, _):
                    if code == KQExchange.Code.newer.rawValue {
                        outcome.lookNewer = true
                    }
            }
        }

        func chatLooks(_ chats: KQJSONObject) throws {
            for (key, value) in chats.pairs {
                if let entry = value.foundation as? [String: Any] {
                    looks[key] = entry
                }
            }
        }

        func chatPicture(key: String, jpeg: Data) throws {
            guard let entry = looks[key], entry["kind"] as? String == "photo", let id = entry["photo"] as? String,
                  ProfileBackupRestore.isPhotoId(id) else {
                return
            }
            try writePhoto(jpeg, id: id)
        }

        private func writePhoto(_ jpeg: Data, id: String) throws {
            let folder = staging.appendingPathComponent("wallpapers", isDirectory: true)
            do {
                try files.createDirectory(at: folder, withIntermediateDirectories: true)
                try jpeg.write(to: ChatWallpaperPhotos.file(of: id, in: folder), options: .atomic)
            }
            catch {
                throw ProfileBackup.Refusal(.notWritten, "photo")
            }
        }

        private func note(_ key: String) {
            let upper = key.uppercased()
            keyOfHash[ProfileBackup.hashedKey(upper)] = upper
        }

        private func begin() throws -> RLMRealm {
            guard let realm = realm else {
                throw ProfileBackup.Refusal(.damaged, "no identity")
            }
            if inWrite == 0 {
                realm.beginWriteTransaction()
            }
            return realm
        }

        private func commit() throws {
            guard let realm = realm, realm.inWriteTransaction else {
                return
            }
            do {
                try realm.commitWriteTransaction()
            }
            catch {
                throw ProfileBackup.Refusal(.notWritten, "rows")
            }
        }

        func chatHeader(_ header: KQJSONObject) throws {
            let realm = try begin()
            let made = OCTChat()
            pinnedRows = []
            captionFiles = [:]
            captionRows = []
            friend = nil
            switch header["chat"]?.string {
                case "saved"?:
                    chatKind = .saved
                    made.isSavedMessages = true
                case "group"?:
                    chatKind = .group
                    made.isGroup = true
                    made.groupNumber = -1
                    made.groupChatIdHex = header["key"]?.string
                    made.groupName = header["name"]?.string
                default:
                    chatKind = .person
                    let key = header["key"]?.string ?? ""
                    let contact = OCTFriend()
                    contact.publicKey = key
                    contact.nickname = header["alias"]?.string ?? "" // names: raw (stored as the backup has it, NAMES.md §5.4)
                    contact.name = nil // names: raw (none until the contact tells it)
                    contact.friendNumber = kOCTToxFriendNumberFailure
                    realm.add(contact)
                    made.friends.add(contact)
                    friend = contact
                    note(key)
                    if let verified = ProfileBackup.numberOf(header["verified"]) {
                        local.setVerified(Date(timeIntervalSince1970: verified / 1000), publicKey: key)
                    }
                    if let held = ProfileBackup.autoDeleteHeld(from: header["autoDelete"], friendKey: key) {
                        autoDeleteTimers[kOCTAutoDeletePersonKeyPrefix + key.uppercased()] = held.jsonString()
                    }
            }
            if chatKind == .group, let key = header["key"]?.string {
                let own = ProfileBackup.autoDeletePeriod(from: header["autoDeleteOwn"])
                if own > 0 {
                    autoDeleteTimers[kOCTAutoDeleteGroupKeyPrefix + key.uppercased()] = String(own)
                }
            }
            if let draft = header["draft"]?.string {
                made.enteredText = draft
            }
            realm.add(made)
            chat = made
            if let key = header["key"]?.string {
                if let muted = ProfileBackup.numberOf(header["muted"]) {
                    let until = muted == -1 ? ChatMute.forever : Int64(muted / 1000)
                    local.setMutedUntil(until, chatKey: key, isContact: chatKind == .person)
                    if chatKind == .group, ChatMute.isForever(until) {
                        made.groupNotificationsSilent = true
                    }
                }
                if let sound = header["sound"]?.string {
                    local.setChatSound(sound, chatKey: key)
                }
            }
            if case .array(let keys)? = header["hidden"] {
                for key in keys.compactMap({ $0.string }) where !hidden.contains(key) {
                    hidden.append(key)
                    local.setHidden(true, memberKey: key)
                    note(key)
                }
            }
            let favouriteKey = ChatFavoritesStore.favoriteKey(for: made)
            if header["pinned"] == .bool(true), chatKind != .saved {
                marks.pinnedChats.append(favouriteKey)
            }
            if header["favourite"] == .bool(true) {
                marks.favourites.append(favouriteKey)
            }
            inWrite = 1
        }

        func message(_ message: KQJSONObject) throws {
            guard let chat = chat, let row = ProfileBackup.row(of: message) else {
                return
            }
            if let author = row.author {
                note(author)
            }
            // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): a message whose end has passed is not written, only counted.
            if let expires = row.expiresMs, !OCTAutoDelete.keeps(expiresMs: expires, nowMs: nowMs()) {
                outcome.autoDeleted += 1
                return
            }
            let realm = try begin()
            if case .text(let words, _) = row.content, row.ours, row.state == "unsent", chatKind != .saved {
                // Never sent again by itself: a text that was not sent waits with Send again, as a refused one does.
                local.addFailedSend(AirFailedSend(id: UUID().uuidString, text: words,
                                                  date: Date(timeIntervalSince1970: Double(row.timeMs) / 1000)),
                                    chatId: chat.uniqueIdentifier)
                return
            }
            let made = ProfileBackupRestore.messageObject(of: row, chat: chat, kind: chatKind, friend: friend,
                                                          keyOfHash: { [weak self] in self?.keyOfHash[$0] })
            // KHANDAQ (GRP-16): a row of a group stands where it stands as it is written, as every add of one does.
            OCTForumTopicPlaces.place(made, in: chat, realm: realm)
            realm.add(made)
            if captionWayOn, chatKind == .group, row.ours {
                noteCaptionWay(of: row, made: made)
            }
            chat.lastMessage = made
            chat.lastActivityDateInterval = made.dateInterval
            if row.pinned {
                pinnedRows.append(made.uniqueIdentifier)
            }
            if case .file(_, _, _, let sha256?, _) = row.content {
                waiting[sha256, default: []].append(made.uniqueIdentifier)
            } else if case .file = row.content {
                outcome.filesLeftOut = true
            }
            if inWrite >= 1000 {
                try commit()
                realm.beginWriteTransaction()
                inWrite = 1
            } else {
                inWrite += 1
            }
        }

        func chatEnd(skipped: Int) throws {
            outcome.newerMessages += skipped
            // The history comes read: unread counts are not in a backup (section 5), so no restored row is new.
            if let chat = chat, let realm = realm, realm.inWriteTransaction {
                chat.lastReadDateInterval = max(chat.lastActivityDateInterval, Date().timeIntervalSince1970)
            }
            markCaptionRows()
            try commit()
            inWrite = 0
            if let chat = chat, !pinnedRows.isEmpty {
                marks.messagePins[chat.uniqueIdentifier] = pinnedRows
            }
            chat = nil
            friend = nil
        }

        /// KHANDAQ (GRP-37 level 2, docs/PROFILE-BACKUP.md 4.7): on the row `made` of the line `row` of ours in a group,
        /// the way of the caption of a file, "" or the hash as the line has it (none of the bytes, which are in no
        /// backup), and what the end of the chat marks (captionFiles, captionRows).
        private func noteCaptionWay(of row: ProfileBackupRow, made: OCTMessageAbstract) {
            switch row.content {
                case .file(_, _, let id, _, _):
                    if let way = row.captionWay {
                        made.messageFile?.beginCaptionTail = way.isEmpty ? Data() : ProfileBackupExport.hexBytes(way)
                    }
                    if captionFiles[id] == nil {
                        captionFiles[id] = made
                    }
                case .text:
                    if let file = row.captionOf {
                        captionRows.append((made, file))
                    }
                case .call:
                    break
            }
        }

        /// KHANDAQ (GRP-37 level 2, docs/LARGE-FILES.md 11.4, The mark): at the end of a group's chat, each row of our
        /// caption whose line names a file of ours of the chat takes the mark of that file's row, as the way writes it;
        /// such a file with no way takes "" first. A row that names no file of ours stays a text of ours.
        private func markCaptionRows() {
            defer {
                captionFiles = [:]
                captionRows = []
            }
            guard !captionRows.isEmpty, let realm = realm else {
                return
            }
            if !realm.inWriteTransaction {
                realm.beginWriteTransaction()
            }
            for (row, id) in captionRows {
                guard let fileRow = captionFiles[id], !fileRow.isInvalidated, !row.isInvalidated,
                      let file = fileRow.messageFile else {
                    continue
                }
                if file.beginCaptionTail == nil {
                    file.beginCaptionTail = Data()
                }
                row.beginCaptionOf = fileRow.uniqueIdentifier
            }
        }

        func fileStart(sha256: String, size: Int64) throws {
            let folder = staging.appendingPathComponent("files", isDirectory: true)
            do {
                try files.createDirectory(at: folder, withIntermediateDirectories: true)
            }
            catch {
                throw ProfileBackup.Refusal(.notWritten, "files")
            }
            let name = UUID().uuidString
            let path = folder.appendingPathComponent(name).path
            guard files.createFile(atPath: path, contents: nil), let handle = FileHandle(forWritingAtPath: path) else {
                throw ProfileBackup.Refusal(.notWritten, "file")
            }
            fileHandle = handle
            filePath = path
            fileHash = sha256
        }

        func fileData(_ data: Data) throws {
            do {
                try fileHandle?.write(contentsOf: data)
            }
            catch {
                throw ProfileBackup.Refusal(.notWritten, "file")
            }
        }

        func fileEnd() throws {
            try? fileHandle?.close()
            fileHandle = nil
            guard let path = filePath, let hash = fileHash else {
                return
            }
            filePath = nil
            fileHash = nil
            let rows = waiting.removeValue(forKey: hash) ?? []
            guard !rows.isEmpty, let realm = realm else {
                // A file no message names is not written anywhere (4.8).
                try? files.removeItem(atPath: path)
                return
            }
            realm.beginWriteTransaction()
            for (index, id) in rows.enumerated() {
                guard let row = OCTMessageAbstract.object(in: realm, forPrimaryKey: id), let file = row.messageFile else {
                    continue
                }
                // Each row its own copy: deleting one row's file never takes another's.
                var stored = path
                if index > 0 {
                    stored = path + "-\(index)"
                    try? files.copyItem(atPath: path, toPath: stored)
                }
                let name = (stored as NSString).lastPathComponent
                file.internalSetFilePath(target.appendingPathComponent("files").appendingPathComponent(name).path)
                file.fileType = .ready
            }
            try commit()
        }

        func progress(fileBytesRead: Int64) throws {
            guard progress(Double(fileBytesRead) / Double(total)) else {
                throw ProfileBackup.Refusal(.cancelled)
            }
        }

        /// The rest once everything is read: rows whose file never came stay files that are not here; the look and
        /// the picture into the settings of the database. `closing` false keeps the database open (the tests read it).
        func finish(closing: Bool = true) throws {
            if !waiting.isEmpty {
                outcome.filesLeftOut = true
            }
            guard let realm = realm else {
                throw ProfileBackup.Refusal(.damaged, "no identity")
            }
            let opened = !realm.inWriteTransaction
            if opened {
                realm.beginWriteTransaction()
            }
            if !autoDeleteTimers.isEmpty {
                OCTAutoDeleteBook.restore(timers: autoDeleteTimers, in: realm)
            }
            // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9 rules 1 to 3): the setting of the backup, and the mark
            // `changed` whatever it says, with this moment as the time of the restore: what was said to whom after the
            // backup was made nobody here knows, so everybody is told again as they come online.
            OCTOnlineSeen.restore(setting: onlineSeenBy?.rawValue,
                                  at: Date(timeIntervalSince1970: TimeInterval(nowMs()) / 1000),
                                  in: realm)
            if opened {
                do {
                    try realm.commitWriteTransaction()
                }
                catch {
                    throw ProfileBackup.Refusal(.notWritten, "profile settings")
                }
            }
            if !looks.isEmpty {
                document["chats"] = looks
            }
            let settings = ProfileSettings()
            if !document.isEmpty, let data = try? JSONSerialization.data(withJSONObject: document, options: [.sortedKeys]) {
                settings.appearance = String(data: data, encoding: .utf8)
            }
            let archived = NSMutableData()
            let archiver = NSKeyedArchiver(forWritingWith: archived)
            settings.encode(with: archiver)
            archiver.finishEncoding()
            do {
                try OCTManagerFactory.restoreSettings(in: realm, userAvatarData: avatar,
                                                      genericSettingsData: archived as Data)
            }
            catch {
                throw ProfileBackup.Refusal(.notWritten, "settings")
            }
            local.flush()
            guard closing else {
                return
            }
            realm.invalidate()
            self.realm = nil
            local.detach()
        }

        /// The reading stopped: the database lets go of its file before the folder goes.
        func abandon() {
            try? fileHandle?.close()
            fileHandle = nil
            if let realm = realm {
                if realm.inWriteTransaction {
                    realm.cancelWriteTransaction()
                }
                realm.invalidate()
            }
            realm = nil
            local.flush()
            local.detach()
        }
    }

    // MARK: - A row as Realm keeps it

    /// The objects of a row, as objcTox writes a message that came or one it sent, with the time of the line and never
    /// sent again: ours is delivered (a "sent" one too, so no loop sends it once more), a group's row of theirs names
    /// its author by key and is never ours.
    static func messageObject(of row: ProfileBackupRow, chat: OCTChat, kind: ProfileBackup.ChatKind, friend: OCTFriend?,
                              keyOfHash: (String) -> String?) -> OCTMessageAbstract {
        let made = OCTMessageAbstract()
        let seconds = Double(row.timeMs) / 1000
        made.dateInterval = seconds
        made.sortTimestamp = seconds
        made.chatUniqueIdentifier = chat.uniqueIdentifier
        // Never first-hand: the history of a group never serves a restored row (4.7), ours or theirs.
        made.restoredFromBackup = true
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): its end as it was, its author's (never judged again).
        if kind != .saved, let expires = row.expiresMs {
            made.autoDeleteExpires = expires
            made.autoDeleteSource = OCTAutoDeleteSource.author.rawValue
        }
        let ours = row.ours || kind == .saved
        if !ours {
            switch kind {
                case .person:
                    made.senderUniqueIdentifier = friend?.uniqueIdentifier
                case .group:
                    if row.synced {
                        made.groupHistorySync = true
                    } else {
                        // Not a row of the history and not ours: its author's key stands where a contact's row keeps
                        // its sender, so it is never taken for ours (OCTMessageAbstract.isOutgoing).
                        made.senderUniqueIdentifier = row.author
                    }
                case .saved:
                    break
            }
        }
        if kind == .person, !ours {
            made.tssent = seconds.rounded(.down)
        }
        // KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): a file of a member says when it was sent, and stands where it came
        // (t).
        if kind == .group, !ours, case .file = row.content, let sentAt = row.sentAtMs {
            made.tssent = Double(sentAt) / 1000
        }
        // KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): a text of a member says when it was written, and stands where it
        // came (t).
        if kind == .group, !ours, case .text = row.content, let written = row.writtenMs {
            made.tssent = Double(written) / 1000
        }
        if kind == .group, let peer = row.privatePeer {
            made.groupPrivateMessage = true
            made.groupPrivatePeerPubkey = peer.lowercased()
        }
        let delivered = ours && kind != .saved
        switch row.content {
            case .text(let words, let action):
                let text = OCTMessageText()
                text.text = words
                text.type = action ? .action : .normal
                text.isDelivered = delivered || !ours
                if kind == .person, let v3 = row.v3 {
                    text.msgv3HashHex = v3.lowercased()
                }
                if kind == .group {
                    if let gid = row.gid, let number = UInt32(gid, radix: 16) {
                        // The id of a group's message is a uint32 of toxcore; objcTox keeps it in an int.
                        text.messageId = OCTToxMessageId(Int32(bitPattern: number))
                    }
                    text.groupPeerName = row.name // names: raw (stored as the backup has it)
                    if !ours {
                        text.groupSenderPubkey = row.author?.uppercased()
                    }
                }
                made.messageText = text
                if let edited = row.editedMs {
                    made.edited = true
                    made.editedTimestamp = Double(edited) / 1000
                }
                made.isCaption = row.caption
            case .file(let name, let size, let id, _, let reply):
                let file = OCTMessageFile()
                file.fileName = name
                file.fileSize = OCTToxFileSize(size)
                file.fileIdHex = id.lowercased()
                file.fileType = .canceled
                file.isDelivered = delivered
                file.replyHeader = reply
                file.fileUTI = UTType(filenameExtension: (name as NSString).pathExtension)?.identifier
                if kind == .group {
                    file.groupPeerName = row.name // names: raw (stored as the backup has it)
                    if !ours {
                        file.groupSenderPubkey = row.author?.lowercased()
                    }
                }
                made.messageFile = file
            case .call(let seconds, let answered):
                let call = OCTMessageCall()
                call.callDuration = TimeInterval(seconds)
                call.callEvent = answered ? .answered : .unanswered
                made.messageCall = call
        }
        made.reactionsJSON = ProfileBackup.storedReactions(row.reactions, keyOfHash: keyOfHash)
        return made
    }
}
