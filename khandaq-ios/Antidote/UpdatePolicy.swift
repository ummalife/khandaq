// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation

/**
 KHANDAQ (task 15): the update manifest of every platform, https://khandaq.org/downloads/khandaq-update.json
 (docs/UPDATES.md), and whether the window of a new version shows.

 A port of tools/updates/update_reference.py, run against its vectors (update_vectors.json) by UpdateVectorsTests:
 what the app keeps of a manifest whose signature verified, the builds and versions it compares, the rollout bucket,
 the notes it shows, and decide. The reader knows every platform, as the reference does, so that the one set of
 vectors holds for it; the app looks only at ios and its own channel. Nothing here touches the network, the disk or
 the settings.
 */
enum UpdatePolicy {
    static let manifestURL = "https://khandaq.org/downloads/khandaq-update.json"
    static let signatureURL = UpdatePolicy.manifestURL + ".sig"
    /// The schema the manifest names; a file of another one is not read.
    static let schema = "khandaq-update/2"
    /// What its signature is made for: neither the desktop's older manifest nor a download.
    static let namespace = "khandaq-update"

    static let manifestLimit = 128 * 1024
    static let signatureLimit = 4 * 1024
    static let serialLimit: Int64 = (1 << 53) - 1
    static let buildLimit: Int64 = 2_100_000_000
    static let artifactLimit: Int64 = 1 << 30
    /// UTF-16 units, as String.utf16 counts them.
    static let notesLimit = 500
    static let detailLimit = 300
    /// The most hours a manifest may name; the app clamps further (remindSeconds).
    static let remindLimit: Int64 = 8760
    /// A minimum blocks only while the last verified fetch is at most this old...
    static let freshSeconds: Int64 = 7 * 24 * 3600
    /// ...and not further ahead of the clock than this.
    static let skewSeconds: Int64 = 300

    static let ios = "ios"
    static let android = "android"
    static let appStore = "appstore"
    static let testFlight = "testflight"
    static let play = "play"
    static let regular = "regular"
    static let important = "important"

    private static let phones = ["android", "ios"]
    /// Each platform and its channels, in the order the reference reads them.
    static let channels: [(platform: String, channels: [String])] = [
        ("android", ["play", "direct"]),
        ("ios", ["appstore", "testflight"]),
        ("windows", ["installer", "zip"]),
        ("macos", ["zip"]),
        ("linux", ["deb", "portable"]),
    ]
    /// The one file each desktop channel downloads, beside the manifest.
    private static let desktopFiles: [String: String] = [
        "windows/installer": "khandaq-windows-installer.exe",
        "windows/zip": "khandaq-windows-x86_64.zip",
        "macos/zip": "khandaq-macos.zip",
        "linux/deb": "khandaq-messenger_amd64.deb",
        "linux/portable": "khandaq-linux-x86_64-portable.tar.gz",
    ]
    private static let kinds = ["regular", "important"]
    private static let reasons = ["security", "compatibility"]
    /// The languages of notes and details, in the order the reference reads them.
    static let languages = ["en", "ru", "ar", "zh-Hans"]

    // MARK: - Versions and builds

    /// "0.2.98": three decimal parts of at most nine digits, no leading zeros, nothing around; else nil.
    static func parseVersion(_ text: String?) -> [Int64]? {
        guard let text = text else {
            return nil
        }
        let parts = text.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 3 else {
            return nil
        }
        var out: [Int64] = []
        for part in parts {
            guard let number = decimal(part, maxDigits: 9) else {
                return nil
            }
            out.append(number)
        }
        return out
    }

    /// A build as text (CFBundleVersion, versionCode): digits without a leading zero, 1 to buildLimit; else nil.
    static func parseBuild(_ text: String?) -> [Int64]? {
        guard let text = text, let number = decimal(Substring(text), maxDigits: 10), number >= 1,
              number <= buildLimit else {
            return nil
        }
        return [number]
    }

    static func isPhone(_ platform: String) -> Bool {
        return phones.contains(platform)
    }

    /// The running copy or a kept value on its platform's axis: a build on the phones, a version elsewhere.
    static func parseAxis(_ platform: String, _ text: String?) -> [Int64]? {
        return isPhone(platform) ? parseBuild(text) : parseVersion(text)
    }

