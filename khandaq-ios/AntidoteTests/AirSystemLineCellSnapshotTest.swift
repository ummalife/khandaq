// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
@testable import Antidote

/// KHANDAQ (owner, 30.11.2026, system rows): the system lines of a group's log among its bubbles, as the log stacks them
/// at the width of a phone, in the light ("light") and in the dark ("dark"): centred words in the caption type on a service
/// plate (owner, 01.12.2026, bubbles), a member's name in their tone a step bolder, two lines at most with a long name cut
/// inside itself; lines in a row stand close, and as far from a bubble as two runs do.
class AirSystemLineCellSnapshotTest: CellSnapshotTest {
    private enum Row {
        case entry(String, author: String?, key: String)
        case line(AirSystemLine)
    }

    private let usama = String(repeating: "A1", count: 32)
    private let tester = String(repeating: "B2", count: 32)
    private let uncle = String(repeating: "C3", count: 32)
    private let amina = String(repeating: "D4", count: 32)
    private let you = String(repeating: "5E", count: 32)

    func testALineBetweenTwoEntries() {
        attempt {
            try verifyLog([
                .entry("Salam! Who is coming tonight?", author: "Amina", key: amina),
                .line(try line("en", "group_system_peer_joined", [("Usama", usama)])),
                .entry("Wa alaikum salam, I am here.", author: "Usama", key: usama),
            ])
        }
    }

    /// The owner's screenshot: three joins in a row, which stood an empty screen apart.
    func testThreeLinesInARow() {
        attempt {
            try verifyLog([
                .entry("Ассаляму алейкум!", author: "Amina", key: amina),
                .line(try line("ru", "group_system_peer_joined", [("Усама", usama)])),
                .line(try line("ru", "group_system_peer_joined", [("Tester", tester)])),
                .line(try line("ru", "group_system_peer_joined", [("Дядька", uncle)])),
                .entry("Добро пожаловать.", author: "Amina", key: amina),
            ])
        }
    }

    /// A line of two names, each in its member's tone.
    func testALineOfTwoNames() {
        attempt {
            let members = [AirSystemLine.Member(name: "Amina", key: amina), AirSystemLine.Member(name: "Usama", key: usama)]
            let added = try XCTUnwrap(AirSystemLine.make(template: "%1$@ added %2$@ to the group", members: members))
            try verifyLog([
                .entry("I will add him.", author: "Amina", key: amina),
                .line(added),
                .entry("Thank you!", author: "Usama", key: usama),
            ])
        }
    }

    /// A name too long for two lines is cut inside itself; the end of the line stays. A name is 64 code points at most
    /// (NAMES.md §3), so this one is in capitals, the widest letters of a name that long.
    func testALongNameIsCutInsideItself() {
        attempt {
            let long = "ABDURRAHMAN IBN ABDULLAH AL HARITHI OF THE OLD CITY LIBRARY HALL"
            try verifyLog([
                .entry("Who is that?", author: "Amina", key: amina),
                .line(try line("en", "group_system_peer_joined", [(long, usama)])),
                .line(try line("en", "group_system_peer_left", [("Tester", tester)])),
            ])
        }
    }

    /// Arabic lines read from the right with a Latin name in them and an Arabic name in the middle of its line.
    func testArabicLines() {
        attempt {
            try verifyLog([
                .entry("السلام عليكم", author: "أمينة", key: amina),
                .line(try line("ar", "group_system_peer_joined", [("Usama", usama)])),
                .line(try line("ar", "group_system_peer_kicked", [("عمّي", uncle)])),
                .entry("وعليكم السلام", author: "أمينة", key: amina),
            ])
        }
    }

    /// An older row, which kept no key, is words as before, in the service ink; your own name is in the tone of "You";
    /// a line that names nobody is as it was.
    func testAnOlderRowYourNameAndALineOfNobody() {
        attempt {
            try verifyLog([
                .line(AirSystemLine.plain("Group created")),
                .line(AirSystemLine.plain("Bilal joined the group")),
                .line(try line("en", "group_system_peer_renamed", [("AZ iOS", you)])),
                .entry("Nice name.", author: "Amina", key: amina),
            ])
        }
    }

