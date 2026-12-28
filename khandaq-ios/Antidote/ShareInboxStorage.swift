// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation
import Security
import UIKit
import UniformTypeIdentifiers

enum ShareInboxItemType: String, Codable {
    case text
    case file
}

struct ShareInboxItem: Codable {
    let type: ShareInboxItemType
    var text: String?
    var fileName: String?
    var relativePath: String?
}

struct ShareInboxPayload: Codable {
    let version: Int
    let createdAt: TimeInterval
    var items: [ShareInboxItem]
}

enum ShareInboxStorage {
    static let appGroupIdentifier = "group.org.khandaq.messenger"
    static let manifestFileName = "share_manifest.json"
    static let inboxDirectoryName = "inbox"

    /// KHANDAQ (redesign stage 5): the language the app speaks (AppLanguage keeps it here), so the share
    /// extension says its few words in it too; the app's own settings are out of the extension's reach.
    static var appLanguage: String? {
        get {
            return UserDefaults(suiteName: appGroupIdentifier)?.string(forKey: "khandaq_app_language")
        }
        set {
            UserDefaults(suiteName: appGroupIdentifier)?.set(newValue, forKey: "khandaq_app_language")
        }
    }

    /// What a share holds, for the question where it goes: its texts and the names of its files, one a
    /// line, the first four. A long text gives its first 300 characters, ended at a word where it can be.
    /// KHANDAQ (SYS-01): a file that could not be read is not named: it does not go.
    static func summary(of payload: ShareInboxPayload) -> String {
        let lines = payload.items.compactMap { item -> String? in
            switch item.type {
                case .text:
                    return item.text.map { shortened($0, to: 300) }
                case .file:
                    return canGo(item) ? item.fileName : nil
            }
        }
        return lines.prefix(4).joined(separator: "\n")
    }

    /// KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): whether `item` can go: a text, or a file with its copy in
    /// the inbox. A file the share extension could not read keeps its place in the share without a copy, so that the
    /// chat it goes to says it was not sent.
    static func canGo(_ item: ShareInboxItem) -> Bool {
        return item.type == .text || item.relativePath != nil
    }

    /// KHANDAQ (SYS-01): how many files of `items` have nothing to send at `path`: not read by the share extension, or
    /// sealed and not opened. They do not go, and the share says so in Android's words (air_file_prepare_failed).
    static func filesNotRead(_ items: [ShareInboxItem], at path: (ShareInboxItem) -> String?) -> Int {
        return items.filter { $0.type == .file && path($0) == nil }.count
    }

    static func shortened(_ text: String, to limit: Int) -> String {
        guard text.count > limit else {
            return text
        }
        let head = String(text.prefix(limit))
        if let space = head.rangeOfCharacter(from: .whitespacesAndNewlines, options: .backwards),
           head.distance(from: head.startIndex, to: space.lowerBound) > limit / 2 {
            return String(head[..<space.lowerBound])
        }
        return head
    }

    static var hasPendingShare: Bool {
        return loadPendingShare() != nil
    }

    static func loadPendingShare() -> ShareInboxPayload? {
        // KHANDAQ (task 18, I10; DESIGN-spaces.md 9.6): a share sealed for this app's key is opened with it.
        if let container = containerURL(), let opened = ShareInboxSeal.openShare(in: container) {
            return opened.items.isEmpty ? nil : opened
        }
        guard let manifestURL = manifestURL(),
              FileManager.default.fileExists(atPath: manifestURL.path),
              let data = try? Data(contentsOf: manifestURL) else {
            return nil
        }

        let decoder = JSONDecoder()
        guard let payload = try? decoder.decode(ShareInboxPayload.self, from: data),
              !payload.items.isEmpty else {
            return nil
        }

        return payload
    }

    @discardableResult
    static func savePendingShare(_ payload: ShareInboxPayload) -> Bool {
        // KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): a share with nothing that can go, files none of which the
        // extension could read, is not kept: the extension says so at once, and no chat is asked for it.
        guard payload.items.contains(where: canGo), let manifestURL = manifestURL() else {
            return false
        }
        // KHANDAQ (task 18, I10; DESIGN-spaces.md 9.6): with the app's key in the group, the share is sealed for it.
        if let container = containerURL(), ShareInboxSeal.publicKey(in: container) != nil {
            return ShareInboxSeal.sealShare(payload, in: container)
        }

        do {
            try ensureInboxDirectoryExists()
            let encoder = JSONEncoder()
            encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
            let data = try encoder.encode(payload)
            try data.write(to: manifestURL, options: [.atomic])
            return true
        } catch {
            return false
        }
    }

    /// KHANDAQ (redesign stage 5): clears what was taken, `payload`. While it is still the share that
    /// waits, the whole inbox goes with it, files an earlier share left behind included; when a newer
    /// share came in meanwhile (another app shared again before the question was answered), only the
    /// files of `payload` go and the newer share waits for its own question.
    static func clearPendingShare(_ payload: ShareInboxPayload) {
        guard let waiting = loadPendingShare(), waiting.createdAt != payload.createdAt else {
            clearPendingShare()
            return
        }
        for item in payload.items {
            if let path = absolutePath(for: item) {
                _ = try? FileManager.default.removeItem(atPath: path)
            }
        }
    }

