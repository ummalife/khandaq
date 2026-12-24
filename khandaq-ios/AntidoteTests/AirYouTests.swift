// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 "You" (redesign stage 3, E17): the ID in its three parts, a new antispam that gives a new ID, and Log
 out that keeps the profile waiting for its password instead of logging straight back in. The flag is
 checked before anything else, so these tests never read or write the keychain.
 */
class AirYouTests: XCTestCase {
    private var loggedOutBefore = false

    override func setUp() {
        super.setUp()
        loggedOutBefore = SessionAutoLogin.isLoggedOutByUser
    }

    override func tearDown() {
        SessionAutoLogin.isLoggedOutByUser = loggedOutBefore
        super.tearDown()
    }

    func testAWholeIdSplitsIntoKeyAntispamAndCheck() {
        let parts = AirYouId.parts(of: OCTManagerMock.demoOwnAddress)
        XCTAssertEqual(parts?.key, String(OCTManagerMock.demoOwnAddress.prefix(64)))
        XCTAssertEqual(parts?.antispam, "1C0FFEE5")
        XCTAssertEqual(parts?.check, "4228")
    }

    func testAnIdInLowerCaseOrInGroupsSplitsTheSame() {
        let grouped = AirToxId.grouped(OCTManagerMock.demoOwnAddress.lowercased())
        XCTAssertEqual(AirYouId.parts(of: grouped), AirYouId.parts(of: OCTManagerMock.demoOwnAddress))
    }

    func testAnythingButAWholeIdHasNoParts() {
        XCTAssertNil(AirYouId.parts(of: ""))
        XCTAssertNil(AirYouId.parts(of: "123"))
        XCTAssertNil(AirYouId.parts(of: String(OCTManagerMock.demoOwnAddress.prefix(64))))
    }

    func testANewAntispamIsNeverTheOneInUse() {
        for current in [OCTToxNoSpam.min, OCTManagerMock.demoOwnAntispam, OCTToxNoSpam.max] {
            for _ in 0..<200 {
                XCTAssertNotEqual(AirYouId.newAntispam(replacing: current), current)
            }
        }
    }

    /// KHANDAQ (redesign v2, C10 qr; as Android): the kit's Make bigger under the words of the QR card, in the action
    /// colour, while there is a code; VoiceOver keeps the card's own hint; the words in every language.
    func testTheQrCardSaysMakeBiggerWhileThereIsACode() {
        let card = AirYouQrCard()
        XCTAssertTrue(card.biggerLine.isHidden, "Make bigger before there is a code")
        card.configure(link: "https://khandaq.org/u#abc")
        XCTAssertFalse(card.biggerLine.isHidden)
        XCTAssertEqual(card.biggerLabel.text, String(localized: "air_you_qr_bigger"))
        XCTAssertEqual(card.biggerLabel.textColor, KQColor.accent)
        XCTAssertEqual(card.accessibilityHint, String(localized: "air_you_qr_opens"))
        XCTAssertTrue(card.isAccessibilityElement, "the card is no longer one button")
        card.configure(link: nil)
        XCTAssertTrue(card.biggerLine.isHidden)
        assertTranslated(["air_you_qr_bigger"])
    }

    /// The demo world changes its ID as toxcore does, so the walk shows a real new ID: the same key,
    /// the new antispam, and a check that New contact accepts.
    func testTheDemoIdChangesWithItsAntispamAsToxcoreDoes() {
        let user = OCTSubmanagerUserMock()
        user.userAddress = OCTManagerMock.demoOwnAddress
        user.nospam = OCTManagerMock.demoOwnAntispam
        XCTAssertEqual(user.userAddress, OCTManagerMock.demoOwnAddress)
        XCTAssertTrue(AirToxId.checkMatches(user.userAddress))

        user.nospam = 0x0000_0001
        let parts = AirYouId.parts(of: user.userAddress)
        XCTAssertEqual(parts?.key, String(OCTManagerMock.demoOwnAddress.prefix(64)))
        XCTAssertEqual(parts?.antispam, "00000001")
        XCTAssertTrue(AirToxId.checkMatches(user.userAddress))
        XCTAssertNotEqual(user.userAddress, OCTManagerMock.demoOwnAddress)
    }

