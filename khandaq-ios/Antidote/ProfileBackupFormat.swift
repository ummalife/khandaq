// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation

// KHANDAQ (PRF-02, 12.12.2026): version 2 of the encrypted backup of a whole profile, the `.kbk` file every client
// writes and reads (docs/PROFILE-BACKUP.md sections 2 and 4; the reference is tools/profile-backup/profile_backup.py,
// the cases are its vectors). The keys come from Argon2id and HKDF-SHA256 on the lock's primitives
// (SodiumLockPrimitives, LockVault.hkdfSha256), the content goes in chunks of XChaCha20-Poly1305 and is read and
// written as a stream, so a backup of gigabytes never sits in memory. What the sections hold is read here with every
// rule of the contract; what a restore does with it is ProfileBackupRestore's.

enum ProfileBackup {
    static let magic: [UInt8] = Array("KHQBK1\n".utf8)
    static let magicSize = 7
    static let schemeV1: UInt8 = 1
    static let schemeV2: UInt8 = 2
    static let headerSize = 64
    static let saltSize = 16
    static let prefixSize = 16
    static let checkSize = 16
    static let keySize = 32
    static let chunkSize = 65536
    static let tagSize = 16
    static let chunkHeadSize = 5
    /// The cost a backup is written with (2.3).
    static let writePasses: UInt32 = 3
    static let writeMemoryKib: UInt32 = 64 * 1024
    /// The costs a header may ask for (2.2); outside them the file is damaged, before any Argon2id runs.
    static let leastPasses: UInt32 = 1
    static let mostPasses: UInt32 = 10
    static let leastMemoryKib: UInt32 = 8
    static let mostMemoryKib: UInt32 = 256 * 1024
    static let fileExtension = "kbk"
    static let uniformType = "org.khandaq.backup"
    static let format = "khandaq-backup"

    static let sectionHeadSize = 10
    static let neededFlag: UInt8 = 0x01
    static let lineMax = 256 * 1024
    static let jsonDepthMax = 16
    static let safeInteger: Int64 = (Int64(1) << 53) - 1
    static let nameMaxBytes = 255
    static let textMaxBytes = 64 * 1024
    static let avatarMaxBytes = 1024 * 1024
    static let blockedMax = 10000
    static let chatLooksMax = 10000
    static let hiddenMax = 10000
    static let reactionsMax = 64
    static let actorsMax = 1000
    static let emojiMaxBytes = 32
    static let soundMaxBytes = 64

    private static let dataInfo = Data("khandaq backup v2 data".utf8)
    private static let checkInfo = Data("khandaq backup v2 check".utf8)
    /// The first bytes of a plain Tox save.
    static let saveHeader = Data([0x00, 0x00, 0x00, 0x00, 0x1F, 0x1B, 0xED, 0x15])

    /// Why a file was not read or written (section 9): the code the words of section 8 come from.
    enum Code: String {
        case notBackup = "not_backup"
        case androidV1 = "android_v1"
        case newer
        case wrongPassword = "wrong_password"
        case damaged
        case cancelled
        case notWritten = "not_written"
        case space
    }

    struct Refusal: Error, Equatable {
        let code: Code
        let detail: String

        init(_ code: Code, _ detail: String = "") {
            self.code = code
            self.detail = detail
        }
    }

    /// What a file is by its first bytes (2.1): Import profile takes a backup and a Tox save by these alone.
    enum FileKind: Equatable {
        case backup
        case save
        case encryptedSave
        case unknown
    }

    static func kindOfFile(_ head: Data) -> FileKind {
        if head.starts(with: magic) {
            return .backup
        }
        if head.starts(with: Array("toxEsave".utf8)) {
            return .encryptedSave
        }
        if head.starts(with: saveHeader) {
            return .save
        }
        return .unknown
    }

    /// The version byte after the magic; nil when the file does not begin with the magic.
    static func schemeOf(_ head: Data) -> UInt8? {
        let bytes = [UInt8](head.prefix(magicSize + 1))
        guard bytes.count == magicSize + 1, Array(bytes[0..<magicSize]) == magic else {
            return nil
        }
        return bytes[magicSize]
    }

