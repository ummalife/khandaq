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

    /// KHANDAQ (redesign v2, C02; mockup list-light, list-dark): the kit's rows of the chat list, light and dark. A
    /// person online with the dot on the tile, pinned under two unread (the count in the pin's place), the time in the
    /// action colour; two in transit; a group's member before its message, a mention and five unread; a request still
    /// waiting; Saved Messages; a person through a relay; a muted chat whose last message was seen.
    /// Not a throwing test: its name names the reference images.
    func testTheRowsOfTheChatListInTheKitsLook() {
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        ThemeAppearance.chooseDensity(.regular, announce: false)
        verifyRows(AirRowDensityTests.rows(english: true), style: .light, identifier: "light")
        verifyRows(AirRowDensityTests.rows(english: true), style: .dark, identifier: "dark")
    }

    /// The same rows in an Arabic session: from the right, in the Arabic words and digits of the app. The words and the
    /// digits only, not AppLanguage.set: that turns every view of the process through UIView.appearance, which outlives
    /// the test, and a later test's window crashed in the layout engine on it (18.12.2026).
    func testTheRowsOfTheChatListInArabic() {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj")
            return
        }
        let savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        defer {
            UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        }
        UserDefaults.standard.set("ar", forKey: AppLanguage.storageKey)
        Bundle.setLanguageBundle(arabic)
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        ThemeAppearance.chooseDensity(.regular, announce: false)
        verifyRows(AirRowDensityTests.rows(english: false), style: .light, identifier: "arabic", rightToLeft: true)
    }

    /// KHANDAQ (TestFlight 143044): people of the Contacts page with photos of every shape (taller than wide, wider
    /// than tall, smaller than a point) and one without, light and dark: each tile keeps its side, the photo filling
    /// it, and each row its height; a tall photo had stretched its tile down the screen.
    func testTheRowsOfTheContactsPageWithPhotos() {
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        verifyContacts(english: true, style: .light, identifier: "contacts-light")
        verifyContacts(english: true, style: .dark, identifier: "contacts-dark")
    }

    /// The same people in an Arabic session, from the right (the words and the digits only, as the chat list's rows).
    func testTheRowsOfTheContactsPageWithPhotosInArabic() {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj")
            return
        }
        let savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        defer {
            UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        }
        UserDefaults.standard.set("ar", forKey: AppLanguage.storageKey)
        Bundle.setLanguageBundle(arabic)
        ThemeAppearance.openProfile(stored: nil, before: .light) { _ in }
        verifyContacts(english: false, style: .light, identifier: "contacts-arabic", rightToLeft: true)
    }

    /// The people one under the other on the ground of the page, in a window the width of a phone.
    private func verifyContacts(english: Bool, style: UIUserInterfaceStyle, identifier: String,
                                rightToLeft: Bool = false, file: StaticString = #filePath, line: UInt = #line) {
        let width: CGFloat = 390
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 900))
        window.overrideUserInterfaceStyle = style
        let ground = UIView()
        ground.backgroundColor = KQColor.surface
        window.addSubview(ground)
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        let people: [(String, String, AirReach, UIImage?)] = [
            ("AbdurRahman", "عبد الرحمن", .away(secondsAgo: 3600), AirTileShapeTests.picture(width: 60, height: 900)),
            ("Amina Safina", "أمينة صافينا", .direct, AirTileShapeTests.picture(width: 900, height: 60)),
            ("Yusuf Karimov", "يوسف كريموف", .relay, AirTileShapeTests.picture(width: 2, height: 2)),
            ("Omar Khasanov", "عمر حسانوف", .away(secondsAgo: 86400 * 2), nil),
        ]
        // The rows in a column as the page has them (a row lays itself out by its constraints, not by a frame).
        let rows = people.enumerated().map { index, values -> AirContactRow in
            let (name, arabicName, reach, photo) = values
            let person = AirContactPerson(publicKey: "\(index)", name: english ? name : arabicName, reach: reach,
                                          avatarData: nil, tone: index)
            return AirContactRow(person: person, photo: photo)
        }
        let column = UIStackView(arrangedSubviews: rows)
        column.axis = .vertical
        column.translatesAutoresizingMaskIntoConstraints = false
        ground.addSubview(column)
        NSLayoutConstraint.activate([
            column.topAnchor.constraint(equalTo: ground.topAnchor),
            column.leadingAnchor.constraint(equalTo: ground.leadingAnchor),
            column.widthAnchor.constraint(equalToConstant: width),
        ])
        if rightToLeft {
            column.forceRightToLeft()
        }
        let size = column.systemLayoutSizeFitting(CGSize(width: width, height: 0),
                                                  withHorizontalFittingPriority: .required,
                                                  verticalFittingPriority: .fittingSizeLevel)
        ground.frame = CGRect(x: 0, y: 0, width: width, height: size.height)
        ground.layoutIfNeeded()
        FBSnapshotVerifyView(ground, identifier: identifier, file: file, line: line)
    }

    private static func rows(english: Bool) -> [AirEntry] {
        func row(_ id: String, _ kind: AirEntry.Kind, _ title: (String, String), _ reach: AirReach, _ preview: (String, String),
                 style: AirEntry.PreviewStyle = .message, delivery: AirDelivery? = nil, time: (String, String),
                 transit: Int = 0, unread: Int = 0, tone: Int) -> AirEntry {
            return AirEntry(id: id, kind: kind, title: english ? title.0 : title.1, reach: reach,
                            preview: english ? preview.0 : preview.1, previewStyle: style, lastDelivery: delivery,
                            timeText: english ? time.0 : time.1, activity: 1, transitCount: transit, unreadCount: unread,
                            isFavorite: false, avatarData: nil, tone: tone)
        }
        var yusuf = row("p1", .direct, ("Yusuf Karimov", "يوسف كريموف"), .direct,
                        ("And the burner, if yours is in repair", "والموقد إن كان موقدك في التصليح"),
                        time: ("12:41", "١٢:٤١"), unread: 2, tone: 0)
        yusuf.pinOrder = 1
        let amina = row("p2", .direct, ("Amina Safina", "أمينة صافينا"), .away(secondsAgo: 1200),
                        ("And remind me how much water to take", "وذكّرني كم ماء نأخذ"), delivery: .transit,
                        time: ("12:31", "١٢:٣١"), transit: 2, tone: 1)
        var hike = row("g1", .group, ("Elbrus hike", "رحلة إلبروس"), .group(online: 4),
                       ("Take me with you!", "خذوني معكم!"), time: ("12:22", "١٢:٢٢"), unread: 5, tone: 2)
        hike.previewAuthor = english ? "Zayd" : "زيد"
        hike.mentionCount = 1
        let said = row("p3", .direct, ("Said Nuriev", "سعيد نورييف"), .pending,
                       (String(localized: "air_hint_request_sent"), String(localized: "air_hint_request_sent")), style: .hint,
                       time: ("11:02", "١١:٠٢"), tone: 3)
        let saved = row("s", .saved, (String(localized: "saved_messages_title"), String(localized: "saved_messages_title")),
                        .local, ("For Saturday: water 3 l, torch, power bank", "للسبت: ماء ٣ لتر، مصباح، بطارية"),
                        time: ("8:30", "٨:٣٠"), tone: 0)
        let omar = row("p4", .direct, ("Omar Khasanov", "عمر حسانوف"), .relay, ("Voice message, 0:42", "رسالة صوتية، ٠:٤٢"),
                       time: ("Yesterday", "أمس"), tone: 4)
        var khadija = row("p5", .direct, ("Khadija Yunusova", "خديجة يونسوفا"), .away(secondsAgo: 86400 * 3),
                          ("Thanks, it arrived", "شكرًا، وصلت"), delivery: .seen, time: ("Mon", "الإثنين"), tone: 5)
        khadija.isMuted = true
        return [yusuf, amina, hike, said, saved, omar, khadija]
    }

    /// The rows one under the other on the ground of the list, in a window the width of a phone, so the theme reaches
    /// every view as it does in the app.
    private func verifyRows(_ entries: [AirEntry], style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                            file: StaticString = #filePath, line: UInt = #line) {
        let width: CGFloat = 390
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 900))
        window.overrideUserInterfaceStyle = style
        let ground = UIView()
        ground.backgroundColor = KQColor.surface
        window.addSubview(ground)
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        var y: CGFloat = 0
        for entry in entries {
            let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
            ground.addSubview(cell)
            cell.configure(with: entry, photo: nil)
            if rightToLeft {
                cell.forceRightToLeft()
            }
            layoutAsTheLogDoes(cell, width: width)
            cell.frame.origin.y = y
            y += cell.frame.height
        }
        ground.frame = CGRect(x: 0, y: 0, width: width, height: y)
        ground.layoutIfNeeded()
        FBSnapshotVerifyView(ground, identifier: identifier, file: file, line: line)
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