    static func clearPendingShare() {
        guard let manifestURL = manifestURL() else {
            return
        }

        _ = try? FileManager.default.removeItem(at: manifestURL)
        // KHANDAQ (task 18, I10): the sealed share and the plain copies the app made of its files go with it.
        if let container = containerURL() {
            ShareInboxSeal.clear(in: container)
        }

        guard let inboxURL = inboxDirectoryURL() else {
            return
        }

        if let files = try? FileManager.default.contentsOfDirectory(at: inboxURL, includingPropertiesForKeys: nil) {
            for file in files {
                _ = try? FileManager.default.removeItem(at: file)
            }
        }
    }

    static func storeFile(from sourceURL: URL, suggestedName: String) -> ShareInboxItem? {
        guard let inboxURL = inboxDirectoryURL() else {
            return nil
        }

        do {
            try ensureInboxDirectoryExists()

            let sanitizedName = sanitizedFileName(suggestedName)
            let destinationURL = uniqueFileURL(in: inboxURL, fileName: sanitizedName)

            // A file of another app (Files) is reachable only while its access is held.
            let scoped = sourceURL.isFileURL && sourceURL.startAccessingSecurityScopedResource()
            defer {
                if scoped {
                    sourceURL.stopAccessingSecurityScopedResource()
                }
            }

            if sourceURL.isFileURL {
                if FileManager.default.fileExists(atPath: destinationURL.path) {
                    _ = try? FileManager.default.removeItem(at: destinationURL)
                }
                try FileManager.default.copyItem(at: sourceURL, to: destinationURL)
            } else if !copyStream(from: sourceURL, to: destinationURL) {
                // KHANDAQ (task 14, part 2): read as a stream, never whole in memory (docs/LARGE-FILES.md section 4).
                return nil
            }

            let relativePath = "\(inboxDirectoryName)/\(destinationURL.lastPathComponent)"
            return ShareInboxItem(type: .file, text: nil, fileName: destinationURL.lastPathComponent, relativePath: relativePath)
        } catch {
            return nil
        }
    }

    /// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 4): a file read by its URL goes into the inbox as a
    /// stream, 1 MiB at a time, never whole in memory: written beside its place and moved onto it once whole, or
    /// nothing is left.
    static func copyStream(from sourceURL: URL, to destinationURL: URL) -> Bool {
        let part = destinationURL.deletingLastPathComponent()
            .appendingPathComponent(".\(UUID().uuidString).part")
        guard let input = InputStream(url: sourceURL),
              let output = OutputStream(url: part, append: false) else {
            return false
        }
        input.open()
        output.open()
        var whole = true
        var buffer = [UInt8](repeating: 0, count: 1 << 20)
        while whole {
            let read = input.read(&buffer, maxLength: buffer.count)
            if read == 0 {
                break
            }
            if read < 0 {
                whole = false
                break
            }
            var written = 0
            while written < read {
                let wrote = buffer.withUnsafeBufferPointer { bytes in
                    output.write(bytes.baseAddress! + written, maxLength: read - written)
                }
                if wrote <= 0 {
                    whole = false
                    break
                }
                written += wrote
            }
        }
        input.close()
        output.close()
        if whole, (try? FileManager.default.moveItem(at: part, to: destinationURL)) != nil {
            return true
        }
        try? FileManager.default.removeItem(at: part)
        return false
    }

    static func storeFileData(_ data: Data, suggestedName: String) -> ShareInboxItem? {
        guard let inboxURL = inboxDirectoryURL() else {
            return nil
        }

        do {
            try ensureInboxDirectoryExists()
            let destinationURL = uniqueFileURL(in: inboxURL, fileName: sanitizedFileName(suggestedName))
            try data.write(to: destinationURL, options: [.atomic])
            let relativePath = "\(inboxDirectoryName)/\(destinationURL.lastPathComponent)"
            return ShareInboxItem(type: .file, text: nil, fileName: destinationURL.lastPathComponent, relativePath: relativePath)
        } catch {
            return nil
        }
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): a photo or a video, which goes through the send preview of the chat
    /// it is shared to, as from the attach sheet. An animation keeps its frames as a file, as before.
    static func isPhotoOrVideo(_ item: ShareInboxItem) -> Bool {
        guard item.type == .file,
              let name = item.fileName ?? item.relativePath,
              let type = UTType(filenameExtension: (name as NSString).pathExtension) else {
            return false
        }
        // KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): nor an SVG, a file as the app takes it (isDrawnImage of
        // ChatFileMediaLoader, which the share extension, which builds this file too, does not have).
        return (type.conforms(to: .image) && !type.conforms(to: .gif) && !type.conforms(to: .svg))
            || type.conforms(to: .movie)
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): which of `items` go through the send preview of the chat they are
    /// shared to: the photos and videos in the inbox (`path`), to anyone but Saved Messages, which keeps every file as it
    /// came.
    static func throughPreview(_ items: [ShareInboxItem], toSavedMessages: Bool,
                               at path: (ShareInboxItem) -> String?) -> [Bool] {
        return items.map { !toSavedMessages && isPhotoOrVideo($0) && path($0) != nil }
    }