    struct Header {
        var passes: UInt32
        var memoryKib: UInt32
        var salt: Data
        var prefix: Data
        var check: Data
        var bytes: Data
    }

    static func headerBytes(passes: UInt32, memoryKib: UInt32, salt: Data, prefix: Data, check: Data) -> Data? {
        guard salt.count == saltSize, prefix.count == prefixSize, check.count == checkSize else {
            return nil
        }
        var made = Data(magic)
        made.append(schemeV2)
        made.append(bigEndian(passes))
        made.append(bigEndian(memoryKib))
        made.append(salt)
        made.append(prefix)
        made.append(check)
        return made
    }

    /// The header of a file (2.2): version 1 and versions above 2 refused before anything else is read.
    static func readHeader(_ data: Data) throws -> Header {
        guard let scheme = schemeOf(data) else {
            throw Refusal(.notBackup)
        }
        if scheme == schemeV1 {
            throw Refusal(.androidV1)
        }
        guard scheme == schemeV2 else {
            throw Refusal(.newer, "scheme")
        }
        let bytes = [UInt8](data.prefix(headerSize))
        guard bytes.count == headerSize else {
            throw Refusal(.damaged, "header")
        }
        let passes = uint32(bytes, at: 8)
        let memoryKib = uint32(bytes, at: 12)
        guard passes >= leastPasses, passes <= mostPasses, memoryKib >= leastMemoryKib, memoryKib <= mostMemoryKib else {
            throw Refusal(.damaged, "kdf")
        }
        return Header(passes: passes, memoryKib: memoryKib, salt: Data(bytes[16..<32]), prefix: Data(bytes[32..<48]),
                      check: Data(bytes[48..<64]), bytes: Data(bytes))
    }

    struct Keys {
        var data: Data
        var check: Data
    }

    /// The data key and the check from X, the output of Argon2id (2.3).
    static func keysOf(x: Data) -> Keys? {
        guard x.count == keySize else {
            return nil
        }
        return Keys(data: LockVault.hkdfSha256(x, info: dataInfo, length: keySize),
                    check: LockVault.hkdfSha256(x, info: checkInfo, length: checkSize))
    }

    /// X from the password as typed (NFC, UTF-8, nothing trimmed), then the keys; nil when Argon2id could not run.
    static func deriveKeys(password: String, salt: Data, passes: UInt32, memoryKib: UInt32,
                           primitives: LockVaultPrimitives = SodiumLockPrimitives()) -> Keys? {
        var typed = LockVault.normalizePassword(password)
        defer {
            wipe(&typed)
        }
        guard var x = primitives.argon2id(password: typed, salt: salt, passes: passes, memoryKiB: memoryKib) else {
            return nil
        }
        defer {
            wipe(&x)
        }
        return keysOf(x: x)
    }

    /// The nonce of chunk `index`: the header's prefix, then the index as 8 bytes big-endian (2.4).
    static func chunkNonce(prefix: Data, index: UInt64) -> Data {
        var nonce = prefix
        nonce.append(bigEndian(index))
        return nonce
    }

    // MARK: - Bytes in and out

    /// Where a writer puts its bytes; false when they could not all be written.
    protocol Sink: AnyObject {
        func write(_ data: Data) -> Bool
    }

    /// Where a reader takes its bytes: at most `count`, fewer only at the end.
    protocol Source: AnyObject {
        func read(_ count: Int) -> Data
    }

    final class DataSink: Sink {
        private(set) var data = Data()

        func write(_ bytes: Data) -> Bool {
            data.append(bytes)
            return true
        }
    }

    final class DataSource: Source {
        private let data: Data
        private var at: Int

        init(_ data: Data) {
            self.data = data
            self.at = data.startIndex
        }

        func read(_ count: Int) -> Data {
            let end = min(data.endIndex, at + count)
            defer {
                at = end
            }
            return data.subdata(in: at..<end)
        }
    }

