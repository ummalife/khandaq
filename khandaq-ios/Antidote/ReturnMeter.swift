// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (iOS return to the network, docs/NETWORK.md rule 66): what toxcore did after a return to the screen, in
/// milliseconds after it (OCTToxReturnTimes); nil: not since the return.
struct ReturnWatchTimes: Equatable {
    var offlineMs: Int?
    var onlineMs: Int?
    var friendDropMs: Int?
    var friendUpMs: Int?
    var friendPacketMs: Int?
    var udpReadErrors = 0
    /// The errno of the first error; 0: none.
    var udpReadErrno = 0
}

/// What ReturnMeter asks of toxcore's watch: OCTToxReturnWatch, a fake in tests.
protocol ReturnWatching: AnyObject {
    func mark(selfStatus: OCTToxConnectionStatus)
    func times() -> ReturnWatchTimes
}

/// The process's watch in objcTox, which OCTTox tells of toxcore's events.
final class ToxReturnWatch: ReturnWatching {
    func mark(selfStatus: OCTToxConnectionStatus) {
        OCTToxReturnWatch.shared.mark(selfStatus: selfStatus)
    }

    func times() -> ReturnWatchTimes {
        let times = OCTToxReturnWatch.shared.times()
        func ms(_ value: Int64) -> Int? {
            return value >= 0 ? Int(value) : nil
        }
        return ReturnWatchTimes(offlineMs: ms(times.offlineMs),
                                onlineMs: ms(times.onlineMs),
                                friendDropMs: ms(times.friendDropMs),
                                friendUpMs: ms(times.friendUpMs),
                                friendPacketMs: ms(times.friendPacketMs),
                                udpReadErrors: Int(times.udpReadErrors),
                                udpReadErrno: Int(times.udpReadErrno))
    }
}

/// One return of the app to the screen: times, flags and counts, no key, name or address.
struct ReturnRecord: Codable, Equatable {
    /// When the app came back; the report says how long ago.
    var returnedAt: Date
    /// The first time in front for this process: iOS had ended it in the background, or started it there.
    var cold: Bool
    /// Seconds since the app left the screen; nil when not known.
    var awaySeconds: TimeInterval?
    /// Seconds of those the device slept; nil when not known.
    var sleptSeconds: TimeInterval?
    /// toxcore's status of our node as the app came back: "udp", "tcp" or "none".
    var status: String
    var offlineMs: Int?
    var onlineMs: Int?
    var friendDropMs: Int?
    var friendUpMs: Int?
    var friendPacketMs: Int?
    var udpReadErrors = 0
    var udpReadErrno = 0
    /// Seconds the return was watched: until the app left again, ReturnMeter.watchSeconds at most.
    var watchedSeconds: TimeInterval = 0
}

/**
 KHANDAQ (iOS return to the network, docs/NETWORK.md rule 66): each return of the app to the screen, for "Copy
 diagnostics": how long the app was away and the device slept, whether iOS kept the process, toxcore's status of our
 node at the return, then when toxcore said it was offline and online again, dropped and brought up the link of a friend
 and had the first packet of one, and how often it failed to read its UDP socket, for 3 minutes or until the app leaves
 again. The last 20 returns are kept on the device. On the main queue.
 */
final class ReturnMeter {
    static let shared = ReturnMeter()

    /// How long a return is watched at most.
    static let watchSeconds: TimeInterval = 180
    /// How many returns are kept.
    static let kept = 20
    /// The gap between the wall clock and the clock that counts the sleep beyond which the app left the screen before
    /// the device last started: the clocks of the device then say nothing of the time away.
    static let restartGapSeconds: TimeInterval = 120

    private static let recordsKey = "khandaq.returns.records"
    private static let leaveKey = "khandaq.returns.leave"

    /// When the app last left the screen, on each clock.
    private struct Leave: Codable {
        var wall: Date
        var sleepCounting: TimeInterval
        var uptime: TimeInterval
    }

    private let watch: ReturnWatching
    private let defaults: UserDefaults
    private let wall: () -> Date
    private let sleepCounting: () -> TimeInterval
    private let uptime: () -> TimeInterval
    private let schedule: (TimeInterval, @escaping () -> Void) -> Void

    private var cameToFrontBefore = false
    /// The return watched now, and when it came on the clock that counts the sleep.
    private var open: ReturnRecord?
    private var openAt: TimeInterval = 0
    private var openNumber = 0