    /// The opening lays the tile over the card and the card over the tile with transforms alone.
    func testTheOpeningLaysOneFrameOverTheOther() {
        let tile = CGRect(x: 16, y: 58, width: 40, height: 40)
        let card = CGRect(x: 16, y: 116, width: 358, height: 358)
        let grow = AirYouTransition.transform(laying: tile, over: card)
        XCTAssertEqual(grow.a, 358.0 / 40.0, accuracy: 0.0001)
        XCTAssertEqual(grow.d, 358.0 / 40.0, accuracy: 0.0001)
        XCTAssertEqual(grow.tx, card.midX - tile.midX, accuracy: 0.0001)
        XCTAssertEqual(grow.ty, card.midY - tile.midY, accuracy: 0.0001)

        let shrink = AirYouTransition.transform(laying: card, over: tile)
        XCTAssertEqual(shrink.a * grow.a, 1, accuracy: 0.0001)
        XCTAssertEqual(shrink.ty, -grow.ty, accuracy: 0.0001)
    }

    func testLogOutOnYouKeepsTheProfileWaitingForItsPassword() {
        SessionAutoLogin.isLoggedOutByUser = true
        XCTAssertFalse(SessionAutoLogin.canAttemptAutoLogin())
    }

    func testTheWaitOutlivesARestartUntilALoginClearsIt() {
        SessionAutoLogin.isLoggedOutByUser = true
        // A fresh manager reads what the last run left, as the next start of the app does.
        XCTAssertTrue(UserDefaultsManager().loggedOutByUser)

        SessionAutoLogin.isLoggedOutByUser = false
        XCTAssertFalse(UserDefaultsManager().loggedOutByUser)
    }

    // MARK: - The host of the tests

    /// A profile folder of the test's own whose save is not encrypted: one that opens by itself.
    private func savedProfile() throws -> String {
        let folder = FileManager.default.temporaryDirectory
            .appendingPathComponent("autologin-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: folder)
        }
        let configuration = try XCTUnwrap(OCTManagerConfiguration.configurationWithBaseDirectory(folder.path))
        try Data(repeating: 0x5A, count: 64).write(to: URL(fileURLWithPath: configuration.fileStorage.pathForToxSaveFile))
        return folder.path
    }

    /// The host of the tests never opens a saved profile by itself, though the last profile is there and would open
    /// (a profile made by hand on the simulator logged in to the network in the middle of the runs and replaced the
    /// appearance the tests had set up); a normal start opens it, and a logout on You still keeps it waiting.
    func testTheTestHostOpensNoSavedProfileAndANormalStartDoes() throws {
        let path = try savedProfile()
        let normal = SessionAutoLogin.Launch(isTestHost: false, loggedOutByUser: false, lastProfilePath: path)
        XCTAssertTrue(SessionAutoLogin.canAttemptAutoLogin(in: normal), "a normal start opens the last profile")
        var host = normal
        host.isTestHost = true
        XCTAssertFalse(SessionAutoLogin.canAttemptAutoLogin(in: host), "the test host opens none")
        var loggedOut = normal
        loggedOut.loggedOutByUser = true
        XCTAssertFalse(SessionAutoLogin.canAttemptAutoLogin(in: loggedOut), "a logout on You keeps it waiting")
        var none = normal
        none.lastProfilePath = nil
        XCTAssertFalse(SessionAutoLogin.canAttemptAutoLogin(in: none), "no last profile, nothing to open")
    }

