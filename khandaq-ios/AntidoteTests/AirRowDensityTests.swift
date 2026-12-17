// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 4): the rows of the chat list, Regular or Compact (the profile's `density`, design/DESIGN.md),
/// and how a row grows with its two lines, never clipping them (tools/appearance/theme_vectors.json "type" row_px_ios, at
/// the iOS lines of the redesign v2, from derive.TypeScale.row_px).
final class AirRowDensityTests: CellSnapshotTest {
    private let entry = AirEntry(id: "p1", kind: .direct, title: "Amina Rashidova", reach: .direct,
                                 preview: "See you at the gate after the prayer", previewStyle: .message,
                                 lastDelivery: .seen, timeText: "10:04", activity: 1, transitCount: 0, unreadCount: 3,
                                 isFavorite: false, avatarData: nil, tone: 2)

    override func tearDown() {
        ThemeAppearance.closeProfile()
        super.tearDown()
    }

    func testTheRowsOfTheListGrowAsTheVectorsSay() throws {
        let vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        let type = try XCTUnwrap(vectors["type"] as? [String: Any])
        let rows = try XCTUnwrap(type["row_px_ios"] as? [[String: Any]])
        XCTAssertFalse(rows.isEmpty)
        let tokens: [String: (height: CGFloat, lines: [(points: CGFloat, line: CGFloat)])] = [
            "phone": KQTypeScaleTokens.rowPhone, "phone-compact": KQTypeScaleTokens.rowPhoneCompact,
        ]
        for spec in rows {
            let name = try XCTUnwrap(spec["row"] as? String)
            let row = try XCTUnwrap(tokens[name], name)
            XCTAssertEqual(Double(row.height), try XCTUnwrap(spec["height"] as? Double), name)
            let lines = try XCTUnwrap(spec["lines"] as? [[Double]])
            XCTAssertEqual(lines.map { $0[0] }, row.lines.map { Double($0.points) }, name)
            XCTAssertEqual(lines.map { $0[1] }, row.lines.map { Double($0.line) }, name)
            let spacing = try XCTUnwrap(KQTypeScale.Spacing(rawValue: try XCTUnwrap(spec["spacing"] as? String)))
            let points = KQTypeScale.rowPoints(height: row.height, lines: row.lines,
                                               factor: CGFloat(try XCTUnwrap(spec["factor"] as? Double)),
                                               system: CGFloat(try XCTUnwrap(spec["system"] as? Double)), spacing: spacing)
            XCTAssertEqual(Double(points), try XCTUnwrap(spec["px"] as? Double), accuracy: 0.01, "\(spec)")
        }
        // The largest step: iOS 26 draws the body 2.81 times (45 points), above the cap of twice the default, and the
        // rows grow with the lines as the system draws them, at Normal.
        let largest = UITraitCollection(preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge)
        let body = UIFontMetrics(forTextStyle: .body).scaledValue(for: 17, compatibleWith: largest) / 17
        let grown = (22.95 + 20.4) * (body - 1)
        XCTAssertEqual(AirRowCell.minimumHeight(.compact, traits: largest), 56 + grown, accuracy: 0.01)
        XCTAssertEqual(AirRowCell.minimumHeight(.regular, traits: largest), 77 + grown, accuracy: 0.01)
        XCTAssertGreaterThan(AirRowCell.minimumHeight(.regular, traits: largest), 108, "never cut below the system's own size")
        let usual = UITraitCollection(preferredContentSizeCategory: .large)
        XCTAssertEqual(AirRowCell.minimumHeight(.compact, traits: usual), 56)
        XCTAssertEqual(AirRowCell.minimumHeight(.regular, traits: usual), 77)
    }

    func testARowIsAsHighAsItsDensitySaysAtTheUsualTextSize() {
        for (density, height) in [(ChatListDensity.regular, CGFloat(77)), (.compact, 56)] {
            let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
            cell.show(density: density)
            cell.configure(with: entry, photo: nil)
            layoutAsTheLogDoes(cell, width: 375)
            // The row itself; a cell on its own adds the hairline of a separator the list does not draw.
            let row = cell.contentView.systemLayoutSizeFitting(
                CGSize(width: 375, height: UILayoutFittingCompressedSize.height),
                withHorizontalFittingPriority: .required, verticalFittingPriority: .fittingSizeLevel)
            XCTAssertEqual(row.height, height, accuracy: 0.5, "\(density)")
            assertNothingClipped(in: cell)
        }
    }