    final class FileSink: Sink {
        private let handle: FileHandle

        init(_ handle: FileHandle) {
            self.handle = handle
        }

        func write(_ data: Data) -> Bool {
            do {
                try handle.write(contentsOf: data)
                return true
            }
            catch {
                return false
            }
        }
    }

    final class FileSource: Source {
        private let handle: FileHandle

        init(_ handle: FileHandle) {
            self.handle = handle
        }

        func read(_ count: Int) -> Data {
            var out = Data()
            while out.count < count {
                let read: Data?? = try? handle.read(upToCount: count - out.count)
                guard let maybe = read, let part = maybe, !part.isEmpty else {
                    break
                }
                out.append(part)
            }
            return out
        }
    }

    // MARK: - The chunks (2.4)

    /// Writes a file: the header, then the content in chunks of 64 KiB, the last one flagged (and empty when the
    /// content fills its chunks exactly). Nothing of the content is written before `start`.
    final class FileWriter {
        private let sink: Sink
        private let primitives: LockVaultPrimitives
        private var keys: Keys?
        private var head = Data()
        private var prefix = Data()
        private var buffer = Data()
        private var index: UInt64 = 0
        private(set) var fileBytes: Int64 = 0
        private(set) var contentBytes: Int64 = 0
        private var started = false
        private var finished = false
        private var failed = false

        init(_ sink: Sink, primitives: LockVaultPrimitives = SodiumLockPrimitives()) {
            self.sink = sink
            self.primitives = primitives
        }

        deinit {
            ProfileBackup.wipe(&buffer)
        }

        func start(password: String, salt: Data, prefix: Data, passes: UInt32 = ProfileBackup.writePasses,
                   memoryKib: UInt32 = ProfileBackup.writeMemoryKib) -> Bool {
            guard !started, let made = ProfileBackup.deriveKeys(password: password, salt: salt, passes: passes,
                                                                memoryKib: memoryKib, primitives: primitives) else {
                return false
            }
            keys = made
            return begin(salt: salt, prefix: prefix, passes: passes, memoryKib: memoryKib)
        }

        /// As `start`, with X given (the vectors give it, so a test needs no Argon2id of 64 MiB).
        func startWithX(_ x: Data, salt: Data, prefix: Data, passes: UInt32, memoryKib: UInt32) -> Bool {
            guard !started, let made = ProfileBackup.keysOf(x: x) else {
                return false
            }
            keys = made
            return begin(salt: salt, prefix: prefix, passes: passes, memoryKib: memoryKib)
        }

        private func begin(salt: Data, prefix: Data, passes: UInt32, memoryKib: UInt32) -> Bool {
            started = true
            guard let check = keys?.check,
                  let made = ProfileBackup.headerBytes(passes: passes, memoryKib: memoryKib, salt: salt, prefix: prefix,
                                                       check: check),
                  sink.write(made) else {
                failed = true
                return false
            }
            head = made
            self.prefix = prefix
            fileBytes = Int64(ProfileBackup.headerSize)
            buffer.reserveCapacity(ProfileBackup.chunkSize)
            return true
        }

        func write(_ content: Data) -> Bool {
            guard started, !finished, !failed else {
                return false
            }
            contentBytes += Int64(content.count)
            var at = content.startIndex
            while at < content.endIndex {
                let part = min(ProfileBackup.chunkSize - buffer.count, content.endIndex - at)
                buffer.append(content[at..<(at + part)])
                at += part
                if buffer.count == ProfileBackup.chunkSize, !seal(last: false) {
                    return false
                }
            }
            return true
        }

        private func seal(last: Bool) -> Bool {
            let flag: UInt8 = last ? 1 : 0
            var associated = head
            associated.append(flag)
            guard let key = keys?.data,
                  let sealed = primitives.seal(key: key, nonce: ProfileBackup.chunkNonce(prefix: prefix, index: index),
                                               plain: buffer, associated: associated),
                  sealed.count >= ProfileBackup.tagSize else {
                failed = true
                return false
            }
            var chunk = Data([flag])
            chunk.append(ProfileBackup.bigEndian(UInt32(buffer.count)))
            ProfileBackup.wipe(&buffer)
            buffer.reserveCapacity(ProfileBackup.chunkSize)
            chunk.append(sealed)
            guard sink.write(chunk) else {
                failed = true
                return false
            }
            fileBytes += Int64(chunk.count)
            index += 1
            return true
        }