    /// Negative, zero or positive as a is below, equal to or above b (both on one axis).
    static func compare(_ a: [Int64], _ b: [Int64]) -> Int {
        for index in 0..<min(a.count, b.count) where a[index] != b[index] {
            return a[index] < b[index] ? -1 : 1
        }
        if a.count == b.count {
            return 0
        }
        return a.count < b.count ? -1 : 1
    }

    /// "143031", "0.2.98": as the rollout bucket and the reminder spell it.
    static func axisText(_ platform: String, _ axis: [Int64]) -> String {
        if isPhone(platform) {
            return String(axis[0])
        }
        return axis.map { String($0) }.joined(separator: ".")
    }

    /// A device's system: an API level on Android, "N[.N[.N]]" elsewhere, padded to three parts; else nil.
    static func parseOs(_ platform: String, _ text: String?) -> [Int64]? {
        if platform == android {
            return parseBuild(text)
        }
        guard let text = text else {
            return nil
        }
        let parts = text.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count >= 1, parts.count <= 3 else {
            return nil
        }
        var out: [Int64] = []
        for part in parts {
            guard let number = decimal(part, maxDigits: 6) else {
                return nil
            }
            out.append(number)
        }
        while out.count < 3 {
            out.append(0)
        }
        return out
    }

    /// `0|[1-9][0-9]{0,maxDigits-1}` in ASCII digits only, as its value; else nil.
    private static func decimal(_ text: Substring, maxDigits: Int) -> Int64? {
        let bytes = Array(text.utf8)
        guard !bytes.isEmpty, bytes.count <= maxDigits else {
            return nil
        }
        if bytes.count > 1 && bytes[0] == 0x30 {
            return nil
        }
        var value: Int64 = 0
        for byte in bytes {
            guard byte >= 0x30 && byte <= 0x39 else {
                return nil
            }
            value = value * 10 + Int64(byte - 0x30)
        }
        return value
    }

    // MARK: - JSON values, as Python's json and the reference take them

    /**
     A JSON number that is a whole number in [low, high]: 7, 7.0 and 7e0 alike, never true or "7"; else nil. A number
     with a point or an exponent is a double first, as Python reads it, so 1.0000000000000001 is 1 there too.
     */
    static func wholeNumber(_ value: UpdateJSON?, _ low: Int64, _ high: Int64) -> Int64? {
        guard let value = value, case .number(let text, let integral) = value else {
            return nil
        }
        if integral {
            // Beyond Int64 is beyond every range here.
            guard let number = Int64(text), number >= low, number <= high else {
                return nil
            }
            return number
        }
        guard let real = Double(text), real.isFinite, real.rounded(.towardZero) == real,
              real >= Double(low), real <= Double(high) else {
            return nil
        }
        return Int64(real)
    }

    /// Python's str.isspace() for one code point: what strip() takes away.
    static func pythonSpace(_ c: UInt32) -> Bool {
        switch c {
            case 0x09...0x0D, 0x1C...0x20, 0x85, 0xA0, 0x1680, 0x2000...0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000:
                return true
            default:
                return false
        }
    }

    /// Text a window may show as it is: at most limit UTF-16 units, not only spaces, no control character but \n.
    static func plainText(_ text: String?, _ limit: Int) -> Bool {
        guard let text = text, text.utf16.count <= limit else {
            return false
        }
        var words = false
        for scalar in text.unicodeScalars {
            let c = scalar.value
            if (c < 0x20 && c != 0x0A) || (c >= 0x7F && c <= 0x9F) {
                return false
            }
            if !pythonSpace(c) {
                words = true
            }
        }
        return words
    }

    /// "YYYY-MM-DD", a day of the proleptic Gregorian calendar from year 1, as Python's date takes it.
    static func validDate(_ text: String?) -> Bool {
        guard let text = text else {
            return false
        }
        let bytes = Array(text.utf8)
        guard bytes.count == 10, bytes[4] == 0x2D, bytes[7] == 0x2D else {
            return false
        }
        func number(_ range: Range<Int>) -> Int? {
            var value = 0
            for index in range {
                let byte = bytes[index]
                guard byte >= 0x30 && byte <= 0x39 else {
                    return nil
                }
                value = value * 10 + Int(byte - 0x30)
            }
            return value
        }
        guard let year = number(0..<4), let month = number(5..<7), let day = number(8..<10) else {
            return false
        }
        guard year >= 1, month >= 1, month <= 12, day >= 1 else {
            return false
        }
        let leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0
        let lengths = [31, leap ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31]
        return day <= lengths[month - 1]
    }