    /// This process is the host of the tests: the scheme's argument and XCTest's variable both say so, and a start of
    /// it opens no profile the simulator keeps.
    func testThisProcessIsTheTestHostAndOpensNoProfile() {
        XCTAssertTrue(ProcessInfo.processInfo.arguments.contains(SessionAutoLogin.testHostArgument), "the scheme's argument")
        XCTAssertNotNil(ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"])
        XCTAssertTrue(SessionAutoLogin.Launch.current.isTestHost)
        XCTAssertFalse(SessionAutoLogin.canAttemptAutoLogin())
    }

    // MARK: - The code (task 20, docs/DESIGN-my-profile.md section 4)

    /// The fixed ID of the desktop's and Android's tests of the page: a key, the antispam 297A3343, its check 5908.
    private static let fixedId = "DC43B11E32BDAFE763689CBFDC35F5A49DE19F8F68441D9FFFB8AEAE3A827951297A33435908"

    /// D3, 4.4: the card's code, drawn as the page draws it at 2x and 3x, reads back as the link at level M; every
    /// module is the same whole number of pixels, at least qr-module-min, with four modules of white round it.
    func testTheCodeOnTheCardScansAtTwoAndThreeTimes() throws {
        for name in [nil, String(repeating: "\u{0414}", count: 32)] {
            let link = KhandaqLink.ownLink(address: AirYouTests.fixedId, name: name)
            XCTAssertTrue(link.hasPrefix("https://khandaq.org/u#"), link)
            XCTAssertEqual(link.utf8.count, name == nil ? 107 : 194)
            let code = AirQRView()
            code.text = link
            code.side = KQSize.qrCompact
            code.frame = CGRect(origin: .zero, size: code.intrinsicContentSize)
            XCTAssertEqual(code.frame.width, KQSize.qrCompact)
            for scale in [CGFloat(2), 3] {
                let place = "\(name == nil ? "no name" : "long name") at \(scale)x"
                let image = try XCTUnwrap(code.picture(scale: scale).cgImage, place)
                XCTAssertEqual(image.width, Int(KQSize.qrCompact * scale), place)
                let detector = try XCTUnwrap(CIDetector(ofType: CIDetectorTypeQRCode, context: nil,
                                                         options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]))
                let found = detector.features(in: CIImage(cgImage: onWhite(image))).compactMap { $0 as? CIQRCodeFeature }
                XCTAssertEqual(found.map { $0.messageString ?? "" }, [link], place)
                XCTAssertEqual(found.first?.symbolDescriptor?.errorCorrectionLevel, .levelM, place)

                let gray = grayPixels(image)
                let modules = code.moduleCount
                let dark = darkBounds(gray, side: image.width)
                XCTAssertEqual(dark.width, dark.height, place)
                XCTAssertEqual(dark.width % modules, 0, place)
                let pitch = dark.width / modules
                XCTAssertGreaterThanOrEqual(CGFloat(pitch), KQSize.qrModuleMin * scale, place)
                let quiet = AirQRView.quietModules * pitch
                XCTAssertGreaterThanOrEqual(dark.minX, quiet, place)
                XCTAssertGreaterThanOrEqual(dark.minY, quiet, place)
                XCTAssertGreaterThanOrEqual(image.width - dark.maxX, quiet, place)
                XCTAssertGreaterThanOrEqual(image.height - dark.maxY, quiet, place)
                // Every module one colour inside: none blurs into the next.
                var whole = true
                for my in 0..<modules {
                    for mx in 0..<modules {
                        let first = gray[(dark.minY + my * pitch) * image.width + dark.minX + mx * pitch] < 128
                        for y in 0..<pitch {
                            for x in 0..<pitch where (gray[(dark.minY + my * pitch + y) * image.width + dark.minX + mx * pitch + x] < 128) != first {
                                whole = false
                            }
                        }
                    }
                }
                XCTAssertTrue(whole, place)
            }
        }
    }

    /// F6: the symbol is CoreImage's at level M, as the page drew it before, without CI's own margin.
    func testTheSymbolIsTheOneOfToday() throws {
        let link = KhandaqLink.ownLink(address: AirYouTests.fixedId, name: nil)
        let symbol = try XCTUnwrap(AirQRSymbol(text: link))
        // 107 bytes at level M with CI's mixed segments: version 5 to 7.
        XCTAssertTrue([37, 41, 45].contains(symbol.count), "\(symbol.count)")
        // The finder pattern in the top left corner: a dark ring of 7, a light ring, a dark 3 x 3.
        XCTAssertTrue(symbol.isDark(x: 0, y: 0))
        XCTAssertTrue(symbol.isDark(x: 6, y: 6))
        XCTAssertFalse(symbol.isDark(x: 1, y: 1))
        XCTAssertTrue(symbol.isDark(x: 3, y: 3))
        XCTAssertFalse(symbol.isDark(x: 7, y: 7))
        XCTAssertNil(AirQRSymbol(text: ""))
    }

    /// 4.2, 4.3: whole modules; a code too large for its side grows instead of shrinking; the full-screen side is
    /// whole modules up to qr-max and never under the compact side.
    func testTheSidesAreWholeModules() {
        XCTAssertEqual(AirQRView.side(for: 41, wanted: 160, least: 2), 160)
        XCTAssertEqual(AirQRView.side(for: 177, wanted: 160, least: 2), CGFloat(177 + 8) * 2)
        XCTAssertEqual(AirQRView.side(for: 0, wanted: 160, least: 2), 160)
        XCTAssertEqual(AirQRView.modulePixels(modules: 45, sidePixels: 480), 9)
        XCTAssertEqual(AirQRView.modulePixels(modules: 400, sidePixels: 160), 1)
        // A 390 pt phone at 3x: 342 pt of room.
        let side = AirQRView.fullSide(modules: 41, room: 342, max: KQSize.qrMax, least: KQSize.qrCompact, scale: 3)
        XCTAssertEqual((side * 3).truncatingRemainder(dividingBy: 49), 0)
        XCTAssertLessThanOrEqual(side, 342)
        XCTAssertGreaterThan(side, 342 - 49.0 / 3)
        XCTAssertLessThanOrEqual(AirQRView.fullSide(modules: 53, room: 1000, max: KQSize.qrMax, least: KQSize.qrCompact, scale: 2), KQSize.qrMax)
        XCTAssertEqual(AirQRView.fullSide(modules: 53, room: 100, max: KQSize.qrMax, least: KQSize.qrCompact, scale: 2), KQSize.qrCompact)
    }