        func finish() -> Bool {
            guard started, !finished, !failed, seal(last: true) else {
                return false
            }
            finished = true
            return true
        }
    }

    /// Reads a file as a stream: the header, the password checked against it, then the content chunk by chunk, each
    /// opened as it is reached. A chunk whose tag does not hold, a cut, an edit or bytes after the last chunk are
    /// damage (2.4).
    final class FileReader {
        private let source: Source
        private let primitives: LockVaultPrimitives
        private(set) var header: Header?
        private var keys: Keys?
        private var plain = Data()
        private var at = 0
        private var index: UInt64 = 0
        private(set) var fileBytesRead: Int64 = 0
        private var unlocked = false
        private var lastSeen = false

        init(_ source: Source, primitives: LockVaultPrimitives = SodiumLockPrimitives()) {
            self.source = source
            self.primitives = primitives
        }

        deinit {
            ProfileBackup.wipe(&plain)
        }

        @discardableResult
        func readHeader() throws -> Header {
            let bytes = source.read(ProfileBackup.headerSize)
            fileBytesRead = Int64(bytes.count)
            let made = try ProfileBackup.readHeader(bytes)
            header = made
            return made
        }

        func unlock(password: String) throws {
            guard let head = header else {
                throw Refusal(.damaged, "header")
            }
            guard let made = ProfileBackup.deriveKeys(password: password, salt: head.salt, passes: head.passes,
                                                      memoryKib: head.memoryKib, primitives: primitives) else {
                throw Refusal(.damaged, "kdf")
            }
            try unlock(with: made)
        }

        func unlock(x: Data) throws {
            guard header != nil, let made = ProfileBackup.keysOf(x: x) else {
                throw Refusal(.damaged, "kdf")
            }
            try unlock(with: made)
        }

        private func unlock(with made: Keys) throws {
            guard let head = header, made.check.count == ProfileBackup.checkSize,
                  ProfileBackup.sameBytes(made.check, head.check) else {
                throw Refusal(.wrongPassword)
            }
            keys = made
            unlocked = true
        }

        private func take(_ count: Int) -> Data? {
            let bytes = source.read(count)
            guard bytes.count == count else {
                return nil
            }
            fileBytesRead += Int64(count)
            return bytes
        }

        private func nextChunk() throws {
            guard let head = header, let key = keys?.data else {
                throw Refusal(.damaged, "locked")
            }
            guard let flagAndLength = take(ProfileBackup.chunkHeadSize) else {
                throw Refusal(.damaged, "truncated")
            }
            let bytes = [UInt8](flagAndLength)
            let flag = bytes[0]
            let length = ProfileBackup.uint32(bytes, at: 1)
            guard flag <= 1, length <= UInt32(ProfileBackup.chunkSize),
                  flag == 1 || length == UInt32(ProfileBackup.chunkSize) else {
                throw Refusal(.damaged, "chunk")
            }
            guard let sealed = take(Int(length) + ProfileBackup.tagSize) else {
                throw Refusal(.damaged, "truncated")
            }
            ProfileBackup.wipe(&plain)
            var associated = head.bytes
            associated.append(flag)
            guard let opened = primitives.open(key: key, nonce: ProfileBackup.chunkNonce(prefix: head.prefix, index: index),
                                               sealed: sealed, associated: associated) else {
                throw Refusal(.damaged, "chunk \(index)")
            }
            plain = opened
            at = 0
            index += 1
            lastSeen = flag == 1
        }

        /// The next `count` bytes of the content; a section that runs past the last chunk is damaged.
        func read(_ count: Int) throws -> Data {
            var out = Data()
            out.reserveCapacity(count)
            try consume(count) { out.append($0) }
            return out
        }

