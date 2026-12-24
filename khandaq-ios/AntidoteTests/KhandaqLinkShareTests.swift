// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import LinkPresentation
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 46, docs/LINKS.md section 5): an open group's link from its dossier: Copy link, Share link with the words
 "Join «G» on Khandaq: <link>", the line on its password and the QR code of the link; and the preview of the share sheet,
 made on the phone, for the group's link and for one's own: the name and the tile, never a photo, nothing fetched.
 */
final class KhandaqLinkShareTests: XCTestCase {
    /// build-g-name and build-g of tools/links/link_vectors.json.
    private static let key = "C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604"
    private static let named = "https://khandaq.org/g#1.\(key).0KHQtdC80YzRjw.D9A2F0"
    private static let bare = "https://khandaq.org/g#1.\(key).6ABFC3"
    private static let fsi = "\u{2068}"
    private static let pdi = "\u{2069}"

    private var windows: [UIWindow] = []
    private var directories: [URL] = []

    override func tearDown() {
        windows.forEach {
            $0.rootViewController = nil
            $0.isHidden = true
        }
        windows = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        AppLanguage.set("en")
        super.tearDown()
    }

    // MARK: - The link

    func testTheLinkOfAnOpenGroupIsTheBuildersOfTheVectors() throws {
        for id in ["build-g", "build-g-name", "build-g-long-name"] {
            let vector = try buildCase(id)
            let ident = try XCTUnwrap(vector["ident"] as? String)
            let name = vector["name"] as? String
            let web = try XCTUnwrap((vector["expect"] as? [String: Any])?["web"] as? String)
            XCTAssertEqual(KhandaqLink.groupLink(chatId: ident, name: name), web, id)
            // objcTox keeps the key in either case.
            XCTAssertEqual(KhandaqLink.groupLink(chatId: ident.lowercased(), name: name), web, id)
        }
        XCTAssertEqual(KhandaqLink.groupLink(chatId: KhandaqLinkShareTests.key, name: "Семья"), KhandaqLinkShareTests.named)
        XCTAssertEqual(KhandaqLink.groupLink(chatId: KhandaqLinkShareTests.key, name: ""), KhandaqLinkShareTests.bare)
        XCTAssertNil(KhandaqLink.groupLink(chatId: "", name: "Семья"))
        XCTAssertNil(KhandaqLink.groupLink(chatId: String(KhandaqLinkShareTests.key.dropFirst(2)), name: nil))
        XCTAssertNil(KhandaqLink.groupLink(chatId: "Z" + String(KhandaqLinkShareTests.key.dropFirst()), name: nil))
    }

    func testTheWordsNameTheGroupIsolatedOrSayTheGroup() {
        let named = KhandaqLinkShareTests.named
        let bare = KhandaqLinkShareTests.bare
        let isolated = KhandaqLinkShareTests.fsi + "Семья" + KhandaqLinkShareTests.pdi
        AppLanguage.set("en")
        XCTAssertEqual(KhandaqLinkShare.groupText(name: "Семья", link: named), "Join «\(isolated)» on Khandaq: \(named)")
        XCTAssertEqual(KhandaqLinkShare.groupText(name: "", link: bare), "Join the group on Khandaq: \(bare)")
        XCTAssertEqual(String(localized: "link_group_share"), "Share link")
        XCTAssertEqual(String(localized: "link_group_password_note"), "The password is not in the link: send it separately.")
        let light = UITraitCollection(userInterfaceStyle: .light)
        for none in [nil, "", "   "] as [String?] {
            let item = KhandaqLinkShare.group(link: bare, name: none, style: .group(initials: "", tone: 0), traits: light)
            XCTAssertEqual(item.text, "Join the group on Khandaq: \(bare)", String(describing: none))
            XCTAssertNil(item.metadata, "a preview without a name")
        }
        AppLanguage.set("ru")
        XCTAssertEqual(KhandaqLinkShare.groupText(name: "Семья", link: named), "Вступайте в «\(isolated)» в Khandaq: \(named)")
        XCTAssertEqual(KhandaqLinkShare.groupText(name: "", link: bare), "Вступайте в группу в Khandaq: \(bare)")
        XCTAssertEqual(String(localized: "link_group_share"), "Поделиться ссылкой")
        XCTAssertEqual(String(localized: "link_group_password_note"), "Пароля в ссылке нет: отправьте его отдельно.")
    }

