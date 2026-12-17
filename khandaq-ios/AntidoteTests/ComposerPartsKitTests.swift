// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

private func allViews<T: UIView>(_ type: T.Type, in view: UIView) -> [T] {
    var found: [T] = []
    for subview in view.subviews {
        if let match = subview as? T {
            found.append(match)
        }
        found += allViews(type, in: subview)
    }
    return found
}

/// Whether two colours are one in the light and in the dark.
private func same(_ color: UIColor?, _ expected: UIColor) -> Bool {
    guard let color = color else {
        return false
    }
    for style in [UIUserInterfaceStyle.light, .dark] {
        let traits = UITraitCollection(userInterfaceStyle: style)
        if !color.resolvedColor(with: traits).isEqual(expected.resolvedColor(with: traits)) {
            return false
        }
    }
    return true
}

/// With TEST_RUNNER_COMPOSER_PARTS_SHOTS naming a folder, the picture of `view` in the light and in the dark is written
/// there as `name`-light.png and `name`-dark.png, for a look beside Android's; in any case nothing else changes.
private func shoot(_ view: UIView, named name: String) {
    guard let path = ProcessInfo.processInfo.environment["COMPOSER_PARTS_SHOTS"] else {
        return
    }
    let folder = URL(fileURLWithPath: path)
    try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    for (style, word) in [(UIUserInterfaceStyle.light, "light"), (.dark, "dark")] {
        view.overrideUserInterfaceStyle = style
        view.setNeedsLayout()
        view.layoutIfNeeded()
        let picture = UIGraphicsImageRenderer(bounds: view.bounds).image { context in
            view.layer.render(in: context.cgContext)
        }
        try? UIImagePNGRepresentation(picture)?.write(to: folder.appendingPathComponent("\(name)-\(word).png"))
    }
    view.overrideUserInterfaceStyle = .unspecified
}

/// KHANDAQ (redesign v2, C04; Android b0be0b1a4, ComposerPartsKitTest): parts of the composer with no mockup of
/// their own take the kit's roles. The members "@" offers in a group are the kit's member rows (.km-person): the
/// row's 10 by 14, a tile of 44, the name in personName, the handle in ink-2, the selected ground while pressed, a
/// hairline between two rows.
final class ComposerPartsKitTests: XCTestCase {
    func testTheMembersTheAtOffersAreTheKitsMemberRows() throws {
        let members = ["Bilal", "Chen", "Dana"].enumerated().map { index, name in
            AirGroupMember(peerId: UInt32(index + 1), name: name, publicKey: String(repeating: "A\(index)", count: 32),
                           role: .user, isOnline: index == 0, lastSeen: 0, isSelf: false)
        }
        let candidates = members.map { GroupMentionHelper.Candidate(member: $0, handle: $0.name.lowercased()) }
        let host = UIView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        let picker = AirMentionPickerView()
        host.addSubview(picker)
        picker.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            picker.leadingAnchor.constraint(equalTo: host.leadingAnchor),
            picker.trailingAnchor.constraint(equalTo: host.trailingAnchor),
            picker.bottomAnchor.constraint(equalTo: host.bottomAnchor),
        ])
        picker.show(candidates)
        host.layoutIfNeeded()
        picker.layoutIfNeeded()
        shoot(picker, named: "mention-rows")

        let rows = allViews(AirMentionRow.self, in: picker)
        XCTAssertEqual(rows.count, 3)
        for (index, row) in rows.enumerated() {
            let name = row.candidate.member.name
            let tile = try XCTUnwrap(allViews(AirTileView.self, in: row).first, "\(name): no tile")
            let tileFrame = tile.convert(tile.bounds, to: row)
            XCTAssertEqual(tileFrame.size, CGSize(width: KQSize.tileRow, height: KQSize.tileRow),
                           "\(name): the kit's tile-row")
            XCTAssertEqual(tileFrame.minX, KQSpacing.rowInline, accuracy: 0.5, "\(name): the row's 14 at its start")
            XCTAssertEqual(tileFrame.minY, KQSpacing.rowBlock, accuracy: 0.5, "\(name): the row's 10 over the tile")
            XCTAssertEqual(row.bounds.height, KQSize.tileRow + 2 * KQSpacing.rowBlock, accuracy: 0.5, name)

            let labels = allViews(UILabel.self, in: row)
            let nameLabel = try XCTUnwrap(labels.first { $0.text == name }, "\(name): no name")
            XCTAssertEqual(nameLabel.font, AirKit.label(use: .personName).font, "\(name): the name in personName")
            XCTAssertTrue(same(nameLabel.textColor, KQColor.ink), name)
            let handle = try XCTUnwrap(labels.first { $0.text == "@" + name.lowercased() }, "\(name): no handle")
            XCTAssertTrue(same(handle.textColor, KQColor.ink2), "\(name): the handle in ink-2")

            let rules = allViews(AirRowHairline.self, in: row)
            XCTAssertEqual(rules.count, 1, name)
            XCTAssertEqual(rules.first?.isHidden, index == 0,
                           "\(name): a hairline between two rows, none over the first")

            row.isHighlighted = true
            XCTAssertTrue(same(row.backgroundColor, KQColor.selected), "\(name): the row's press")
            row.isHighlighted = false
        }
    }
}
