// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (redesign v2, C12; Android AirBand kinds REQUEST and INVITE on one AirBandView): a request and an invitation come
 on the same card as a message, its ground, hairline and close: a request on the dashed tile of somebody not answered
 yet, an invitation on the tile of who invites, a band that names nobody (No sender name) with its words alone; their
 words and what a tap opens stay theirs.
 */
final class InAppBandKindsTests: XCTestCase {
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testARequestComesOnTheCardWithTheDashedTile() throws {
        let band = shown(NotificationBannerView(title: String(localized: "notification_incoming_contact_request"),
                                                body: "Hello, it is Yusuf from the course", tile: .pending, photo: nil,
                                                hint: NotificationAction.openRequest(requestUniqueIdentifier: "r").bandHint))
        try assertTheCard(band)
        let tile = try XCTUnwrap(band.subviews.compactMap { $0 as? AirTileView }.first)
        XCTAssertFalse(tile.isHidden)
        XCTAssertTrue(tile.layer.sublayers?.contains { ($0 as? CAShapeLayer)?.lineDashPattern != nil } ?? false,
                      "the tile of a request is not dashed")
        XCTAssertEqual(band.accessibilityHint, String(localized: "air_banner_hint_request"))
        XCTAssertEqual(band.accessibilityLabel,
                       String(localized: "notification_incoming_contact_request") + ", Hello, it is Yusuf from the course")
    }

    func testAnInvitationComesOnTheCardWithTheTileOfWhoInvites() throws {
        let words = String(localized: "notification_group_invite_format", NameDisplay.isolate("Book club"))
        let band = shown(NotificationBannerView(title: "Amina Safina", body: words, tile: .person(initials: "AS", tone: 4),
                                                photo: nil,
                                                hint: NotificationAction.openGroupInvite(inviteIdentifier: "i").bandHint))
        try assertTheCard(band)
        let tile = try XCTUnwrap(band.subviews.compactMap { $0 as? AirTileView }.first)
        XCTAssertFalse(tile.isHidden)
        XCTAssertFalse(tile.layer.sublayers?.contains { ($0 as? CAShapeLayer)?.lineDashPattern != nil } ?? false,
                       "the tile of who invites is dashed")
        XCTAssertEqual(band.accessibilityHint, String(localized: "air_banner_hint_invite"))
    }

    func testABandThatNamesNobodyKeepsItsWordsAloneOnTheCard() throws {
        let band = shown(NotificationBannerView(title: "Khandaq", body: String(localized: "notification_group_invite"),
                                                tile: nil, photo: nil,
                                                hint: NotificationAction.openGroupInvite(inviteIdentifier: "i").bandHint))
        try assertTheCard(band)
        let tile = try XCTUnwrap(band.subviews.compactMap { $0 as? AirTileView }.first)
        XCTAssertTrue(tile.isHidden, "a band that names nobody shows a tile")
        let title = try XCTUnwrap(band.subviews.compactMap { $0 as? UILabel }.first)
        XCTAssertEqual(title.frame.minX, KQSpace.x16, accuracy: 0.5, "the words do not start at the card's edge")
    }

    // MARK: - Helpers

    /// The card of every kind: the surface, the phone card's radius, the hairline, the close at the end.
    private func assertTheCard(_ band: NotificationBannerView, file: StaticString = #file, line: UInt = #line) throws {
        let card = try XCTUnwrap(band.subviews.first, file: file, line: line)
        XCTAssertEqual(card.backgroundColor, KQColor.surface, file: file, line: line)
        XCTAssertEqual(card.layer.cornerRadius, KQRadius.cardPhone, file: file, line: line)
        XCTAssertEqual(card.layer.borderWidth, KQStroke.hairline, file: file, line: line)
        XCTAssertTrue(band.closeButton.isDescendant(of: band), file: file, line: line)
        XCTAssertEqual(band.accessibilityCustomActions?.map { $0.name }, [String(localized: "own_name_banner_close")],
                       file: file, line: line)
        XCTAssertEqual(band.accessibilityIdentifier, "air.banner", file: file, line: line)
    }

    private func shown(_ band: NotificationBannerView) -> NotificationBannerView {
        let controller = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 140))
        window.rootViewController = controller
        window.isHidden = false
        self.window = window
        controller.view.addSubview(band)
        band.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            band.topAnchor.constraint(equalTo: controller.view.topAnchor, constant: KQSpace.x8),
            band.leadingAnchor.constraint(equalTo: controller.view.leadingAnchor, constant: KQSpace.x12),
            band.trailingAnchor.constraint(equalTo: controller.view.trailingAnchor, constant: -KQSpace.x12),
        ])
        controller.view.layoutIfNeeded()
        controller.view.layoutIfNeeded()
        return band
    }
}