    static func absolutePath(for item: ShareInboxItem) -> String? {
        guard item.type == .file,
              let relativePath = item.relativePath,
              let containerURL = containerURL() else {
            return nil
        }

        let url = containerURL.appendingPathComponent(relativePath)
        // KHANDAQ (task 18, I10): a sealed file of the inbox is read through a plain copy in the app's own temporary
        // folder, which goes with the share.
        if ShareInboxSeal.isSealedFile(url) {
            return ShareInboxSeal.plainCopy(of: url, in: containerURL)?.path
        }
        return url.path
    }

    static func containerURL() -> URL? {
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroupIdentifier)
    }

    static func manifestURL() -> URL? {
        return containerURL()?.appendingPathComponent(manifestFileName)
    }

    static func inboxDirectoryURL() -> URL? {
        return containerURL()?.appendingPathComponent(inboxDirectoryName, isDirectory: true)
    }

    static func ensureInboxDirectoryExists() throws {
        guard let inboxURL = inboxDirectoryURL() else {
            throw NSError(domain: "ShareInboxStorage", code: 1, userInfo: nil)
        }

        try FileManager.default.createDirectory(at: inboxURL, withIntermediateDirectories: true, attributes: nil)
    }

    static func sanitizedFileName(_ name: String) -> String {
        let invalid = CharacterSet(charactersIn: "/\\:")
        let components = name.components(separatedBy: invalid).filter { !$0.isEmpty }
        let joined = components.joined(separator: "_")
        return joined.isEmpty ? "shared_file" : joined
    }

    static func uniqueFileURL(in directory: URL, fileName: String) -> URL {
        var candidate = directory.appendingPathComponent(fileName)
        guard FileManager.default.fileExists(atPath: candidate.path) else {
            return candidate
        }

        let baseName = (fileName as NSString).deletingPathExtension
        let ext = (fileName as NSString).pathExtension
        var index = 1

        while true {
            let nextName: String
            if ext.isEmpty {
                nextName = "\(baseName)-\(index)"
            } else {
                nextName = "\(baseName)-\(index).\(ext)"
            }

            candidate = directory.appendingPathComponent(nextName)
            if !FileManager.default.fileExists(atPath: candidate.path) {
                return candidate
            }
            index += 1
        }
    }
}

/**
 KHANDAQ (task 18, I10; docs/DESIGN-spaces.md 9.6): the sealed share inbox. What another app shares waits in the app
 group until a space is unlocked, then goes to the chat picker of that space; while it waits, nothing of it is readable
 in the group. The app leaves an X25519 public key in the group (`inbox.pub`) and keeps the private key in its own
 Keychain group, which the share extension cannot read. The extension seals each share for that key: an ephemeral
 X25519 key, HKDF-SHA256 over the shared secret, ChaCha20-Poly1305 (CryptoKit): the manifest whole, each file in chunks
 of 1 MiB under a key of its own. Without a key in the group (spaces off) the extension writes as before. The inbox is
 emptied when it is read.
 */
enum ShareInboxSeal {
    static let publicKeyFileName = "inbox.pub"
    static let sealedManifestFileName = "share_manifest.sealed"
    static let manifestMagic = Data("KHQSHRM1".utf8)
    static let fileMagic = Data("KHQSHRF1".utf8)
    static let chunkSize = 1 << 20
    static let keychainService = "org.khandaq.share.inbox"
    static let keychainAccount = "x25519"
    private static let info = Data("khandaq share inbox v1".utf8)
    private static let fileInfo = Data("khandaq share file v1".utf8)

    // MARK: The app's key

    /// The private key of the app, made once and kept in its own Keychain group (this device only); its public half
    /// written into the group for the extension. Nil when the Keychain refuses.
    @discardableResult
    static func publish(in container: URL, keychain: ShareInboxKeychain = SystemShareInboxKeychain()) -> Curve25519.KeyAgreement.PrivateKey? {
        let key: Curve25519.KeyAgreement.PrivateKey
        if let raw = keychain.read(), let held = try? Curve25519.KeyAgreement.PrivateKey(rawRepresentation: raw) {
            key = held
        } else {
            let made = Curve25519.KeyAgreement.PrivateKey()
            guard keychain.write(made.rawRepresentation) else {
                return nil
            }
            key = made
        }
        let url = container.appendingPathComponent(publicKeyFileName)
        let raw = key.publicKey.rawRepresentation
        if (try? Data(contentsOf: url)) != raw {
            try? raw.write(to: url, options: [.atomic])
        }
        return key
    }

    /// The app's public key taken out of the group (spaces off): the extension writes as before.
    static func withdraw(in container: URL) {
        let url = container.appendingPathComponent(publicKeyFileName)
        if FileManager.default.fileExists(atPath: url.path) {
            try? FileManager.default.removeItem(at: url)
        }
    }

