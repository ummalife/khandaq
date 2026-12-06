// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/**
 KHANDAQ (task 18, I3; docs/DESIGN-spaces.md 6, 13.1): the wrong tries of the lock and the clocks they run on, as the
 desktop's LockTries, Android's LockTries and tools/spaces/spaces_reference.py (Tries, RunningClock, Lock,
 autolock_due) have them, held to the same vectors ("delay", "clocks", "autolock").

 The counter runs on the device's running time, never the wall clock: n goes back to 0 only with a right PIN (or the
 erase), and the budget's day is 24 hours of running time. The record of the counter, with an HMAC under a key that
 needs no PIN, and a copy of what must not go back are kept by LockStateStore (lock/state, section 6).
 */
enum LockTries {
    static let keptWrongTimes = 20
    static let budgetTries = 20
    static let budgetWindow: Int64 = 24 * 3600
    static let longWait: Int64 = 3600
    static let eraseAfter = 10
    static let remainingFrom = 7
    /// What a record that fails its HMAC counts as (section 6).
    static let failedN = 5
    /// The intervals of auto-lock the settings offer, in seconds (13.1).
    static let autolockIntervals = [0, 60, 300, 900, 1800, 3600]

    private static let recordMagic = Data("KHQLST1".utf8)
    private static let copyMagic = Data("KHQLSC1".utf8)
    private static let recordVersion: UInt8 = 1
    private static let macSize = 32

    /// The wait after the n-th wrong try in a row.
    static func stepWait(_ n: Int) -> Int64 {
        switch n {
            case ...4:
                return 0
            case 5:
                return 30
            case 6:
                return 60
            case 7:
                return 300
            case 8:
                return 900
            case 9:
                return 1800
            default:
                return longWait
        }
    }

    /// What an attempt gave. `remaining` is -1 when nothing is to be said of it.
    struct Attempt: Equatable {
        let accepted: Bool
        let n: Int
        let wait: Int64
        let erase: Bool
        let remaining: Int
        let running: Int64
    }

    /// The device's counter: n in a row, the times of the last 20 wrong ones, and the end of the wait.
    struct Tries {
        let eraseOn: Bool
        var n = 0
        var wrongTimes: [Int64] = []
        var until: Int64 = 0

        init(eraseOn: Bool) {
            self.eraseOn = eraseOn
        }

        mutating func attempt(at: Int64, right: Bool) -> Attempt {
            if at < until {
                // Refused before the PIN is even read: it counts for nothing.
                return Attempt(accepted: false, n: n, wait: until - at, erase: false, remaining: -1, running: at)
            }
            if right {
                n = 0
                until = 0
                return Attempt(accepted: true, n: 0, wait: 0, erase: false, remaining: -1, running: at)
            }
            n += 1
            wrongTimes.append(at)
            if wrongTimes.count > LockTries.keptWrongTimes {
                wrongTimes.removeFirst(wrongTimes.count - LockTries.keptWrongTimes)
            }
            let inWindow = wrongTimes.filter { at - $0 < LockTries.budgetWindow }.count
            var wait = LockTries.stepWait(n)
            if inWindow >= LockTries.budgetTries {
                wait = max(wait, LockTries.longWait)
            }
            let erase = eraseOn && n >= LockTries.eraseAfter
            let remaining = (eraseOn && n >= LockTries.remainingFrom && n < LockTries.eraseAfter)
                ? LockTries.eraseAfter - n : -1
            let made = Attempt(accepted: true, n: n, wait: wait, erase: erase, remaining: remaining, running: at)
            if erase {
                // Every space, the vault and the keys go; the counter starts again with the lock made next.
                n = 0
                wrongTimes.removeAll()
                until = 0
            } else {
                until = at + wait
            }
            return made
        }
    }

    /**
     The device's running time in seconds: what the monotonic clock of each boot counted (one that counts sleep), boots
     one after another. A boot id that changed, or a monotonic time below the start of this boot's count, is a new boot:
     the count goes on from the running time written last.
     */
    struct RunningClock {
        var boot: String?
        var monoBase: Int64 = 0
        var base: Int64 = 0
        var written: Int64 = 0