    /// https://khandaq.org, then nothing or a path, query or fragment of printable ASCII: no user info, no port, no
    /// other host, no space or control character.
    static func notesUrlOk(_ value: String?) -> Bool {
        guard let value = value else {
            return false
        }
        let prefix = Array("https://khandaq.org".utf8)
        let bytes = Array(value.utf8)
        guard bytes.count >= prefix.count, Array(bytes[0..<prefix.count]) == prefix else {
            return false
        }
        if bytes.count == prefix.count {
            return true
        }
        let first = bytes[prefix.count]
        guard first == 0x2F || first == 0x3F || first == 0x23 else {
            return false
        }
        return !bytes[(prefix.count + 1)...].contains { $0 < 0x21 || $0 > 0x7E }
    }

    private static func isSha256(_ value: String?) -> Bool {
        guard let value = value else {
            return false
        }
        let bytes = Array(value.utf8)
        guard bytes.count == 64 else {
            return false
        }
        // Lower-case hexadecimal only.
        for byte in bytes {
            switch byte {
                case 0x30...0x39, 0x61...0x66:
                    continue
                default:
                    return false
            }
        }
        return true
    }

    // MARK: - The manifest, as the app reads it once its signature verified

    /// The languages the contract knows with a text a window may show; anything else is passed over.
    private static func texts(_ value: UpdateJSON?, _ limit: Int) -> [String: String] {
        guard let object = value?.objectValue else {
            return [:]
        }
        var out: [String: String] = [:]
        for language in languages {
            let words = object[language]?.stringValue
            if plainText(words, limit), let words = words {
                out[language] = words
            }
        }
        return out
    }

    /// minOs as a manifest gives it: an API level (number) on Android, "N[.N[.N]]" text elsewhere; Linux none.
    private static func minOs(_ platform: String, _ value: UpdateJSON?) -> [Int64]? {
        if platform == "linux" {
            return nil
        }
        if platform == android {
            return wholeNumber(value, 1, buildLimit).map { [$0] }
        }
        guard let words = value?.stringValue else {
            return nil
        }
        return parseOs(platform, words)
    }

    /// The entry the app keeps, or nil with the reason it was dropped in why.
    static func readEntry(_ platform: String, _ channel: String, _ value: UpdateJSON?, why: inout String) -> UpdateEntry? {
        guard let object = value?.objectValue else {
            why = "not an object"
            return nil
        }
        var entry = UpdateEntry()
        let phone = isPhone(platform)
        if phone {
            guard let build = wholeNumber(object["build"], 1, buildLimit) else {
                why = "no build"
                return nil
            }
            entry.axis = [build]
        }
        let version = object["version"]?.stringValue
        guard let parsedVersion = parseVersion(version), let versionText = version else {
            why = "no version"
            return nil
        }
        entry.version = versionText
        if !phone {
            entry.axis = parsedVersion
        }
        let released = object["released"]?.stringValue
        guard validDate(released), let releasedText = released else {
            why = "no released date"
            return nil
        }
        entry.released = releasedText
        guard let kind = object["kind"]?.stringValue, kinds.contains(kind) else {
            why = "no kind"
            return nil
        }
        entry.kind = kind
        guard let rollout = wholeNumber(object["rollout"], 0, 100) else {
            why = "no rollout"
            return nil
        }
        entry.rollout = Int(rollout)
        guard let remind = wholeNumber(object["remindHours"], 1, remindLimit) else {
            why = "no remindHours"
            return nil
        }
        entry.remindHours = Int(remind)
        if object.keys.contains("minOs") {
            // A system floor that cannot be read could be one the device is below: no offer.
            guard let floor = minOs(platform, object["minOs"]) else {
                why = "bad minOs"
                return nil
            }
            entry.minOs = floor
        }
        entry.notes = texts(object["notes"], notesLimit)
        let notesUrl = object["notesUrl"]?.stringValue
        if notesUrlOk(notesUrl) {
            entry.notesUrl = notesUrl
        }
        if !phone {
            guard let file = object["file"]?.stringValue, file == desktopFiles[platform + "/" + channel] else {
                why = "not the file of this channel"
                return nil
            }
            guard let size = wholeNumber(object["size"], 1, artifactLimit) else {
                why = "no size"
                return nil
            }
            let sha256 = object["sha256"]?.stringValue
            guard isSha256(sha256) else {
                why = "no sha256"
                return nil
            }
            entry.file = file
            entry.size = size
            entry.sha256 = sha256
        }
        entry.minimum = readMinimum(platform, object["minimum"], entry.axis)
        return entry
    }