    /// A phone in a language written right to left isolates what it puts into its words, but not the link it sends:
    /// the apps the words go to, as our own readers, take a link from "https://" to the next space.
    func testTheLinkGoesAsItIsInTheWordsOfALanguageWrittenRightToLeft() throws {
        let light = UITraitCollection(userInterfaceStyle: .light)
        let id = "112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A"
        let own = "https://khandaq.org/u#1.\(id).AE7226"
        for language in ["ar", "fa", "ur", "pa-Arab"] {
            AppLanguage.set(language)
            let named = KhandaqLinkShare.group(link: KhandaqLinkShareTests.named, name: "Семья",
                                               style: .group(initials: "С", tone: 3), traits: light)
            let bare = KhandaqLinkShare.group(link: KhandaqLinkShareTests.bare, name: nil,
                                              style: .group(initials: "", tone: 0), traits: light)
            let ours = KhandaqLinkShare.own(link: own, name: "Samir", traits: light)
            for (item, link, ident) in [(named, KhandaqLinkShareTests.named, KhandaqLinkShareTests.key),
                                        (bare, KhandaqLinkShareTests.bare, KhandaqLinkShareTests.key), (ours, own, id)] {
                XCTAssertTrue(item.text.contains(" " + link), "\(language): \(item.text.debugDescription)")
                XCTAssertFalse(item.text.contains(KhandaqLinkShareTests.fsi + link), "\(language): \(item.text.debugDescription)")
                XCTAssertEqual(KhandaqLink.find(item.text).target?.ident, ident, "\(language): \(item.text.debugDescription)")
            }
            // The name stays isolated, and words that start with a Latin word keep their right-to-left mark.
            XCTAssertTrue(named.text.contains(KhandaqLinkShareTests.fsi + "Семья" + KhandaqLinkShareTests.pdi), language)
            if ["ur", "pa-Arab"].contains(language) {
                XCTAssertTrue(named.text.hasPrefix("\u{200F}Khandaq"), "\(language): \(named.text.debugDescription)")
            }
        }
    }

