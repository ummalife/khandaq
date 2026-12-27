// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CoreImage
import XCTest
@testable import Antidote

/// KHANDAQ (parity CNT-03): the QR codes of one picture are read as docs/LINKS.md section 7 says, by the cases of
/// tools/links/qr_vectors.json read from the checkout: the first code that says something wins, and an ID or a key is
/// never taken out of other words, another site's address or a link that was refused. Import appearance, the command
/// line, Join a group and New contact each take what they can of it. The codes are drawn here, never a camera's.
final class AirQrCodesTests: XCTestCase {
    /// A Tox ID whose checksum holds and the key of a group, as the vectors have them.
    static let id = "112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A"
    static let groupKey = "C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604"
    /// A person's link without a name, a group's link, and a person's link cut short, which is damaged.
    static let personLink = "https://khandaq.org/u#1." + AirQrCodesTests.id + ".AE7226"
    static let groupLink = "https://khandaq.org/g#1." + AirQrCodesTests.groupKey + ".U3R1ZHkgY2lyY2xl.71EDFE"
    static let cutLink = "https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127"
    /// What the code of a router says: nothing of ours.
    static let wifi = "WIFI:S:home;T:WPA;P:secret;;"

    private var window: UIWindow?
    private var kept: [AnyObject] = []

    override func tearDown() {
        window?.isHidden = true
        window = nil
        kept = []
        super.tearDown()
    }

    // MARK: - Import appearance