    /// `sleepCounting`: seconds on a clock that goes on while the device sleeps; `uptime`: on one that stops.
    init(watch: ReturnWatching = ToxReturnWatch(),
         defaults: UserDefaults = .standard,
         wall: @escaping () -> Date = { Date() },
         sleepCounting: @escaping () -> TimeInterval = RestrictedNetworkMode.monotonicClock,
         uptime: @escaping () -> TimeInterval = { ProcessInfo.processInfo.systemUptime },
         schedule: @escaping (TimeInterval, @escaping () -> Void) -> Void = { delay, block in
             DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: block)
         }) {
        self.watch = watch
        self.defaults = defaults
        self.wall = wall
        self.sleepCounting = sleepCounting
        self.uptime = uptime
        self.schedule = schedule
    }

    /// The app comes to the screen, the first time of a run too; `status` is toxcore's status of our node now.
    func cameToFront(status: OCTToxConnectionStatus) {
        finishOpen()

        watch.mark(selfStatus: status)
        let now = Leave(wall: wall(), sleepCounting: sleepCounting(), uptime: uptime())
        var record = ReturnRecord(returnedAt: now.wall,
                                  cold: !cameToFrontBefore,
                                  status: NetworkDiagnosticsReport.connectionName(status))
        cameToFrontBefore = true

        // The leave is taken once: a run that ended in front left none, and its next start knows no time away.
        if let leave = loadLeave() {
            defaults.removeObject(forKey: Self.leaveKey)
            let away = now.sleepCounting - leave.sleepCounting
            let awake = now.uptime - leave.uptime
            let wallAway = now.wall.timeIntervalSince(leave.wall)
            if away >= 0, awake >= 0, abs(wallAway - away) < Self.restartGapSeconds {
                record.awaySeconds = away
                record.sleptSeconds = max(0, away - awake)
            } else if wallAway >= 0 {
                record.awaySeconds = wallAway
            }
        }

        open = record
        openAt = now.sleepCounting
        openNumber += 1
        let number = openNumber
        schedule(Self.watchSeconds) { [weak self] in
            guard let self = self, self.openNumber == number else {
                return
            }
            self.finishOpen()
        }
    }

    /// The app leaves the screen.
    func wentToBackground() {
        finishOpen()
        saveLeave(Leave(wall: wall(), sleepCounting: sleepCounting(), uptime: uptime()))
    }

    /// The returns kept, the oldest first, then the one watched now as far as it got.
    func records() -> [ReturnRecord] {
        var records = loadRecords()
        if let open = open {
            records.append(watched(open))
        }
        return records
    }

    // MARK: - Private

    private func finishOpen() {
        guard let record = open else {
            return
        }
        open = nil
        var records = loadRecords()
        records.append(watched(record))
        saveRecords(Array(records.suffix(Self.kept)))
    }

    /// `record` with what toxcore did since its return.
    private func watched(_ record: ReturnRecord) -> ReturnRecord {
        var record = record
        let times = watch.times()
        record.offlineMs = times.offlineMs
        record.onlineMs = times.onlineMs
        record.friendDropMs = times.friendDropMs
        record.friendUpMs = times.friendUpMs
        record.friendPacketMs = times.friendPacketMs
        record.udpReadErrors = times.udpReadErrors
        record.udpReadErrno = times.udpReadErrno
        record.watchedSeconds = min(Self.watchSeconds, max(0, sleepCounting() - openAt))
        return record
    }

    private func loadRecords() -> [ReturnRecord] {
        guard let data = defaults.data(forKey: Self.recordsKey),
              let records = try? JSONDecoder().decode([ReturnRecord].self, from: data) else {
            return []
        }
        return records
    }

    private func saveRecords(_ records: [ReturnRecord]) {
        if let data = try? JSONEncoder().encode(records) {
            defaults.set(data, forKey: Self.recordsKey)
        }
    }

    private func loadLeave() -> Leave? {
        guard let data = defaults.data(forKey: Self.leaveKey) else {
            return nil
        }
        return try? JSONDecoder().decode(Leave.self, from: data)
    }

    private func saveLeave(_ leave: Leave) {
        if let data = try? JSONEncoder().encode(leave) {
            defaults.set(data, forKey: Self.leaveKey)
        }
    }
}
