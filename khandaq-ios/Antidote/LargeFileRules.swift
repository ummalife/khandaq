// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 14, docs/LARGE-FILES.md): the rules of files up to 2 GB that every client keeps the same, as Android
/// (LargeFileRules) and the desktop (Air::LargeFiles) have them: what a size may do, the words of a time left, the
/// speed, the notice for old members, the requests for missing chunks and the question before a long send. The packet
/// of a v2 offer is objcTox's (OCTLargeFileRules). AntidoteTests runs them against
/// tools/large-files/large_file_vectors.json.
enum LargeFileRules {
    static let capBytes = Int64(kOCTLargeFileCapBytes)
    static let v1GroupCapBytes = Int64(kOCTLargeFileV1GroupCapBytes)
    static let chunkPayload = Int64(kOCTLargeFileChunkPayload)
    static let noticeHoldMs: Int64 = 10_000
    static let nackRequests = 24
    static let nackWindowMs: Int64 = 600_000
    static let nackIndices = 256
    static let rateAlpha = 0.3
    static let etaAfterSeconds: Int64 = 3
    static let spaceMarginMinBytes: Int64 = 100_000_000
    static let longSendAskBytes: Int64 = 500_000_000
    /// The pace of the group's files of a sender: all of them at 512 KiB/s, a packet once a member, and 64 KiB/s for what
    /// goes over relays, a packet once (objcTox kOCTNgcUploadBytesPerSecond, kOCTNgcRelayedUploadBytesPerSecond).
    static let paceBytesPerSecond: Int64 = 524_288
    static let relayPaceBytesPerSecond: Int64 = 65_536

    /// What becomes of a file of a size (vectors verdicts).
    enum Verdict: Equatable {
        case empty
        case tooLarge
        /// To a person: it goes.
        case send
        /// To a group, as every client takes it.
        case v1
        /// To a group, as the v2 offer with the notice for old members.
        case v2
    }

    static func personVerdict(_ sizeBytes: Int64) -> Verdict {
        if sizeBytes <= 0 {
            return .empty
        }
        return sizeBytes > capBytes ? .tooLarge : .send
    }

    static func groupVerdict(_ sizeBytes: Int64) -> Verdict {
        if sizeBytes <= 0 {
            return .empty
        }
        if sizeBytes > capBytes {
            return .tooLarge
        }
        return sizeBytes <= v1GroupCapBytes ? .v1 : .v2
    }

    /// The chunks of a group file: 58,116 for 2 GiB.
    static func chunks(_ sizeBytes: Int64) -> Int64 {
        return (max(0, sizeBytes) + chunkPayload - 1) / chunkPayload
    }

    /// The free space a file needs before it is accepted or copied: its size and max(5 %, 100 MB).
    static func freeSpaceNeeded(_ sizeBytes: Int64) -> Int64 {
        return sizeBytes + max(sizeBytes * 5 / 100, spaceMarginMinBytes)
    }

    /// Whether `freeBytes` (nil: not known) leaves room for a file of `sizeBytes`: an unknown room does.
    static func hasRoom(_ sizeBytes: Int64, freeBytes: Int64?) -> Bool {
        guard sizeBytes > 0, let freeBytes = freeBytes else {
            return true
        }
        return freeBytes >= freeSpaceNeeded(sizeBytes)
    }

    /// Percent done: the floor, and never 100 before the last byte.
    static func percent(done doneBytes: Int64, of sizeBytes: Int64) -> Int {
        if sizeBytes <= 0 {
            return 0
        }
        if doneBytes >= sizeBytes {
            return 100
        }
        return Int(min(99, max(0, doneBytes) * 100 / sizeBytes))
    }

    /// The words of a time left (vectors etaWords): 45 s or less is less than a minute; otherwise whole minutes,
    /// rounded half up, under an hour; hours and minutes under a day; then more than a day.
    struct EtaWords: Equatable {
        enum Kind: Equatable {
            case lessThanMinute
            case minutes
            case hoursMinutes
            case moreThanDay
        }