        mutating func now(boot bootId: String, mono: Int64) -> Int64 {
            if bootId != boot || mono < monoBase {
                boot = bootId
                monoBase = mono
                base = written
            }
            return max(written, base + mono - monoBase)
        }

        /// At every try, each time the lock screen shows or leaves, and about once a minute while it is up.
        @discardableResult
        mutating func write(boot bootId: String, mono: Int64) -> Int64 {
            written = now(boot: bootId, mono: mono)
            return written
        }
    }

    /// The counter on the running clock. The wall time is taken and not used: moving it changes nothing.
    struct Lock {
        var clock = RunningClock()
        var tries: Tries

        init(eraseOn: Bool) {
            tries = Tries(eraseOn: eraseOn)
        }

        mutating func attempt(boot: String, mono: Int64, wall: Int64, right: Bool) -> Attempt {
            return tries.attempt(at: clock.write(boot: boot, mono: mono), right: right)
        }

        /// The lock screen shown, or its minute tick: what is left of the wait.
        mutating func show(boot: String, mono: Int64, wall: Int64) -> Int64 {
            let at = clock.write(boot: boot, mono: mono)
            return max(0, tries.until - at)
        }
    }

    /**
     Whether a space that went to the background at (leftWall, leftMono) is locked now: when either clock counted the
     interval, at screen off when that locks, and always on a new boot (a monotonic time that is not known, nil). An
     interval the settings do not offer locks at once.
     */
    static func autolockDue(interval: Int, leftWall: Int64, leftMono: Int64?, nowWall: Int64, nowMono: Int64?,
                            screenOff: Bool, lockAtScreenOff: Bool) -> Bool {
        guard autolockIntervals.contains(interval), let leftMono = leftMono, let nowMono = nowMono else {
            return true
        }
        if screenOff && lockAtScreenOff {
            return true
        }
        return nowMono - leftMono >= Int64(interval) || nowWall - leftWall >= Int64(interval)
    }

    // MARK: - The record (section 6)

    /// The lock as bytes, with an HMAC under the signer's key; nil when the signer refuses.
    static func serialize(_ lock: Lock, signer: (Data) -> Data?) -> Data? {
        var body = recordMagic
        body.append(recordVersion)
        append(&body, Int32(lock.tries.n))
        append(&body, lock.tries.until)
        append(&body, Int32(lock.tries.wrongTimes.count))
        for when in lock.tries.wrongTimes {
            append(&body, when)
        }
        let boot = Data((lock.clock.boot ?? "").utf8)
        guard boot.count <= Int(UInt16.max) else {
            return nil
        }
        body.append(lock.clock.boot != nil ? 1 : 0)
        append(&body, UInt16(boot.count))
        body.append(boot)
        append(&body, lock.clock.monoBase)
        append(&body, lock.clock.base)
        append(&body, lock.clock.written)
        guard let mac = signer(body), mac.count == macSize else {
            return nil
        }
        return body + mac
    }