    /// The minimum of an entry, or nil: absent, malformed, of an unknown reason, or above the entry itself.
    static func readMinimum(_ platform: String, _ value: UpdateJSON?, _ latest: [Int64]) -> UpdateMinimum? {
        guard let object = value?.objectValue, let reason = object["reason"]?.stringValue,
              reasons.contains(reason) else {
            return nil
        }
        let floor: [Int64]?
        if isPhone(platform) {
            floor = wholeNumber(object["build"], 1, buildLimit).map { [$0] }
        }
        else {
            floor = parseVersion(object["version"]?.stringValue)
        }
        guard let axis = floor, compare(axis, latest) <= 0 else {
            return nil
        }
        return UpdateMinimum(axis: axis, reason: reason, detail: texts(object["detail"], detailLimit))
    }

    /**
     What the app keeps of manifest bytes whose signature verified; nil for a file it refuses whole (not UTF-8 JSON,
     another schema, no serial, enabled or platforms). A platform or an entry that is not right is dropped alone;
     notes, a notes address or a minimum's detail that is not right are passed over, and a minimum that is not right
     goes alone: none of these ever drops an offer or blocks anyone.
     */
    static func read(_ data: Data) -> UpdateManifest? {
        guard data.count <= manifestLimit else {
            return nil
        }
        let bytes = [UInt8](data)
        // A byte order mark is not JSON (RFC 8259 section 8.1), and Python's json refuses it.
        if bytes.count >= 3 && bytes[0] == 0xEF && bytes[1] == 0xBB && bytes[2] == 0xBF {
            return nil
        }
        // Strict UTF-8, as Python decodes the bytes: a malformed sequence refuses the file, never turns into U+FFFD.
        guard Array(String(decoding: bytes, as: UTF8.self).utf8) == bytes else {
            return nil
        }
        guard let root = UpdateJSONReader.parse(bytes)?.objectValue,
              root["schema"]?.stringValue == schema,
              let serial = wholeNumber(root["serial"], 1, serialLimit),
              let enabled = root["enabled"]?.boolValue,
              let platforms = root["platforms"]?.objectValue else {
            return nil
        }
        var kept = UpdateManifest(serial: serial, enabled: enabled, platforms: [:], dropped: [])
        for known in channels {
            let platform = known.platform
            guard let value = platforms[platform], !value.isNull else {
                // Python's dict.get gives None for a null as for a key that is not there.
                continue
            }
            guard let object = value.objectValue, let on = object["enabled"]?.boolValue,
                  let entries = object["channels"]?.objectValue else {
                kept.dropped.append(platform + ": not a platform")
                continue
            }
            var group = UpdatePlatform(enabled: on, channels: [:])
            for channel in known.channels {
                guard let raw = entries[channel] else {
                    continue
                }
                var why = ""
                if let entry = readEntry(platform, channel, raw, why: &why) {
                    group.channels[channel] = entry
                }
                else {
                    kept.dropped.append(platform + "/" + channel + ": " + why)
                }
            }
            kept.platforms[platform] = group
        }
        return kept
    }

    /// A verified manifest is taken at or above the highest serial verified before (0 for none).
    static func serialOk(_ serial: Int64, _ highest: Int64) -> Bool {
        return highest <= 0 || serial >= highest
    }

    // MARK: - Rollout

    /// 0 to 99 from the install's own 32 random bytes and the release; nil for a seed of another length.
    static func bucket(_ seed: [UInt8]?, _ platform: String, _ channel: String, _ axisText: String) -> Int? {
        guard let seed = seed, seed.count == 32 else {
            return nil
        }
        var input = Data(seed)
        input.append(Data("khandaq-update-rollout/\(platform)/\(channel)/\(axisText)".utf8))
        let digest = Array(SHA256.hash(data: input))
        // The first four bytes, big-endian.
        var first: UInt32 = 0
        for byte in digest.prefix(4) {
            first = first << 8 | UInt32(byte)
        }
        return Int(first % 100)
    }

    // MARK: - Notes

