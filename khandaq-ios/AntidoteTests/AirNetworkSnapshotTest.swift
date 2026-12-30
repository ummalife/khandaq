// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 Our own node (redesign stage 3, E4): the Network screen while the app connects, with "Connect again",
 and with no network at all in the dark on the narrowest phone. On a restricted network (RU wave 1, C5),
 the Network screen and the line under the name. The in-app band (E22) over the top of a screen, light
 and dark, with the tile of the chat and with the dashed tile of a request. The band of no network
 (0.2.57) under the top of a screen: No network, light, dark and right to left, Connecting and Back
 online.
 */
class AirNetworkSnapshotTest: SnapshotBaseTest {
    private var window: UIWindow?
    /// KHANDAQ (task 45, NET-08): no node of the person's, as a new profile, whatever the simulator keeps: the row of
    /// Bootstrap nodes stays away.
    private let noOwnNodes = OwnNodesStore(support: FileManager.default.temporaryDirectory
        .appendingPathComponent("no-own-nodes-\(UUID().uuidString)", isDirectory: true))

    override func tearDown() {
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    func testNetworkWhileConnecting() {
        let controller = AirNetworkController(theme: theme, state: { .connecting }, reconnect: {}, ownNodes: noOwnNodes)
        host(controller, size: CGSize(width: 390, height: 600), style: .light)
        XCTAssertEqual(controller.report?.offersReconnect, true)
        verifyView(controller.view)
    }

    func testNetworkWithoutANetworkInTheDarkOnTheNarrowestPhone() {
        let controller = AirNetworkController(theme: theme, state: { .offline }, reconnect: {}, ownNodes: noOwnNodes)
        host(controller, size: CGSize(width: 320, height: 600), style: .dark)
        XCTAssertEqual(controller.report?.isAlarm, true)
        FBSnapshotVerifyView(controller.view, identifier: "dark-320")
    }

    /// RU wave 1 (C5): the one hint of a restricted network, on the Network screen.
    func testNetworkOnARestrictedNetwork() {
        let controller = AirNetworkController(theme: theme, state: { .restricted }, reconnect: {}, ownNodes: noOwnNodes)
        host(controller, size: CGSize(width: 390, height: 600), style: .light)
        XCTAssertEqual(controller.report?.offersReconnect, true)
        verifyView(controller.view)
    }

    /// RU wave 1 (C5): the top of the chat list on a restricted network. KHANDAQ (redesign v2, C02): the line under the
    /// name left the top bar (its words are VoiceOver's, on your photo); your photo shows no dot while your node is not
    /// online.
    func testTheTopBarOnARestrictedNetwork() {
        let controller = UIViewController()
        host(controller, size: CGSize(width: 390, height: 220), style: .light)
        let screen = controller.view!
        screen.backgroundColor = KQColor.surface
        let header = AirHeaderView()
        header.selfView.configure(name: "Samir Valiev", photo: nil)
        header.selfView.setNetwork(.restricted, animated: false)
        screen.addSubview(header)
        header.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            header.topAnchor.constraint(equalTo: screen.topAnchor),
            header.leadingAnchor.constraint(equalTo: screen.leadingAnchor),
            header.trailingAnchor.constraint(equalTo: screen.trailingAnchor),
        ])
        screen.setNeedsLayout()
        screen.layoutIfNeeded()
        screen.layoutIfNeeded()
        verifyView(screen)
    }

    func testTheBandOfAMessage() {
        let screen = bandScreen(title: "Amina Safina",
                                body: "See you at the station at 5:45, the train leaves at six sharp and the next one only at nine",
                                tile: .person(initials: "AS", tone: 2), style: .light)
        verifyView(screen)
    }

    func testTheBandOfARequestInTheDark() {
        let screen = bandScreen(title: "Incoming contact request", body: "Hello, this is Bilal from the study circle",
                                tile: .pending, style: .dark)
        FBSnapshotVerifyView(screen, identifier: "dark")
    }

    func testTheBandOfNoNetwork() {
        verifyView(networkBandScreen(.offline, style: .light))
    }

    func testTheBandOfNoNetworkInTheDark() {
        FBSnapshotVerifyView(networkBandScreen(.offline, style: .dark), identifier: "dark")
    }

    func testTheBandConnectingAndBackOnline() {
        FBSnapshotVerifyView(networkBandScreen(.connecting, style: .light), identifier: "connecting")
        FBSnapshotVerifyView(networkBandScreen(.backOnline, style: .dark), identifier: "back-online-dark")
    }

    /// KHANDAQ (task 56, APP-15 level 2b): the band of no network on a person's bars, a dark bar of the light side: its
    /// ground the bar, its rule the bar's line, its title in the bar's ink and its line and glyph in the bar's second
    /// ink.
    func testTheBandOfNoNetworkOnABar() {
        KQPalette.current = KQPaletteTests.withBars(light: 0x00675AFF, dark: nil)
        defer {
            KQPalette.current = KQPalette(theme: "air", black: false)
        }
        FBSnapshotVerifyView(networkBandScreen(.offline, style: .light), identifier: "bars")
    }

    /// The band of no network at the top of a screen, in a stack as the list and the conversations hold it.
    private func networkBandScreen(_ phase: AirNetworkNoticePhase, style: UIUserInterfaceStyle) -> UIView {
        let controller = UIViewController()
        host(controller, size: CGSize(width: 390, height: 120), style: style)
        let screen = controller.view!
        screen.backgroundColor = KQColor.surface
        let band = AirNetworkBandView()
        let stack = UIStackView(arrangedSubviews: [band])
        stack.axis = .vertical
        screen.addSubview(stack)
        stack.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: screen.topAnchor),
            stack.leadingAnchor.constraint(equalTo: screen.leadingAnchor),
            stack.trailingAnchor.constraint(equalTo: screen.trailingAnchor),
        ])
        band.show(phase, animated: false)
        screen.setNeedsLayout()
        screen.layoutIfNeeded()
        screen.layoutIfNeeded()
        return screen
    }

    /// The top of a screen with the band where the band's window puts it.
    private func bandScreen(title: String, body: String, tile: AirTileView.Style, style: UIUserInterfaceStyle) -> UIView {
        let controller = UIViewController()
        host(controller, size: CGSize(width: 390, height: 140), style: style)
        let screen = controller.view!
        screen.backgroundColor = KQColor.surface
        let band = NotificationBannerView(title: title, body: body, tile: tile, photo: nil, hint: String(localized: "air_banner_hint"))
        screen.addSubview(band)
        band.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            band.topAnchor.constraint(equalTo: screen.topAnchor, constant: KQSpace.x8),
            band.leadingAnchor.constraint(equalTo: screen.leadingAnchor, constant: KQSpace.x12),
            band.trailingAnchor.constraint(equalTo: screen.trailingAnchor, constant: -KQSpace.x12),
        ])
        screen.setNeedsLayout()
        screen.layoutIfNeeded()
        screen.layoutIfNeeded()
        return screen
    }

    /// In a window of its own, so the theme reaches every view as it does in the app.
    private func host(_ controller: UIViewController, size: CGSize, style: UIUserInterfaceStyle) {
        let window = UIWindow(frame: CGRect(origin: .zero, size: size))
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        controller.view.frame = window.bounds
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        // A label that wraps settles on the second pass, as it does in the app on the next frame.
        controller.view.layoutIfNeeded()
        self.window = window
    }
}
