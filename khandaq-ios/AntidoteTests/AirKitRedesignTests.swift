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

    func testTheButtonsTakeTheKitsGroundsAndWords() {
        for traits in [light, dark] {
            let fill = AirButton(style: .ink, title: "Next")
            XCTAssertEqual(resolved(fill.backgroundColor, traits), resolved(KQColor.accent, traits))
            XCTAssertEqual(resolved(labels(in: fill).first?.textColor, traits), resolved(KQColor.onAccent, traits))

            let remove = AirButton(style: .dangerFill, title: "Block")
            XCTAssertEqual(resolved(remove.backgroundColor, traits), resolved(KQColor.danger, traits))
            XCTAssertEqual(resolved(labels(in: remove).first?.textColor, traits), resolved(KQColor.onAccent, traits))
        }
        let button = AirButton(style: .normal, title: "Copy", icon: "copy")
        XCTAssertEqual(button.layer.cornerRadius, KQRadius.buttonIos)
        XCTAssertEqual(button.layer.borderWidth, 0)
        let size = button.systemLayoutSizeFitting(UILayoutFittingCompressedSize)
        XCTAssertGreaterThanOrEqual(size.height, AirButton.height)
        XCTAssertEqual(AirButton.height, KQSize.pageButton)
        XCTAssertEqual(AirButton.height, 50, "the token keeps the height the button had")
    }

    /// The tinted plate is one step off its ground: the page's ground on paper, paper on the page.
    func testATintedButtonStandsOnePlateOffItsGround() {
        let onPage = AirButton(style: .normal, title: "Copy")
        let pageWindow = placed(onPage, on: KQColor.bg)
        XCTAssertEqual(resolved(onPage.backgroundColor, light), resolved(KQColor.surface, light))

        let card = AirKit.card()
        let onCard = AirButton(style: .danger, title: "Remove")
        card.addSubview(onCard)
        let cardWindow = placed(card, on: KQColor.bg)
        onCard.frame = CGRect(x: 0, y: 0, width: 200, height: 50)
        onCard.isHighlighted = false
        XCTAssertEqual(resolved(onCard.backgroundColor, light), resolved(KQColor.bg, light))
        XCTAssertEqual(resolved(labels(in: onCard).first?.textColor, light), resolved(KQColor.danger, light))
        withExtendedLifetime([pageWindow, cardWindow]) {}
    }

    func testAPressedButtonFadesAndAnOffOneSinks() {
        let button = AirButton(style: .ink, title: "Next")
        button.isHighlighted = true
        // UIKit keeps a view's alpha as a Float.
        XCTAssertEqual(button.alpha, AirButton.pressedAlpha, accuracy: 0.0001)
        button.isHighlighted = false
        XCTAssertEqual(button.alpha, 1)
        button.isEnabled = false
        XCTAssertEqual(resolved(button.backgroundColor, light), resolved(KQColor.sunken, light))
        XCTAssertEqual(resolved(labels(in: button).first?.textColor, light), resolved(KQColor.ink3, light))
    }

    /// A quiet button is a link of the kit by default: the action colour without a line; a caller's own colour keeps
    /// the line that tells it from plain words.
    func testAQuietButtonIsALinkInTheActionColour() throws {
        let link = AirQuietButton(title: "Cancel")
        let words = try XCTUnwrap(labels(in: link).first?.attributedText)
        let attributes = words.attributes(at: 0, effectiveRange: nil)
        XCTAssertEqual(attributes[NSAttributedStringKey.foregroundColor] as? UIColor, KQColor.accent)
        XCTAssertNil(attributes[NSAttributedStringKey.underlineStyle])

        let inked = AirQuietButton(title: "Rename", color: KQColor.ink)
        let inkedWords = try XCTUnwrap(labels(in: inked).first?.attributedText)
        XCTAssertNotNil(inkedWords.attributes(at: 0, effectiveRange: nil)[NSAttributedStringKey.underlineStyle])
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

    /// The kit's row of settings (.id-row): one line is settings-row high, never below the touch target, and its words
    /// keep the kit's 14 from the leading side; the check row and the dossier's Notifications are as high.
    func testARowOfSettingsIsTheKitsRow() {
        XCTAssertEqual(AirSettingRow.minHeight, KQSize.settingsRow)
        XCTAssertGreaterThanOrEqual(AirSettingRow.minHeight, KQSize.targetIos)
        let row = AirSettingRow(title: "Notifications", value: "On")
        let choice = AirChoiceRow(title: "Wi-Fi only")
        let notify = AirNotifyRow(inset: KQSpacing.rowInline)
        for view in [row, choice, notify] as [UIView] {
            let size = view.systemLayoutSizeFitting(CGSize(width: 360, height: 0),
                                                    withHorizontalFittingPriority: .required,
                                                    verticalFittingPriority: .fittingSizeLevel)
            XCTAssertEqual(size.height, KQSize.settingsRow, accuracy: 0.5, "\(type(of: view)): one line")
        }
        row.frame = CGRect(x: 0, y: 0, width: 360, height: KQSize.settingsRow)
        row.semanticContentAttribute = .forceLeftToRight
        row.layoutIfNeeded()
        XCTAssertEqual(row.titleLabel.convert(row.titleLabel.bounds, to: row).minX, KQSpacing.rowInline, accuracy: 0.5)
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

    /// The catalog has the kit's glyphs by their Lucide names, and the sprite's older names still find a glyph.
    func testTheKitsNamesAndTheOldOnesFindAGlyph() {
        for name in ["trash-2", "scan-qr-code", "check-check", "refresh-cw", "ellipsis", "chevron-right", "bell",
                     "palette", "ban", "id-card", "trash", "scan", "check-double", "refresh", "more", "alert"] {
            XCTAssertNotNil(AirIcon.image(name), name)
            XCTAssertEqual(AirIcon.image(name)?.renderingMode, .alwaysTemplate, name)
        }
        XCTAssertNil(AirIcon.image("no-such-glyph"))
    }

    /// A directional glyph mirrors in a right-to-left layout, also when drawn at a side of its own; one that has no
    /// direction does not.
    func testADirectionalGlyphMirrorsAlsoAtASideOfItsOwn() throws {
        let chevron = try XCTUnwrap(AirIcon.image("chevron-right"))
        XCTAssertTrue(chevron.flipsForRightToLeftLayoutDirection)
        XCTAssertTrue(try XCTUnwrap(AirIcon.image("chevron-right", side: 22)).flipsForRightToLeftLayoutDirection)
        XCTAssertFalse(try XCTUnwrap(AirIcon.image("bell", side: 22)).flipsForRightToLeftLayoutDirection)
    }

    /// In a view turned right to left by the in-app language (semanticContentAttribute, as AppLanguage turns them),
    /// the chevron is drawn mirrored, the catalog's and the one drawn at a side of its own.
    func testADirectionalGlyphIsDrawnMirroredInAViewTurnedRightToLeft() throws {
        let images = [try XCTUnwrap(AirIcon.image("chevron-right")),
                      try XCTUnwrap(AirIcon.image("chevron-right", side: 22))]
        for image in images {
            let leftToRight = drawn(image, direction: .forceLeftToRight)
            let rightToLeft = drawn(image, direction: .forceRightToLeft)
            XCTAssertNotNil(leftToRight)
            XCTAssertNotEqual(leftToRight, rightToLeft)
        }
    }

    private func drawn(_ image: UIImage, direction: UISemanticContentAttribute) -> Data? {
        let view = UIImageView(image: image)
        view.semanticContentAttribute = direction
        view.tintColor = .black
        view.contentMode = .scaleAspectFit
        let window = placed(view, on: .white, width: 22)
        view.frame = CGRect(x: 0, y: 0, width: 22, height: 22)
        view.layoutIfNeeded()
        let format = UIGraphicsImageRendererFormat()
        format.scale = 3
        let data = UIGraphicsImageRenderer(bounds: view.bounds, format: format).pngData { _ in
            _ = view.drawHierarchy(in: view.bounds, afterScreenUpdates: true)
        }
        withExtendedLifetime(window) {}
        return data
    }

    func testTheIdCardShowsTheKeyInGroupsOfFourLeftToRight() {
        let card = AirIdCard(title: "Your ID", key: "7f3a91c05d2e")
        XCTAssertEqual(card.keyLabel.text, "7F3A 91C0 5D2E")
        XCTAssertEqual(card.keyLabel.semanticContentAttribute, .forceLeftToRight)
        XCTAssertNotEqual(card.titleLabel.accessibilityTraits & UIAccessibilityTraitHeader, 0)
    }

    func testTheLabelOfAFieldIsReadOnce() {
        let same = AirLabelledField(label: "Password", field: AirLineField(placeholder: "Password", secret: true))
        XCTAssertFalse(same.label.isAccessibilityElement)
        let other = AirLabelledField(label: "Name", field: AirLineField(placeholder: "Your name", secret: false))
        XCTAssertTrue(other.label.isAccessibilityElement)
        XCTAssertEqual(AirLineField.height, KQSize.pageField)
        XCTAssertEqual(AirLineField.height, 52, "the token keeps the height the field had")
    }

    func testTheConfirmationCardActsOnlyOnItsVerb() throws {
        var acted = 0
        let card = AirConfirm.card(title: "Block Yusuf?", message: "He will not reach you.", verb: "Block",
                                   verbIcon: "alert", icon: "alert") { acted += 1 }
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        let host = UIViewController()
        window.rootViewController = host
        window.isHidden = false
        host.present(card, animated: false)
        card.view.layoutIfNeeded()
        XCTAssertEqual(card.view.accessibilityIdentifier, "air.confirm.card")
        XCTAssertEqual(card.verbButton.accessibilityIdentifier, "air.confirm.verb")
        XCTAssertEqual(resolved(card.verbButton.backgroundColor, light), resolved(KQColor.danger, light))
        XCTAssertEqual(card.cancelButton.accessibilityIdentifier, "air.confirm.cancel")
        XCTAssertTrue(labels(in: card.view).contains { $0.text == "Block Yusuf?" && $0.accessibilityTraits & UIAccessibilityTraitHeader != 0 })
        let height = card.fittingHeight()
        XCTAssertGreaterThan(height, 200)
        XCTAssertLessThan(height, 844)

        let cancelled = expectation(description: "cancel closes the sheet")
        card.cancelButton.sendActions(for: .touchUpInside)
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { cancelled.fulfill() }
        wait(for: [cancelled], timeout: 5)
        XCTAssertNil(host.presentedViewController)
        XCTAssertEqual(acted, 0)

        host.present(card, animated: false)
        let done = expectation(description: "the verb acts once the sheet is closed")
        card.verbButton.sendActions(for: .touchUpInside)
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { done.fulfill() }
        wait(for: [done], timeout: 5)
        XCTAssertEqual(acted, 1)
        XCTAssertNil(host.presentedViewController)
    }
}