    /**
     The notes language for an interface language: zh-Hans for simplified Chinese (zh, zh_CN, zh-rCN, zh-Hans),
     nothing for traditional; else the base language ("ru" for "ru-RU").
     */
    static func notesLanguage(_ tag: String?) -> String? {
        guard let tag = tag, !tag.isEmpty else {
            return nil
        }
        let parts = strip(tag).split(omittingEmptySubsequences: false) { $0 == "-" || $0 == "_" }.map { String($0) }
        let base = (parts.first ?? "").lowercased()
        if base != "zh" {
            return base
        }
        for raw in parts.dropFirst() {
            var part = raw.lowercased()
            if raw.unicodeScalars.count == 3, let first = raw.unicodeScalars.first, first == "r" || first == "R" {
                while part.hasPrefix("r") {
                    part.removeFirst()
                }
            }
            if part == "hant" || part == "tw" || part == "hk" || part == "mo" {
                return nil
            }
        }
        return "zh-Hans"
    }

    private static func strip(_ text: String) -> String {
        var scalars = Array(text.unicodeScalars)
        while let first = scalars.first, pythonSpace(first.value) {
            scalars.removeFirst()
        }
        while let last = scalars.last, pythonSpace(last.value) {
            scalars.removeLast()
        }
        var out = String.UnicodeScalarView()
        out.append(contentsOf: scalars)
        return String(out)
    }

    /// The language whose notes a window shows: the interface's, else English, else nil.
    static func pickNotes(_ notes: [String: String]?, _ tag: String?) -> String? {
        guard let notes = notes, !notes.isEmpty else {
            return nil
        }
        if let wanted = notesLanguage(tag), notes[wanted] != nil {
            return wanted
        }
        return notes["en"] != nil ? "en" : nil
    }

    // MARK: - The decision

    /// How long Later hides a version: remindHours clamped, regular to [24, 720], important to [8, 168].
    static func remindSeconds(_ kind: String, _ remindHours: Int64) -> Int64 {
        let important = kind == UpdatePolicy.important
        let low: Int64 = important ? 8 : 24
        let high: Int64 = important ? 168 : 720
        return min(max(remindHours, low), high) * 3600
    }

    static func laterUntil(_ kind: String, _ remindHours: Int64, _ now: Int64) -> Int64 {
        return now + remindSeconds(kind, remindHours)
    }

    /// The last verified fetch is recent enough for a minimum to block. No fetch: never.
    static func fresh(_ fetchedAt: Int64?, _ now: Int64) -> Bool {
        guard let fetchedAt = fetchedAt else {
            return false
        }
        return fetchedAt <= now + skewSeconds && now - fetchedAt <= freshSeconds
    }

    /// What the app does now (docs/UPDATES.md section 7).
    static func decide(_ situation: UpdateSituation) -> UpdateDecision {
        let platform = situation.platform
        guard let manifest = situation.manifest else {
            return UpdateDecision(.none, "no-manifest")
        }
        if !manifest.enabled {
            return UpdateDecision(.none, "disabled")
        }
        guard let channel = situation.channel else {
            return UpdateDecision(.none, "no-channel")
        }
        guard let group = manifest.platforms[platform] else {
            return UpdateDecision(.none, "no-entry")
        }
        if !group.enabled {
            return UpdateDecision(.none, "platform-disabled")
        }
        guard let entry = group.channels[channel] else {
            return UpdateDecision(.none, "no-entry")
        }
        guard let running = parseAxis(platform, situation.running) else {
            return UpdateDecision(.none, "no-channel")
        }
        if compare(entry.axis, running) <= 0 {
            return UpdateDecision(.none, "up-to-date")
        }
        if let seen = situation.highestSeen.flatMap({ parseAxis(platform, $0) }), compare(entry.axis, seen) < 0 {
            return UpdateDecision(.none, "older-than-seen")
        }
        if let floor = entry.minOs {
            guard let device = situation.os.flatMap({ parseOs(platform, $0) }), compare(device, floor) >= 0 else {
                return UpdateDecision(.none, "os-too-old")
            }
        }

        // Play knows its staged rollout and its device targeting: when it says this device gets no update now,
        // nothing is offered and nothing is required. Only Play on its channel can say; on iOS it is always unknown.
        let store: UpdateStore = platform == android && channel == play ? situation.store : .unknown
        if store == .notAvailable {
            return UpdateDecision(.none, "store-not-ready")
        }

        let now = situation.now
        let below = entry.minimum.map { compare(running, $0.axis) < 0 } ?? false
        if below, let minimum = entry.minimum, fresh(situation.fetchedAt, now) {
            if situation.busy {
                return UpdateDecision(.badge, "required-busy", kind: nil, reason: minimum.reason)
            }
            return UpdateDecision(.required, "required", kind: nil, reason: minimum.reason)
        }
        // A minimum known only from a stale fetch asks as an important update, of everyone.
        let kind = below ? UpdatePolicy.important : entry.kind
        if !below && !situation.manual {
            if store == .available {
                // Play's rollout already chose this device; the manifest's rollout 0 still pauses.
                if entry.rollout == 0 {
                    return UpdateDecision(.none, "rollout")
                }
            }
            else {
                // A seed that is not 32 bytes puts nobody in a bucket.
                guard let at = bucket(situation.seed, platform, channel, axisText(platform, entry.axis)),
                      at < entry.rollout else {
                    return UpdateDecision(.none, "rollout")
                }
            }
        }
        if situation.busy {
            return UpdateDecision(.badge, "busy", kind: kind, reason: nil)
        }
        if situation.manual {
            return UpdateDecision(.prompt, "manual", kind: kind, reason: nil)
        }
        if situation.shownThisSession {
            return UpdateDecision(.badge, "session", kind: kind, reason: nil)
        }
        // Within the longest interval of its kind: a clock moved back cannot hide a version for ever.
        if let until = situation.laterUntil[axisText(platform, entry.axis)], now < until,
           until <= now + remindSeconds(kind, remindLimit) {
            return UpdateDecision(.badge, "later", kind: kind, reason: nil)
        }
        return UpdateDecision(.prompt, "prompt", kind: kind, reason: nil)
    }
}