    /// 2.1 item 4: four tiles a row when every label stands, else two, else one.
    func testTheTilesStandFourTwoOrOneARow() {
        XCTAssertEqual(AirYouTiles.columns(width: 358, gap: 8) { $0 >= 80 }, 4)
        XCTAssertEqual(AirYouTiles.columns(width: 358, gap: 8) { $0 >= 120 }, 2)
        XCTAssertEqual(AirYouTiles.columns(width: 358, gap: 8) { $0 >= 300 }, 1)
        let font = KQFont.font(.caption)
        let word = ceil(("Поделиться" as NSString).size(withAttributes: [.font: font]).width)
        XCTAssertFalse(AirYouTiles.labelFits("Поделиться профилем", font: font, width: word - 1, lines: 9))
        XCTAssertTrue(AirYouTiles.labelFits("Поделиться профилем", font: font, width: word + 1, lines: 2))
        XCTAssertFalse(AirYouTiles.labelFits("x", font: font, width: 0, lines: 2))
    }

    /// The picture on white, as a camera sees the card on the page.
    private func onWhite(_ image: CGImage) -> CGImage {
        let context = CGContext(data: nil, width: image.width, height: image.height, bitsPerComponent: 8, bytesPerRow: 0,
                                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        context?.setFillColor(UIColor.white.cgColor)
        context?.fill(CGRect(x: 0, y: 0, width: image.width, height: image.height))
        context?.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
        return context?.makeImage() ?? image
    }

    /// The gray of every pixel of the picture on white, the top row first.
    private func grayPixels(_ image: CGImage) -> [UInt8] {
        var pixels = [UInt8](repeating: 255, count: image.width * image.height)
        pixels.withUnsafeMutableBytes { buffer in
            let context = CGContext(data: buffer.baseAddress, width: image.width, height: image.height, bitsPerComponent: 8,
                                    bytesPerRow: image.width, space: CGColorSpaceCreateDeviceGray(),
                                    bitmapInfo: CGImageAlphaInfo.none.rawValue)
            context?.setFillColor(UIColor.white.cgColor)
            context?.fill(CGRect(x: 0, y: 0, width: image.width, height: image.height))
            context?.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
        }
        return pixels
    }

    /// The box of the dark pixels: (minX, minY) the first, (maxX, maxY) one past the last.
    private func darkBounds(_ gray: [UInt8], side: Int) -> (minX: Int, minY: Int, maxX: Int, maxY: Int, width: Int, height: Int) {
        var minX = Int.max, minY = Int.max, maxX = -1, maxY = -1
        for y in 0..<side {
            for x in 0..<side where gray[y * side + x] < 128 {
                minX = min(minX, x)
                minY = min(minY, y)
                maxX = max(maxX, x + 1)
                maxY = max(maxY, y + 1)
            }
        }
        return (minX, minY, maxX, maxY, maxX - minX, maxY - minY)
    }
}

/**
 KHANDAQ (ideas 1): the first page of first launch takes an optional photo beside the name, made into the
 avatar Tox carries as You makes one, and the profile made from the page keeps it as its avatar.
 */
final class AirFirstPhotoTests: XCTestCase {
    private final class AvatarUser: OCTSubmanagerUserMock {
        var avatar: Data?
        var avatarWrites = 0

        override func setUserAvatar(_ avatar: Data?) throws {
            self.avatar = avatar
            avatarWrites += 1
        }

        override func userAvatar() -> Data? {
            return avatar
        }
    }

    /// KHANDAQ (redesign v2, C01 `start`): the photo stands large in the middle of the hero over the title, the camera
    /// badge on it opens what the photo opens, Add a photo stands under it, and the name's field under its label.
    func testTheNamePageHasThePhotoOverTheTitleAndAddAPhoto() throws {
        let page = AirFirstNameController()
        page.loadViewIfNeeded()
        let tile = try XCTUnwrap(view("air.first.photo", in: page) as? AirYouPhotoButton)
        XCTAssertTrue(tile.isDescendant(of: page.header), "the photo is not in the page's hero")
        XCTAssertFalse(page.nameField.isDescendant(of: page.header), "the field stands in the hero")
        XCTAssertTrue(page.nameField.superview?.superview is AirLabelledField, "the field has no label over it")
        XCTAssertEqual(tile.accessibilityLabel, String(localized: "air_you_photo"))
        XCTAssertEqual(tile.accessibilityHint, String(localized: "air_first_photo_hint"))
        let badge = try XCTUnwrap(view("air.first.photo.badge", in: page) as? UIControl)
        XCTAssertFalse(badge.isAccessibilityElement, "VoiceOver hears the photo twice")
        XCTAssertEqual(badge.actions(forTarget: page, forControlEvent: .touchUpInside),
                       tile.actions(forTarget: page, forControlEvent: .touchUpInside))
        XCTAssertEqual(view("air.first.photo.action", in: page)?.accessibilityLabel, String(localized: "air_first_photo_add"))
        XCTAssertNil(page.photo)
        assertTranslated(["air_first_photo_add", "air_first_photo_remove", "air_first_photo_hint"])
    }