    /// The app's public key the group holds; nil without one (spaces off: the extension writes as before).
    static func publicKey(in container: URL) -> Curve25519.KeyAgreement.PublicKey? {
        guard let raw = try? Data(contentsOf: container.appendingPathComponent(publicKeyFileName)) else {
            return nil
        }
        return try? Curve25519.KeyAgreement.PublicKey(rawRepresentation: raw)
    }

    // MARK: A share (the extension seals it, the app opens it)

    /// The share sealed for the app's key in `container`: each of its files where it is, then its manifest. False when
    /// there is no key or a part could not be sealed: the share is not kept then.
    static func sealShare(_ payload: ShareInboxPayload, in container: URL) -> Bool {
        guard let recipient = publicKey(in: container) else {
            return false
        }
        let ephemeral = Curve25519.KeyAgreement.PrivateKey()
        guard let key = shareKey(ephemeral: ephemeral, recipient: recipient),
              let json = try? JSONEncoder().encode(payload) else {
            return false
        }
        // KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): a file the extension could not read has no copy to seal
        // and keeps its place in the share; before, it refused the whole share.
        for item in payload.items where item.type == .file {
            guard let relative = item.relativePath else {
                continue
            }
            guard sealFile(at: container.appendingPathComponent(relative), key: key) else {
                return false
            }
        }
        guard let sealed = sealManifest(json, key: key, ephemeral: ephemeral.publicKey),
              (try? sealed.write(to: container.appendingPathComponent(sealedManifestFileName), options: [.atomic])) != nil else {
            return false
        }
        try? FileManager.default.removeItem(at: container.appendingPathComponent(ShareInboxStorage.manifestFileName))
        return true
    }

    /// The key of the share waiting in `container`, with the app's private key; nil without either.
    static func waitingShareKey(in container: URL,
                                keychain: ShareInboxKeychain = SystemShareInboxKeychain()) -> (key: SymmetricKey, sealed: Data)? {
        guard let sealed = try? Data(contentsOf: container.appendingPathComponent(sealedManifestFileName)),
              let read = readManifestHead(sealed), let raw = keychain.read(),
              let own = try? Curve25519.KeyAgreement.PrivateKey(rawRepresentation: raw),
              let key = shareKey(private: own, ephemeral: read.ephemeral) else {
            return nil
        }
        return (key, sealed)
    }

    /// The share waiting in `container`, opened with the app's key; nil when there is none or it does not open.
    static func openShare(in container: URL,
                          keychain: ShareInboxKeychain = SystemShareInboxKeychain()) -> ShareInboxPayload? {
        guard let waiting = waitingShareKey(in: container, keychain: keychain),
              let json = openManifest(waiting.sealed, key: waiting.key) else {
            return nil
        }
        return try? JSONDecoder().decode(ShareInboxPayload.self, from: json)
    }

    /// Where the app's plain copies of the inbox's files go: its own temporary folder, never the group.
    static func plainFolder() -> URL {
        return FileManager.default.temporaryDirectory.appendingPathComponent("share-inbox", isDirectory: true)
    }

    /// A plain copy of a sealed file of the waiting share, for the app to send; nil when it does not open.
    static func plainCopy(of url: URL, in container: URL,
                          keychain: ShareInboxKeychain = SystemShareInboxKeychain()) -> URL? {
        guard let waiting = waitingShareKey(in: container, keychain: keychain) else {
            return nil
        }
        let destination = plainFolder().appendingPathComponent(url.lastPathComponent)
        if FileManager.default.fileExists(atPath: destination.path) {
            return destination
        }
        return openFile(at: url, into: destination, key: waiting.key) ? destination : nil
    }

    /// The sealed manifest and the plain copies gone: the share was taken.
    static func clear(in container: URL) {
        try? FileManager.default.removeItem(at: container.appendingPathComponent(sealedManifestFileName))
        try? FileManager.default.removeItem(at: plainFolder())
    }

    // MARK: Sealing (the extension)

    /// The share's key from an ephemeral key and the app's public key.
    static func shareKey(ephemeral: Curve25519.KeyAgreement.PrivateKey,
                         recipient: Curve25519.KeyAgreement.PublicKey) -> SymmetricKey? {
        guard let shared = try? ephemeral.sharedSecretFromKeyAgreement(with: recipient) else {
            return nil
        }
        return shared.hkdfDerivedSymmetricKey(using: SHA256.self,
                                              salt: ephemeral.publicKey.rawRepresentation + recipient.rawRepresentation,
                                              sharedInfo: info, outputByteCount: 32)
    }

    /// The share's key on the app's side, from its private key and the ephemeral public key of the manifest.
    static func shareKey(private key: Curve25519.KeyAgreement.PrivateKey,
                         ephemeral: Curve25519.KeyAgreement.PublicKey) -> SymmetricKey? {
        guard let shared = try? key.sharedSecretFromKeyAgreement(with: ephemeral) else {
            return nil
        }
        return shared.hkdfDerivedSymmetricKey(using: SHA256.self,
                                              salt: ephemeral.rawRepresentation + key.publicKey.rawRepresentation,
                                              sharedInfo: info, outputByteCount: 32)
    }