// MARK: - What is kept of a manifest

struct UpdateMinimum {
    let axis: [Int64]
    /// "security" or "compatibility".
    let reason: String
    /// Language to text, only those a window may show.
    let detail: [String: String]
}

struct UpdateEntry {
    var axis: [Int64] = []
    var version = ""
    var released = ""
    /// "regular" or "important".
    var kind = ""
    var rollout = 0
    var remindHours = 0
    var minOs: [Int64]?
    /// Language to text, only those a window may show.
    var notes: [String: String] = [:]
    var notesUrl: String?
    /// The desktop channels: the download beside the manifest.
    var file: String?
    var size: Int64?
    var sha256: String?
    var minimum: UpdateMinimum?
}

struct UpdatePlatform {
    var enabled: Bool
    /// By channel; only the channels this platform has.
    var channels: [String: UpdateEntry]
}

struct UpdateManifest {
    var serial: Int64
    var enabled: Bool
    var platforms: [String: UpdatePlatform]
    /// "platform/channel: why" or "platform: why" for what was dropped, for the log.
    var dropped: [String]
}

// MARK: - The decision

enum UpdateStore {
    /// Every channel but Google Play's, and Play when it cannot say.
    case unknown
    case available
    case notAvailable
}

enum UpdateAction: String {
    case none
    /// About says a version is out, and Settings has a dot; no window.
    case badge
    case prompt
    /// A screen over the app with Update only.
    case required
}

struct UpdateSituation {
    /// The verified manifest; nil for none.
    var manifest: UpdateManifest?
    /// When it was last fetched and verified, in seconds since the epoch; nil for never.
    var fetchedAt: Int64?
    var now: Int64 = 0
    var platform = UpdatePolicy.ios
    /// nil when this copy has no channel.
    var channel: String?
    /// The running build or version, as text.
    var running: String?
    /// The device's system, as text; nil for unknown.
    var os: String?
    var seed: [UInt8]?
    /// The highest axis value a verified manifest has shown on this channel; nil for none.
    var highestSeen: String?
    /// Later, by the axis text of the version it was pressed for: until when, in seconds.
    var laterUntil: [String: Int64] = [:]
    var shownThisSession = false
    /// A call, a voice recording, a file transfer, the PIN screen or no profile open.
    var busy = false
    /// The person pressed Check for updates.
    var manual = false
    var store: UpdateStore = .unknown
}

struct UpdateDecision: Equatable {
    let action: UpdateAction
    /// The reason code of docs/UPDATES.md section 7, for the tests and the log.
    let why: String
    /// "regular" or "important" for a badge or a prompt; nil otherwise.
    let kind: String?
    /// The minimum's reason for required and required-busy; nil otherwise.
    let reason: String?