    /// KHANDAQ (redesign v2, C01, C10): the camera badge is a disc of the action colour in a ring of the page's colour,
    /// round as the kit and Android draw it. Drawn as the snapshot tests draw (layer.render(in:)), nothing of the ring
    /// stands past its circle: a layer's border on its rounded corners did, as straight ends on its four sides, a light
    /// notch on the photo under it.
    func testTheCameraBadgeIsARoundDiscInARingAsTheSnapshotsDrawIt() {
        let badge = AirPhotoBadge()
        let target = KQSize.targetIos
        badge.frame = CGRect(x: 0, y: 0, width: target, height: target)
        badge.layoutIfNeeded()
        let format = UIGraphicsImageRendererFormat()
        format.scale = 3
        format.preferredRange = .standard
        let picture = UIGraphicsImageRenderer(bounds: badge.bounds, format: format).image { context in
            UIColor(red: 1, green: 0, blue: 0, alpha: 1).setFill()
            context.fill(badge.bounds)
            badge.layer.render(in: context.cgContext)
        }
        let center = target / 2
        let radius = AirPhotoBadge.disc / 2
        func at(_ x: CGFloat, _ y: CGFloat) -> [UInt8] {
            return pixel(of: picture, x: Int(x * 3), y: Int(y * 3))
        }
        func rgba(_ color: UIColor) -> [Int] {
            var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
            color.resolvedColor(with: badge.traitCollection).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
            return [red, green, blue, alpha].map { Int(($0 * 255).rounded()) }
        }
        // The ring at the top of the circle, and the disc between it and the camera.
        assertColor(at(center, center - radius + AirPhotoBadge.ring / 2), rgba(KQColor.bg), "the ring")
        assertColor(at(center, center - radius + AirPhotoBadge.ring + 2), rgba(KQColor.accent), "the disc")
        // Past the circle, 8 points along each side from its middle, where the straight ends stood: the ground.
        let along: CGFloat = 8
        let past = (radius * radius - along * along).squareRoot() + 1.2
        for (x, y, edge) in [(center + along, center - past, "top"), (center - along, center + past, "bottom"),
                             (center - past, center - along, "left"), (center + past, center + along, "right")] {
            assertColor(at(x, y), [255, 0, 0, 255], "past the circle on the \(edge)")
        }
    }

    /// KHANDAQ (redesign v2, C01): the step stands at the top of the page as two bars and "Step N of 2", not in the bar;
    /// the ID page that follows has none, its title in the bar and Done there.
    func testFirstLaunchCountsTwoStepsInThePageAndTheIdPageNone() throws {
        let name = AirFirstNameController()
        name.loadViewIfNeeded()
        let progress = try XCTUnwrap(view("air.step.progress", in: name))
        XCTAssertEqual(progress.accessibilityLabel, String(localized: "air_first_step_format", 1, 2))
        XCTAssertTrue(progress.isDescendant(of: name.column), "the step is not in the page")
        XCTAssertFalse(name.navigationItem.titleView is AirStepProgressView, "the step is still in the bar")

        let password = AirPasswordChoiceController(step: 2, mainTitle: String(localized: "air_first_create"))
        password.loadViewIfNeeded()
        XCTAssertEqual(view("air.step.progress", in: password)?.accessibilityLabel, String(localized: "air_first_step_format", 2, 2))

        let address = String(repeating: "A1B2", count: 19)
        let id = AirIdReadyController(address: address, link: "https://example.invalid/#x", name: "Samir")
        id.loadViewIfNeeded()
        XCTAssertNil(view("air.step.progress", in: id), "the ID page counts a step")
        XCTAssertEqual(id.title, String(localized: "air_first_id_title"))
        XCTAssertEqual(id.titleLabel.text, "Samir")
        var done = 0
        id.onDone = { done += 1 }
        let doneItem = try XCTUnwrap(id.navigationItem.rightBarButtonItem)
        XCTAssertEqual(doneItem.title, String(localized: "change_password_done"))
        _ = (doneItem.target as AnyObject?)?.perform(doneItem.action)
        XCTAssertEqual(done, 1)

        var copied: [String] = []
        id.copyText = { copied.append($0) }
        let copy = try XCTUnwrap(view("air.first.copy", in: id) as? UIControl)
        copy.sendActions(for: .touchUpInside)
        XCTAssertEqual(copied, [address])
        XCTAssertNotNil(view("air.first.share", in: id))
        XCTAssertEqual(id.idView.card.keyLabel.text?.replacingOccurrences(of: " ", with: ""), address)
    }