    /// The manifest sealed: its magic, the ephemeral public key, then the JSON under the share's key.
    static func sealManifest(_ json: Data, key: SymmetricKey, ephemeral: Curve25519.KeyAgreement.PublicKey) -> Data? {
        let associated = manifestMagic + ephemeral.rawRepresentation
        guard let box = try? ChaChaPoly.seal(json, using: key, authenticating: associated) else {
            return nil
        }
        return associated + box.combined
    }

    /// The ephemeral public key a sealed manifest names, and its sealed body.
    static func readManifestHead(_ sealed: Data) -> (ephemeral: Curve25519.KeyAgreement.PublicKey, body: Data)? {
        let head = manifestMagic.count + 32
        guard sealed.count > head, sealed.prefix(manifestMagic.count) == manifestMagic,
              let ephemeral = try? Curve25519.KeyAgreement.PublicKey(
                  rawRepresentation: sealed.subdata(in: (sealed.startIndex + manifestMagic.count)..<(sealed.startIndex + head))) else {
            return nil
        }
        return (ephemeral, Data(sealed.suffix(from: sealed.startIndex + head)))
    }

    static func openManifest(_ sealed: Data, key: SymmetricKey) -> Data? {
        guard let read = readManifestHead(sealed),
              let box = try? ChaChaPoly.SealedBox(combined: read.body) else {
            return nil
        }
        return try? ChaChaPoly.open(box, using: key,
                                    authenticating: manifestMagic + read.ephemeral.rawRepresentation)
    }

    private static func fileKey(_ key: SymmetricKey, fileId: Data) -> SymmetricKey {
        return HKDF<SHA256>.deriveKey(inputKeyMaterial: key, salt: fileId, info: fileInfo, outputByteCount: 32)
    }

    private static func nonce(_ index: UInt64) -> ChaChaPoly.Nonce? {
        var bytes = Data(count: 4)
        for shift in stride(from: 56, through: 0, by: -8) {
            bytes.append(UInt8((index >> UInt64(shift)) & 0xFF))
        }
        return try? ChaChaPoly.Nonce(data: bytes)
    }

    private static func associated(_ header: Data, index: UInt64, last: Bool) -> Data {
        var out = header
        for shift in stride(from: 56, through: 0, by: -8) {
            out.append(UInt8((index >> UInt64(shift)) & 0xFF))
        }
        out.append(last ? 1 : 0)
        return out
    }

    /// A file of the inbox sealed where it is, as a stream: written beside it and moved over. False when it could not.
    static func sealFile(at url: URL, key: SymmetricKey) -> Bool {
        let part = url.deletingLastPathComponent().appendingPathComponent(".\(UUID().uuidString).seal")
        guard let input = InputStream(url: url) else {
            return false
        }
        var fileId = Data(count: 16)
        let status = fileId.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, 16, $0.baseAddress!) }
        guard status == errSecSuccess, FileManager.default.createFile(atPath: part.path, contents: nil),
              let output = FileHandle(forWritingAtPath: part.path) else {
            return false
        }
        let header = fileMagic + fileId
        let fileKey = self.fileKey(key, fileId: fileId)
        input.open()
        defer {
            input.close()
        }
        var whole = true
        output.write(header)
        var current = readChunk(input)
        var index: UInt64 = 0
        while whole, let chunk = current {
            let next = chunk.count == chunkSize ? readChunk(input) : nil
            let last = next == nil || next?.isEmpty == true
            guard let nonce = nonce(index),
                  let box = try? ChaChaPoly.seal(chunk, using: fileKey, nonce: nonce,
                                                 authenticating: associated(header, index: index, last: last)) else {
                whole = false
                break
            }
            output.write(box.ciphertext + box.tag)
            if last {
                break
            }
            current = next
            index += 1
        }
        if input.streamStatus == .error {
            whole = false
        }
        output.closeFile()
        guard whole, (try? FileManager.default.replaceItemAt(url, withItemAt: part)) != nil else {
            try? FileManager.default.removeItem(at: part)
            return false
        }
        return true
    }

    /// Up to a chunk; an empty chunk at the end of an empty file; nil at the end of the stream after a chunk.
    private static func readChunk(_ input: InputStream) -> Data? {
        var buffer = [UInt8](repeating: 0, count: chunkSize)
        var filled = 0
        while filled < chunkSize {
            let read = buffer.withUnsafeMutableBufferPointer { input.read($0.baseAddress! + filled, maxLength: chunkSize - filled) }
            if read <= 0 {
                break
            }
            filled += read
        }
        return Data(buffer[0..<filled])
    }

    /// Whether the file starts as a sealed file of the inbox does.
    static func isSealedFile(_ url: URL) -> Bool {
        guard let handle = try? FileHandle(forReadingFrom: url) else {
            return false
        }
        defer {
            handle.closeFile()
        }
        return handle.readData(ofLength: fileMagic.count) == fileMagic
    }

    /// A sealed file of the inbox opened into `destination`, as a stream; false when any chunk does not open.
    static func openFile(at url: URL, into destination: URL, key: SymmetricKey) -> Bool {
        guard let input = FileHandle(forReadingAtPath: url.path) else {
            return false
        }
        defer {
            input.closeFile()
        }
        let header = input.readData(ofLength: fileMagic.count + 16)
        guard header.count == fileMagic.count + 16, header.prefix(fileMagic.count) == fileMagic else {
            return false
        }
        let fileKey = self.fileKey(key, fileId: Data(header.suffix(16)))
        let part = destination.deletingLastPathComponent().appendingPathComponent(".\(UUID().uuidString).open")
        try? FileManager.default.createDirectory(at: destination.deletingLastPathComponent(),
                                                 withIntermediateDirectories: true)
        guard FileManager.default.createFile(atPath: part.path, contents: nil),
              let output = FileHandle(forWritingAtPath: part.path) else {
            return false
        }
        let sealedChunk = chunkSize + 16
        var whole = true
        var current = input.readData(ofLength: sealedChunk)
        var index: UInt64 = 0
        while true {
            guard current.count >= 16 else {
                whole = false
                break
            }
            let next = current.count == sealedChunk ? input.readData(ofLength: sealedChunk) : Data()
            let last = next.isEmpty
            guard let nonce = nonce(index),
                  let box = try? ChaChaPoly.SealedBox(nonce: nonce, ciphertext: current.prefix(current.count - 16),
                                                     tag: current.suffix(16)),
                  let plain = try? ChaChaPoly.open(box, using: fileKey,
                                                   authenticating: associated(header, index: index, last: last)) else {
                whole = false
                break
            }
            output.write(plain)
            if last {
                break
            }
            current = next
            index += 1
        }
        output.closeFile()
        guard whole else {
            try? FileManager.default.removeItem(at: part)
            return false
        }
        try? FileManager.default.removeItem(at: destination)
        guard (try? FileManager.default.moveItem(at: part, to: destination)) != nil else {
            try? FileManager.default.removeItem(at: part)
            return false
        }
        return true
    }
}