    init(_ action: UpdateAction, _ why: String, kind: String? = nil, reason: String? = nil) {
        self.action = action
        self.why = why
        self.kind = kind
        self.reason = reason
    }

    static func == (lhs: UpdateDecision, rhs: UpdateDecision) -> Bool {
        return lhs.action == rhs.action && lhs.why == rhs.why && lhs.kind == rhs.kind && lhs.reason == rhs.reason
    }
}

// MARK: - JSON as Python's json reads it

/// A JSON value. A number keeps the literal it was written as, and whether that literal is an integer.
enum UpdateJSON {
    case object([String: UpdateJSON])
    case array([UpdateJSON])
    case string(String)
    case number(String, Bool)
    case bool(Bool)
    case null

    var objectValue: [String: UpdateJSON]? {
        if case .object(let members) = self {
            return members
        }
        return nil
    }

    var stringValue: String? {
        if case .string(let text) = self {
            return text
        }
        return nil
    }

    var boolValue: Bool? {
        if case .bool(let flag) = self {
            return flag
        }
        return nil
    }

    var isNull: Bool {
        if case .null = self {
            return true
        }
        return false
    }
}

/**
 The JSON reader of the manifest, as Python's json.loads takes a text (the reference reads the manifest so): RFC 8259
 with NaN, Infinity and -Infinity, a later duplicate key in place of an earlier one, no control character in a
 string, nothing after the value but whitespace. A lone surrogate escape, which Swift's strings cannot hold, becomes
 U+FFFD. Nesting deeper than depthLimit refuses the file. The bytes must already be strict UTF-8.
 */
struct UpdateJSONReader {
    static let depthLimit = 512

    private let bytes: [UInt8]
    private var at = 0

    private init(bytes: [UInt8]) {
        self.bytes = bytes
    }

    static func parse(_ bytes: [UInt8]) -> UpdateJSON? {
        var reader = UpdateJSONReader(bytes: bytes)
        reader.skipSpace()
        guard let value = reader.value(depth: 0) else {
            return nil
        }
        reader.skipSpace()
        return reader.at == bytes.count ? value : nil
    }

    private static func isDigit(_ byte: UInt8) -> Bool {
        return byte >= 0x30 && byte <= 0x39
    }

    private func peek(_ offset: Int = 0) -> UInt8? {
        let index = at + offset
        return index < bytes.count ? bytes[index] : nil
    }

    private mutating func skipSpace() {
        while let byte = peek(), byte == 0x20 || byte == 0x09 || byte == 0x0A || byte == 0x0D {
            at += 1
        }
    }

    private func matches(_ word: String) -> Bool {
        let expected = Array(word.utf8)
        guard bytes.count - at >= expected.count else {
            return false
        }
        return Array(bytes[at..<(at + expected.count)]) == expected
    }

    private mutating func literal(_ word: String, _ value: UpdateJSON) -> UpdateJSON? {
        guard matches(word) else {
            return nil
        }
        at += word.utf8.count
        return value
    }

    private mutating func value(depth: Int) -> UpdateJSON? {
        guard depth <= UpdateJSONReader.depthLimit, let byte = peek() else {
            return nil
        }
        switch byte {
            case 0x7B: // {
                return object(depth: depth + 1)
            case 0x5B: // [
                return array(depth: depth + 1)
            case 0x22: // "
                return string().map { UpdateJSON.string($0) }
            case 0x74: // t
                return literal("true", .bool(true))
            case 0x66: // f
                return literal("false", .bool(false))
            case 0x6E: // n
                return literal("null", .null)
            case 0x4E: // N
                return literal("NaN", .number("NaN", false))
            case 0x49: // I
                return literal("Infinity", .number("Infinity", false))
            default:
                return number()
        }
    }

    private mutating func object(depth: Int) -> UpdateJSON? {
        at += 1
        var members: [String: UpdateJSON] = [:]
        skipSpace()
        if peek() == 0x7D {
            at += 1
            return .object(members)
        }
        while true {
            skipSpace()
            guard peek() == 0x22, let key = string() else {
                return nil
            }
            skipSpace()
            guard peek() == 0x3A else {
                return nil
            }
            at += 1
            skipSpace()
            guard let item = value(depth: depth) else {
                return nil
            }
            members[key] = item
            skipSpace()
            if peek() == 0x2C {
                at += 1
                continue
            }
            if peek() == 0x7D {
                at += 1
                return .object(members)
            }
            return nil
        }
    }