    /// KHANDAQ (redesign v2, C01 `createPassword`): the other way is a link under what the way taken means; without a
    /// password the fields go, nothing is waited for, and Set a password brings them back.
    func testThePasswordPageOffersTheOtherWayAsALinkAndSaysWhatItMeans() throws {
        let page = AirPasswordChoiceController(step: 2, mainTitle: String(localized: "air_first_create"))
        page.loadViewIfNeeded()
        var chosen: [AirPasswordChoiceController.Choice] = []
        page.onChoose = { chosen.append($0) }
        let skip = try XCTUnwrap(view("air.first.password.skip", in: page) as? UIControl)
        let set = try XCTUnwrap(view("air.first.password.set", in: page) as? UIControl)
        let mode = try XCTUnwrap(view("air.first.password.mode", in: page) as? UILabel)
        XCTAssertFalse(skip.isHidden)
        XCTAssertTrue(set.isHidden)
        XCTAssertEqual(mode.text, String(localized: "air_first_password_set_detail"))
        XCTAssertFalse(page.mainButton.isEnabled, "Create waits for no password")

        skip.sendActions(for: .touchUpInside)
        XCTAssertTrue(skip.isHidden)
        XCTAssertFalse(set.isHidden)
        XCTAssertEqual(mode.text, String(localized: "air_first_password_skip_detail"))
        XCTAssertTrue(page.mainButton.isEnabled, "without a password nothing is waited for")
        page.mainTapped()
        XCTAssertEqual(chosen, [.deviceKey])

        set.sendActions(for: .touchUpInside)
        XCTAssertFalse(skip.isHidden)
        XCTAssertEqual(mode.text, String(localized: "air_first_password_set_detail"))
        XCTAssertFalse(page.mainButton.isEnabled)
    }

    /// KHANDAQ (APP-13 i12, docs/SPOKEN.md sections 4 and 5): the link tapped goes and VoiceOver's focus goes to the
    /// link in its place, as a control that goes gives its focus to the one that takes its place; then, after what
    /// VoiceOver says of that link, what the way taken means. The focus stayed on the link that went, and the words
    /// were said over VoiceOver's own; the page says nothing as it opens.
    func testTheOtherWayTakesTheFocusOfTheLinkThatWentAndThenSaysWhatItMeans() throws {
        var told: [(UIAccessibilityNotifications, Any?)] = []
        let before = AirStepController.post
        AirStepController.post = { told.append(($0, $1)) }
        defer {
            AirStepController.post = before
        }
        let page = AirPasswordChoiceController(step: 2, mainTitle: String(localized: "air_first_create"))
        page.loadViewIfNeeded()
        XCTAssertTrue(told.isEmpty, "the page said something as it opened")
        let skip = try XCTUnwrap(view("air.first.password.skip", in: page) as? UIControl)
        let set = try XCTUnwrap(view("air.first.password.set", in: page) as? UIControl)
        for (tapped, coming, meaning) in [(skip, set, "air_first_password_skip_detail"),
                                          (set, skip, "air_first_password_set_detail")] {
            told = []
            tapped.sendActions(for: .touchUpInside)
            XCTAssertTrue(tapped.isHidden)
            XCTAssertEqual(told.map { $0.0 }, [UIAccessibilityLayoutChangedNotification,
                                               UIAccessibilityAnnouncementNotification], meaning)
            XCTAssertTrue((told.first?.1 as? UIView) === coming, "the focus stayed on the link that went: \(meaning)")
            XCTAssertTrue((told.last?.1 as? NSAttributedString)?.isEqual(to: TheirVideosAskedFor.queued(
                String(localized: String.LocalizationValue(meaning)))) ?? false,
                          "what the way means was said over what VoiceOver was saying: \(meaning)")
        }
    }

