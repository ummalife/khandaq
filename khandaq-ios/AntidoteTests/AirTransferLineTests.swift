// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md sections 6 and 7): the speed and the time left of a file under way, its
/// words, and when its entry is drawn, as Android (TransferRates, EntryRefresh) and the desktop have them.
final class AirTransferLineTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testTheSpeedAndTheTimeLeftOfAPass() {
        var pass = LargeFileRules.TransferPass()
        let size: Int64 = 100_000_000
        XCTAssertEqual(pass.moving(nowMs: 0, done: 0, size: size), LargeFileRules.TransferPass.Figures())
        // A speed from the first second; a time left from the third.
        let first = pass.moving(nowMs: 1000, done: 1_000_000, size: size)
        XCTAssertEqual(first.bytesPerSecond, 1_000_000, accuracy: 0.5)
        XCTAssertNil(first.etaSeconds)
        XCTAssertNil(pass.moving(nowMs: 2000, done: 2_000_000, size: size).etaSeconds)
        XCTAssertEqual(pass.moving(nowMs: 3000, done: 3_000_000, size: size).etaSeconds, 97)
        // Looks within a second change nothing.
        XCTAssertEqual(pass.moving(nowMs: 3500, done: 3_000_000, size: size).bytesPerSecond, 1_000_000, accuracy: 0.5)
        // Two seconds with nothing: two samples of 0.
        let still = pass.moving(nowMs: 5000, done: 3_000_000, size: size)
        XCTAssertEqual(still.bytesPerSecond, 490_000, accuracy: 0.5)
        XCTAssertEqual(still.etaSeconds, 198)
        // Under 1 kB/s there is no time left; the speed is still said.
        let slow = pass.moving(nowMs: 23_000, done: 3_000_000, size: size)
        XCTAssertLessThan(slow.bytesPerSecond, 1000)
        XCTAssertGreaterThan(slow.bytesPerSecond, 0)
        XCTAssertNil(slow.etaSeconds)
        // A fall of its bytes starts a new pass, as a resume does.
        XCTAssertEqual(pass.moving(nowMs: 24_000, done: 1_000_000, size: size), LargeFileRules.TransferPass.Figures())
        XCTAssertNil(pass.moving(nowMs: 25_000, done: 2_000_000, size: size).etaSeconds, "1 s into the new pass")
        pass.stopped()
        XCTAssertEqual(pass.moving(nowMs: 26_000, done: 3_000_000, size: size), LargeFileRules.TransferPass.Figures())
    }

    func testWhenTheEntryIsDrawn() {
        var redraw = LargeFileRules.EntryRedraw()
        XCTAssertTrue(redraw.bytesCame(nowMs: 0))
        redraw.drawn(nowMs: 0, moving: true)
        // By its bytes, at most twice a second.
        XCTAssertFalse(redraw.bytesCame(nowMs: 499))
        XCTAssertTrue(redraw.bytesCame(nowMs: 500))
        // Its clock runs only on screen: back on screen and moving, it is drawn at once.
        XCTAssertFalse(redraw.ticks)
        XCTAssertFalse(redraw.tick(nowMs: 5000))
        XCTAssertTrue(redraw.onScreen(true))
        XCTAssertFalse(redraw.onScreen(true), "already on screen")
        XCTAssertTrue(redraw.ticks)
        XCTAssertFalse(redraw.tick(nowMs: 999))
        XCTAssertTrue(redraw.tick(nowMs: 1000))
        XCTAssertFalse(redraw.onScreen(false))
        XCTAssertFalse(redraw.ticks)
        XCTAssertFalse(redraw.tick(nowMs: 5000), "nothing runs off screen")
        // A file that stopped is not drawn again by the clock, on screen or not.
        redraw.drawn(nowMs: 6000, moving: false)
        XCTAssertFalse(redraw.onScreen(true))
        XCTAssertFalse(redraw.ticks)
    }

    func testTheWordsOfATimeLeft() {
        let cases: [(String, [Int64: String])] = [
            ("en", [45: "less than a minute", 90: "2 min", 5400: "1 h 30 min", 86_400: "more than a day"]),
            ("ru", [45: "меньше минуты", 90: "2 мин", 5400: "1 ч 30 мин", 86_400: "больше суток"]),
            ("ar", [45: "أقل من دقيقة", 90: "٢ دقيقتان", 150: "٣ دقائق", 660: "١١ دقيقة",
                    5400: "١ ساعة و٣٠ دقيقة", 7200: "٢ ساعتان و٠ دقيقة", 86_400: "أكثر من يوم"]),
            ("zh", [45: "不到一分钟", 90: "2 分钟", 5400: "1 小时 30 分钟", 86_400: "超过一天"]),
        ]
        for (language, words) in cases {
            AppLanguage.set(language)
            for (seconds, expected) in words {
                XCTAssertEqual(AirFileEntryText.etaText(seconds), expected, "\(language), \(seconds) s")
            }
        }
    }

    /// A size as the entry writes it: the decimal mark is that of the phone's region.
    private func size(_ bytes: Int64) -> String {
        return AirByteSize.text(bytes)
    }

    func testTheLineSaysWhatMovedItsSpeedAndItsTimeLeft() {
        var figures = LargeFileRules.TransferPass.Figures(bytesPerSecond: 3_400_000, etaSeconds: 300)
        XCTAssertEqual(AirFileEntryText.movingText(bytesTotal: 2_100_000_000, done: 1_200_000_000, figures: figures),
                       "\(size(1_200_000_000)) of \(size(2_100_000_000)), \(size(3_400_000))/s, 5 min left")
        // Before it has a time left, what is left.
        figures.etaSeconds = nil
        XCTAssertEqual(AirFileEntryText.movingText(bytesTotal: 2_100_000_000, done: 1_200_000_000, figures: figures),
                       "\(size(900_000_000)) left")
        XCTAssertNil(AirFileEntryText.movingText(bytesTotal: 0, done: 0, figures: figures))
        AppLanguage.set("ru")
        figures.etaSeconds = 300
        XCTAssertEqual(AirFileEntryText.movingText(bytesTotal: 2_100_000_000, done: 1_200_000_000, figures: figures),
                       "1,2 ГБ из 2,1 ГБ, 3,4 МБ/с, осталось 5 мин")
    }

    /// KHANDAQ (MED-16, docs/LARGE-FILES.md section 5, vectors keepOpen): under a file of ours, to a person or a group,
    /// "Keep Khandaq open until the file is sent" while it moves and more than 5 minutes are left; never under one of
    /// theirs, nor at 5 minutes, nor before it has a time left; in the four languages.
    func testAFileOfOursSaysKeepKhandaqOpenWhileMoreThanFiveMinutesAreLeft() {
        func text(_ eta: Int64?, outgoing: Bool = true) -> String? {
            let figures = LargeFileRules.TransferPass.Figures(bytesPerSecond: 3_400_000, etaSeconds: eta)
            return AirFileEntryText.movingText(bytesTotal: 2_100_000_000, done: 1_200_000_000, figures: figures,
                                               outgoing: outgoing)
        }
        let moving = "\(size(1_200_000_000)) of \(size(2_100_000_000)), \(size(3_400_000))/s"
        XCTAssertEqual(text(301), "\(moving), 5 min left\nKeep Khandaq open until the file is sent")
        XCTAssertEqual(text(301, outgoing: false), "\(moving), 5 min left", "a file of theirs")
        XCTAssertEqual(text(300), "\(moving), 5 min left")
        XCTAssertEqual(text(nil), "\(size(900_000_000)) left")
        let words = [("ru", "Не закрывайте Khandaq, пока файл не отправится"),
                     ("ar", "أبقِ Khandaq مفتوحًا حتى يُرسَل الملف"),
                     ("zh", "请保持 Khandaq 打开，直到文件发送完成")]
        for (language, expected) in words {
            AppLanguage.set(language)
            XCTAssertEqual(text(3600)?.components(separatedBy: "\n").last, expected, language)
        }
    }

    /// KHANDAQ (MED-16): the line of a file of ours says it while more than 5 minutes are left and goes once 5 minutes
    /// or less are; the row tells its cell when the note has another count of lines, so the table measures it again.
    func testTheLineOfAFileOfOursSaysKeepKhandaqOpenUntilFiveMinutesAreLeft() {
        var now: Int64 = 0
        let line = AirTransferLine(nowMs: { now }, startClock: { _ in AirTransferLine.Clock(stop: {}) })
        line.outgoing = true
        let row = AirFileRowView()
        var grew: [Bool] = []
        line.draw = { share, note in
            grew.append(row.updateProgress(share, note: note))
        }
        let total: Int64 = 2_100_000_000
        func moved(_ bytes: Int64) {
            line.bytes(share: Float(Double(bytes) / Double(total)), total: total)
        }
        let keepOpen = "Keep Khandaq open until the file is sent"

        moved(0)
        XCTAssertEqual(line.note, "\(size(2_100_000_000)) left")
        for second in 1 ... 3 {
            now = Int64(second) * 1000
            moved(Int64(second) * 3_400_000)
        }
        XCTAssertEqual(line.note?.components(separatedBy: "\n").last, keepOpen, "10 min left")
        // 5 minutes or less left: it goes.
        now = 4000
        moved(total - 3_400_000 * 299)
        XCTAssertEqual(line.note?.contains(keepOpen), false, line.note ?? "")
        XCTAssertEqual(grew, [false, false, false, true, true], "it came under the file, then went")

        let theirs = AirTransferLine(nowMs: { now }, startClock: { _ in AirTransferLine.Clock(stop: {}) })
        for second in 0 ... 3 {
            now = Int64(second) * 1000
            theirs.bytes(share: Float(Double(Int64(second) * 3_400_000) / Double(total)), total: total)
        }
        XCTAssertEqual(theirs.note?.contains(keepOpen), false, "a file of theirs")
    }

    /// The line of a file under way with a clock of the test: drawn by its bytes at most twice a second, once a second by
    /// its clock while it is on screen and none come, and never off screen.
    func testTheLineIsDrawnTwiceASecondAndTicksOnlyOnScreen() {
        var now: Int64 = 0
        var fires: [() -> Void] = []
        var running = 0
        let line = AirTransferLine(nowMs: { now }, startClock: { fire in
            fires.append(fire)
            running += 1
            return AirTransferLine.Clock(stop: { running -= 1 })
        })
        var drawn: [String] = []
        line.draw = { _, note in
            drawn.append(note ?? "")
        }
        let total: Int64 = 2_100_000_000
        func moved(_ bytes: Int64) {
            line.bytes(share: Float(Double(bytes) / Double(total)), total: total)
        }

        moved(0)
        XCTAssertEqual(drawn, ["\(size(2_100_000_000)) left"])
        XCTAssertEqual(running, 0, "off screen: no clock")
        now = 200
        moved(680_000)
        XCTAssertEqual(drawn.count, 1, "not twice in half a second")
        line.shown(true)
        XCTAssertEqual(drawn.count, 2, "back on screen: drawn at once")
        XCTAssertEqual(running, 1)
        for second in 1 ... 4 {
            now = Int64(second) * 1000
            moved(Int64(second) * 3_400_000)
        }
        XCTAssertEqual(drawn.count, 6)
        XCTAssertEqual(drawn.last, "\(size(13_600_000)) of \(size(2_100_000_000)), \(size(3_400_000))/s, 10 min left")
        XCTAssertEqual(line.note, drawn.last)

        // No bytes for a second: its clock draws it, the speed falling.
        now = 4999
        fires.last?()
        XCTAssertEqual(drawn.count, 6, "less than a second")
        now = 5000
        fires.last?()
        XCTAssertEqual(drawn.count, 7)
        XCTAssertEqual(drawn.last, "\(size(13_600_000)) of \(size(2_100_000_000)), \(size(2_380_000))/s, 15 min left")

        // Off screen its clock stops, and bytes draw nothing it does not see.
        line.shown(false)
        XCTAssertEqual(running, 0)
        XCTAssertEqual(fires.count, 1, "one clock was started")
        line.shown(true)
        XCTAssertEqual(drawn.count, 8)
        XCTAssertEqual(running, 1)
        line.stopped()
        XCTAssertEqual(running, 0, "it stopped: no clock")
        line.shown(false)
        line.shown(true)
        XCTAssertEqual(running, 0)
    }

    /// The entry of a file under way runs the clock of its line only while the table shows it in a window, and lets its
    /// line go once the file moves no more.
    func testAnEntryRunsItsClockOnlyWhileTheTableShowsIt() throws {
        guard let scene = UIApplication.shared.connectedScenes.first(where: { $0 is UIWindowScene }) as? UIWindowScene else {
            throw XCTSkip("the test host has no window scene")
        }
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let theme = try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
        let id = "transfer-line-\(UUID().uuidString)"
        defer {
            AirTransferLines.stopped(id)
        }
        let model = ChatIncomingFileCellModel()
        model.state = .loading
        model.fileName = "lecture.mp4"
        model.fileSizeBytes = 2_100_000_000
        model.fileSize = AirByteSize.text(model.fileSizeBytes)
        model.transferId = id
        let cell = ChatIncomingFileCell()
        cell.setupWithTheme(theme, model: model)
        let line = AirTransferLines.line(for: id)
        cell.updateProgress(0.1)
        XCTAssertEqual(line.note, "\(size(1_889_999_997)) left")
        XCTAssertFalse(line.ticks, "shown nowhere")

        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 320, height: 800)
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        window.addSubview(cell)
        XCTAssertFalse(line.ticks, "in a window the table does not show")
        cell.displayChanged(true)
        XCTAssertTrue(line.ticks)
        cell.displayChanged(false)
        XCTAssertFalse(line.ticks)
        cell.displayChanged(true)
        cell.removeFromSuperview()
        XCTAssertFalse(line.ticks, "out of the window")
        window.addSubview(cell)
        XCTAssertTrue(line.ticks)

        // Done: its line goes, with its clock.
        model.state = .done
        cell.setupWithTheme(theme, model: model)
        XCTAssertFalse(line.ticks)
        XCTAssertFalse(AirTransferLines.line(for: id) === line, "a new pass for its next bytes")
    }
}