    /**
     The lock read from a record; nil when it is no record or its HMAC does not hold. A record that fails counts as
     n = 5 (section 6): the caller does that with `failedRecord`.
     */
    static func deserialize(_ record: Data, signer: (Data) -> Data?, eraseOn: Bool) -> Lock? {
        guard record.count > recordMagic.count + macSize, record.prefix(recordMagic.count) == recordMagic else {
            return nil
        }
        let body = Data(record.prefix(record.count - macSize))
        guard let mac = signer(body), mac.count == macSize,
              constantTimeEqual(mac, Data(record.suffix(macSize))) else {
            return nil
        }
        var reader = Reader(bytes: [UInt8](body), at: recordMagic.count)
        guard let version = reader.byte(), version == recordVersion,
              let n = reader.int32(), let until = reader.int64(), let count = reader.int32(),
              n >= 0, count >= 0, count <= Int32(keptWrongTimes) else {
            return nil
        }
        var wrongTimes: [Int64] = []
        for _ in 0..<count {
            guard let when = reader.int64() else {
                return nil
            }
            wrongTimes.append(when)
        }
        guard let hasBoot = reader.byte(), let bootLength = reader.uint16(),
              let bootBytes = reader.take(Int(bootLength)), let boot = String(bytes: bootBytes, encoding: .utf8),
              let monoBase = reader.int64(), let base = reader.int64(), let written = reader.int64(),
              reader.atEnd else {
            return nil
        }
        var lock = Lock(eraseOn: eraseOn)
        lock.tries.n = Int(n)
        lock.tries.until = until
        lock.tries.wrongTimes = wrongTimes
        lock.clock.boot = hasBoot != 0 ? boot : nil
        lock.clock.monoBase = monoBase
        lock.clock.base = base
        lock.clock.written = written
        return lock
    }

    /// What stands for a record that failed its HMAC: n = 5, nothing else known.
    static func failedRecord(eraseOn: Bool) -> Lock {
        var lock = Lock(eraseOn: eraseOn)
        lock.tries.n = failedN
        return lock
    }

    /// The copy kept in a second place: n, the end of the wait and the running time written last.
    static func copyBytes(_ lock: Lock) -> Data {
        var out = copyMagic
        append(&out, Int32(lock.tries.n))
        append(&out, lock.tries.until)
        append(&out, lock.clock.written)
        return out
    }

    /**
     The copy taken into the lock read from the record: the larger n and end of the wait, and the smaller running time
     written last. When there was no record to read (none, or one that failed), the copy's running time is taken as it
     is: a failed record knows no time, and counting from 0 against the copy's end of the wait would make a wait as long
     as all the running time before it. False when the copy is no copy.
     */
    static func takeCopy(_ copy: Data, into lock: inout Lock, recordRead: Bool) -> Bool {
        guard copy.count == copyMagic.count + 20, copy.prefix(copyMagic.count) == copyMagic else {
            return false
        }
        var reader = Reader(bytes: [UInt8](copy), at: copyMagic.count)
        guard let n = reader.int32(), let until = reader.int64(), let written = reader.int64(), n >= 0 else {
            return false
        }
        lock.tries.n = max(lock.tries.n, Int(n))
        lock.tries.until = max(lock.tries.until, until)
        lock.clock.written = recordRead ? min(lock.clock.written, written) : written
        return true
    }

    // MARK: - Bytes

    private static func append<T: FixedWidthInteger>(_ data: inout Data, _ value: T) {
        withUnsafeBytes(of: value.bigEndian) { data.append(contentsOf: $0) }
    }

    private static func constantTimeEqual(_ a: Data, _ b: Data) -> Bool {
        guard a.count == b.count else {
            return false
        }
        var difference: UInt8 = 0
        for (x, y) in zip(a, b) {
            difference |= x ^ y
        }
        return difference == 0
    }

    /// Big-endian reads off a byte array; nil past its end.
    private struct Reader {
        let bytes: [UInt8]
        var at: Int

        var atEnd: Bool {
            return at == bytes.count
        }

        mutating func take(_ count: Int) -> [UInt8]? {
            guard count >= 0, at + count <= bytes.count else {
                return nil
            }
            defer { at += count }
            return Array(bytes[at..<(at + count)])
        }

        mutating func byte() -> UInt8? {
            return take(1)?.first
        }

        mutating func uint16() -> UInt16? {
            return take(2).map { $0.reduce(0) { $0 << 8 | UInt16($1) } }
        }

        mutating func int32() -> Int32? {
            return take(4).map { Int32(bitPattern: $0.reduce(0) { $0 << 8 | UInt32($1) }) }
        }

        mutating func int64() -> Int64? {
            return take(8).map { Int64(bitPattern: $0.reduce(0) { $0 << 8 | UInt64($1) }) }
        }
    }
}