    /// KHANDAQ (18.12.2026, first launch on iOS 27): what keeps to the bottom of the name page (Move a profile, the
    /// invitation link) stands in sight above the bar with Next when the page opens. The page was as tall as the whole
    /// screen over the bar, the status bar and the navigation bar included, so its bottom went under the bar by them.
    func testTheBottomOfTheNamePageStandsAboveTheBar() throws {
        let page = AirFirstNameController()
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = PortraitNavigationController(rootViewController: page)
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        window.layoutIfNeeded()
        let scroll = page.scroll
        XCTAssertGreaterThan(scroll.adjustedContentInset.top, 0, "nothing over the column: the test shows nothing")
        // The page as it opens: at its top.
        scroll.setContentOffset(CGPoint(x: 0, y: -scroll.adjustedContentInset.top), animated: false)
        window.layoutIfNeeded()
        let move = try XCTUnwrap(view("air.first.move", in: page))
        let last = try XCTUnwrap(page.column.arrangedSubviews.last)
        let barTop = page.bar.frame.minY
        XCTAssertLessThanOrEqual(move.convert(move.bounds, to: page.view).maxY, barTop,
                                 "Move a profile stands under the bar")
        XCTAssertEqual(last.convert(last.bounds, to: page.view).maxY, barTop - KQSpace.x32, accuracy: 1,
                       "the bottom of the page is not where its margin leaves it over the bar")
        XCTAssertLessThanOrEqual(scroll.contentSize.height + scroll.adjustedContentInset.top
                                 + scroll.adjustedContentInset.bottom, scroll.bounds.height + 1,
                                 "a page with room for all of it scrolls")
    }

    /// The photo library with the square crop of You. No camera here: it would ask for its permission
    /// during first launch, and the library asks for none.
    func testTheTileOpensTheLibraryWithTheSquareCrop() throws {
        let page = AirFirstNameController()
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = page
        window.isHidden = false
        defer {
            window.isHidden = true
        }
        page.loadViewIfNeeded()
        let tile = try XCTUnwrap(view("air.first.photo", in: page) as? UIControl)

        tile.sendActions(for: .touchUpInside)

        // The library comes from another process: the picker stands in only once its view has come, and it
        // goes away within the test, after its presentation (a dismissal cut into it is dropped).
        let deadline = Date().addingTimeInterval(10)
        while (page.presentedViewController == nil || page.presentedViewController?.isBeingPresented == true) && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        let picker = try XCTUnwrap(page.presentedViewController as? UIImagePickerController, "the tile opened nothing")
        XCTAssertEqual(picker.sourceType, .photoLibrary)
        XCTAssertTrue(picker.allowsEditing)
        XCTAssertTrue((picker.delegate as AnyObject?) === page)

        let gone = expectation(description: "the library went away")
        picker.dismiss(animated: false) {
            gone.fulfill()
        }
        wait(for: [gone], timeout: 5)
    }

    /// The crop the person made wins over the whole photo, and Next hands the avatar on with the name.
    func testAPickedPhotoGoesOnWithTheName() throws {
        let page = AirFirstNameController()
        page.loadViewIfNeeded()
        var handed: [(String, Data?)] = []
        page.onNext = { handed.append(($0, $1)) }

        page.imagePickerController(UIImagePickerController(), didFinishPickingMediaWithInfo: [
            UIImagePickerControllerEditedImage: stripes([(100, .red)], height: 100),
            UIImagePickerControllerOriginalImage: stripes([(300, .blue)], height: 200),
        ])

        let photo = try XCTUnwrap(page.photo)
        XCTAssertEqual(UIImage(data: photo)?.size, CGSize(width: 100, height: 100))
        assertColor(pixel(of: try XCTUnwrap(UIImage(data: photo)), x: 50, y: 50), [255, 0, 0])
        XCTAssertEqual(view("air.first.photo.action", in: page)?.accessibilityLabel, String(localized: "air_first_photo_remove"))

        page.nameField.text = "  Amina "
        page.mainTapped()
        XCTAssertEqual(handed.count, 1)
        XCTAssertEqual(handed.first?.0, "Amina")
        XCTAssertEqual(handed.first?.1, photo)
    }

    /// The photo is optional: Next goes on without one, and Remove the photo takes a chosen one away.
    func testThePhotoCanBeSkippedOrRemoved() throws {
        let page = AirFirstNameController()
        page.loadViewIfNeeded()
        var handed: [(String, Data?)] = []
        page.onNext = { handed.append(($0, $1)) }
        page.nameField.text = "Amina"
        page.mainTapped()
        XCTAssertEqual(handed.count, 1)
        XCTAssertNil(handed.last?.1 ?? nil, "a photo went on that nobody chose")

        XCTAssertTrue(page.takePhoto(stripes([(80, .red)], height: 80)))
        XCTAssertNotNil(page.photo)
        let action = try XCTUnwrap(view("air.first.photo.action", in: page) as? UIControl)
        action.sendActions(for: .touchUpInside)
        XCTAssertNil(page.photo)
        XCTAssertNil(page.presentedViewController, "Remove the photo opened the library")
        XCTAssertEqual(action.accessibilityLabel, String(localized: "air_first_photo_add"))
        page.mainTapped()
        XCTAssertEqual(handed.count, 2)
        XCTAssertNil(handed.last?.1 ?? nil, "a removed photo still went on")
    }