    /// Markup, Khandaq's markup, a line break and a right-to-left override in names: each name is shown cleaned (NAMES.md
    /// §5), each line is one line of words, the words after each name in their order; an older row that kept such a name
    /// in its words is one line too.
    func testMarkupAndAnOverrideInANameAreWords() {
        attempt {
            try verifyLog([
                .line(try line("en", "group_system_peer_joined", [("<b>Usama</b>", usama)])),
                .line(try line("en", "group_system_peer_joined", [("<script>alert(1)</script>", tester)])),
                .line(try line("en", "group_system_peer_left", [("Amina\u{202E}txt.exe", amina)])),
                .line(try line("en", "group_system_peer_joined", [("[KQ|1|AAAA|0|Admin]\n<b>B</b>\u{202E}x", uncle)])),
                .line(AirSystemLine.plain("Bilal\n\u{202E}joined the group")),
            ])
        }
    }

    // MARK: - The log

    /// Runs `body` and fails the test on an error it throws. The tests throw nothing themselves: the selector of a test
    /// that throws ends in "AndReturnError:", and its colon went into the names of the pictures, which a checkout on
    /// Windows cannot write.
    private func attempt(file: StaticString = #filePath, line: UInt = #line, _ body: () throws -> Void) {
        do {
            try body()
        }
        catch {
            XCTFail("\(error)", file: file, line: line)
        }
    }

    private func line(_ language: String, _ format: String, _ names: [(String, String)]) throws -> AirSystemLine {
        let path = try XCTUnwrap(Bundle.main.path(forResource: language, ofType: "lproj"))
        let bundle = try XCTUnwrap(Bundle(path: path))
        let entries = names.map { ["name": $0.0, "key": $0.1] }
        let data = try JSONSerialization.data(withJSONObject: ["v": 1, "format": format, "names": entries], options: [.sortedKeys])
        let made = AirSystemLine.make(text: "", payload: String(data: data, encoding: .utf8), bundle: bundle)
        XCTAssertEqual(made.names.count, names.count, "\(format) in \(language)")
        return made
    }

    private func verifyLog(_ rows: [Row], file: StaticString = #filePath, line: UInt = #line) throws {
        for dark in [false, true] {
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 900))
            window.overrideUserInterfaceStyle = dark ? .dark : .light
            let ground = UIView()
            ground.backgroundColor = KQColor.bg
            window.addSubview(ground)
            window.isHidden = false
            defer {
                window.isHidden = true
            }
            let path = try XCTUnwrap(Bundle.main.path(forResource: dark ? "dark-theme" : "default-theme", ofType: "yaml"))
            let rowTheme = try Theme(yamlString: try String(contentsOfFile: path, encoding: .utf8))

            var top: CGFloat = 0
            for (index, row) in rows.enumerated() {
                let cell = make(row, theme: rowTheme, above: index > 0 ? rows[index - 1] : nil, below: index + 1 < rows.count ? rows[index + 1] : nil)
                ground.addSubview(cell)
                layoutAsTheLogDoes(cell)
                cell.frame.origin.y = top
                top += cell.frame.height
            }
            ground.frame = CGRect(x: 0, y: 0, width: 320, height: top)
            ground.layoutIfNeeded()
            display(ground)
            FBSnapshotVerifyView(ground, identifier: dark ? "dark" : "light", file: file, line: line)
        }
    }

    private func make(_ row: Row, theme: Theme, above: Row?, below: Row?) -> UITableViewCell {
        switch row {
            case .entry(let text, let author, let key):
                let model = AirEntryTextCellModel()
                model.message = text
                model.timeText = "9:41"
                model.status = .none
                model.isOutgoing = false
                if let author = author {
                    let tone = AirTone.index(for: key)
                    model.authorText = author
                    model.authorColor = AirTone.color(at: tone)
                    model.authorTile = AirAuthorTile(style: .person(initials: AirInitials.from(author), tone: tone), shows: true, onTap: nil)
                }
                let cell = AirEntryTextCell()
                cell.setupWithTheme(theme, model: model)
                return cell
            case .line(let line):
                let cell = AirSystemLineCell(style: .default, reuseIdentifier: nil)
                cell.show(line,
                          selfKey: you,
                          insets: AirSystemLineMetrics.insets(systemAbove: isLine(above), systemBelow: isLine(below)),
                          onOpen: { _, _, _ in })
                return cell
        }
    }

    private func isLine(_ row: Row?) -> Bool {
        if case .line? = row {
            return true
        }
        return false
    }

    /// Draws what waits to be drawn, as the screen would before it shows.
    private func display(_ view: UIView) {
        view.layer.displayIfNeeded()
        view.subviews.forEach(display)
    }
}
