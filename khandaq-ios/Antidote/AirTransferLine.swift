// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 6): the line of one file under way in its entry: what moved,
/// its speed and its time left ("1.2 GB of 2.1 GB, 3.4 MB/s, 5 min left"), or what is left before it has a time left,
/// drawn as the section says (LargeFileRules.EntryRedraw): by its bytes at most twice a second, and while none come once
/// a second while its entry is on screen, so its speed falls and its time left goes; one back on screen is drawn at once,
/// and nothing runs for one off screen. One line a file, kept across the cells that show it (AirTransferLines), as
/// Android's EntryRefresh and the desktop's entry. Main thread.
final class AirTransferLine {
    /// What the entry on screen draws: the share moved and the words of the line.
    typealias Draw = (_ share: Float, _ note: String?) -> Void

    /// A clock of a second that runs until it is cancelled.
    final class Clock {
        private let stop: () -> Void

        init(stop: @escaping () -> Void) {
            self.stop = stop
        }

        func cancel() {
            stop()
        }
    }

    /// The steady clock of the app, in milliseconds.
    static func uptimeMs() -> Int64 {
        return Int64(ProcessInfo.processInfo.systemUptime * 1000)
    }

    /// A clock of a second on the main run loop, in the common modes, so it runs while the person scrolls.
    static func everySecond(_ fire: @escaping () -> Void) -> Clock {
        let timer = Timer(timeInterval: 1, repeats: true) { _ in
            fire()
        }
        RunLoop.main.add(timer, forMode: .commonModes)
        return Clock(stop: { timer.invalidate() })
    }

    private let nowMs: () -> Int64
    private let startClock: (@escaping () -> Void) -> Clock
    private var pass = LargeFileRules.TransferPass()
    private var redraw = LargeFileRules.EntryRedraw()
    private var clock: Clock?
    private var share: Float = 0
    private var total: Int64 = 0
    private var onScreen = false

    /// The words of the line as it was last drawn, or would have been; nil before its first bytes.
    private(set) var note: String?
    /// The entry on screen that shows the file; nil while none does.
    var draw: Draw?
    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a file of ours, whose line says "Keep Khandaq open until the
    /// file is sent" while its time left is over 5 minutes.
    var outgoing = false

    init(nowMs: @escaping () -> Int64 = AirTransferLine.uptimeMs,
         startClock: @escaping (@escaping () -> Void) -> Clock = AirTransferLine.everySecond) {
        self.nowMs = nowMs
        self.startClock = startClock
    }

    deinit {
        clock?.cancel()
    }

    /// Whether its clock of a second runs.
    var ticks: Bool {
        return clock != nil
    }

    /// Its transfer says `share` of `total` bytes moved.
    func bytes(share: Float, total: Int64) {
        self.share = max(0, min(1, share.isFinite ? share : 0))
        self.total = total
        let now = nowMs()
        let draws = redraw.bytesCame(nowMs: now)
        figure(at: now)
        if draws {
            drawNow(at: now)
        }
    }

    /// Its entry came on screen, or went off it.
    func shown(_ shown: Bool) {
        guard shown != onScreen else {
            return
        }
        onScreen = shown
        if redraw.onScreen(shown) {
            let now = nowMs()
            figure(at: now)
            drawNow(at: now)
        }
        else {
            runClock()
        }
    }

    /// It stopped: its clock goes, and its next bytes start a new pass.
    func stopped() {
        pass.stopped()
        redraw.drawn(nowMs: nowMs(), moving: false)
        runClock()
    }

    private func tick() {
        let now = nowMs()
        guard redraw.tick(nowMs: now) else {
            return
        }
        figure(at: now)
        drawNow(at: now)
    }

    private func figure(at now: Int64) {
        let done = Int64((Double(total) * Double(share)).rounded(.down))
        let figures = pass.moving(nowMs: now, done: done, size: total)
        note = AirFileEntryText.movingText(bytesTotal: total, done: done, figures: figures, outgoing: outgoing)
    }

    private func drawNow(at now: Int64) {
        draw?(share, note)
        redraw.drawn(nowMs: now, moving: true)
        runClock()
    }

    /// Its clock runs while its file moves and its entry is on screen, and only then.
    private func runClock() {
        if redraw.ticks {
            if clock == nil {
                clock = startClock { [weak self] in
                    self?.tick()
                }
            }
        }
        else {
            clock?.cancel()
            clock = nil
        }
    }
}

/// KHANDAQ (task 14, part 2): the lines of the files under way, by the id of their message, kept while they move. Main
/// thread.
enum AirTransferLines {
    private static var lines: [String: AirTransferLine] = [:]

    static func line(for id: String) -> AirTransferLine {
        if let line = lines[id] {
            return line
        }
        let line = AirTransferLine()
        lines[id] = line
        return line
    }

    /// The file of `id` moves no more: its line goes.
    static func stopped(_ id: String) {
        lines.removeValue(forKey: id)?.stopped()
    }

    /// KHANDAQ (task 18, I9): another space opens: every line of the closed one goes, its clock stopped.
    static func forgetAll() {
        let gone = lines
        lines = [:]
        gone.values.forEach { $0.stopped() }
    }
}