/// Where the app keeps the private key of the inbox: its own Keychain group, this device only.
protocol ShareInboxKeychain {
    func read() -> Data?
    func write(_ key: Data) -> Bool
}

struct SystemShareInboxKeychain: ShareInboxKeychain {
    func read() -> Data? {
        let query: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                    kSecAttrService as String: ShareInboxSeal.keychainService,
                                    kSecAttrAccount as String: ShareInboxSeal.keychainAccount,
                                    kSecReturnData as String: true,
                                    kSecMatchLimit as String: kSecMatchLimitOne]
        var result: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess else {
            return nil
        }
        return result as? Data
    }

    func write(_ key: Data) -> Bool {
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
                                   kSecAttrService as String: ShareInboxSeal.keychainService,
                                   kSecAttrAccount as String: ShareInboxSeal.keychainAccount]
        SecItemDelete(base as CFDictionary)
        var add = base
        add[kSecValueData as String] = key
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(add as CFDictionary, nil) == errSecSuccess
    }
}

/// KHANDAQ (redesign stage 5): what another app hands the share extension, read into inbox items in the
/// order it was given. Every provider answers on a queue of its own, often at the same moment, so each
/// answer gets a place of its own and they are put together once all have come: appending them to one
/// array from those queues could lose items or crash. A file can come under a text type (a .txt from
/// Files answers with its URL) and a picture as plain data: both are kept as files. Texts that follow one
/// another become one text, a line each: a page's title and its link are one share, not two messages.
enum ShareInboxCollector {
    /// The types asked for, in this order: a provider is read as the first of them it has. A file comes
    /// first and a link before plain text, so a file is never read as its text and a page as its title.
    static let readOrder: [UTType] = [.fileURL, .url, .plainText, .image, .movie, .data]

    /// KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): how long a provider is waited for, all of them at once, as
    /// Android waits for a shared file it opens (SharedSources.OPEN_TIMEOUT_MS); the tests shorten it.
    static var readLimit: TimeInterval = 30

    /// KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): the reading of one provider, which gives its items once:
    /// what it read, or at the limit what an answer with nothing gives where the reading stands (a file not read). The
    /// load it waits for is cancelled then where the system gives its progress, and what still comes after is not
    /// kept: a file it put in the inbox goes. Any queue.
    final class Reading {
        private let lock = NSLock()
        private var give: (([ShareInboxItem]) -> Void)?
        /// The loads of the reading that gave a progress, one after another: the last may still run.
        private var loads: [Progress] = []
        private var failing: [ShareInboxItem] = []

        init(_ give: @escaping ([ShareInboxItem]) -> Void) {
            self.give = give
        }

        /// Whether the items were given: what is read now is not kept.
        var isOver: Bool {
            lock.lock()
            defer {
                lock.unlock()
            }
            return give == nil
        }

        /// A load starts: `items` are given if it does not answer within the limit, as when it answers with nothing.
        func waits(failing items: [ShareInboxItem]) {
            lock.lock()
            failing = items
            lock.unlock()
        }

        /// The progress of a load of the reading: cancelled at the limit with the others, which are done (a load that
        /// has answered may hand its progress over after the next one started), at once when the reading is over.
        func runs(_ progress: Progress) {
            lock.lock()
            let over = give == nil
            if !over {
                loads.append(progress)
            }
            lock.unlock()
            if over {
                progress.cancel()
            }
        }