    /// The router gets the link of ours the codes hold: the word of a link, out of the words around it, or of the first
    /// link of ours refused when none opens, a look's among them, which the router reads itself; nothing for an ID, a
    /// key or a code not ours, which is no link.
    func testImportAppearanceHandsTheRouterTheLinkOfOursTheCodesHold() throws {
        for item in try AirQrCodesTests.cases() {
            let scanned = AirAppearanceImport.scanned(item.texts)
            switch item.outcome {
                case "link":
                    let word = try XCTUnwrap(scanned, item.id)
                    XCTAssertEqual(KhandaqLink.parse(word).target?.canonical, item.expect["canonical"] as? String,
                                   item.id)
                case "refused":
                    let word = try XCTUnwrap(scanned, item.id)
                    XCTAssertEqual(AirQrCodesTests.message(of: word), item.expect["message"] as? String, item.id)
                default:
                    XCTAssertNil(scanned, item.id)
            }
        }
        let head = "1." + KQExchange.base64url(Data(#"{"theme":"ink"}"#.utf8))
        let look = "https://khandaq.org/a#" + head + "." + KhandaqLink.linkCheck(kind: "a", head: head)
        XCTAssertEqual(AirAppearanceImport.scanned(["Our look: " + look + "."]), look,
                       "a look's link, not the words around it")
    }

    // MARK: - The command line

    /// A bare key read from a code stands on the command line as if pasted there, and the line offers what 64
    /// characters may be.
    func testABareKeyFromACodeStandsOnTheCommandLineAsIfPasted() throws {
        let list = try commandLine()
        let line = try XCTUnwrap(AirQrCodesTests.find("air.command", in: list.view) as? UITextField)
        list.takeScanned(AirQrCodesTests.groupKey)
        XCTAssertEqual(line.text, AirQrCodesTests.groupKey)
    }

    // MARK: - Join a group, from a photo

    /// A photo of a code not ours, a Wi-Fi password or an ID among words, puts nothing in the key field: Join a group
    /// says what a key is.
    func testJoinTakesNothingFromAPhotoOfACodeNotOurs() throws {
        for text in [AirQrCodesTests.wifi, "My ID is " + AirQrCodesTests.id] {
            let screen = join()
            screen.takeQrPhoto(try AirQrCodesTests.photo([text]))
            let field = try keyField(of: screen)
            XCTAssertEqual(field.text, "", text)
            let toast = try XCTUnwrap(AirQrCodesTests.find("air.toast", in: screen.view), text)
            XCTAssertTrue(AirQrCodesTests.texts(in: toast).contains(String(localized: "air_join_key_not_key")), text)
        }
    }

    /// A person's link read in Join a group puts their ID in the key field, which says it is a person's.
    func testJoinPutsTheIdOfAPersonsLinkInTheField() throws {
        let screen = join()
        screen.takeQrPhoto(try AirQrCodesTests.photo([AirQrCodesTests.personLink]))
        let field = try keyField(of: screen)
        XCTAssertEqual(field.text, AirKeyFormat.lines(AirQrCodesTests.id))
        let note = try XCTUnwrap(AirQrCodesTests.find("air.joinGroup.keyNote", in: screen.view))
        XCTAssertTrue(AirQrCodesTests.texts(in: note).contains(String(localized: "air_join_key_person")))
        XCTAssertNil(AirQrCodesTests.find("air.toast", in: screen.view))
    }

    /// A link of ours cut short says why, in the words of a damaged link, and the field keeps what it had.
    func testJoinSaysWhyALinkOfOursFromAPhotoDoesNotOpen() throws {
        let screen = join()
        screen.takeQrPhoto(try AirQrCodesTests.photo([AirQrCodesTests.cutLink]))
        let field = try keyField(of: screen)
        XCTAssertEqual(field.text, "")
        let toast = try XCTUnwrap(AirQrCodesTests.find("air.toast", in: screen.view))
        XCTAssertTrue(AirQrCodesTests.texts(in: toast).contains(KhandaqLink.Message.damaged.text))
    }

    /// Of two codes in one photo, the one that says something wins, whichever the system finds first.
    func testJoinTakesTheCodeOfOursBesideACodeNotOurs() throws {
        let screen = join()
        screen.takeQrPhoto(try AirQrCodesTests.photo([AirQrCodesTests.wifi, AirQrCodesTests.personLink]))
        let field = try keyField(of: screen)
        XCTAssertEqual(field.text, AirKeyFormat.lines(AirQrCodesTests.id))
    }

    // MARK: - Screens

    private func show(_ controller: UIViewController) {
        let frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        let window: UIWindow
        if let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first {
            window = UIWindow(windowScene: scene)
            window.frame = frame
        }
        else {
            window = UIWindow(frame: frame)
        }
        window.rootViewController = controller
        window.isHidden = false
        self.window?.isHidden = true
        self.window = window
        controller.view.layoutIfNeeded()
    }

    private func join() -> AirJoinGroupController {
        let screen = AirJoinGroupController()
        show(UINavigationController(rootViewController: screen))
        screen.loadViewIfNeeded()
        screen.view.layoutIfNeeded()
        return screen
    }

    /// The key field of Join a group.
    private func keyField(of screen: AirJoinGroupController) throws -> UITextView {
        return try XCTUnwrap(AirQrCodesTests.find("air.joinGroup.key", in: screen.view) as? UITextView)
    }

    /// The Air list over a profile of the test's own with nothing in it: its command line.
    private func commandLine() throws -> ChatListController {
        let realmManager = try profile()
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = realm
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        kept += [realmManager, groups, friends, chats, objects, user]
        let list = ChatListController(theme: ThemeAppearance.resolvedTheme(), submanagerChats: chats,
                                      submanagerGroups: groups, submanagerObjects: objects, submanagerFriends: friends,
                                      submanagerUser: user)
        show(UINavigationController(rootViewController: list))
        list.loadViewIfNeeded()
        list.view.layoutIfNeeded()
        return list
    }

    /// A folder of the test's own, removed after the test.
    private func folder() throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("qr-codes-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        addTeardownBlock {
            try? FileManager.default.removeItem(at: directory)
        }
        return directory
    }

    /// A profile's database of the test's own.
    private func profile() throws -> OCTRealmManager {
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let database = try folder().appendingPathComponent("profile.realm")
        return try XCTUnwrap(realmManagerClass.init(databaseFileURL: database, encryptionKey: nil))
    }

    // MARK: - The vectors and the codes

    /// A case of tools/links/qr_vectors.json: the texts of the codes of one picture and what they give.
    struct Case {
        let id: String
        let texts: [String]
        let expect: [String: Any]

        var outcome: String {
            return expect["outcome"] as? String ?? ""
        }
    }

    /// The cases of tools/links/qr_vectors.json, from the checkout.
    static func cases() throws -> [Case] {
        let vectors = try AppearanceCascadeTests.json("tools/links/qr_vectors.json")
        let items = try XCTUnwrap(vectors["cases"] as? [[String: Any]])
        XCTAssertFalse(items.isEmpty)
        return try items.map { item in
            Case(id: try XCTUnwrap(item["id"] as? String),
                 texts: try XCTUnwrap(item["texts"] as? [String]),
                 expect: try XCTUnwrap(item["expect"] as? [String: Any]))
        }
    }

    /// What docs/LINKS.md section 4.1 says of a link of ours refused ("damaged", "update"); nil for one that opens or
    /// is none of ours.
    static func message(of link: String) -> String? {
        guard case .refused(let refusal, _) = KhandaqLink.parse(link), refusal.isOurs else {
            return nil
        }
        return refusal.message?.rawValue
    }

    /// The QR code of `text`, `module` points a module, with no ground.
    static func code(_ text: String, module: CGFloat) throws -> CIImage {
        let filter = try XCTUnwrap(CIFilter(name: "CIQRCodeGenerator"))
        filter.setValue(Data(text.utf8), forKey: "inputMessage")
        filter.setValue("M", forKey: "inputCorrectionLevel")
        return try XCTUnwrap(filter.outputImage).transformed(by: CGAffineTransform(scaleX: module, y: module))
    }

    /// The QR codes of `texts` side by side, `module` pixels a module, on a white ground with eight modules around
    /// each, as a photo of printed codes is; `size` makes the ground that large, the codes in its corner.
    static func picture(_ texts: [String], module: CGFloat = 10, size: CGSize? = nil) throws -> CGImage {
        let gap = module * 8
        var codes = CIImage.empty()
        var x = gap
        var height: CGFloat = 0
        for text in texts {
            let code = try AirQrCodesTests.code(text, module: module)
            let place = CGAffineTransform(translationX: x - code.extent.minX, y: gap - code.extent.minY)
            codes = code.transformed(by: place).composited(over: codes)
            x += code.extent.width + gap
            height = max(height, code.extent.height)
        }
        let bounds = CGRect(origin: .zero, size: size ?? CGSize(width: max(x, gap * 2), height: height + gap * 2))
        let framed = codes.composited(over: CIImage(color: CIColor(red: 1, green: 1, blue: 1)).cropped(to: bounds))
        return try XCTUnwrap(CIContext().createCGImage(framed, from: bounds))
    }

    /// A photo of the QR codes of `texts`, as the picker gives one decoded.
    static func photo(_ texts: [String]) throws -> UIImage {
        return UIImage(cgImage: try picture(texts))
    }

    /// The first view under `root`, itself included, with the accessibility identifier.
    static func find(_ identifier: String, in root: UIView) -> UIView? {
        if root.accessibilityIdentifier == identifier {
            return root
        }
        for subview in root.subviews {
            if let found = find(identifier, in: subview) {
                return found
            }
        }
        return nil
    }

    /// The words a view shows, its own and those of the labels under it.
    static func texts(in root: UIView) -> [String] {
        let own = (root as? UILabel)?.text.map { [$0] } ?? []
        return own + root.subviews.flatMap { texts(in: $0) }
    }
}