    func testTheChatListBelongsToTheProfileAndANewProfileIsCompact() throws {
        // A profile without the key reads as Regular, what this client drew before the choice.
        var stored: String?
        ThemeAppearance.openProfile(stored: nil, before: .system) { stored = $0 }
        XCTAssertEqual(ThemeAppearance.density, .regular)
        ThemeAppearance.chooseDensity(.compact, announce: false)
        ThemeAppearance.closeProfile()
        XCTAssertEqual(ThemeAppearance.density, .regular, "before a profile opens, Regular")
        ThemeAppearance.openProfile(stored: stored, before: .system) { _ in }
        XCTAssertEqual(ThemeAppearance.density, .compact)
        ThemeAppearance.closeProfile()

        // A profile made on this phone starts Compact.
        var made: String?
        ThemeAppearance.startNewProfile { made = $0 }
        XCTAssertEqual(try XCTUnwrap(AppearanceDocument(json: try XCTUnwrap(made))).density, .compact)

        // A density not known here reads as Regular and stays stored until the person chooses.
        var document = try XCTUnwrap(AppearanceDocument(json: #"{"format":"khandaq-appearance","version":3,"density":"cozy"}"#))
        XCTAssertEqual(document.density, .regular)
        document.density = .regular
        XCTAssertEqual(document.object["density"] as? String, "cozy")
        document.density = .compact
        XCTAssertEqual(document.object["density"] as? String, "compact")
    }

    /// The compact row at the usual text size and at the largest one: the name, the time, the last message and the
    /// count, none of them cut.
    /// Not a throwing test: its name names the reference images (ChatContextMenuSnapshotTest).
    func testTheCompactRowAtTheUsualAndTheLargestTextSize() {
        guard #available(iOS 17.0, *) else {
            // The text size of a window is set from iOS 17; the snapshots are of the simulator of the tests.
            return
        }
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        ThemeAppearance.chooseDensity(.compact, announce: false)
        let usual = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
        usual.configure(with: entry, photo: nil)
        verifyOnTheLog(usual, style: .light, identifier: "compact", width: 375)

        // The largest text size reaches the row through the window it stands in, as it does in the app.
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 375, height: 900))
        window.traitOverrides.preferredContentSizeCategory = .accessibilityExtraExtraExtraLarge
        window.overrideUserInterfaceStyle = .light
        let ground = UIView()
        ground.backgroundColor = KQColor.bg
        window.addSubview(ground)
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        let largest = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
        ground.addSubview(largest)
        largest.configure(with: entry, photo: nil)
        layoutAsTheLogDoes(largest, width: 375)
        XCTAssertEqual(largest.traitCollection.preferredContentSizeCategory, .accessibilityExtraExtraExtraLarge)
        XCTAssertGreaterThanOrEqual(largest.contentView.bounds.height, 96)
        assertNothingClipped(in: largest)
        ground.frame = largest.bounds
        ground.layoutIfNeeded()
        FBSnapshotVerifyView(ground, identifier: "compact-largest")
    }

    /// Every label shown stands inside the row and is as tall as its words.
    private func assertNothingClipped(in cell: UITableViewCell, file: StaticString = #filePath, line: UInt = #line) {
        var labels: [UILabel] = []
        func collect(_ view: UIView) {
            if let label = view as? UILabel, !label.isHidden, !(label.text ?? "").isEmpty {
                labels.append(label)
            }
            view.subviews.filter { !$0.isHidden }.forEach(collect)
        }
        collect(cell.contentView)
        XCTAssertFalse(labels.isEmpty, file: file, line: line)
        for label in labels {
            let frame = label.convert(label.bounds, to: cell.contentView)
            XCTAssertTrue(cell.contentView.bounds.insetBy(dx: -0.5, dy: -0.5).contains(frame),
                          "\(label.text ?? "") at \(frame) in \(cell.contentView.bounds)", file: file, line: line)
            XCTAssertGreaterThanOrEqual(label.bounds.height + 0.5, label.intrinsicContentSize.height,
                                        label.text ?? "", file: file, line: line)
        }
    }
}