        /// What the load gave, given once; after the limit nothing of it is kept.
        func answer(_ items: [ShareInboxItem]) {
            lock.lock()
            let given = give
            give = nil
            loads = []
            lock.unlock()
            guard let give = given else {
                ShareInboxCollector.removeFiles(of: items)
                return
            }
            give(items)
        }

        /// The limit: the load waited for is cancelled, and what an answer with nothing gives is given.
        func expire() {
            lock.lock()
            let given = give
            give = nil
            let running = loads
            loads = []
            let items = failing
            lock.unlock()
            guard let give = given else {
                return
            }
            running.forEach { $0.cancel() }
            give(items)
        }
    }

    /// The items of `extensionItems` in the order they were given, without repeats, on the main queue.
    static func collect(_ extensionItems: [NSExtensionItem], completion: @escaping ([ShareInboxItem]) -> Void) {
        var texts = [(Int, String)]()
        var providers = [(Int, NSItemProvider)]()
        var count = 0
        for extensionItem in extensionItems {
            if let text = extensionItem.attributedContentText?.string {
                texts.append((count, text))
                count += 1
            }
            for case let provider as NSItemProvider in extensionItem.attachments ?? [] {
                providers.append((count, provider))
                count += 1
            }
        }

        var slots = [[ShareInboxItem]](repeating: [], count: count)
        for (index, text) in texts {
            slots[index] = textItems(text)
        }
        let lock = NSLock()
        let group = DispatchGroup()
        for (index, provider) in providers {
            group.enter()
            let reading = Reading { items in
                lock.lock()
                slots[index] = items
                lock.unlock()
                group.leave()
            }
            read(provider, in: reading)
            // KHANDAQ (SYS-01): a provider that does not answer within the limit gives a file not read, and the share
            // goes on.
            DispatchQueue.global(qos: .userInitiated).asyncAfter(deadline: .now() + readLimit) {
                reading.expire()
            }
        }
        group.notify(queue: .main) {
            lock.lock()
            let items = slots.flatMap { $0 }
            lock.unlock()
            completion(joinedTexts(deduplicated(items)))
        }
    }

    /// One provider, read as the first type of `readOrder` it has; nothing when it has none of them.
    /// KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): one that has one and could not be read gives a file not read
    /// (notRead) in its place, which the chat it goes to says was not sent; before, it gave nothing. So does one that
    /// does not answer within readLimit; an answer that comes after is not read.
    static func read(_ provider: NSItemProvider, in reading: Reading) {
        guard let type = readOrder.first(where: { provider.hasItemConformingToTypeIdentifier($0.identifier) }) else {
            reading.answer([])
            return
        }
        guard type == .fileURL || type == .url else {
            readContent(of: provider, as: type, in: reading)
            return
        }
        // A link is read as an object: loadItem hands a file link over as the property list it travels
        // in on iOS, not as a link. A file keeps its place; a link that did not come is a text, which says nothing, as
        // before.
        let failing = type == .fileURL ? notRead(named: provider.suggestedName) : []
        reading.waits(failing: failing)
        reading.runs(provider.loadObject(ofClass: URL.self) { url, _ in
            guard !reading.isOver else {
                return
            }
            guard let url = url else {
                let content = readOrder.first {
                    $0 != .fileURL && $0 != .url && provider.hasItemConformingToTypeIdentifier($0.identifier)
                }
                if let content = content {
                    readContent(of: provider, as: content, in: reading)
                }
                else {
                    reading.answer(failing)
                }
                return
            }
            guard url.isFileURL else {
                reading.answer(textItems(url.absoluteString))
                return
            }
            if let item = ShareInboxStorage.storeFile(from: url, suggestedName: url.lastPathComponent) {
                reading.answer([item])
                return
            }
            // Out of the extension's reach: the system's own copy of the file, under the file's name.
            readFileCopy(of: provider, named: url.lastPathComponent, in: reading)
        })
    }

    /// A provider read as `type`, whatever form the answer takes. Its load gives no progress to cancel: past the
    /// limit its answer is not read.
    private static func readContent(of provider: NSItemProvider, as type: UTType, in reading: Reading) {
        reading.waits(failing: items(from: nil, readAs: type, provider: provider))
        provider.loadItem(forTypeIdentifier: type.identifier, options: nil) { item, _ in
            guard !reading.isOver else {
                return
            }
            reading.answer(items(from: item, readAs: type, provider: provider))
        }
    }

    /// The system's copy of a provider's file, kept in the inbox under `name`. The copy lasts only while
    /// its handler runs.
    private static func readFileCopy(of provider: NSItemProvider, named name: String, in reading: Reading) {
        let content = provider.registeredTypeIdentifiers.first { identifier in
            guard let type = UTType(identifier) else {
                return false
            }
            return !type.conforms(to: .url) && type.conforms(to: .data)
        }
        guard let identifier = content else {
            reading.answer(notRead(named: name))
            return
        }
        reading.waits(failing: notRead(named: name))
        reading.runs(provider.loadFileRepresentation(forTypeIdentifier: identifier) { copy, _ in
            guard !reading.isOver else {
                return
            }
            guard let copy = copy else {
                reading.answer(notRead(named: name))
                return
            }
            reading.answer(stored(ShareInboxStorage.storeFile(from: copy, suggestedName: name), orNotRead: name))
        })
    }