    func testEveryStringOfTheGroupLinkIsInEveryLanguage() {
        assertTranslated(["link_group_share", "link_group_share_text_format", "link_group_share_text_unnamed_format",
                          "link_group_password_note"])
        let link = KhandaqLinkShareTests.named
        for language in AppLanguage.supportedCodes {
            guard let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                              forLocalization: language),
                  let table = NSDictionary(contentsOfFile: path) as? [String: String],
                  let named = table["link_group_share_text_format"],
                  let unnamed = table["link_group_share_text_unnamed_format"] else {
                XCTFail("\(language): no words of a group's link")
                continue
            }
            // The name and the link; the link alone. A translation that turns their order numbers them (%2$@).
            XCTAssertEqual(placeholders(named), 2, "\(language): \(named)")
            XCTAssertEqual(placeholders(unnamed), 1, "\(language): \(unnamed)")
            guard placeholders(named) == 2, placeholders(unnamed) == 1 else {
                continue
            }
            let words = String(format: named, "Book club", link)
            XCTAssertTrue(words.contains("Book club") && words.contains(link), "\(language): \(words)")
            XCTAssertTrue(String(format: unnamed, link).contains(link), language)
        }
    }

    // MARK: - The preview

    func testThePreviewIsTheNameAndTheTileAndNothingElse() throws {
        let traits = UITraitCollection(traitsFrom: [UITraitCollection(userInterfaceStyle: .light),
                                                    UITraitCollection(displayScale: 2)])
        let item = KhandaqLinkShare.group(link: KhandaqLinkShareTests.named, name: " Семья ",
                                          style: .group(initials: "С", tone: 3), traits: traits)
        let sheet = UIActivityViewController(activityItems: [item], applicationActivities: nil)
        // The other app gets the words with the link, whatever it is.
        for activity in [nil, UIActivity.ActivityType.message, .mail, .copyToPasteboard] as [UIActivity.ActivityType?] {
            XCTAssertEqual(item.activityViewController(sheet, itemForActivityType: activity) as? String, item.text)
        }
        XCTAssertEqual(item.activityViewControllerPlaceholderItem(sheet) as? String, item.text)
        // The preview: the name and the tile; the link is its address, which nothing reads.
        let metadata = try XCTUnwrap(item.activityViewControllerLinkMetadata(sheet))
        XCTAssertEqual(metadata.title, "Семья")
        XCTAssertEqual(metadata.originalURL, URL(string: KhandaqLinkShareTests.named))
        XCTAssertEqual(metadata.url, URL(string: KhandaqLinkShareTests.named))
        XCTAssertNil(metadata.imageProvider, "a picture beyond the tile")
        XCTAssertNil(metadata.remoteVideoURL)
        let icon = try XCTUnwrap(metadata.iconProvider)
        XCTAssertTrue(icon.canLoadObject(ofClass: UIImage.self))

        // One's own: our name as others see it and our tile; no name, no preview.
        let own = KhandaqLinkShare.own(link: "https://khandaq.org/u#1.x", name: "\u{202E}Samir", traits: traits)
        XCTAssertEqual(own.text, String(localized: "link_share_text_format", "https://khandaq.org/u#1.x"))
        XCTAssertEqual(own.metadata?.title, "Samir")
        XCTAssertNotNil(own.metadata?.iconProvider)
        for none in [nil, "", "\u{202E}"] as [String?] {
            XCTAssertNil(KhandaqLinkShare.own(link: "https://khandaq.org/u#1.x", name: none, traits: traits).metadata,
                         String(describing: none))
        }
    }

    func testTheTileIsTheOneTheHeadOfADossierDraws() throws {
        let side = KQSize.avatarLarge
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(traitsFrom: [UITraitCollection(userInterfaceStyle: style),
                                                        UITraitCollection(displayScale: 2)])
            let group = KhandaqLinkShare.tile(.group(initials: "С", tone: 3), traits: traits)
            XCTAssertEqual(group.size, CGSize(width: side, height: side))
            XCTAssertEqual(group.scale, 2)
            // Its ground under its initials, its corners round.
            assertColor(pixel(group, at: CGPoint(x: side / 2, y: 6)), KQColor.sunken, traits, "the ground")
            XCTAssertEqual(pixel(group, at: CGPoint(x: 0.5, y: 0.5)) & 0xFF, 0, "a square corner")
            XCTAssertTrue((0..<Int(side / 2)).contains { offset in
                !same(pixel(group, at: CGPoint(x: side / 4 + CGFloat(offset), y: side / 2)), KQColor.sunken, traits)
            }, "no initials")
            // Ours on the ink, as My profile draws it.
            let own = KhandaqLinkShare.tile(.me(initials: "S"), traits: traits)
            assertColor(pixel(own, at: CGPoint(x: side / 2, y: 6)), KQColor.ink, traits, "our ground")
        }
    }

    // MARK: - The dossier

    func testTheDossierOfAnOpenGroupCopiesSharesAndShowsItsLink() throws {
        let (dossier, _, _) = try groupDossier(privacy: .public)
        let navigation = UINavigationController(rootViewController: dossier)
        host(navigation)
        dossier.viewWillAppear(false)
        let link = try XCTUnwrap(KhandaqLink.groupLink(chatId: String(repeating: "C4", count: 32), name: "Book club"))
        XCTAssertEqual(KhandaqLink.parse(link).target?.nameHint, "Book club")

        // Under Copy key and Invite, over the QR code, on the key's card.
        let copy = try XCTUnwrap(view(in: dossier.view, "air.group.dossier.copyLink") as? UIControl)
        let share = try XCTUnwrap(view(in: dossier.view, "air.group.dossier.shareLink") as? UIControl)
        XCTAssertEqual(share.actions(forTarget: dossier, forControlEvent: .touchUpInside), ["shareLinkTapped:"])
        XCTAssertNil(view(in: dossier.view, "air.group.dossier.passwordNote"))
        dossier.view.layoutIfNeeded()
        let keyCopy = try XCTUnwrap(view(in: dossier.view, "air.group.dossier.copy"))
        let qr = try XCTUnwrap(view(in: dossier.view, "air.group.dossier.qr") as? UIControl)
        XCTAssertGreaterThan(copy.convert(copy.bounds, to: dossier.view).minY, keyCopy.convert(keyCopy.bounds, to: dossier.view).maxY)
        XCTAssertGreaterThan(qr.convert(qr.bounds, to: dossier.view).minY, share.convert(share.bounds, to: dossier.view).maxY)

        // Copy link.
        let pasteboard = try XCTUnwrap(UIPasteboard(name: UIPasteboard.Name("khandaq.tests.group-link.\(UUID().uuidString)"),
                                                    create: true))
        let before = AppPasteboard.current
        AppPasteboard.current = pasteboard
        defer {
            AppPasteboard.current = before
            UIPasteboard.remove(withName: pasteboard.name)
        }
        copy.sendActions(for: .touchUpInside)
        XCTAssertEqual(pasteboard.string, link)

        // The QR code is the link; its words name the group.
        qr.sendActions(for: .touchUpInside)
        let code = try XCTUnwrap(navigation.topViewController as? QRViewerController)
        code.loadViewIfNeeded()
        XCTAssertEqual(code.codeView.text, link)
        // KHANDAQ (tester #9700, 24.12.2026): titled by the word of the row that opens it, not as your own code is.
        XCTAssertEqual(code.title, qr.accessibilityLabel)
        XCTAssertEqual(code.title, String(localized: "air_dossier_qr"))
        XCTAssertNotEqual(code.title, String(localized: "qr_screen_title"), "titled My QR code")
    }

    func testTheLineOnThePasswordStandsUnderShareLinkWhileTheGroupHasOne() throws {
        let (dossier, _, chat) = try groupDossier(privacy: .public, password: "sesame")
        host(UINavigationController(rootViewController: dossier))
        dossier.viewWillAppear(false)
        dossier.view.layoutIfNeeded()
        let note = try XCTUnwrap(view(in: dossier.view, "air.group.dossier.passwordNote") as? UILabel)
        XCTAssertEqual(note.text, String(localized: "link_group_password_note"))
        let share = try XCTUnwrap(view(in: dossier.view, "air.group.dossier.shareLink"))
        let qr = try XCTUnwrap(view(in: dossier.view, "air.group.dossier.qr"))
        XCTAssertGreaterThan(note.convert(note.bounds, to: dossier.view).minY, share.convert(share.bounds, to: dossier.view).maxY)
        XCTAssertGreaterThan(qr.convert(qr.bounds, to: dossier.view).minY, note.convert(note.bounds, to: dossier.view).maxY)
        XCTAssertFalse(labels(in: dossier.view).contains { $0.contains("sesame") }, "the password on the screen")

        // The founder took it away in the settings: back on the dossier, the line is gone.
        let realm = try XCTUnwrap(chat.realm)
        realm.beginWriteTransaction()
        chat.groupPassword = ""
        try realm.commitWriteTransaction()
        dossier.viewWillAppear(false)
        XCTAssertNil(view(in: dossier.view, "air.group.dossier.passwordNote"))
        XCTAssertNotNil(view(in: dossier.view, "air.group.dossier.shareLink"))
    }

    func testNoLinkWhereTheKeyIsNotGivenOut() throws {
        // By invitation only.
        let (closed, _, _) = try groupDossier(privacy: .private)
        host(UINavigationController(rootViewController: closed))
        closed.viewWillAppear(false)
        for identifier in ["air.group.dossier.copyLink", "air.group.dossier.shareLink", "air.group.dossier.passwordNote"] {
            XCTAssertNil(view(in: closed.view, identifier), "\(identifier) in a group by invitation only")
        }
        // Before the group synced here.
        let (unsynced, groups, _) = try groupDossier(privacy: .public)
        groups.unsyncedGroups.insert(41)
        host(UINavigationController(rootViewController: unsynced))
        unsynced.viewWillAppear(false)
        XCTAssertNil(view(in: unsynced.view, "air.group.dossier.copyLink"))
        XCTAssertNil(view(in: unsynced.view, "air.group.dossier.shareLink"))
        // A group left with its history keeps its key, and its link with it.
        let (left, leftGroups, chat) = try groupDossier(privacy: .public, password: "sesame")
        leftGroups.leftChats.insert(chat.uniqueIdentifier)
        host(UINavigationController(rootViewController: left))
        left.viewWillAppear(false)
        XCTAssertNotNil(view(in: left.view, "air.group.dossier.copyLink"))
        XCTAssertNotNil(view(in: left.view, "air.group.dossier.shareLink"))
        XCTAssertNil(view(in: left.view, "air.group.dossier.passwordNote"), "a left group says nothing of a password")
    }

    // MARK: - Helpers

    private func buildCase(_ id: String) throws -> [String: Any] {
        let url = try XCTUnwrap(Bundle(for: KhandaqLinkShareTests.self).url(forResource: "link_vectors", withExtension: "json"))
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        let cases = try XCTUnwrap(vectors["build_cases"] as? [[String: Any]])
        return try XCTUnwrap(cases.first { $0["id"] as? String == id }, "no build case \(id)")
    }

    private func groupDossier(privacy: OCTToxGroupPrivacyState, password: String = "") throws
        -> (AirGroupDossierController, OCTSubmanagerGroupsMock, OCTChat) {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("group-link-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 41
        chat.groupName = "Book club"
        chat.groupPeerCount = 1
        chat.groupChatIdHex = String(repeating: "C4", count: 32)
        chat.groupPrivacyState = Int32(privacy.rawValue)
        chat.groupPassword = password
        realmManager.add(chat)
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.selfRoles[41] = .user
        let dossier = AirGroupDossierController(theme: ThemeAppearance.resolvedTheme(),
                                                chat: chat,
                                                submanagerGroups: groups,
                                                submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                                submanagerChats: OCTSubmanagerChatsMock(realm: realm),
                                                submanagerFiles: OCTSubmanagerFilesMock(),
                                                submanagerFriends: OCTSubmanagerFriendsMock(),
                                                membersOnly: false)
        return (dossier, groups, chat)
    }

    private func host(_ controller: UIViewController) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        windows.append(window)
    }

    private func view(in root: UIView, _ identifier: String) -> UIView? {
        return views(in: root).first { $0.accessibilityIdentifier == identifier }
    }

    private func views(in root: UIView) -> [UIView] {
        return [root] + root.subviews.flatMap { views(in: $0) }
    }

    private func labels(in root: UIView) -> [String] {
        return views(in: root).compactMap { ($0 as? UILabel)?.text }
    }

    /// How many %@ or %n$@ `format` holds.
    private func placeholders(_ format: String?) -> Int {
        guard let format = format, let pattern = try? NSRegularExpression(pattern: "%(?:[0-9]+\\$)?@") else {
            return 0
        }
        return pattern.numberOfMatches(in: format, range: NSRange(format.startIndex..., in: format))
    }

    /// The colour of `image` at `point` (in points), as 0xRRGGBBAA.
    private func pixel(_ image: UIImage, at point: CGPoint) -> UInt32 {
        let shown = image.cgImage!
        let scale = image.scale
        var bytes = [UInt8](repeating: 0, count: 4)
        let context = CGContext(data: &bytes, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                space: CGColorSpace(name: CGColorSpace.sRGB)!,
                                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        context.draw(shown, in: CGRect(x: -(point.x * scale).rounded(.down),
                                       y: -(CGFloat(shown.height) - 1 - (point.y * scale).rounded(.down)),
                                       width: CGFloat(shown.width), height: CGFloat(shown.height)))
        return bytes.reduce(0) { $0 << 8 | UInt32($1) }
    }

    private func components(_ color: UIColor, _ traits: UITraitCollection) -> [Int] {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        color.resolvedColor(with: traits).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        return [red, green, blue, alpha].map { Int(($0 * 255).rounded()) }
    }

    private func same(_ pixel: UInt32, _ color: UIColor, _ traits: UITraitCollection) -> Bool {
        let got = [Int(pixel >> 24 & 0xFF), Int(pixel >> 16 & 0xFF), Int(pixel >> 8 & 0xFF), Int(pixel & 0xFF)]
        return zip(got, components(color, traits)).allSatisfy { abs($0 - $1) <= 3 }
    }

    private func assertColor(_ pixel: UInt32, _ color: UIColor, _ traits: UITraitCollection, _ what: String,
                             file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(same(pixel, color, traits),
                      "\(what): \(String(pixel, radix: 16)) is not \(components(color, traits))", file: file, line: line)
    }
}
