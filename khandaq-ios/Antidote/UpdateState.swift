// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import Security

/**
 KHANDAQ (task 15): what the update check keeps, apart from the profile (docs/UPDATES.md sections 5 and 10): keys of
 their own in UserDefaults and the last verified manifest with its signature in Application Support/update-manifest.
 Clearing it never touches the profile, the history, the contacts, the settings or the keys. The rollout seed is never
 sent and never logged.

 Kept: the 32 random bytes of the rollout (seed), the highest serial verified (serial) and when it was last fetched
 (fetchedAt), the last check that went through (lastCheck), the last one that failed since and how long the next
 automatic one waits for it (failedAt, retryAfter: iOS ends the process of an app in the background often, and the
 wait of a failure holds across its starts), per channel the highest build a verified manifest showed (seen) and the
 one Later was last pressed for with its end (later, "build until"), and the switch of the automatic checks (auto, on
 by default). Any thread.
 */
final class UpdateState {
    static let cacheDirectoryName = "update-manifest"
    static let cacheName = "khandaq-update.json"
    static let cacheSignatureName = UpdateState.cacheName + ".sig"
    static let seedSize = 32

    private static let prefix = "khandaq_update_"
    private static let seedKey = prefix + "seed"
    private static let serialKey = prefix + "serial"
    private static let fetchedAtKey = prefix + "fetched_at"
    private static let lastCheckKey = prefix + "last_check"
    private static let failedAtKey = prefix + "failed_at"
    private static let retryAfterKey = prefix + "retry_after"
    private static let seenKey = prefix + "seen_"
    private static let laterKey = prefix + "later_"
    private static let autoKey = prefix + "auto"

    private let defaults: UserDefaults
    let cacheDirectory: URL

    init(defaults: UserDefaults, cacheDirectory: URL) {
        self.defaults = defaults
        self.cacheDirectory = cacheDirectory
    }

