// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (redesign v2, MED-29, docs/CHAT-GALLERY.md section 5): the gallery of a chat as it is drawn: Photos and
/// videos as three tiles to a row by day, each day's block rounded, the marks of what is not here; Files and Voice
/// messages as rows on the card of their day; in the light, in the dark and in Arabic.
final class ChatGallerySnapshotTest: SnapshotBaseTest {
    /// KHANDAQ (30.12.2026, main): the share of the pixels of a picture of Photos and videos that may differ from its
    /// reference (FBSnapshotTestCase's tolerance). On the simulator of iOS 26.5 the six pictures of that tab differ
    /// from their references in 2 to 7 of their 2,667,600 pixels, each by one step of a channel at the edge of a photo,
    /// the same pixels in each of five runs (windows d and w2, 29.12.2026). At 0.00001 up to 26 pixels of a picture may
    /// differ: a picture that differs in 27 or more stays red. The smallest mark of these pictures, the arrow on the
    /// video offered, moved by 1 pt up or down changes 354 of their pixels, sideways 550 (counted from the pictures).
    /// The pictures of Files and Voice messages stay exact.
    private static let mediaTolerance: CGFloat = 0.00001
    private let start: TimeInterval = 1_800_000_000
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        // The corners of a day's block are a tile's masked corners, which only the drawing of the hierarchy keeps.
        usesDrawViewHierarchyInRect = true
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
    }

    override func tearDown() {
        window?.isHidden = true
        window = nil
        kept.removeAll()
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories.removeAll()
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // The tests do not throw: the name of a picture is the test's selector, and a throwing test's has a colon in it.

    func testPhotosAndVideos() {
        verifyOrFail(tab: .media, style: .light, identifier: "light")
        verifyOrFail(tab: .media, style: .dark, identifier: "dark")
    }

    func testFilesAndVoiceMessages() {
        verifyOrFail(tab: .files, style: .light, identifier: "files")
        verifyOrFail(tab: .voice, style: .light, identifier: "voice")
        verifyOrFail(tab: .files, style: .dark, identifier: "files-dark")
    }

    /// KHANDAQ (redesign v2, C05): the newest day as the kit's mosaic (.mm-large-grid): its first tile over two columns
    /// and two rows, two beside it, one and a wide one under them; the day before it the plain grid; from the right in
    /// Arabic.
    func testTheNewestDayAsAMosaic() {
        verifyOrFail(tab: .media, style: .light, identifier: "light", mosaic: true)
        verifyOrFail(tab: .media, style: .dark, identifier: "dark", mosaic: true)
        AppLanguage.set("ar")
        verifyOrFail(tab: .media, style: .light, identifier: "arabic", mosaic: true)
    }

    /// The words, the digits and the direction of an Arabic session: the grid and the rows from the right.
    func testInArabic() {
        AppLanguage.set("ar")
        verifyOrFail(tab: .media, style: .light, identifier: "arabic")
        verifyOrFail(tab: .files, style: .light, identifier: "arabic-files")
    }

    private func verifyOrFail(tab: ChatGallery.Tab, style: UIUserInterfaceStyle, identifier: String, mosaic: Bool = false,
                              testFile: StaticString = #filePath, line: UInt = #line) {
        do {
            try verify(tab: tab, style: style, identifier: identifier, mosaic: mosaic, testFile: testFile, line: line)
        }
        catch {
            XCTFail("\(error)", file: testFile, line: line)
        }
    }

    // MARK: - The chat

    private func verify(tab: ChatGallery.Tab, style: UIUserInterfaceStyle, identifier: String, mosaic: Bool,
                        testFile: StaticString = #filePath, line: UInt = #line) throws {
        let (objects, realm, amina, chat) = try profile()
        let day = 86_400.0
        let now = start + 2 * day
        realm.beginWriteTransaction()
        let messages: [OCTMessageAbstract] = try mosaic ? days(in: chat, from: amina, now: now) : [
            // The day before yesterday: one photo, and a file that stopped.
            try file(in: chat, from: amina, name: "dunes.png", path: try picture("dunes.png", hue: 0.08), at: start),
            try file(in: chat, from: amina, name: "notes.zip", path: nil, at: start + 120, type: .canceled, size: 4_200_000),
            // Yesterday: three photos, one of ours, a video offered, a PDF.
            try file(in: chat, from: amina, name: "harbour.png", path: try picture("harbour.png", hue: 0.55), at: start + day),
            try file(in: chat, from: nil, name: "market.png", path: try picture("market.png", hue: 0.95), at: start + day + 60),
            try file(in: chat, from: amina, name: "walk.mp4", path: nil, at: start + day + 90, type: .waitingConfirmation,
                     size: 18_000_000),
            try file(in: chat, from: amina, name: "garden.png", path: try picture("garden.png", hue: 0.3), at: start + day + 120),
            try file(in: chat, from: amina, name: "route-plan.pdf", path: try bytes("route-plan.pdf"), at: start + day + 150,
                     size: 1_300_000),
            // Today: a photo still coming, a voice note, one offered, a spreadsheet of ours.
            try file(in: chat, from: amina, name: "IMG_0042.jpg", path: nil, at: now - 3600, type: .loading,
                     size: 2_000_000, transferred: 1_300_000),
            try file(in: chat, from: amina, name: "voice_1a2b.file.m4a", path: try bytes("voice_1a2b.file.m4a"),
                     at: now - 1800),
            try file(in: chat, from: amina, name: "voice_3c4d.file.m4a", path: nil, at: now - 1200,
                     type: .waitingConfirmation),
            try file(in: chat, from: nil, name: "budget.xlsx", path: try bytes("budget.xlsx"), at: now - 600, size: 48_000),
        ]
        messages.forEach { realm.add($0) }
        try realm.commitWriteTransaction()

        let gallery = ChatAttachmentsController(theme: theme, chat: chat, submanagerObjects: objects)
        gallery.now = { Date(timeIntervalSince1970: now) }
        // The app's own bar, in the look of the theme of the style (ThemeChrome).
        let navigation = KhandaqNavigationController(rootViewController: UIViewController())
        let themeFile = style == .dark ? "dark-theme" : "default-theme"
        let themePath = try XCTUnwrap(Bundle.main.path(forResource: themeFile, ofType: "yaml"))
        ThemeChrome.apply(to: navigation, theme: try Theme(yamlString: String(contentsOfFile: themePath, encoding: .utf8)))
        navigation.pushViewController(gallery, animated: false)
        // A window of the host's scene, so that the drawing of the hierarchy takes the style the window is given; not key.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 760)
        window.overrideUserInterfaceStyle = style
        window.rootViewController = navigation
        window.isHidden = false
        // The direction of the language, as the app gives its windows (AppLanguage.applyDirection).
        AppLanguage.applyDirection(to: window)
        self.window = window
        navigation.view.layoutIfNeeded()
        let deadline = Date(timeIntervalSinceNow: 5)
        while !gallery.hasRead, Date() < deadline {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        XCTAssertTrue(gallery.hasRead, "the gallery did not read the chat", file: testFile, line: line)
        gallery.show(tab)
        gallery.view.layoutIfNeeded()
        gallery.collectionView.layoutIfNeeded()
        // The pictures come from a worker: every tile that is here waits for its own.
        let pictures = Date(timeIntervalSinceNow: 5)
        func waiting() -> Bool {
            return gallery.collectionView.visibleCells.compactMap { $0 as? ChatGalleryTileCell }.contains { tile in
                guard let id = tile.messageId, let entry = gallery.entries.first(where: { $0.messageId == id }) else {
                    return false
                }
                return entry.state == .here && entry.path != nil && !tile.hasPicture
            }
        }
        while waiting(), Date() < pictures {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        }
        navigation.view.layoutIfNeeded()
        let tolerance = tab == .media ? ChatGallerySnapshotTest.mediaTolerance : 0
        FBSnapshotVerifyView(navigation.view, identifier: identifier, tolerance: tolerance, file: testFile, line: line)
        window.isHidden = true
        self.window = nil
    }

    /// Five of today, the newest first a photo of the shore, a video offered beside it, and three of yesterday, as the
    /// kit's Attachments has them.
    private func days(in chat: OCTChat, from amina: OCTFriend, now: TimeInterval) throws -> [OCTMessageAbstract] {
        let yesterday = try [("harbour.png", 0.55), ("market.png", 0.95), ("garden.png", 0.3)].enumerated().map { index, photo in
            try file(in: chat, from: amina, name: photo.0, path: try picture(photo.0, hue: CGFloat(photo.1)),
                     at: now - 86_400 + TimeInterval(index * 60))
        }
        let today = [
            try file(in: chat, from: amina, name: "dunes.png", path: try picture("dunes.png", hue: 0.08), at: now - 3000),
            try file(in: chat, from: nil, name: "peaks.png", path: try picture("peaks.png", hue: 0.62), at: now - 2400),
            try file(in: chat, from: amina, name: "walk.mp4", path: nil, at: now - 1800, type: .waitingConfirmation,
                     size: 18_000_000),
            try file(in: chat, from: amina, name: "field.png", path: try picture("field.png", hue: 0.22), at: now - 1200),
            try file(in: chat, from: amina, name: "shore.png", path: try picture("shore.png", hue: 0.48), at: now - 600),
        ]
        return yesterday + today
    }

    private func folder() throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("chat-gallery-shots-\(UUID().uuidString)",
                                                                                      isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        return directory
    }

    /// A picture of two bands of `hue`, so that its crop to the middle shows.
    private func picture(_ name: String, hue: CGFloat) throws -> String {
        let url = try folder().appendingPathComponent(name)
        let size = CGSize(width: 240, height: 160)
        let image = UIGraphicsImageRenderer(size: size).image { context in
            UIColor(hue: hue, saturation: 0.45, brightness: 0.85, alpha: 1).setFill()
            context.fill(CGRect(origin: .zero, size: size))
            UIColor(hue: hue, saturation: 0.6, brightness: 0.55, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: size.height * 0.6, width: size.width, height: size.height * 0.4))
        }
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: url)
        return url.path
    }

    private func bytes(_ name: String) throws -> String {
        let url = try folder().appendingPathComponent(name)
        try Data("not a picture".utf8).write(to: url)
        return url.path
    }

    private func profile() throws -> (OCTSubmanagerObjects, RLMRealm, OCTFriend, OCTChat) {
        let directory = try folder()
        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(managerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                           encryptionKey: nil))
        kept.append(realmManager)
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina Safina"
        friend.publicKey = String(repeating: "B2", count: 28) + "BBBB0005"
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        return (objects, realmManager.realm, friend, chat)
    }

    private func file(in chat: OCTChat, from person: OCTFriend?, name: String, path: String?, at date: TimeInterval,
                      type: OCTMessageFileType = .ready, size: Int64 = 2_400_000,
                      transferred: Int64 = 0) throws -> OCTMessageAbstract {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.fileSize = OCTToxFileSize(size)
        file.fileType = type
        file.transferredBytes = OCTToxFileSize(transferred)
        file.internalFilePath = path
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.senderUniqueIdentifier = person?.uniqueIdentifier
        message.messageFile = file
        return message
    }
}