    private mutating func array(depth: Int) -> UpdateJSON? {
        at += 1
        var items: [UpdateJSON] = []
        skipSpace()
        if peek() == 0x5D {
            at += 1
            return .array(items)
        }
        while true {
            skipSpace()
            guard let item = value(depth: depth) else {
                return nil
            }
            items.append(item)
            skipSpace()
            if peek() == 0x2C {
                at += 1
                continue
            }
            if peek() == 0x5D {
                at += 1
                return .array(items)
            }
            return nil
        }
    }

    /// `-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][-+]?[0-9]+)?`, or -Infinity; what follows is the caller's to judge.
    private mutating func number() -> UpdateJSON? {
        let start = at
        if peek() == 0x2D {
            at += 1
            if matches("Infinity") {
                at += 8
                return .number("-Infinity", false)
            }
        }
        guard let first = peek(), UpdateJSONReader.isDigit(first) else {
            return nil
        }
        at += 1
        if first != 0x30 {
            while let byte = peek(), UpdateJSONReader.isDigit(byte) {
                at += 1
            }
        }
        var integral = true
        if peek() == 0x2E, let next = peek(1), UpdateJSONReader.isDigit(next) {
            integral = false
            at += 1
            while let byte = peek(), UpdateJSONReader.isDigit(byte) {
                at += 1
            }
        }
        if peek() == 0x65 || peek() == 0x45 {
            var probe = 1
            if peek(probe) == 0x2B || peek(probe) == 0x2D {
                probe += 1
            }
            if let digit = peek(probe), UpdateJSONReader.isDigit(digit) {
                integral = false
                at += probe
                while let byte = peek(), UpdateJSONReader.isDigit(byte) {
                    at += 1
                }
            }
        }
        return .number(String(decoding: bytes[start..<at], as: UTF8.self), integral)
    }

    private mutating func hex4() -> UInt32? {
        guard bytes.count - at >= 4 else {
            return nil
        }
        var value: UInt32 = 0
        for _ in 0..<4 {
            let byte = bytes[at]
            let digit: UInt32
            switch byte {
                case 0x30...0x39:
                    digit = UInt32(byte - 0x30)
                case 0x41...0x46:
                    digit = UInt32(byte - 0x41 + 10)
                case 0x61...0x66:
                    digit = UInt32(byte - 0x61 + 10)
                default:
                    return nil
            }
            value = value << 4 | digit
            at += 1
        }
        return value
    }

    private static func appendUTF8(_ scalar: UInt32, to out: inout [UInt8]) {
        let value = Unicode.Scalar(scalar) ?? Unicode.Scalar(0xFFFD as UInt32)!
        out.append(contentsOf: Array(String(Character(value)).utf8))
    }

    private mutating func string() -> String? {
        at += 1
        var out: [UInt8] = []
        while let byte = peek() {
            if byte == 0x22 {
                at += 1
                return String(decoding: out, as: UTF8.self)
            }
            if byte < 0x20 {
                return nil
            }
            if byte != 0x5C {
                out.append(byte)
                at += 1
                continue
            }
            at += 1
            guard let escape = peek() else {
                return nil
            }
            at += 1
            switch escape {
                case 0x22, 0x5C, 0x2F:
                    out.append(escape)
                case 0x62:
                    out.append(0x08)
                case 0x66:
                    out.append(0x0C)
                case 0x6E:
                    out.append(0x0A)
                case 0x72:
                    out.append(0x0D)
                case 0x74:
                    out.append(0x09)
                case 0x75:
                    guard let unit = hex4() else {
                        return nil
                    }
                    var scalar = unit
                    if unit >= 0xD800 && unit <= 0xDBFF && peek() == 0x5C && peek(1) == 0x75 {
                        // A pair, when a low surrogate follows; else the high one stands alone.
                        let mark = at
                        at += 2
                        if let low = hex4(), low >= 0xDC00 && low <= 0xDFFF {
                            scalar = 0x10000 + ((unit - 0xD800) << 10) + (low - 0xDC00)
                        }
                        else {
                            at = mark
                        }
                    }
                    UpdateJSONReader.appendUTF8(scalar, to: &out)
                default:
                    return nil
            }
        }
        return nil
    }
}
