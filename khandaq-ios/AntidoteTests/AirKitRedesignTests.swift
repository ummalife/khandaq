// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (redesign v2, 16.12.2026): the shared pieces of the kit v2 on iOS (buttons, rows, cards, hero, ID card,
/// labelled field, the confirmation card), light and dark.
final class AirKitRedesignTests: XCTestCase {
    private let light = UITraitCollection(userInterfaceStyle: .light)
    private let dark = UITraitCollection(userInterfaceStyle: .dark)

    private func resolved(_ color: UIColor?, _ traits: UITraitCollection) -> UIColor? {
        return color?.resolvedColor(with: traits)
    }

    private func allViews(in root: UIView) -> [UIView] {
        return [root] + root.subviews.flatMap { allViews(in: $0) }
    }

    private func labels(in root: UIView) -> [UILabel] {
        return allViews(in: root).compactMap { $0 as? UILabel }
    }

    private func placed(_ view: UIView, on ground: UIColor, width: CGFloat = 360) -> UIWindow {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 800))
        let host = UIViewController()
        host.view.backgroundColor = ground
        window.rootViewController = host
        window.isHidden = false
        host.view.addSubview(view)
        view.frame = CGRect(x: 0, y: 0, width: width, height: 200)
        view.layoutIfNeeded()
        return window
    }

    func testARowWithAnIconShowsTheGlyphInTheActionColourAndSaysOnlyItsTitle() throws {
        let row = AirSettingRow(title: "Notifications", value: "On", icon: "bell")
        let glyph = try XCTUnwrap(row.iconView)
        XCTAssertNotNil(glyph.image, "kq-bell is in the sprite")
        XCTAssertEqual(glyph.tintColor, KQColor.accent)
        XCTAssertFalse(glyph.isAccessibilityElement)
        XCTAssertEqual(row.accessibilityLabel, "Notifications")
        XCTAssertEqual(row.accessibilityValue, "On")
        let window = placed(row, on: KQColor.surface)
        let value = row.valueLabel.convert(row.valueLabel.bounds, to: row)
        let title = row.titleLabel.convert(row.titleLabel.bounds, to: row)
        XCTAssertGreaterThan(title.minX, glyph.convert(glyph.bounds, to: row).maxX - 1, "the glyph leads")
        XCTAssertGreaterThanOrEqual(value.minX, title.maxX - 1, "the value trails the title")
        XCTAssertNil(AirSettingRow(title: "Plain").iconView)
        withExtendedLifetime(window) {}
    }

    func testASectionPutsItsRowsInACardWithHairlinesBetweenThem() throws {
        let page = AirScrollController()
        page.loadViewIfNeeded()
        let rows = [AirSettingRow(title: "One"), AirSettingRow(title: "Two"), AirSettingRow(title: "Three")]
        let section = page.addSection("Heading", rows: rows, note: "A note")
        let heading = try XCTUnwrap(section.arrangedSubviews.first as? UILabel)
        XCTAssertEqual(heading.font.pointSize, KQFont.font(.heading).pointSize)
        XCTAssertEqual(heading.textColor, KQColor.ink)
        XCTAssertNotEqual(heading.accessibilityTraits & UIAccessibilityTraitHeader, 0)
        let note = try XCTUnwrap(section.arrangedSubviews.last as? UILabel)
        XCTAssertEqual(note.textColor, KQColor.ink2)
        let card = section.arrangedSubviews[1]
        XCTAssertEqual(card.layer.cornerRadius, KQRadius.cardPhone)
        XCTAssertEqual(card.backgroundColor, KQColor.surface)
        let lines = rows.map { row in row.subviews.filter { $0.accessibilityIdentifier == AirKit.rowHairlineIdentifier }.count }
        XCTAssertEqual(lines, [0, 1, 1])
        AirKit.addRowHairlines(rows)
        XCTAssertEqual(rows[2].subviews.filter { $0.accessibilityIdentifier == AirKit.rowHairlineIdentifier }.count, 1,
                       "a second call adds no second line")
    }

    func testAChosenChoiceRowShowsTheCheckAndAStrongTitleInTheActionColour() throws {
        let row = AirChoiceRow(title: "Everyone")
        let title = try XCTUnwrap(labels(in: row).first { $0.text == "Everyone" })
        let check = try XCTUnwrap(allViews(in: row).compactMap { $0 as? UIImageView }.first)
        XCTAssertNotNil(check.image)
        XCTAssertTrue(check.isHidden)
        XCTAssertEqual(title.textColor, KQColor.ink)
        row.isSelected = true
        XCTAssertFalse(check.isHidden)
        XCTAssertEqual(check.tintColor, KQColor.accent)
        XCTAssertEqual(title.textColor, KQColor.accent)
        XCTAssertNotEqual(row.accessibilityTraits & UIAccessibilityTraitSelected, 0)
        let window = placed(row, on: KQColor.surface)
        XCTAssertGreaterThan(check.convert(check.bounds, to: row).minX, title.convert(title.bounds, to: row).maxX - 1,
                             "the check trails")
        withExtendedLifetime(window) {}
    }
}
