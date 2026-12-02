// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// How long the rows of a conversation take to set up, measure and lay out: a log of 240 different messages (short, long,
/// Arabic, quotes, reactions, tiles). It prints and asserts nothing about time, so it runs only when asked
/// (TEST_RUNNER_KQ_LAYOUT_BENCH=1): the numbers mean something only beside those of another build on the same machine.
final class ChatLogLayoutTimeTests: CellSnapshotTest {
    private static let repeats = 5

    func testTheTimeOfTheRows() throws {
        guard ProcessInfo.processInfo.environment["KQ_LAYOUT_BENCH"] == "1" else {
            throw XCTSkip("measured only when asked")
        }
        let models = ChatLogLayoutTimeTests.models()
        XCTAssertEqual(models.count, 240)
        XCTAssertEqual(Set(models.map { $0.message }).count, 240)

        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = UIViewController()
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        let host = try XCTUnwrap(window.rootViewController?.view)
        host.frame = window.bounds

        // One row after another on one cell, as a reused row of the log.
        let cell = AirEntryTextCell(style: .default, reuseIdentifier: nil)
        host.addSubview(cell)
        var setup = [Double]()
        var layout = [Double]()
        var whole = [Double]()
        for pass in 0...ChatLogLayoutTimeTests.repeats {
            for model in models {
                cell.prepareForReuse()
                let start = CACurrentMediaTime()
                cell.setupWithTheme(theme, model: model)
                let ready = CACurrentMediaTime()
                let size = cell.systemLayoutSizeFitting(CGSize(width: 390, height: 0),
                                                        withHorizontalFittingPriority: .required,
                                                        verticalFittingPriority: .fittingSizeLevel)
                cell.frame = CGRect(x: 0, y: 0, width: 390, height: ceil(size.height))
                cell.setNeedsLayout()
                cell.layoutIfNeeded()
                let end = CACurrentMediaTime()
                // The first pass warms up.
                if pass > 0 {
                    setup.append((ready - start) * 1000)
                    layout.append((end - ready) * 1000)
                    whole.append((end - start) * 1000)
                }
            }
        }
        cell.removeFromSuperview()
        report("row setup", setup)
        report("row measure and layout", layout)
        report("row whole", whole)

        // The log scrolled from one end to the other.
        let table = UITableView(frame: host.bounds, style: .plain)
        table.transform = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: 0, ty: 0)
        table.contentInsetAdjustmentBehavior = .never
        table.separatorStyle = .none
        table.rowHeight = UITableViewAutomaticDimension
        table.estimatedRowHeight = 44
        table.register(AirEntryTextCell.self, forCellReuseIdentifier: AirEntryTextCell.staticReuseIdentifier)
        let log = Log(theme: theme, models: models)
        table.dataSource = log
        host.addSubview(table)
        var steps = [Double]()
        var passes = [Double]()
        for pass in 0...ChatLogLayoutTimeTests.repeats {
            table.reloadData()
            // The table keeps in place the rows it shows while it measures the rows it had estimated, so the log scrolled
            // to its end came back there and the passes after the first measured nothing: back to the start until it
            // stays there.
            var tries = 0
            repeat {
                table.contentOffset = .zero
                table.layoutIfNeeded()
                tries += 1
            } while table.contentOffset.y > 0.5 && tries < 10
            XCTAssertEqual(table.contentOffset.y, 0, accuracy: 0.5, "pass \(pass) starts at the start of the log")
            var total = 0.0
            var count = 0
            while table.contentOffset.y + table.bounds.height < table.contentSize.height, count < 2000 {
                let start = CACurrentMediaTime()
                table.contentOffset.y = min(table.contentOffset.y + 40, table.contentSize.height - table.bounds.height)
                table.layoutIfNeeded()
                let time = (CACurrentMediaTime() - start) * 1000
                total += time
                count += 1
                if pass > 0 {
                    steps.append(time)
                }
            }
            if pass > 0 {
                passes.append(total)
            }
        }
        report("scroll step of 40 points", steps)
        report("scroll of the whole log", passes)
    }

    private func report(_ name: String, _ times: [Double]) {
        let sorted = times.sorted()
        guard let last = sorted.last else {
            return XCTFail("\(name): nothing measured")
        }
        let median = sorted[sorted.count / 2]
        let p95 = sorted[min(sorted.count - 1, Int(Double(sorted.count) * 0.95))]
        let mean = sorted.reduce(0, +) / Double(sorted.count)
        print(String(format: "KQ_LAYOUT_BENCH %@: n %d, median %.3f ms, p95 %.3f ms, mean %.3f ms, max %.3f ms",
                     name as NSString, sorted.count, median, p95, mean, last))
    }

    private static func models() -> [AirEntryTextCellModel] {
        let english = "We will meet at the old gate of the city by the fountain as before and then walk to the market together "
        let arabic = "السلام عليكم ورحمة الله وبركاته هل ما زلنا على موعد الليلة عند البوابة القديمة للمدينة "
        return (0..<240).map { index in
            let model = AirEntryTextCellModel()
            model.timeText = String(format: "%d:%02d", 8 + index / 60, index % 60)
            model.isOutgoing = index % 3 == 0
            model.status = model.isOutgoing ? (index % 2 == 0 ? .seen : .delivered) : .none
            switch index % 8 {
                case 0:
                    model.message = "Done \(index)"
                case 1:
                    model.message = String(repeating: english, count: 1 + index % 4) + "\(index)"
                case 2:
                    model.message = String(repeating: arabic, count: 1 + index % 3) + "\(index)"
                case 3:
                    model.message = "Salam\nسلام \(index)\nSee https://khandaq.org/\(index) and call +90 555 000 00 \(10 + index % 80)"
                case 4:
                    model.message = "Yes, after maghrib \(index)"
                    var meta = MessageReplyHelper.ReplyMeta()
                    meta.senderName = "Amina"
                    meta.previewText = "Are we still on for Thursday \(index)?"
                    model.replyMeta = meta
                case 5:
                    model.message = "The tickets are booked \(index)"
                    model.reactionChips = [AirReactionChip(emoji: "❤️", count: 2, own: true), AirReactionChip(emoji: "👍", count: 1, own: false)]
                case 6:
                    model.message = english + "\(index)"
                    model.edited = true
                    model.searchHighlight = "gate"
                default:
                    model.message = "👍 \(index)"
            }
            if !model.isOutgoing {
                model.authorTile = AirAuthorTile(style: .person(initials: "A", tone: 2), shows: index % 2 == 0, onTap: nil)
                if index % 5 == 0 {
                    model.authorText = "Amina"
                    model.authorColor = AirTone.color(at: 2)
                }
            }
            return model
        }
    }

    private final class Log: NSObject, UITableViewDataSource {
        let theme: Theme
        let models: [AirEntryTextCellModel]

        init(theme: Theme, models: [AirEntryTextCellModel]) {
            self.theme = theme
            self.models = models
        }

        func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
            return models.count
        }

        func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
            let cell = tableView.dequeueReusableCell(withIdentifier: AirEntryTextCell.staticReuseIdentifier, for: indexPath) as! AirEntryTextCell
            cell.setupWithTheme(theme, model: models[indexPath.row])
            cell.transform = tableView.transform
            return cell
        }
    }
}