    /// The app's own: UserDefaults.standard and Application Support/update-manifest.
    static func standard() -> UpdateState {
        let fileManager = FileManager.default
        let base = fileManager.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSTemporaryDirectory(), isDirectory: true)
        return UpdateState(defaults: UserDefaults.standard,
                           cacheDirectory: base.appendingPathComponent(cacheDirectoryName, isDirectory: true))
    }

    /// The install's own random bytes for the rollout, made the first time they are asked for.
    func seed() -> [UInt8] {
        if let kept = defaults.data(forKey: UpdateState.seedKey), kept.count == UpdateState.seedSize {
            return [UInt8](kept)
        }
        var made = [UInt8](repeating: 0, count: UpdateState.seedSize)
        let status = made.withUnsafeMutableBytes { buffer -> Int32 in
            guard let base = buffer.baseAddress else {
                return errSecAllocate
            }
            return SecRandomCopyBytes(kSecRandomDefault, UpdateState.seedSize, base)
        }
        if status != errSecSuccess {
            // The system's generator, which is cryptographically secure on Apple platforms as well.
            var generator = SystemRandomNumberGenerator()
            made = (0..<UpdateState.seedSize).map { _ in UInt8.random(in: UInt8.min...UInt8.max, using: &generator) }
        }
        defaults.set(Data(made), forKey: UpdateState.seedKey)
        return made
    }

    private func number(_ key: String, absent: Int64) -> Int64 {
        guard let value = defaults.object(forKey: key) as? NSNumber else {
            return absent
        }
        return value.int64Value
    }

    /// The highest serial verified before; 0 for none.
    func serial() -> Int64 {
        return number(UpdateState.serialKey, absent: 0)
    }

    /// When the file of serial() was last fetched and verified; nil for never.
    func fetchedAt() -> Int64? {
        let value = number(UpdateState.fetchedAtKey, absent: -1)
        return value < 0 ? nil : value
    }

    /// When the last check went through; nil for never.
    func lastCheck() -> Int64? {
        let value = number(UpdateState.lastCheckKey, absent: -1)
        return value < 0 ? nil : value
    }

    /// When a check last failed after the last one that went through; nil for none.
    func failedAt() -> Int64? {
        let value = number(UpdateState.failedAtKey, absent: -1)
        return value < 0 ? nil : value
    }

    /// How long, in seconds, the next automatic check waits after failedAt(); 0 for no failure.
    func retryAfter() -> Int64 {
        return number(UpdateState.retryAfterKey, absent: 0)
    }

    func failed(when: Int64, wait: Int64) {
        defaults.set(NSNumber(value: when), forKey: UpdateState.failedAtKey)
        defaults.set(NSNumber(value: wait), forKey: UpdateState.retryAfterKey)
    }

    /// The highest build of this channel a verified manifest showed, as text; nil for none.
    func seen(_ channel: String) -> String? {
        return defaults.string(forKey: UpdateState.seenKey + channel)
    }

    /// Later for the channel: "build until", or nil.
    func later(_ channel: String) -> String? {
        return defaults.string(forKey: UpdateState.laterKey + channel)
    }

    func setLater(_ channel: String, axis: String, until: Int64) {
        defaults.set(axis + " " + String(until), forKey: UpdateState.laterKey + channel)
    }

    var auto: Bool {
        get {
            return defaults.object(forKey: UpdateState.autoKey) as? Bool ?? true
        }
        set {
            defaults.set(newValue, forKey: UpdateState.autoKey)
        }
    }

    /// A check went through at when: the file of serial is the one held, and seen is the highest of the channel.
    func kept(serial: Int64, when: Int64, channel: String?, seen: String?) {
        defaults.set(NSNumber(value: serial), forKey: UpdateState.serialKey)
        defaults.set(NSNumber(value: when), forKey: UpdateState.fetchedAtKey)
        defaults.set(NSNumber(value: when), forKey: UpdateState.lastCheckKey)
        defaults.removeObject(forKey: UpdateState.failedAtKey)
        defaults.removeObject(forKey: UpdateState.retryAfterKey)
        if let channel = channel, let seen = seen {
            defaults.set(seen, forKey: UpdateState.seenKey + channel)
        }
    }

    private var manifestFile: URL {
        return cacheDirectory.appendingPathComponent(UpdateState.cacheName, isDirectory: false)
    }

    private var signatureFile: URL {
        return cacheDirectory.appendingPathComponent(UpdateState.cacheSignatureName, isDirectory: false)
    }

    /// The kept manifest and its signature, or nil when either is missing or over its limit.
    func readCache() -> (manifest: Data, signature: Data)? {
        guard let manifest = UpdateState.readSmall(manifestFile, limit: UpdatePolicy.manifestLimit),
              let signature = UpdateState.readSmall(signatureFile, limit: UpdatePolicy.signatureLimit) else {
            return nil
        }
        return (manifest, signature)
    }

    /// True when there is something in the cache, kept whole or not.
    func hasCache() -> Bool {
        let fileManager = FileManager.default
        return fileManager.fileExists(atPath: manifestFile.path) || fileManager.fileExists(atPath: signatureFile.path)
    }

    /// Keeps a verified manifest; the signature last, so a file without its own is dropped at the next start.
    @discardableResult
    func writeCache(manifest: Data, signature: Data) -> Bool {
        do {
            try FileManager.default.createDirectory(at: cacheDirectory, withIntermediateDirectories: true, attributes: nil)
            // Atomic: through a file beside it and a rename, so a half-written file never stands under the name.
            try manifest.write(to: manifestFile, options: [.atomic])
            try signature.write(to: signatureFile, options: [.atomic])
            return true
        }
        catch {
            return false
        }
    }

    func dropCache() {
        // The signature first: a manifest left alone is never taken for a verified one.
        try? FileManager.default.removeItem(at: signatureFile)
        try? FileManager.default.removeItem(at: manifestFile)
    }

    private static func readSmall(_ file: URL, limit: Int) -> Data? {
        guard let attributes = try? FileManager.default.attributesOfItem(atPath: file.path),
              (attributes[.type] as? FileAttributeType) == .typeRegular,
              let size = (attributes[.size] as? NSNumber)?.intValue, size <= limit,
              let data = try? Data(contentsOf: file), data.count <= limit else {
            return nil
        }
        return data
    }
}
