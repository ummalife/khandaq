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

    /// The round borders of the kit, the @ flag, the online dot and a member's dot, have circular corners: on the
    /// continuous ones a view's layer has, layer.render(in:), which draws the snapshots, drew their rings with straight
    /// ends past the circle on four sides (the pictures: the rows and the top bar of the chat list, a group's members).
    func testTheRoundBordersOfTheKitHaveCircularCorners() throws {
        let member = AirGroupMember(peerId: 1, name: "Amina Safina", publicKey: "", role: .user, isOnline: true,
                                    lastSeen: 0, isSelf: false)
        let row = AirGroupMemberRow(member: member, status: "online", opens: false)
        let memberDot = try XCTUnwrap(allViews(in: row).compactMap { $0 as? AirOnlineDot }.first, "no dot of the member")
        for (name, ring) in [("the @ flag", AirAtFlag() as UIView), ("the online dot", AirOnlineDot()),
                             ("a member's dot", memberDot)] {
            XCTAssertGreaterThan(ring.layer.borderWidth, 0, name)
            XCTAssertEqual(ring.layer.cornerCurve, .circular, name)
        }
    }

    /// A directional glyph mirrors in a right-to-left layout, also when drawn at a side of its own; one that has no
    /// direction does not.
    func testADirectionalGlyphMirrorsAlsoAtASideOfItsOwn() throws {
        let chevron = try XCTUnwrap(AirIcon.image("chevron-right"))
        XCTAssertTrue(chevron.flipsForRightToLeftLayoutDirection)
        XCTAssertTrue(try XCTUnwrap(AirIcon.image("chevron-right", side: 22)).flipsForRightToLeftLayoutDirection)
        XCTAssertFalse(try XCTUnwrap(AirIcon.image("bell", side: 22)).flipsForRightToLeftLayoutDirection)
    }

    /// KHANDAQ (main, 19.12.2026, the RTL audit; design/system/icons/catalog.json): right to left the glyphs mirror as
    /// Material mirrors them: besides the kit's arrows, chevrons, send, reply and forward, log out, the direction of a
    /// call and the speaker; play and pause, the clock, the checks, the camera, the microphone and the handset stand.
    func testTheGlyphsOfADirectionMirrorAsMaterialMirrorsThem() throws {
        for name in ["log-out", "phone-incoming", "phone-outgoing", "phone-missed", "volume", "volume-2", "volume-x",
                     "chevron-left", "chevron-right", "arrow-left", "reply", "forward", "send"] {
            XCTAssertTrue(try XCTUnwrap(AirIcon.image(name), name).flipsForRightToLeftLayoutDirection, name)
            XCTAssertTrue(try XCTUnwrap(AirIcon.image(name, side: 22), name).flipsForRightToLeftLayoutDirection, "\(name) at a side")
        }
        for name in ["play", "pause", "clock", "check", "check-check", "camera", "mic", "phone", "phone-off", "bell"] {
            XCTAssertFalse(try XCTUnwrap(AirIcon.image(name), name).flipsForRightToLeftLayoutDirection, name)
        }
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

    /// The kit's search field (.query, .km-find): a plate one step off its ground at the radius query-ios, the glyph
    /// and the hint in the second ink, never below the touch target; the X shows while there are words and keeps its
    /// room, clears them and tells the screen, and VoiceOver hears it as Clear.
    func testTheSearchFieldIsTheKitsField() throws {
        let page = UIView(frame: CGRect(x: 0, y: 0, width: 360, height: 200))
        page.backgroundColor = KQColor.bg
        let paper = UIView(frame: page.bounds)
        paper.backgroundColor = KQColor.surface
        let window = UIWindow(frame: page.bounds)
        window.rootViewController = UIViewController()
        window.rootViewController?.view.addSubview(page)
        window.rootViewController?.view.addSubview(paper)
        window.isHidden = false
        defer { window.isHidden = true }

        let onPage = AirSearchField(placeholder: "Search members")
        let onPaper = AirSearchField(placeholder: "Search members")
        for (field, ground) in [(onPage, page), (onPaper, paper)] {
            ground.addSubview(field)
            field.frame = CGRect(x: 0, y: 0, width: 360, height: KQSize.targetIos)
            field.layoutIfNeeded()
        }
        for traits in [light, dark] {
            XCTAssertEqual(resolved(onPage.backgroundColor, traits), resolved(KQColor.surface, traits),
                           "paper on the page")
            XCTAssertEqual(resolved(onPaper.backgroundColor, traits), resolved(KQColor.fieldFill, traits),
                           "field-fill on paper")
        }
        XCTAssertEqual(onPage.layer.cornerRadius, KQRadius.queryIos)
        XCTAssertEqual(onPage.layer.borderWidth, 0, "no ring while the words are not typed")
        let fitting = onPage.systemLayoutSizeFitting(UILayoutFittingCompressedSize)
        XCTAssertGreaterThanOrEqual(fitting.height, KQSize.targetIos)
        let hint = try XCTUnwrap(onPage.textField.attributedPlaceholder)
        XCTAssertEqual(hint.attribute(.foregroundColor, at: 0, effectiveRange: nil) as? UIColor, KQColor.ink2)
        XCTAssertEqual(onPage.textField.accessibilityLabel, "Search members")
        XCTAssertEqual(onPage.textField.clearButtonMode, .never, "the field's own X, not the system's")

        var told: [String] = []
        onPage.onChange = { told.append($0) }
        XCTAssertTrue(onPage.clearButton.isHidden, "no X while there are no words")
        let wordsBefore = onPage.textField.frame
        onPage.textField.text = "Ami"
        onPage.textField.sendActions(for: .editingChanged)
        onPage.layoutIfNeeded()
        XCTAssertFalse(onPage.clearButton.isHidden)
        XCTAssertEqual(onPage.textField.frame, wordsBefore, "the words do not move when the X shows")
        XCTAssertEqual(onPage.clearButton.accessibilityLabel, String(localized: "air_nc_clear"))
        XCTAssertGreaterThanOrEqual(onPage.clearButton.bounds.width, KQSize.targetIos)
        onPage.clearButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(onPage.text, "")
        XCTAssertTrue(onPage.clearButton.isHidden)
        XCTAssertEqual(told, ["Ami", ""])
    }

    /// While the words are typed the field wears the kit's ring in the action colour (.km-find:focus-within).
    func testTheSearchFieldWearsARingWhileItsWordsAreTyped() throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let previousKey = scene.windows.first { $0.isKeyWindow }
        let window = UIWindow(windowScene: scene)
        window.frame = scene.coordinateSpace.bounds
        let host = UIViewController()
        window.rootViewController = host
        window.makeKeyAndVisible()
        defer {
            window.endEditing(true)
            window.isHidden = true
            previousKey?.makeKey()
        }
        let field = AirSearchField(placeholder: "Search")
        host.view.addSubview(field)
        field.frame = CGRect(x: 0, y: 80, width: 360, height: KQSize.targetIos)
        XCTAssertTrue(field.textField.becomeFirstResponder())
        XCTAssertEqual(field.layer.borderWidth, KQStroke.focus)
        XCTAssertEqual(field.layer.borderColor, KQColor.accent.resolvedColor(with: field.traitCollection).cgColor)
        field.textField.resignFirstResponder()
        XCTAssertEqual(field.layer.borderWidth, 0)
    }

    /// The kit's rule between rows (.row+.row): one hairline at the top of a row, shown on every row but the first,
    /// `insetStart` from the leading side, on the right from right to left; a card's rows are ruled with it.
    func testTheRuleBetweenRowsStandsOnEveryRowButTheFirst() {
        let row = UIView(frame: CGRect(x: 0, y: 0, width: 360, height: KQSize.settingsRow))
        let line = AirRowHairline.rule(row, insetStart: KQSpace.x16)
        XCTAssertTrue(AirRowHairline.rule(row, insetStart: KQSpace.x16) === line, "a row has one rule")
        XCTAssertEqual(row.subviews.filter { $0 is AirRowHairline }.count, 1)
        line.show(at: 0)
        XCTAssertTrue(line.isHidden, "none over the first row")
        line.show(at: 3)
        XCTAssertFalse(line.isHidden)
        XCTAssertEqual(line.backgroundColor, KQColor.line)

        row.semanticContentAttribute = .forceLeftToRight
        row.layoutIfNeeded()
        XCTAssertEqual(line.frame, CGRect(x: KQSpace.x16, y: 0, width: 360 - KQSpace.x16, height: KQStroke.hairline))
        row.semanticContentAttribute = .forceRightToLeft
        row.setNeedsLayout()
        row.layoutIfNeeded()
        XCTAssertEqual(line.frame, CGRect(x: 0, y: 0, width: 360 - KQSpace.x16, height: KQStroke.hairline))

        let rows = (0..<3).map { _ in UIView() }
        AirKit.addRowHairlines(rows)
        AirKit.addRowHairlines(rows)
        let ruled = rows.map { $0.subviews.filter { $0.accessibilityIdentifier == AirKit.rowHairlineIdentifier }.count }
        XCTAssertEqual(ruled, [0, 1, 1])
    }

    /// A use of the kit's type names its role and weight once, in the tokens: a label made by its use takes them; the
    /// count of a badge is the counter, a section's heading the section label.
    func testALabelOfAUseTakesTheRoleAndTheWeightOfTheTokens() {
        for use in [KQTypeUse.personName, .dayMark, .counter, .personRole] {
            let label = AirKit.label(use: use)
            let font = KQTypeScale.font(use)
            XCTAssertEqual(label.font.pointSize, font.pointSize, "\(use)")
            XCTAssertEqual(label.font.fontName, font.fontName, "\(use)")
            XCTAssertEqual(font.pointSize, KQFont.font(use.role).pointSize, accuracy: 0.01, "\(use): its role's size")
        }
        let name = AirKit.label(use: .personName)
        XCTAssertEqual(name.font.fontName, KQFont.font(.body, weight: 500).fontName, "a person's name: body at 500")

        let badge = AirCountBadge()
        let count = allViews(in: badge).compactMap { $0 as? AirRollingLabel }.first
        XCTAssertEqual(count?.font.pointSize ?? 0, KQTypeScale.font(.counter).pointSize, accuracy: 0.01)
        XCTAssertEqual(count?.font.fontName, KQTypeScale.font(.counter).fontName)

        let header = AirSectionHeaderView(reuseIdentifier: AirSectionHeaderView.reuseIdentifier)
        let section = KQFont.font(.sectionLabel)
        let heading = labels(in: header).contains {
            $0.font.pointSize == section.pointSize && $0.font.fontName == section.fontName
        }
        XCTAssertTrue(heading, "the heading is the section label")
    }

    /// KHANDAQ (redesign v2, C02): an action at the end of the empty search field (the list's Scan QR): shown while
    /// there are no words, named for VoiceOver, told on a tap; the X takes its place once there are words. Return tells
    /// the words and keeps the focus when the screen listens to it.
    func testTheSearchFieldHoldsAnActionWhileItIsEmpty() {
        let field = AirSearchField(placeholder: "Find")
        XCTAssertTrue(field.actionButton.isHidden, "no action until the screen gives one")
        var tapped = 0
        field.setAction(glyph: "scan-qr-code", label: "Scan QR", identifier: "test.scan") { tapped += 1 }
        XCTAssertFalse(field.actionButton.isHidden)
        XCTAssertTrue(field.clearButton.isHidden)
        XCTAssertEqual(field.actionButton.accessibilityLabel, "Scan QR")
        XCTAssertEqual(field.actionButton.accessibilityIdentifier, "test.scan")
        field.actionButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(tapped, 1)

        field.textField.text = "Ami"
        field.textField.sendActions(for: .editingChanged)
        XCTAssertTrue(field.actionButton.isHidden, "the X takes the action's place")
        XCTAssertFalse(field.clearButton.isHidden)
        field.clearButton.sendActions(for: .touchUpInside)
        XCTAssertFalse(field.actionButton.isHidden, "the action comes back with the empty field")
        field.removeAction()
        XCTAssertTrue(field.actionButton.isHidden)

        var returned: [String] = []
        field.text = "Bilal"
        XCTAssertTrue(field.textFieldShouldReturn(field.textField), "with no one listening, Return closes the keyboard")
        field.onReturn = { returned.append($0) }
        XCTAssertFalse(field.textFieldShouldReturn(field.textField), "the focus stays for the screen")
        XCTAssertEqual(returned, ["Bilal"])
    }

    /// KHANDAQ (redesign v2, C02): the command line of the chat list is the kit's search field: air.command for the UI
    /// tests, Scan QR at its end while it is empty (air_nc_scan), the X once there are words; what is typed is told
    /// once, what the screen writes is not.
    func testTheCommandLineIsTheKitsSearchFieldWithScanQR() {
        let command = AirCommandField()
        XCTAssertEqual(command.textField.accessibilityIdentifier, "air.command")
        XCTAssertEqual(command.textField.autocapitalizationType, .none)
        XCTAssertEqual(command.textField.autocorrectionType, .no)
        XCTAssertEqual(command.field.layer.cornerRadius, KQRadius.queryIos)
        XCTAssertTrue(command.field.actionButton.isHidden, "no Scan QR until the list gives it")
        var scans = 0
        command.onScan = { scans += 1 }
        XCTAssertFalse(command.field.actionButton.isHidden)
        XCTAssertEqual(command.field.actionButton.accessibilityIdentifier, "air.command.scan")
        XCTAssertEqual(command.field.actionButton.accessibilityLabel, String(localized: "air_nc_scan"))
        command.field.actionButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(scans, 1)

        var told: [String] = []
        command.onTextChange = { told.append($0) }
        command.text = "written by the screen"
        XCTAssertEqual(told, [], "what the screen writes is not told back")
        command.textField.text = "Ami"
        command.textField.sendActions(for: .editingChanged)
        command.textField.sendActions(for: .editingChanged)
        XCTAssertEqual(told, ["Ami"], "the same words are told once")
        XCTAssertTrue(command.field.actionButton.isHidden)
        command.field.clearButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(told, ["Ami", ""])
        XCTAssertFalse(command.field.actionButton.isHidden, "Scan QR comes back with the empty line")
        command.onScan = nil
        XCTAssertTrue(command.field.actionButton.isHidden)
    }

    /// KHANDAQ (redesign v2, C02): a filter of the list is the kit's tab: no ground, its words at 500 in the second
    /// ink, in the action colour with the kit's rule under them while chosen, a thumb's reach high; its count on
    /// field-fill at the corners of a control, the transit one in its own colours; its identifier stays.
    func testAFilterIsTheKitsTab() throws {
        let requests = AirPillButton(filter: .requests, title: "Requests")
        requests.setCount(4, animated: false)
        let window = placed(requests, on: KQColor.surface, width: 200)
        defer { window.isHidden = true }
        requests.frame = CGRect(origin: .zero, size: requests.systemLayoutSizeFitting(UILayoutFittingCompressedSize))
        requests.layoutIfNeeded()
        XCTAssertEqual(requests.accessibilityIdentifier, "air.filter.requests")
        XCTAssertGreaterThanOrEqual(requests.bounds.height, KQSize.targetIos)
        XCTAssertEqual(resolved(requests.backgroundColor, light), resolved(UIColor.clear, light))
        let words = try XCTUnwrap(labels(in: requests).first { $0.text == "Requests" })
        XCTAssertEqual(words.font.fontName, KQFont.font(.label, weight: 500).fontName)
        let rule = try XCTUnwrap(allViews(in: requests).first { $0.bounds.height == KQStroke.rule })
        let badge = try XCTUnwrap(allViews(in: requests).compactMap { $0 as? AirCountBadge }.first)
        let count = try XCTUnwrap(allViews(in: badge).compactMap { $0 as? AirRollingLabel }.first)
        for traits in [light, dark] {
            XCTAssertEqual(resolved(words.textColor, traits), resolved(KQColor.ink2, traits))
            XCTAssertEqual(resolved(badge.backgroundColor, traits), resolved(KQColor.fieldFill, traits))
        }
        XCTAssertTrue(rule.isHidden, "no rule under a filter not chosen")
        XCTAssertEqual(badge.layer.cornerRadius, KQRadius.control)
        XCTAssertEqual(count.font.pointSize, KQFont.font(.caption, weight: 500).pointSize, accuracy: 0.01)
        XCTAssertEqual(requests.accessibilityLabel, "Requests")

        requests.isSelected = true
        requests.layoutIfNeeded()
        XCTAssertEqual(resolved(words.textColor, light), resolved(KQColor.accent, light))
        XCTAssertFalse(rule.isHidden)
        XCTAssertEqual(resolved(rule.backgroundColor, light), resolved(KQColor.accent, light))
        XCTAssertEqual(rule.frame.width, words.frame.width, accuracy: 0.5, "the rule is as wide as the words")
        XCTAssertEqual(rule.frame.maxY, requests.bounds.maxY, accuracy: 0.5, "the rule stands at the foot of the tab")
        XCTAssertNotEqual(requests.accessibilityTraits & UIAccessibilityTraitSelected, 0)

        let transit = AirPillButton(filter: .transit, title: "In transit")
        transit.setCount(2, animated: false)
        let transitBadge = try XCTUnwrap(allViews(in: transit).compactMap { $0 as? AirCountBadge }.first)
        for chosen in [false, true] {
            transit.isSelected = chosen
            XCTAssertEqual(resolved(transitBadge.backgroundColor, light), resolved(KQColor.transitSoft, light))
        }

        let unread = AirCountBadge()
        XCTAssertEqual(unread.layer.cornerRadius, KQSize.badge / 2, "the unread badge of a row stays round")
    }

    /// KHANDAQ (redesign v2, C02): the filters stand across the strip of the list's header, at least 8 apart; when
    /// they fit, the first at the start and the last at the end, 16 from the edges.
    func testTheFiltersStandAcrossTheStrip() throws {
        let header = AirHeaderView()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 430, height: 400))
        header.translatesAutoresizingMaskIntoConstraints = false
        window.addSubview(header)
        NSLayoutConstraint.activate([
            header.topAnchor.constraint(equalTo: window.topAnchor),
            header.leadingAnchor.constraint(equalTo: window.leadingAnchor),
            header.trailingAnchor.constraint(equalTo: window.trailingAnchor),
        ])
        window.isHidden = false
        defer { window.isHidden = true }
        header.selfView.configure(name: "Samir", photo: nil)
        header.setCounts(AirCounts(requests: 0, transit: 0), animated: false)
        window.layoutIfNeeded()
        let tabs = AirFilter.pills.compactMap { header.pills[$0] }.map { $0.convert($0.bounds, to: header) }
        XCTAssertEqual(tabs.count, AirFilter.pills.count)
        let gaps = zip(tabs, tabs.dropFirst()).map { $1.minX - $0.maxX }
        XCTAssertTrue(gaps.allSatisfy { $0 >= KQSpace.x8 - 0.5 }, "\(gaps)")
        let room = header.bounds.width - 2 * KQSpace.x16
        if tabs.map({ $0.width }).reduce(0, +) + CGFloat(tabs.count - 1) * KQSpace.x8 <= room {
            XCTAssertEqual(tabs.first?.minX ?? 0, KQSpace.x16, accuracy: 0.5)
            XCTAssertEqual(tabs.last?.maxX ?? 0, header.bounds.width - KQSpace.x16, accuracy: 0.5,
                           "the last filter does not stand at the end")
        }
    }

    /// KHANDAQ (redesign v2, C02): the band of no network is the kit's .netstrip: the sunken ground, its words one
    /// paragraph in the caption size, the title strong in ink, the line after it in the second ink; the icon at 20, 16
    /// in from the side and 10 before the words.
    func testTheBandOfNoNetworkIsTheKitsStrip() throws {
        let band = AirNetworkBandView()
        let window = placed(band, on: KQColor.surface, width: 390)
        defer { window.isHidden = true }
        band.show(.offline, animated: false)
        band.frame = CGRect(x: 0, y: 0, width: 390, height: 80)
        band.layoutIfNeeded()
        XCTAssertEqual(resolved(band.backgroundColor, light), resolved(KQColor.sunken, light))
        let words = try XCTUnwrap(labels(in: band).first { ($0.attributedText?.length ?? 0) > 0 })
        let paragraph = try XCTUnwrap(words.attributedText)
        let title = String(localized: "air_net_band_offline")
        let line = String(localized: "air_net_band_offline_line")
        XCTAssertEqual(paragraph.string, title + " " + line)
        let titleFont = try XCTUnwrap(paragraph.attribute(.font, at: 0, effectiveRange: nil) as? UIFont)
        XCTAssertEqual(titleFont.fontName, KQFont.font(.caption, weight: 600).fontName)
        XCTAssertEqual(paragraph.attribute(.foregroundColor, at: 0, effectiveRange: nil) as? UIColor, KQColor.ink)
        let lineAt = paragraph.length - 1
        XCTAssertEqual(paragraph.attribute(.foregroundColor, at: lineAt, effectiveRange: nil) as? UIColor, KQColor.ink2)
        let icon = try XCTUnwrap(allViews(in: band).compactMap { $0 as? UIImageView }.first { $0.image != nil })
        let iconFrame = icon.convert(icon.bounds, to: band)
        let wordsFrame = words.convert(words.bounds, to: band)
        XCTAssertEqual(iconFrame.width, KQSize.icon, accuracy: 0.5)
        XCTAssertEqual(iconFrame.minX, KQSpace.x16, accuracy: 0.5)
        XCTAssertEqual(wordsFrame.minX - iconFrame.maxX, KQSpace.x10, accuracy: 0.5)
        XCTAssertEqual(band.accessibilityLabel, title + ". " + line)

        band.show(.connecting, animated: false)
        XCTAssertEqual(words.attributedText?.string, String(localized: "air_net_band_connecting"))
    }

    /// KHANDAQ (redesign v2, C02): a hit of the message search is the kit's: in a group its author isolated and " · "
    /// before the words, the match strong in ink on the tint and never in the author's name; VoiceOver hears the chat,
    /// the author, the words and the time; the time in the second ink.
    func testAHitOfTheMessageSearchNamesItsAuthorAndMarksTheMatch() throws {
        let line = AirMessageCell.highlighted("Five is fine by me", query: "fi", author: "Fiona")
        let prefix = NameDisplay.isolate("Fiona") + " · "
        XCTAssertEqual(line.string, prefix + "Five is fine by me")
        let start = (prefix as NSString).length
        XCTAssertNil(line.attribute(.backgroundColor, at: 1, effectiveRange: nil), "the author is not marked")
        XCTAssertEqual(line.attribute(.foregroundColor, at: 1, effectiveRange: nil) as? UIColor, KQColor.ink2)
        var marked = NSRange()
        let tint = line.attribute(.backgroundColor, at: start, effectiveRange: &marked) as? UIColor
        XCTAssertEqual(tint, KQColor.selected, "the match is on the tint")
        XCTAssertEqual(marked.length, 2)
        XCTAssertEqual(line.attribute(.foregroundColor, at: start, effectiveRange: nil) as? UIColor, KQColor.ink)
        let font = try XCTUnwrap(line.attribute(.font, at: start, effectiveRange: nil) as? UIFont)
        XCTAssertEqual(font.fontName, KQFont.font(.label, weight: 600).fontName)
        let marks = (0..<line.length).filter { line.attribute(.backgroundColor, at: $0, effectiveRange: nil) != nil }
        XCTAssertEqual(marks.count, 4, "both matches in the words, none in the name")

        XCTAssertEqual(AirMessageCell.highlighted("Fine", query: "fi").string, "Fine", "no author, no prefix")
        let hit = AirMessageHit(id: "m1", chatId: "g1", title: "Book club", snippet: "Fine", timeText: "18:05",
                                author: "Fiona")
        XCTAssertEqual(AirMessageCell.spokenText(for: hit),
                       NameDisplay.isolate("Book club") + ", " + NameDisplay.isolate("Fiona") + ", Fine, 18:05")
        let cell = AirMessageCell(style: .default, reuseIdentifier: nil)
        cell.configure(with: hit, query: "fi", tile: .group(initials: "BC", tone: 1), photo: nil)
        let time = try XCTUnwrap(labels(in: cell).first { $0.text == "18:05" })
        XCTAssertEqual(time.textColor, KQColor.ink2)
    }

    /// KHANDAQ (redesign v2, C02): the sheet behind "+" holds the kit's rows on one card: each action a row of settings
    /// with its glyph and the chevron, a hairline between them, its identifier for the UI tests; a tap closes the sheet
    /// and then acts.
    func testTheCreateSheetHoldsTheKitsRows() throws {
        var acted: [String] = []
        let actions = ["air.newContact", "air.newGroup", "air.joinGroup"].map { identifier in
            AirCreateSheetController.Action(title: identifier, icon: "users", identifier: identifier) {
                acted.append(identifier)
            }
        }
        let sheet = AirCreateSheetController(actions: actions)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        let host = UIViewController()
        window.rootViewController = host
        window.isHidden = false
        defer { window.isHidden = true }
        host.present(sheet, animated: false)
        sheet.view.layoutIfNeeded()
        let rows = allViews(in: sheet.view).compactMap { $0 as? AirSettingRow }
        XCTAssertEqual(rows.map { $0.accessibilityIdentifier ?? "" },
                       ["air.newContact", "air.newGroup", "air.joinGroup"])
        XCTAssertTrue(rows.allSatisfy { $0.iconView != nil }, "every row has its glyph")
        let lines = rows.map { $0.subviews.filter { $0.accessibilityIdentifier == AirKit.rowHairlineIdentifier }.count }
        XCTAssertEqual(lines, [0, 1, 1])
        let card = try XCTUnwrap(rows.first?.superview?.superview)
        XCTAssertEqual(card.layer.cornerRadius, KQRadius.cardPhone)
        XCTAssertFalse(allViews(in: sheet.view).contains { $0 is AirButton }, "no buttons left on the sheet")

        let done = expectation(description: "the row acts once the sheet is closed")
        rows[1].sendActions(for: .touchUpInside)
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { done.fulfill() }
        wait(for: [done], timeout: 5)
        XCTAssertEqual(acted, ["air.newGroup"])
        XCTAssertNil(host.presentedViewController)
    }

    /// KHANDAQ (redesign v2, C02): a request is the kit's card: the glyph of a person in the action colour before the
    /// tag, the time in the second ink, then Decline and Accept side by side and as wide, Accept on the action's fill.
    func testARequestIsTheKitsCard() throws {
        let request = AirRequest(id: "r1", publicKey: String(repeating: "A1", count: 32), message: "Salam, it is Amina",
                                 timeText: "8:55", date: 100, kind: .contact)
        let cell = AirRequestCell(style: .default, reuseIdentifier: AirRequestCell.reuseIdentifier)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        window.addSubview(cell)
        window.isHidden = false
        defer { window.isHidden = true }
        cell.configure(with: request)
        let size = cell.contentView.systemLayoutSizeFitting(CGSize(width: 390, height: 0),
                                                            withHorizontalFittingPriority: .required,
                                                            verticalFittingPriority: .fittingSizeLevel)
        cell.frame = CGRect(x: 0, y: 0, width: 390, height: ceil(size.height))
        cell.layoutIfNeeded()
        let glyph = try XCTUnwrap(allViews(in: cell).compactMap { $0 as? UIImageView }
            .first { $0.tintColor == KQColor.accent && $0.image != nil })
        XCTAssertEqual(glyph.bounds.width, KQSize.icon, accuracy: 0.5)
        let time = try XCTUnwrap(labels(in: cell).first { $0.text == "8:55" })
        XCTAssertEqual(time.textColor, KQColor.ink2)
        let accept = try XCTUnwrap(allViews(in: cell).first { $0.accessibilityIdentifier == "air.request.accept" })
        let decline = try XCTUnwrap(allViews(in: cell).first { $0.accessibilityIdentifier == "air.request.decline" })
        let acceptFrame = accept.convert(accept.bounds, to: cell)
        let declineFrame = decline.convert(decline.bounds, to: cell)
        XCTAssertLessThan(declineFrame.maxX, acceptFrame.minX, "Decline first")
        XCTAssertEqual(acceptFrame.width, declineFrame.width, accuracy: 0.5)
        XCTAssertEqual(resolved(accept.backgroundColor, light), resolved(KQColor.accent, light))
        XCTAssertNotEqual(resolved(decline.backgroundColor, light), resolved(KQColor.accent, light))
        let glyphFrame = glyph.convert(glyph.bounds, to: cell)
        let tag = try XCTUnwrap(labels(in: cell).first { $0.text == String(localized: "air_request_tag") })
        XCTAssertEqual(tag.convert(tag.bounds, to: cell).minX - glyphFrame.maxX, KQSpace.x10, accuracy: 0.5)
    }

    /// KHANDAQ (redesign v2, C02): a heading of the list is the kit's .sec-cap: the section label in the second ink,
    /// its count too, 16 from the top and the side.
    func testASectionHeadingOfTheListIsTheKitsCaption() throws {
        let header = AirSectionHeaderView(reuseIdentifier: AirSectionHeaderView.reuseIdentifier)
        header.frame = CGRect(x: 0, y: 0, width: 390, height: 60)
        header.layoutIfNeeded()
        let section = KQFont.font(.sectionLabel)
        let heading = try XCTUnwrap(labels(in: header).first { $0.font.fontName == section.fontName })
        XCTAssertEqual(heading.textColor, KQColor.ink2)
        let frame = heading.convert(heading.bounds, to: header)
        XCTAssertEqual(frame.minX, KQSpace.x16, accuracy: 0.5)
        XCTAssertEqual(frame.minY, KQSpace.x16, accuracy: 0.5)
    }

    /// KHANDAQ (redesign v2, C02): the banner of the own name takes the kit's band: the sunken ground over a hairline,
    /// the pencil in the second ink 10 before the words, the words in the caption size in the second ink, Fix a link
    /// in the action colour, the cross kept.
    func testTheBannerOfTheOwnNameIsTheKitsBand() throws {
        let banner = OwnNameBannerView()
        let window = placed(banner, on: KQColor.surface, width: 390)
        defer { window.isHidden = true }
        banner.frame = CGRect(x: 0, y: 0, width: 390, height: 90)
        banner.layoutIfNeeded()
        XCTAssertEqual(resolved(banner.backgroundColor, light), resolved(KQColor.sunken, light))
        let words = try XCTUnwrap(labels(in: banner).first { $0.text == String(localized: "own_name_not_allowed") })
        XCTAssertEqual(words.textColor, KQColor.ink2)
        XCTAssertEqual(words.font.pointSize, KQFont.font(.caption).pointSize, accuracy: 0.01)
        let pencil = try XCTUnwrap(allViews(in: banner).compactMap { $0 as? UIImageView }
            .first { $0.tintColor == KQColor.ink2 && $0.image != nil })
        let pencilFrame = pencil.convert(pencil.bounds, to: banner)
        XCTAssertEqual(pencilFrame.minX, KQSpace.x16, accuracy: 0.5)
        XCTAssertEqual(words.convert(words.bounds, to: banner).minX - pencilFrame.maxX, KQSpace.x10, accuracy: 0.5)
        XCTAssertTrue(allViews(in: banner).contains { $0.accessibilityIdentifier == "air.own.name.close" })
        let line = resolved(KQColor.line, light)
        XCTAssertTrue(allViews(in: banner).contains {
            $0.bounds.height == KQStroke.hairline && resolved($0.backgroundColor, light) == line
        }, "no hairline under the band")
    }

    // MARK: - On a person's bars (task 56, APP-15 level 2b)

    /// KHANDAQ (task 56, APP-15 level 2b): on a person's bars the band of no network is a bar too, as the header it
    /// comes under, case by case of the vectors: its ground `bar`, its rule `bar-line`, its title `bar-ink`, its line
    /// and glyph `bar-ink-2`, the check of Back online `bar-live`.
    func testOnBarsTheBandOfNoNetworkStandsOnTheBar() throws {
        defer {
            KQBarCase.restore()
        }
        for bars in try KQPaletteTests.barCases() {
            bars.use()
            let band = AirNetworkBandView()
            let window = bars.placed(band, size: CGSize(width: 390, height: 80))
            defer {
                window.isHidden = true
            }
            band.show(.offline, animated: false)
            KQBarCase.settle(band)
            bars.expect(band.backgroundColor, is: .bar, "the ground of the band")
            bars.expect(try rule(of: band).backgroundColor, is: .barLine, "the rule of the band")
            let paragraph = try words(of: band)
            bars.expect(colour(of: paragraph, at: 0), is: .barInk, "the title of the band")
            bars.expect(colour(of: paragraph, at: paragraph.length - 1), is: .barInk2, "the line of the band")
            let icon = try glyph(of: band)
            bars.expect(icon.tintColor, is: .barInk2, "the glyph of no network")
            band.show(.backOnline, animated: false)
            bars.expect(icon.tintColor, is: .barLive, "the check of Back online")
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2b): on a person's bars the top of Chats stands on the bar from its top to the
    /// foot of its top row, and the field and the filters stay on the screens; while a search is typed the bar folds
    /// away with the row. The mark and the pen `bar-accent`, the word `bar-ink`, Lock `bar-ink-2`; pressed, a button of
    /// the bar shows its plate in `bar-selected` and its glyph in `bar-on-selected`. Cancel of the search stays the
    /// screens'.
    func testOnBarsTheTopOfChatsStandsOnTheBar() throws {
        defer {
            KQBarCase.restore()
        }
        for bars in try KQPaletteTests.barCases() {
            bars.use()
            let (header, window) = chatsTop(style: bars.style)
            defer {
                window.isHidden = true
            }
            let row = try topRow(of: header)
            let surface = KQBarCase.hex(KQBarCase.packed(KQColor.surface, bars.traits))
            func shown(atY y: CGFloat) -> UInt32? {
                return KQBarCase.shown(header, at: CGPoint(x: 2, y: y))
            }
            bars.expect(shown: shown(atY: 1), is: .bar, "the top of the header")
            bars.expect(shown: shown(atY: row.frame.midY), is: .bar, "the top row")
            XCTAssertEqual(shown(atY: row.frame.maxY + 3).map(KQBarCase.hex), surface,
                           "\(bars.name): the field stands on the bar")
            bars.expect(header.addButton.restingTint, is: .barAccent, "the pen")
            bars.expect(brandMark(of: header)?.tintColor, is: .barAccent, "the mark")
            bars.expect(header.brandWord.textColor, is: .barInk, "the word")
            bars.expect(colour(of: header.brandWord.attributedText, at: 0), is: .barInk, "the letters of the word")
            bars.expect(header.lockButton.restingTint, is: .barInk2, "Lock")
            header.addButton.isHighlighted = true
            bars.expect(header.addButton.backgroundColor, is: .barSelected, "the plate of the pressed pen")
            bars.expect(glyph(of: header.addButton)?.tintColor, is: .barOnSelected, "the glyph of the pressed pen")
            header.addButton.isHighlighted = false
            bars.expect(header.cancelButton.currentTitleColor, as: KQColor.ink, on: bars.traits,
                        "Cancel of the search")

            header.setSearching(true, animated: false)
            KQBarCase.settle(header)
            XCTAssertEqual(shown(atY: 10).map(KQBarCase.hex), surface,
                           "\(bars.name): the bar stays while a search is typed")
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2b, design/DESIGN.md "Your tile on a bar"): on a person's bars your tile without
    /// a photo stands in the bar's accent with your initials in the bar's ground, and the dot of your node online is
    /// the bar's live colour cut into the bar (its ring `bar`).
    func testOnBarsYourTileAndYourDotStandOnTheBar() throws {
        defer {
            KQBarCase.restore()
        }
        for bars in try KQPaletteTests.barCases() {
            bars.use()
            let you = AirSelfView()
            let window = bars.placed(you, size: CGSize(width: KQSize.targetIos, height: KQSize.targetIos))
            defer {
                window.isHidden = true
            }
            you.configure(name: "Book club", photo: nil)
            you.setNetwork(.direct, animated: false)
            KQBarCase.settle(you)
            let tile = try XCTUnwrap(you.tileView as? AirTileView, "\(bars.name): no tile")
            let shapes = (tile.layer.sublayers ?? []).compactMap { $0 as? CAShapeLayer }
            XCTAssertEqual(shapes.count, 2, "\(bars.name): the ground and the border of the tile")
            bars.expect(layer: shapes.first?.fillColor, is: .barAccent, "the ground of your tile")
            bars.expect(layer: shapes.last?.strokeColor, is: .barAccent, "the border of your tile")
            let initials = try XCTUnwrap(tile.subviews.compactMap { $0 as? UILabel }.first, "\(bars.name): no initials")
            bars.expect(initials.textColor, is: .bar, "your initials")
            XCTAssertTrue(you.showsOnlineDot, "\(bars.name): no dot while your node is online")
            let dot = try XCTUnwrap(you.subviews.compactMap { $0 as? AirOnlineDot }.first, "\(bars.name): no dot")
            bars.expect(dot.backgroundColor, is: .barLive, "the dot of your node")
            bars.expect(layer: dot.layer.borderColor, is: .bar, "the ring of the dot of your node")
        }
    }

    /// KHANDAQ (task 56, APP-15 level 2b): without bars (Air, a person's screens alone) the top of Chats, your tile and
    /// the band of no network keep the theme's own colours, as before the bars, on both sides: the header on the
    /// surface with no ground of a bar, the mark and the pen in the action colour, the word in ink, Lock in ink-2, a
    /// pressed button on `selected` in ink; your tile in ink with its initials in the ink's own colour, the dot in its
    /// own colour ringed in the surface; the band on the sunken ground over the rule, its title in ink and its line and
    /// glyph in ink-2.
    func testWithoutBarsTheTopOfChatsAndTheBandStayAsBefore() throws {
        defer {
            KQBarCase.restore()
        }
        let palettes = [KQPalette(theme: "air", black: false),
                        KQPalette(base: "air", black: false, light: KQSeeds(screens: 0xFFF4E0FF), dark: KQSeeds())]
        for (index, palette) in palettes.enumerated() {
            for style in [UIUserInterfaceStyle.light, .dark] {
                KQBarCase.use(palette, dark: style == .dark)
                let traits = UITraitCollection(userInterfaceStyle: style)
                let context = "palette \(index + 1), interface style \(style.rawValue)"
                func drawn(_ colour: UIColor) -> String {
                    return KQBarCase.hex(KQBarCase.packed(colour, traits))
                }
                func drawnLayer(_ colour: CGColor?) -> String? {
                    return colour.map { drawn(UIColor(cgColor: $0)) }
                }

                let (header, window) = chatsTop(style: style)
                defer {
                    window.isHidden = true
                }
                let row = try topRow(of: header)
                XCTAssertEqual(header.backgroundColor, KQColor.surface, context)
                XCTAssertEqual(KQBarCase.shown(header, at: CGPoint(x: 2, y: row.frame.midY)).map(KQBarCase.hex),
                               drawn(KQColor.surface), "\(context): the top row")
                XCTAssertEqual(header.addButton.restingTint, KQColor.accent, context)
                XCTAssertEqual(brandMark(of: header)?.tintColor, KQColor.accent, context)
                XCTAssertEqual(header.brandWord.textColor, KQColor.ink, context)
                XCTAssertEqual(header.lockButton.restingTint, KQColor.ink2, context)
                header.addButton.isHighlighted = true
                XCTAssertEqual(header.addButton.backgroundColor, KQColor.selected, context)
                XCTAssertEqual(glyph(of: header.addButton)?.tintColor, KQColor.ink, context)
                header.addButton.isHighlighted = false

                let tile = try XCTUnwrap(header.selfView.tileView as? AirTileView, context)
                let fill = (tile.layer.sublayers ?? []).compactMap { $0 as? CAShapeLayer }.first?.fillColor
                XCTAssertEqual(drawnLayer(fill), drawn(KQColor.ink), "\(context): your tile")
                XCTAssertEqual(tile.subviews.compactMap { $0 as? UILabel }.first?.textColor, KQColor.onInk, context)
                let dot = try XCTUnwrap(header.selfView.subviews.compactMap { $0 as? AirOnlineDot }.first, context)
                XCTAssertEqual(dot.backgroundColor, KQColor.liveDot, context)
                XCTAssertEqual(drawnLayer(dot.layer.borderColor), drawn(KQColor.surface),
                               "\(context): the ring of your dot")

                let band = AirNetworkBandView()
                let bandWindow = KQBarCase.placed(band, size: CGSize(width: 390, height: 80), style: style)
                defer {
                    bandWindow.isHidden = true
                }
                band.show(.offline, animated: false)
                KQBarCase.settle(band)
                XCTAssertEqual(band.backgroundColor, KQColor.sunken, context)
                XCTAssertEqual(try rule(of: band).backgroundColor, KQColor.line, context)
                let paragraph = try words(of: band)
                XCTAssertEqual(colour(of: paragraph, at: 0), KQColor.ink, context)
                XCTAssertEqual(colour(of: paragraph, at: paragraph.length - 1), KQColor.ink2, context)
                XCTAssertEqual(try glyph(of: band).tintColor, KQColor.ink2, context)
            }
        }
    }

    /// The top of Chats at the top of a page of the screens in a window of `style`, 390 wide, laid out at its own
    /// height: your tile with the dot of your node online, and Lock.
    private func chatsTop(style: UIUserInterfaceStyle) -> (AirHeaderView, UIWindow) {
        let page = UIView()
        page.backgroundColor = KQColor.surface
        let header = AirHeaderView()
        page.addSubview(header)
        header.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            header.topAnchor.constraint(equalTo: page.topAnchor),
            header.centerXAnchor.constraint(equalTo: page.centerXAnchor),
            header.widthAnchor.constraint(equalTo: page.widthAnchor),
        ])
        header.selfView.configure(name: "Book club", photo: nil)
        header.selfView.setNetwork(.direct, animated: false)
        header.setLockShown(true)
        let window = KQBarCase.placed(page, size: CGSize(width: 390, height: 300), style: style)
        return (header, window)
    }

    /// The row of the header that holds the word, your tile and the pen: the view of the header the word stands in.
    private func topRow(of header: AirHeaderView) throws -> UIView {
        var view: UIView = header.brandWord
        while let parent = view.superview, parent !== header {
            view = parent
        }
        XCTAssertTrue(view.superview === header, "the word is not in the header")
        return view
    }

    /// The Khandaq mark beside the word.
    private func brandMark(of header: AirHeaderView) -> UIImageView? {
        return (header.brandWord.superview as? UIStackView)?.arrangedSubviews.first as? UIImageView
    }

    /// The glyph of a button of the kit.
    private func glyph(of button: AirIconButton) -> UIImageView? {
        return button.subviews.compactMap { $0 as? UIImageView }.first
    }

    /// The glyph of the band of no network.
    private func glyph(of band: AirNetworkBandView) throws -> UIImageView {
        return try XCTUnwrap(allViews(in: band).compactMap { $0 as? UIImageView }.first { $0.image != nil }, "no glyph")
    }

    /// The rule at the foot of the band, a hairline.
    private func rule(of band: AirNetworkBandView) throws -> UIView {
        return try XCTUnwrap(band.subviews.filter { abs($0.bounds.height - KQStroke.hairline) < 0.01 }.last, "no rule")
    }

    /// The colour of the letter at `index` of `text`.
    private func colour(of text: NSAttributedString?, at index: Int) -> UIColor? {
        guard let text = text, index >= 0, index < text.length else {
            return nil
        }
        return text.attribute(.foregroundColor, at: index, effectiveRange: nil) as? UIColor
    }

    /// The words of the band, its title and its line one paragraph.
    private func words(of band: AirNetworkBandView) throws -> NSAttributedString {
        let label = try XCTUnwrap(labels(in: band).first { ($0.attributedText?.length ?? 0) > 0 }, "no words")
        return try XCTUnwrap(label.attributedText, "no words")
    }
}