        func skip(_ count: Int64) throws {
            var left = count
            while left > 0 {
                let part = Int(min(left, Int64(ProfileBackup.chunkSize)))
                try consume(part) { _ in }
                left -= Int64(part)
            }
        }

        private func consume(_ count: Int, into: (Data) -> Void) throws {
            guard unlocked else {
                throw Refusal(.damaged, "locked")
            }
            var left = count
            while left > 0 {
                if at >= plain.count {
                    if lastSeen {
                        throw Refusal(.damaged, "section length")
                    }
                    try nextChunk()
                    continue
                }
                let part = min(left, plain.count - at)
                into(plain.subdata(in: (plain.startIndex + at)..<(plain.startIndex + at + part)))
                at += part
                left -= part
            }
        }

        /// True at the end of the content: the last chunk read to its end and nothing after it in the file.
        func atEnd() throws -> Bool {
            while at >= plain.count {
                if lastSeen {
                    if !source.read(1).isEmpty {
                        throw Refusal(.damaged, "trailing")
                    }
                    return true
                }
                try nextChunk()
            }
            return false
        }
    }

    // MARK: - Sections (2.5)

    enum Kind: UInt8 {
        case meta = 1
        case identity = 2
        case profile = 3
        case avatar = 4
        case appearance = 5
        case chatLooks = 6
        case chatPicture = 7
        case chat = 8
        case file = 9
    }

    /// The most bytes a section of a kind may hold; nil where the contract sets none (chats, files, unknown kinds).
    static func sectionMax(_ kind: UInt8) -> Int64? {
        switch Kind(rawValue: kind) {
            case .meta:
                return 64 * 1024
            case .identity:
                return 64 * 1024 * 1024
            case .profile:
                return 4 * 1024 * 1024
            case .avatar:
                return 1024 * 1024
            case .appearance:
                return 2162688
            case .chatLooks:
                return 4 * 1024 * 1024
            case .chatPicture:
                return 64 + 2 * 1024 * 1024
            default:
                return nil
        }
    }

    /// "png" or "jpeg" by the first bytes; nil for anything else.
    static func pictureKind(_ data: Data) -> String? {
        if data.starts(with: [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A]) {
            return "png"
        }
        if data.starts(with: [0xFF, 0xD8, 0xFF]) {
            return "jpeg"
        }
        return nil
    }

    /// A person's key by its hash (4.7, a reaction of someone who is not a contact): the first 16 bytes of the
    /// SHA-256 of the key in upper case, as 32 hexadecimal digits in upper case.
    static func hashedKey(_ key: String) -> String {
        let digest = SHA256.hash(data: Data(key.uppercased().utf8))
        return Data(digest).prefix(16).map { String(format: "%02X", $0) }.joined()
    }

    static func sectionHead(_ kind: UInt8, length: UInt64, needed: Bool = false) -> Data {
        var head = Data([kind, needed ? neededFlag : 0])
        head.append(bigEndian(length))
        return head
    }

    struct Counts: Equatable {
        var chats: Int64 = 0
        var messages: Int64 = 0
        var files: Int64 = 0
        var fileBytes: Int64 = 0
    }

    static func metaBody(madeMs: Int64, client: String, app: String, name: String, counts: Counts) -> Data {
        let numbers = KQJSONObject([("chats", integer(counts.chats)), ("messages", integer(counts.messages)),
                                    ("files", integer(counts.files)), ("fileBytes", integer(counts.fileBytes))])
        return jsonBytes(.object(KQJSONObject([("format", .string(format)), ("made", integer(madeMs)),
                                               ("client", .string(client)), ("app", .string(app)),
                                               ("name", .string(name)), ("counts", .object(numbers))])))
    }

    static func integer(_ value: Int64) -> KQJSON {
        return .number(Double(value), whole: true)
    }

    /// Compact JSON in UTF-8, as the reference writes it (json.dumps with ensure_ascii off and no spaces).
    static func jsonBytes(_ value: KQJSON) -> Data {
        var out = Data()
        writeJSON(value, into: &out)
        return out
    }