        var kind: Kind = .lessThanMinute
        var hours: Int64 = 0
        var minutes: Int64 = 0
    }

    static func etaWords(_ seconds: Int64) -> EtaWords {
        var words = EtaWords()
        if seconds <= 45 {
            return words
        }
        let minutes = (seconds + 30) / 60
        if minutes < 60 {
            words.kind = .minutes
            words.minutes = max(1, minutes)
        }
        else if minutes < 24 * 60 {
            words.kind = .hoursMinutes
            words.hours = minutes / 60
            words.minutes = minutes % 60
        }
        else {
            words.kind = .moreThanDay
        }
        return words
    }

    /// Seconds left, or nil while there are none to show: the first 3 s of a pass, and a speed of 0.
    static func etaSeconds(size sizeBytes: Int64, done doneBytes: Int64, bytesPerSecond: Double,
                           elapsedSeconds: Int64) -> Int64? {
        if elapsedSeconds < etaAfterSeconds || bytesPerSecond <= 0 {
            return nil
        }
        return Int64((Double(max(0, sizeBytes - doneBytes)) / bytesPerSecond).rounded(.up))
    }

    /// The speed of a transfer: an exponential average of samples a second apart, the first taken as it is; a second
    /// with nothing is a sample of 0. One meter a pass: a resume starts a new one.
    struct RateMeter {
        private var speed: Double = -1

        /// The speed after the bytes of one more second.
        @discardableResult
        mutating func sample(_ bytesThisSecond: Int64) -> Double {
            let bytes = Double(bytesThisSecond)
            speed = speed < 0 ? bytes : LargeFileRules.rateAlpha * bytes + (1 - LargeFileRules.rateAlpha) * speed
            return speed
        }

        /// The speed so far, 0 before the first sample.
        var rate: Double {
            return max(0, speed)
        }
    }

    /// When a group text whose hash a v2 BEGIN named is shown: nil when it is hidden (its BEGIN came before it, or
    /// within 10 s after it), otherwise 10 s after it came. `beginAtMs` is nil while no BEGIN came.
    static func noticeShownAt(textAtMs: Int64, beginAtMs: Int64?) -> Int64? {
        if let beginAtMs = beginAtMs, beginAtMs <= textAtMs + noticeHoldMs {
            return nil
        }
        return textAtMs + noticeHoldMs
    }

    /// The REQUESTs one receiver sends for one file: at most 24 in a window of 10 minutes that starts again at each
    /// progress, a missing chunk that came.
    struct NackWindow {
        private var sent: [Int64] = []
        private var windowStartMs: Int64 = 0

        mutating func progress(atMs: Int64) {
            windowStartMs = atMs
            sent.removeAll()
        }

        /// Whether a REQUEST may go now; one that may is counted.
        mutating func request(atMs: Int64) -> Bool {
            sent.removeAll { $0 < windowStartMs || $0 <= atMs - LargeFileRules.nackWindowMs }
            if sent.count >= LargeFileRules.nackRequests {
                return false
            }
            sent.append(atMs)
            return true
        }
    }

    /// Whether a send to a group whose largest file is `largestBytes` asks first (section 3).
    static func longSendAsks(largestBytes: Int64) -> Bool {
        return largestBytes > longSendAskBytes
    }

    /// The seconds a send to a group of `sizeBytes` in all takes at the pace of the sender: its packets once a member,
    /// to `members` (at least 1), and once over the relays when one of them is reached over a relay. An estimate.
    static func longSendSeconds(size sizeBytes: Int64, members: Int, relayed: Bool) -> Int64 {
        let size = max(0, sizeBytes)
        var seconds = (size * Int64(max(1, members)) + paceBytesPerSecond - 1) / paceBytesPerSecond
        if relayed {
            seconds = max(seconds, (size + relayPaceBytesPerSecond - 1) / relayPaceBytesPerSecond)
        }
        return seconds
    }
}