    /// What one answer of a provider holds, in whatever form it came. A file is copied into the inbox
    /// while the answer lasts: the system may remove its copy afterwards. KHANDAQ (SYS-01): a file that could not be
    /// kept, or no answer in a form a share is read in, gives a file not read; a text that did not come, which has no
    /// name, says nothing, as before.
    static func items(from item: NSSecureCoding?, readAs type: UTType, provider: NSItemProvider) -> [ShareInboxItem] {
        if let url = item as? URL {
            guard url.isFileURL else {
                return textItems(url.absoluteString)
            }
            return stored(ShareInboxStorage.storeFile(from: url, suggestedName: url.lastPathComponent),
                          orNotRead: url.lastPathComponent)
        }
        if let text = item as? String {
            return textItems(text)
        }
        if let text = item as? NSAttributedString {
            return textItems(text.string)
        }
        if let image = item as? UIImage {
            let name = fileName(provider.suggestedName, extension: "jpg", fallback: "photo")
            guard let data = UIImageJPEGRepresentation(image, 0.9) else {
                return notRead(named: name)
            }
            return stored(ShareInboxStorage.storeFileData(data, suggestedName: name), orNotRead: name)
        }
        if let data = item as? Data {
            if type == .plainText, let text = String(data: data, encoding: .utf8) {
                return textItems(text)
            }
            let name = fileName(provider.suggestedName,
                                extension: registeredExtension(of: provider, conformingTo: type),
                                fallback: type == .image ? "photo" : (type == .movie ? "video" : "shared_file"))
            return stored(ShareInboxStorage.storeFileData(data, suggestedName: name), orNotRead: name)
        }
        if type == .plainText, (provider.suggestedName ?? "").isEmpty {
            return []
        }
        return notRead(named: provider.suggestedName)
    }

    /// KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md 7.1): a file that could not be read, in its place among the
    /// others: no copy in the inbox, under the name it had where it is known. It does not go, and the chat it goes to
    /// says so.
    static func notRead(named name: String?) -> [ShareInboxItem] {
        return [ShareInboxItem(type: .file, text: nil, fileName: name, relativePath: nil)]
    }

    /// A text as one item, without the blank space around it; nothing for a blank one.
    static func textItems(_ text: String) -> [ShareInboxItem] {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return []
        }
        return [ShareInboxItem(type: .text, text: trimmed, fileName: nil, relativePath: nil)]
    }

    /// The same text or the same inbox file once, the first time it comes.
    static func deduplicated(_ items: [ShareInboxItem]) -> [ShareInboxItem] {
        var seen = Set<String>()
        return items.filter { item in
            switch item.type {
                case .text:
                    return seen.insert("text:" + (item.text ?? "")).inserted
                case .file:
                    return seen.insert("file:" + (item.relativePath ?? item.fileName ?? "")).inserted
            }
        }
    }

    /// Texts that come one after another as one text, a line each.
    static func joinedTexts(_ items: [ShareInboxItem]) -> [ShareInboxItem] {
        var result = [ShareInboxItem]()
        for item in items {
            if item.type == .text, let last = result.last, last.type == .text {
                result[result.count - 1].text = [last.text, item.text].compactMap { $0 }.joined(separator: "\n")
            }
            else {
                result.append(item)
            }
        }
        return result
    }

    /// The file kept in the inbox, or one not read under `name` when it could not be kept.
    private static func stored(_ item: ShareInboxItem?, orNotRead name: String?) -> [ShareInboxItem] {
        return item.map { [$0] } ?? notRead(named: name)
    }

    /// KHANDAQ (SYS-01): the files `items` put in the inbox go: what a provider gave after the limit.
    fileprivate static func removeFiles(of items: [ShareInboxItem]) {
        guard let container = ShareInboxStorage.containerURL() else {
            return
        }
        for item in items where item.type == .file {
            if let relativePath = item.relativePath {
                try? FileManager.default.removeItem(at: container.appendingPathComponent(relativePath))
            }
        }
    }

    /// The name a file of plain data is kept under: the one the provider suggests, or `fallback`, with
    /// the extension of its type when the name has none.
    private static func fileName(_ suggested: String?, extension ext: String?, fallback: String) -> String {
        let base = (suggested?.isEmpty == false ? suggested : nil) ?? fallback
        guard let ext = ext, !ext.isEmpty, (base as NSString).pathExtension.isEmpty else {
            return base
        }
        return base + "." + ext
    }

    /// The file extension of the first type the provider has that is a kind of `type`.
    private static func registeredExtension(of provider: NSItemProvider, conformingTo type: UTType) -> String? {
        for identifier in provider.registeredTypeIdentifiers {
            if let registered = UTType(identifier), registered.conforms(to: type),
               let ext = registered.preferredFilenameExtension {
                return ext
            }
        }
        return nil
    }
}