    private static func writeJSON(_ value: KQJSON, into out: inout Data) {
        switch value {
            case .null:
                out.append(contentsOf: Array("null".utf8))
            case .bool(let flag):
                out.append(contentsOf: Array((flag ? "true" : "false").utf8))
            case .number(let number, _):
                if number.isFinite, number.rounded(.towardZero) == number, abs(number) <= Double(safeInteger) {
                    out.append(contentsOf: Array(String(Int64(number)).utf8))
                } else if number.isFinite {
                    out.append(contentsOf: Array("\(number)".utf8))
                } else {
                    out.append(contentsOf: Array("null".utf8))
                }
            case .string(let text):
                writeString(text, into: &out)
            case .array(let items):
                out.append(0x5B)
                for (offset, item) in items.enumerated() {
                    if offset > 0 {
                        out.append(0x2C)
                    }
                    writeJSON(item, into: &out)
                }
                out.append(0x5D)
            case .object(let object):
                out.append(0x7B)
                for (offset, pair) in object.pairs.enumerated() {
                    if offset > 0 {
                        out.append(0x2C)
                    }
                    writeString(pair.0, into: &out)
                    out.append(0x3A)
                    writeJSON(pair.1, into: &out)
                }
                out.append(0x7D)
        }
    }

    private static func writeString(_ text: String, into out: inout Data) {
        out.append(0x22)
        for byte in text.utf8 {
            switch byte {
                case 0x22:
                    out.append(contentsOf: [0x5C, 0x22])
                case 0x5C:
                    out.append(contentsOf: [0x5C, 0x5C])
                case 0x0A:
                    out.append(contentsOf: [0x5C, 0x6E])
                case 0x0D:
                    out.append(contentsOf: [0x5C, 0x72])
                case 0x09:
                    out.append(contentsOf: [0x5C, 0x74])
                case 0x08:
                    out.append(contentsOf: [0x5C, 0x62])
                case 0x0C:
                    out.append(contentsOf: [0x5C, 0x66])
                case 0x00..<0x20:
                    out.append(contentsOf: Array(String(format: "\\u%04x", byte).utf8))
                default:
                    out.append(byte)
            }
        }
        out.append(0x22)
    }

    // MARK: - Helpers

    static func bigEndian(_ value: UInt32) -> Data {
        return Data([UInt8(value >> 24 & 0xFF), UInt8(value >> 16 & 0xFF), UInt8(value >> 8 & 0xFF), UInt8(value & 0xFF)])
    }

    static func bigEndian(_ value: UInt64) -> Data {
        return Data((0..<8).map { UInt8(value >> UInt64(56 - 8 * $0) & 0xFF) })
    }

    static func uint32(_ bytes: [UInt8], at: Int) -> UInt32 {
        return UInt32(bytes[at]) << 24 | UInt32(bytes[at + 1]) << 16 | UInt32(bytes[at + 2]) << 8 | UInt32(bytes[at + 3])
    }

    static func uint64(_ bytes: [UInt8], at: Int) -> UInt64 {
        return (0..<8).reduce(UInt64(0)) { $0 << 8 | UInt64(bytes[at + $1]) }
    }

    /// Equal bytes, compared in a time that does not depend on where they differ.
    static func sameBytes(_ a: Data, _ b: Data) -> Bool {
        guard a.count == b.count else {
            return false
        }
        var difference: UInt8 = 0
        for (x, y) in zip(a, b) {
            difference |= x ^ y
        }
        return difference == 0
    }

    static func wipe(_ data: inout Data) {
        guard !data.isEmpty else {
            return
        }
        data.withUnsafeMutableBytes { raw in
            if let base = raw.baseAddress {
                memset_s(base, raw.count, 0, raw.count)
            }
        }
        data.removeAll()
    }

    static func hexUpper(_ data: Data) -> String {
        return data.map { String(format: "%02X", $0) }.joined()
    }
}