    /// The new profile keeps the name, and the photo as its avatar; a skipped photo writes no avatar.
    func testTheProfileKeepsTheNameAndThePhoto() {
        let photo = Data([0x89, 0x50, 0x4E, 0x47])
        let user = AvatarUser()
        AirFirstNameController.keep(name: "Amina", photo: photo, in: user)
        XCTAssertEqual(user.userName(), "Amina")
        XCTAssertEqual(user.userAvatar(), photo)

        let skipped = AvatarUser()
        AirFirstNameController.keep(name: "Amina", photo: nil, in: skipped)
        XCTAssertEqual(skipped.userName(), "Amina")
        XCTAssertEqual(skipped.avatarWrites, 0)
    }

    /// A photo that is not square loses its sides (or top and bottom) to the middle square, as on You.
    func testAWidePhotoKeepsItsMiddleSquare() throws {
        let wide = stripes([(50, .red), (200, .green), (50, .blue)], height: 200)
        let square = AirAvatarImage.square(wide)
        XCTAssertEqual(square.size, CGSize(width: 200, height: 200))
        for x in [2, 100, 197] {
            assertColor(pixel(of: square, x: x, y: 100), [0, 255, 0], "x \(x)")
        }
        let already = stripes([(64, .red)], height: 64)
        XCTAssertTrue(AirAvatarImage.square(already) === already)
    }

    /// However large the photo, the avatar stays within what Tox carries.
    func testALargePhotoFitsWhatToxCarries() throws {
        let data = try AirAvatarImage.pngData(AirAvatarImage.square(noise(width: 600, height: 400)))
        XCTAssertLessThanOrEqual(OCTToxFileSize(data.count), kOCTManagerMaxAvatarSize)
        let image = try XCTUnwrap(UIImage(data: data))
        XCTAssertEqual(image.size.width, image.size.height)
        XCTAssertGreaterThan(image.size.width, 64)
    }

    // MARK: - Helpers

    private func view(_ identifier: String, in page: UIViewController) -> UIView? {
        var queue: [UIView] = [page.view]
        while !queue.isEmpty {
            let view = queue.removeFirst()
            if view.accessibilityIdentifier == identifier {
                return view
            }
            queue.append(contentsOf: view.subviews)
        }
        return nil
    }

    /// Bands of colour from the leading edge, each its width wide, at scale 1.
    private func stripes(_ bands: [(CGFloat, UIColor)], height: CGFloat) -> UIImage {
        let width = bands.reduce(0) { $0 + $1.0 }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format).image { context in
            var x: CGFloat = 0
            for (bandWidth, color) in bands {
                color.setFill()
                context.fill(CGRect(x: x, y: 0, width: bandWidth, height: height))
                x += bandWidth
            }
        }
    }

    /// Opaque noise, which PNG cannot pack small.
    private func noise(width: Int, height: Int) -> UIImage {
        var bytes = [UInt8](repeating: 255, count: width * height * 4)
        var seed: UInt32 = 0x1234_5678
        for index in 0..<bytes.count where index % 4 != 3 {
            seed = seed &* 1_664_525 &+ 1_013_904_223
            bytes[index] = UInt8(truncatingIfNeeded: seed >> 24)
        }
        let provider = CGDataProvider(data: Data(bytes) as CFData)!
        let image = CGImage(width: width, height: height, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: width * 4,
                            space: CGColorSpaceCreateDeviceRGB(),
                            bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.premultipliedLast.rawValue),
                            provider: provider, decode: nil, shouldInterpolate: false, intent: .defaultIntent)!
        return UIImage(cgImage: image)
    }

    private func assertColor(_ pixel: [UInt8], _ expected: [Int], _ message: String = "", line: UInt = #line) {
        XCTAssertEqual(pixel.count, 4, message, line: line)
        for (channel, value) in zip(pixel, expected) {
            XCTAssertLessThanOrEqual(abs(Int(channel) - value), 8, "\(pixel) is not \(expected) \(message)", line: line)
        }
    }

    /// The RGBA bytes of one pixel, counted from the top left.
    private func pixel(of image: UIImage, x: Int, y: Int) -> [UInt8] {
        guard let cgImage = image.cgImage else {
            return []
        }
        var pixel = [UInt8](repeating: 0, count: 4)
        pixel.withUnsafeMutableBytes { buffer in
            let context = CGContext(data: buffer.baseAddress, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                    space: CGColorSpaceCreateDeviceRGB(),
                                    bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
            context?.draw(cgImage, in: CGRect(x: -x, y: y - (cgImage.height - 1), width: cgImage.width, height: cgImage.height))
        }
        return pixel
    }
}
