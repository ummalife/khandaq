// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C08, the kit's .id-act of requests; Android air_request_card with AirGlyphButton): the answers of a
 request card carry the kit's glyphs before their words, the cross before Decline in the action colour on its soft plate,
 the check before Accept (Join for an invitation, the same button) in the fill's words colour. With the glyphs the words
 of either answer still stand whole side by side in every language the app offers, on the narrowest phone.
 */
final class RequestCardGlyphsTests: XCTestCase {
    private let key = String(repeating: "A1", count: 32)
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        Bundle.setLanguageBundle(Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)))
        super.tearDown()
    }

    func testTheAnswersCarryTheKitsGlyphs() throws {
        let kinds: [(AirRequestKind, String, String)] = [
            (.contact, "air.request.accept", "air.request.decline"),
            (.member(name: "Said", group: "Elbrus"), "air.request.accept", "air.request.decline"),
            (.group(name: "Book club", inviter: "Amina", inviterOnline: true), "air.invite.join", "air.invite.decline"),
        ]
        // One cell through every kind, as the list reuses it.
        let cell = AirRequestCell(style: .default, reuseIdentifier: AirRequestCell.reuseIdentifier)
        for (kind, acceptIdentifier, declineIdentifier) in kinds {
            lay(cell, AirRequest(id: "r", publicKey: key, message: "Salam", timeText: "8:55", date: 1, kind: kind), width: 390)
            let accept = try XCTUnwrap(find(in: cell, identifier: acceptIdentifier) as? AirButton, "\(kind)")
            let decline = try XCTUnwrap(find(in: cell, identifier: declineIdentifier) as? AirButton, "\(kind)")

            let check = try XCTUnwrap(glyph(of: accept), "no glyph before Accept of \(kind)")
            XCTAssertEqual(check.image.flatMap(UIImagePNGRepresentation), AirIcon.image("check").flatMap(UIImagePNGRepresentation), "\(kind)")
            XCTAssertEqual(check.tintColor, KQColor.onAccent, "\(kind)")
            let cross = try XCTUnwrap(glyph(of: decline), "no glyph before Decline of \(kind)")
            XCTAssertEqual(cross.image.flatMap(UIImagePNGRepresentation), AirIcon.image("x").flatMap(UIImagePNGRepresentation), "\(kind)")
            XCTAssertEqual(cross.tintColor, KQColor.accent, "\(kind)")

            // The glyph stands before the words, in the reading direction of the card.
            let words = try XCTUnwrap(title(of: decline))
            XCTAssertLessThan(cross.convert(cross.bounds, to: decline).maxX, words.convert(words.bounds, to: decline).minX + 0.5)
            // VoiceOver still hears the words alone.
            XCTAssertEqual(decline.accessibilityLabel, words.text)
        }
    }

    func testTheAnswersKeepTheirWordsWholeInEveryLanguageOnTheNarrowestPhone() throws {
        var cut: [String] = []
        for language in AppLanguageList.offered {
            Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
            for kind in [AirRequestKind.contact, .group(name: "Book club", inviter: "Amina", inviterOnline: true)] {
                // Made in the language, as the list makes its cells after a change of language.
                let cell = AirRequestCell(style: .default, reuseIdentifier: AirRequestCell.reuseIdentifier)
                lay(cell, AirRequest(id: "r", publicKey: key, message: "", timeText: "8:55", date: 1, kind: kind), width: 320)
                for button in allViews(in: cell).compactMap({ $0 as? AirButton }) where !button.isHidden && button.window != nil {
                    guard let words = title(of: button), let text = words.text, !text.isEmpty else {
                        continue
                    }
                    let needed = (text as NSString).size(withAttributes: [.font: words.font as Any]).width
                    if needed * words.minimumScaleFactor > words.bounds.width + 0.5 {
                        cut.append("\(language): \(text) needs \(Int(needed * words.minimumScaleFactor)) of \(Int(words.bounds.width))")
                    }
                }
                cell.removeFromSuperview()
            }
        }
        XCTAssertEqual(cut, [], "an answer of the card is cut beside its glyph")
    }

    // MARK: - Helpers

    private func lay(_ cell: AirRequestCell, _ request: AirRequest, width: CGFloat) {
        if window == nil {
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 600))
            window.isHidden = false
            self.window = window
        }
        window?.frame = CGRect(x: 0, y: 0, width: width, height: 600)
        window?.addSubview(cell)
        cell.configure(with: request)
        let size = cell.contentView.systemLayoutSizeFitting(CGSize(width: width, height: 0),
                                                            withHorizontalFittingPriority: .required,
                                                            verticalFittingPriority: .fittingSizeLevel)
        cell.frame = CGRect(x: 0, y: 0, width: width, height: ceil(size.height))
        cell.setNeedsLayout()
        cell.layoutIfNeeded()
    }

    private func glyph(of button: AirButton) -> UIImageView? {
        return allViews(in: button).compactMap { $0 as? UIImageView }.first { !$0.isHidden && $0.image != nil }
    }

    private func title(of button: AirButton) -> UILabel? {
        return allViews(in: button).compactMap { $0 as? UILabel }.first { !$0.isHidden }
    }

    private func find(in root: UIView, identifier: String) -> UIView? {
        return allViews(in: root).first { $0.accessibilityIdentifier == identifier }
    }

    private func allViews(in root: UIView) -> [UIView] {
        return [root] + root.subviews.flatMap { allViews(in: $0) }
    }
}
