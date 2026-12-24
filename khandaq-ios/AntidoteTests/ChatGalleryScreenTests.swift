// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (redesign v2, MED-29, docs/CHAT-GALLERY.md): the gallery of a chat on the screen: its three tabs by day, an
/// empty tab, the rows it leaves out, a tap and Show in chat, the lock that closes it.
final class ChatGalleryScreenTests: XCTestCase {
    private let start: TimeInterval = 1_800_000_000
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var savedLanguage: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        AppLanguage.set("en")
        GlobalSearchScrollTarget.pending = nil
    }

    override func tearDown() {
        GlobalSearchScrollTarget.pending = nil
        window?.isHidden = true
        window = nil
        kept.removeAll()
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories.removeAll()
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The tabs

    /// It opens on Photos and videos; each tab shows its own items under their day; the title names the chat.
    func testTheTabsShowTheirItemsByDay() throws {
        let (objects, realm, amina, chat) = try profile()
        try add(to: realm, [
            try file(in: chat, from: amina, name: "sea.png", path: try picture("sea.png"), at: start),
            try file(in: chat, from: amina, name: "report.pdf", path: try bytes("report.pdf"), at: start + 60),
            try file(in: chat, from: amina, name: "voice_1a2b.file.m4a", path: try bytes("voice_1a2b.file.m4a"), at: start + 90),
        ])
        let (gallery, _) = try host(chat: chat, objects: objects)

        XCTAssertEqual(gallery.shownTab, .media)
        XCTAssertEqual(gallery.shown.map { $0.items.map { $0.name } }, [["sea.png"]])
        XCTAssertEqual(gallery.collectionView.visibleCells.compactMap { $0 as? ChatGalleryTileCell }.count, 1)
        let tile = try XCTUnwrap(gallery.collectionView.visibleCells.first as? ChatGalleryTileCell)
        XCTAssertTrue(tile.accessibilityLabel?.hasPrefix(String(localized: "media_label_photo")) == true,
                      tile.accessibilityLabel ?? "")
        XCTAssertEqual(tile.accessibilityCustomActions?.map { $0.name }, [String(localized: "chat_gallery_show_in_chat")])

        gallery.show(.files)
        gallery.collectionView.layoutIfNeeded()
        XCTAssertEqual(gallery.shown.map { $0.items.map { $0.name } }, [["report.pdf"]])
        let row = try XCTUnwrap(gallery.collectionView.visibleCells.first as? ChatGalleryRowCell)
        XCTAssertEqual(row.accessibilityCustomActions?.map { $0.name }, [String(localized: "chat_gallery_show_in_chat")])

        gallery.show(.voice)
        XCTAssertEqual(gallery.shown.flatMap { $0.items.map { $0.kind } }, [.voice])

        let titles = allLabels(in: try XCTUnwrap(gallery.navigationItem.titleView)).compactMap { $0.text }
        XCTAssertEqual(titles, [String(localized: "attachments_title"), "Amina"])
    }

    /// A tab with nothing in it says Nothing here yet; one with items does not.
    func testAnEmptyTabSaysNothingHereYet() throws {
        let (objects, realm, amina, chat) = try profile()
        try add(to: realm, [try file(in: chat, from: amina, name: "report.pdf", path: try bytes("report.pdf"), at: start)])
        let (gallery, _) = try host(chat: chat, objects: objects)
        let empty = try XCTUnwrap(find("chat.gallery.empty", in: gallery.view) as? UILabel)
        XCTAssertFalse(empty.isHidden, "Photos and videos has nothing and says nothing")
        XCTAssertEqual(empty.text, String(localized: "attachments_empty"))
        gallery.show(.files)
        XCTAssertTrue(empty.isHidden)
    }

    /// Section 2: the rows the tray holds are not shown, nor a file past the end of its auto-delete; one whose end comes
    /// while the gallery is open goes at that moment.
    func testTheTrayAndAnAutoDeleteLeaveTheirRowsOut() throws {
        let (objects, realm, amina, chat) = try profile()
        let now = Date().timeIntervalSince1970
        let inTray = try file(in: chat, from: nil, name: "late.png", path: try picture("late.png"), at: now - 30)
        let ended = try file(in: chat, from: amina, name: "old.png", path: try picture("old.png"), at: now - 20)
        ended.autoDeleteExpires = Int64((now - 1) * 1000)
        let ending = try file(in: chat, from: amina, name: "soon.png", path: try picture("soon.png"), at: now - 10)
        ending.autoDeleteExpires = Int64((now + 1.2) * 1000)
        try add(to: realm, [inTray, ended, ending])
        let trayId: String = inTray.uniqueIdentifier
        let (gallery, _) = try host(chat: chat, objects: objects) { $0.trayIds = { [trayId] } }
        XCTAssertEqual(gallery.entries.map { $0.name }, ["soon.png"])

        let gone = expectation(description: "the item went at the end of its auto-delete")
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.5) {
            gone.fulfill()
        }
        wait(for: [gone], timeout: 5)
        XCTAssertEqual(gallery.entries.map { $0.name }, [], "an item stayed past the end of its auto-delete")
    }

    /// Tester 19.12.2026: a gallery with more days of photos than its screen holds scrolls down to its last day.
    func testTheGridOfManyDaysScrollsToItsLastDay() throws {
        let (objects, realm, amina, chat) = try profile()
        let path = try picture("sea.png")
        let messages = try (0..<45).map { index in
            try file(in: chat, from: amina, name: "IMG_\(index).png", path: path,
                     at: start - TimeInterval(index / 3) * 86_400 - TimeInterval(index))
        }
        try add(to: realm, messages)
        let (gallery, _) = try host(chat: chat, objects: objects)
        let grid = try XCTUnwrap(gallery.collectionView)
        XCTAssertEqual(gallery.shown.count, 15)
        XCTAssertTrue(grid.isScrollEnabled)
        XCTAssertTrue(grid.panGestureRecognizer.isEnabled)
        XCTAssertGreaterThan(grid.contentSize.height, grid.bounds.height, "the grid fits its screen: nothing to scroll")

        let last = IndexPath(item: 2, section: gallery.shown.count - 1)
        grid.scrollToItem(at: last, at: .bottom, animated: false)
        grid.layoutIfNeeded()
        XCTAssertGreaterThan(grid.contentOffset.y, 0)
        XCTAssertTrue(grid.indexPathsForVisibleItems.contains(last), "the last day's last photo is not on the screen")
    }

    /// KHANDAQ (redesign v2, C05; section 5): the newest day stands as the kit's mosaic, its first tile over two columns
    /// and two rows, the day before it as the plain grid; from the right in an app turned right to left. It takes the
    /// mosaic with its third photo.
    func testTheNewestDayStandsAsTheMosaic() throws {
        let (objects, realm, amina, chat) = try profile()
        let path = try picture("sea.png")
        func photo(_ name: String, at date: TimeInterval) throws -> OCTMessageAbstract {
            return try file(in: chat, from: amina, name: name, path: path, at: date)
        }
        try add(to: realm, try (0..<3).map { try photo("yesterday_\($0).png", at: start - 86_400 + TimeInterval($0)) }
            + (0..<2).map { try photo("today_\($0).png", at: start + TimeInterval($0)) })
        let (gallery, _) = try host(chat: chat, objects: objects)
        let grid = try XCTUnwrap(gallery.collectionView)
        func tile(_ item: Int, _ day: Int) throws -> CGRect {
            return try XCTUnwrap(grid.cellForItem(at: IndexPath(item: item, section: day)), "no tile \(item) of day \(day)").frame
        }
        XCTAssertEqual(try tile(0, 0).size, try tile(1, 0).size, "two photos stand as a mosaic")

        try add(to: realm, try (2..<5).map { try photo("today_\($0).png", at: start + TimeInterval($0)) })
        let deadline = Date(timeIntervalSinceNow: 5)
        while gallery.entries.count < 8, Date() < deadline {
            spin(0.05)
        }
        grid.layoutIfNeeded()
        XCTAssertEqual(gallery.shown.map { $0.items.count }, [5, 3])
        let gap = KQSpacing.mediaGap
        let small = try tile(1, 0)
        let big = try tile(0, 0)
        XCTAssertEqual(big.width, 2 * small.width + gap, accuracy: 0.5)
        XCTAssertEqual(big.height, 2 * small.height + gap, accuracy: 0.5)
        XCTAssertEqual(big.minX, KQSpace.x16, accuracy: 0.5)
        XCTAssertEqual(small.minX, big.maxX + gap, accuracy: 0.5)
        XCTAssertEqual(try tile(2, 0).maxY, big.maxY, accuracy: 0.5)
        let wide = try tile(4, 0)
        XCTAssertEqual(wide.maxX, small.maxX, accuracy: 0.5)
        XCTAssertEqual(wide.width, big.width, accuracy: 0.5)
        XCTAssertEqual(wide.height, small.height, accuracy: 0.5)
        XCTAssertEqual(try (0..<3).map { try tile($0, 1).size }, try (0..<3).map { _ in try tile(0, 1).size },
                       "the day before is no plain grid")

        // In Arabic the layout stands its first tile at the right: a gallery opened then. Turning one view right to
        // left under a layout already made does not turn the layout (it reads the direction of the app). Measured
        // where a person sees the tiles, in the window: a cell's frame keeps the layout's numbers from the left, the
        // big tile's 16 to 254 of 390, while it stands at 136 to 374 on the screen (window w4where, 22.12.2026).
        window?.isHidden = true
        AppLanguage.set("ar")
        let (arabic, _) = try host(chat: chat, objects: objects)
        let mirrored = try XCTUnwrap(arabic.collectionView)
        mirrored.layoutIfNeeded()
        let screen = mirrored.convert(mirrored.bounds, to: nil)
        func mirroredTile(_ item: Int) throws -> CGRect {
            let cell = try XCTUnwrap(mirrored.cellForItem(at: IndexPath(item: item, section: 0)), "no tile \(item)")
            return cell.convert(cell.bounds, to: nil)
        }
        XCTAssertEqual(try mirroredTile(0).maxX, screen.maxX - KQSpace.x16, accuracy: 0.5,
                       "the big tile is not at the right")
        XCTAssertEqual(try mirroredTile(1).minX, screen.minX + KQSpace.x16, accuracy: 0.5)
    }

    // MARK: - The viewer

    /// Section 6, item 1 (tester 19.12.2026, "the attachments cannot be paged"): a photo opened from the gallery pages
    /// through every photo and video of the tab that is here, in the gallery's order (the newest day first), and opens
    /// on the one tapped; an item that is not here and a file are not among them.
    func testTheViewerPagesThroughThePhotosAndVideosThatAreHere() throws {
        let (objects, realm, amina, chat) = try profile()
        let day: TimeInterval = 86_400
        try add(to: realm, [
            try file(in: chat, from: amina, name: "old.png", path: try picture("old.png"), at: start - 2 * day),
            try file(in: chat, from: amina, name: "IMG_0042.jpg", path: nil, at: start - day, type: .waitingConfirmation),
            try file(in: chat, from: amina, name: "middle.png", path: try picture("middle.png"), at: start - day + 60),
            try file(in: chat, from: amina, name: "report.pdf", path: try bytes("report.pdf"), at: start - 30),
            try file(in: chat, from: nil, name: "new.png", path: try picture("new.png"), at: start),
        ])
        let (gallery, _) = try host(chat: chat, objects: objects)
        XCTAssertEqual(gallery.viewerItems().map { $0.name }, ["new.png", "middle.png", "old.png"])

        let middle = try XCTUnwrap(gallery.entries.first { $0.name == "middle.png" })
        XCTAssertEqual(middle.tap, .view)
        gallery.act(on: middle)
        spin(1)
        let viewer = try XCTUnwrap(gallery.viewer, "the viewer did not open")
        XCTAssertTrue(gallery.presentedViewController === viewer)
        let pages = try XCTUnwrap(pager(in: viewer.view))
        pages.layoutIfNeeded()
        XCTAssertEqual(pages.numberOfItems(inSection: 0), 3, "the viewer holds the photo tapped alone")
        XCTAssertGreaterThan(pages.contentSize.width, pages.bounds.width, "the viewer has nothing to page to")
        let date = try XCTUnwrap(find("media.gallery.date", in: viewer.view) as? UILabel)
        XCTAssertEqual(date.text, MediaGalleryViewController.when(middle.date), "the viewer did not open on the photo tapped")
    }

    /// KHANDAQ (APP-13 i5, accessibility A-12, docs/SPOKEN.md section 5): the viewer of the gallery turned by
    /// VoiceOver's scroll of three fingers shows the page VoiceOver says it turned to, its sender and date, before
    /// VoiceOver asks what to say; out of an album VoiceOver's own words ("Page 3 of 3") stay. Asked as VoiceOver asks
    /// it, of the delegate of the pages.
    func testTheViewerTurnedByVoiceOverShowsThePageItSays() throws {
        let (objects, realm, amina, chat) = try profile()
        let day: TimeInterval = 86_400
        try add(to: realm, [
            try file(in: chat, from: amina, name: "old.png", path: try picture("old.png"), at: start - 2 * day),
            try file(in: chat, from: amina, name: "middle.png", path: try picture("middle.png"), at: start - day),
            try file(in: chat, from: nil, name: "new.png", path: try picture("new.png"), at: start),
        ])
        let (gallery, _) = try host(chat: chat, objects: objects)
        let middle = try XCTUnwrap(gallery.entries.first { $0.name == "middle.png" })
        let old = try XCTUnwrap(gallery.entries.first { $0.name == "old.png" })
        gallery.act(on: middle)
        spin(1)
        let viewer = try XCTUnwrap(gallery.viewer, "the viewer did not open")
        let pages = try XCTUnwrap(pager(in: viewer.view))
        pages.layoutIfNeeded()
        let status = try XCTUnwrap(pages.delegate as? UIScrollViewAccessibilityDelegate,
                                   "VoiceOver finds no words for its scroll")
        let date = try XCTUnwrap(find("media.gallery.date", in: viewer.view) as? UILabel)
        XCTAssertEqual(date.text, MediaGalleryViewController.when(middle.date))

        pages.contentOffset = CGPoint(x: pages.bounds.width * 2, y: 0)
        XCTAssertNil(status.accessibilityScrollStatus?(for: pages), "a page out of an album lost VoiceOver's own words")
        XCTAssertEqual(date.text, MediaGalleryViewController.when(old.date), "the viewer shows a page VoiceOver left")
    }

    // MARK: - An item that is not here

    /// Section 6, item 5 (version 2; tester 19.12.2026, "it takes me to the chat"): a tap on a photo of the person's that
    /// waits starts its download where it stands, as its entry's Download does: the gallery stays, the item comes at
    /// once with its ring, nothing is handed to the conversation; a person away is waited for, and the gallery says so.
    /// One that stopped comes again the same way.
    func testATapOnAPersonsFileNotHereDownloadsItInPlace() throws {
        let (objects, realm, amina, chat) = try profile()
        let offered = try file(in: chat, from: amina, name: "IMG_0042.jpg", path: nil, at: start, type: .waitingConfirmation)
        let stopped = try file(in: chat, from: amina, name: "IMG_0043.jpg", path: nil, at: start + 60, type: .canceled)
        try add(to: realm, [offered, stopped])
        let offeredId: String = offered.uniqueIdentifier
        let stoppedId: String = stopped.uniqueIdentifier
        let files = RecordingFiles()
        let (gallery, navigation) = try host(chat: chat, objects: objects) { $0.submanagerFiles = files }
        var opened = 0
        gallery.onOpenChat = { _ in opened += 1 }

        let waiting = try XCTUnwrap(gallery.entries.first { $0.messageId == offeredId })
        XCTAssertEqual(waiting.state, .waiting)
        XCTAssertEqual(ChatGallery.inPlace(waiting.state), .download)
        gallery.act(on: waiting)
        XCTAssertEqual(files.accepted, [offeredId], "the download did not start")
        XCTAssertEqual(opened, 0, "the conversation opened")
        XCTAssertNil(GlobalSearchScrollTarget.pending, "the conversation was handed the message")
        XCTAssertTrue(navigation.topViewController === gallery, "the gallery closed")
        XCTAssertEqual(gallery.entries.first { $0.messageId == offeredId }?.state, .coming)
        gallery.collectionView.layoutIfNeeded()
        let tile = try XCTUnwrap(gallery.collectionView.visibleCells.compactMap { $0 as? ChatGalleryTileCell }
            .first { $0.messageId == offeredId })
        let ring = AirTypeSettings.percent(0)
        XCTAssertTrue(tile.accessibilityLabel?.contains(ring) == true, tile.accessibilityLabel ?? "")
        // Amina is away: the file waits for her, and the gallery says so where the person is.
        XCTAssertTrue(allLabels(in: gallery.view).contains { $0.text == String(localized: "air_file_waits_connection") },
                      "the gallery did not say the file waits for its connection")

        let again = try XCTUnwrap(gallery.entries.first { $0.messageId == stoppedId })
        XCTAssertEqual([again.state.rawValue, ChatGallery.inPlace(again.state)?.rawValue], ["stopped", "download"])
        gallery.act(on: again)
        XCTAssertEqual(files.accepted, [offeredId, stoppedId])
        XCTAssertEqual(opened, 0)

        // Show in chat still goes to the message.
        gallery.showInChat(offeredId)
        XCTAssertEqual(opened, 1)
        XCTAssertEqual(GlobalSearchScrollTarget.pending?.messageId, offeredId)
    }

    /// Without room for it here the download does not start, and the gallery says why, as the conversation does.
    func testADownloadWithoutRoomSaysSoInPlace() throws {
        let saved = AirFileLimits.freeBytes
        AirFileLimits.freeBytes = { 1_000 }
        defer { AirFileLimits.freeBytes = saved }
        let (objects, realm, amina, chat) = try profile()
        try add(to: realm, [try file(in: chat, from: amina, name: "IMG_0042.jpg", path: nil, at: start,
                                     type: .waitingConfirmation)])
        let files = RecordingFiles()
        let (gallery, _) = try host(chat: chat, objects: objects) { $0.submanagerFiles = files }
        let waiting = try XCTUnwrap(gallery.entries.first)
        gallery.act(on: waiting)
        XCTAssertEqual(files.accepted, [], "a file was taken without room for it")
        XCTAssertEqual(gallery.entries.first?.state, .waiting)
        let words = try XCTUnwrap(AirFileLimits.noRoomText(name: "IMG_0042.jpg", sizeBytes: 2048))
        XCTAssertTrue(allLabels(in: gallery.view).contains { $0.text == words }, "the gallery did not say why")
    }

    /// A member's file: asked of its sender while they are online (ChatGroupController.memberFileFetch); while they are
    /// away nobody else can send it, so nothing is asked and the gallery says they are offline, as the entry's note does.
    func testAMembersFileNotHereIsAskedOfItsSenderOnlyWhileOnline() throws {
        let (objects, realm, _, _) = try profile()
        let group = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        group.isGroup = true
        group.groupNumber = 12
        group.groupName = "Book club"
        let bilal = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        let key = String(repeating: "A1", count: 32)
        realm.beginWriteTransaction()
        realm.add(group)
        bilal.chatUniqueIdentifier = group.uniqueIdentifier
        bilal.peerId = 7
        bilal.peerName = "Bilal"
        bilal.peerPublicKeyHex = key
        realm.add(bilal)
        try realm.commitWriteTransaction()
        let photo = try file(in: group, from: nil, name: "IMG_0042.jpg", path: nil, at: start, type: .canceled)
        photo.groupSenderPeerId = 7
        photo.messageFile?.groupSenderPubkey = key
        photo.messageFile?.groupPeerName = "Bilal"
        try add(to: realm, [photo])
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let (gallery, _) = try host(chat: group, objects: objects) { $0.submanagerGroups = groups }
        let stopped = try XCTUnwrap(gallery.entries.first)
        XCTAssertEqual(stopped.state, .stopped)

        gallery.act(on: stopped)
        XCTAssertTrue(groups.fetchedGroupFiles.isEmpty, "a file was asked of a sender who is away")
        let away = LargeFileRules.stoppedText(.senderOffline, sender: try XCTUnwrap(stopped.author))
        XCTAssertTrue(allLabels(in: gallery.view).contains { $0.text == away }, "the gallery did not say the sender is away")
        XCTAssertEqual(gallery.entries.first?.state, .stopped)

        groups.onlinePeers[12] = [7]
        gallery.act(on: stopped)
        XCTAssertEqual(groups.fetchedGroupFiles.map { $0.uniqueIdentifier }, [photo.uniqueIdentifier])
    }

    // MARK: - A tap, and Show in chat

    /// Show in chat goes back to the conversation that stands under the gallery and hands it the message. A conversation
    /// of the test's own: a real one left behind hears the keyboard of the tests after it and loads its view without its
    /// managers.
    func testShowInChatGoesBackToTheConversationUnderTheGallery() throws {
        let (objects, realm, amina, chat) = try profile()
        let photo = try file(in: chat, from: amina, name: "sea.png", path: try picture("sea.png"), at: start)
        try add(to: realm, [photo])
        let conversation = Conversation(chat: chat)
        let (gallery, navigation) = try host(chat: chat, objects: objects, under: conversation)
        XCTAssertTrue(gallery.conversationUnder() === conversation)
        var opened = 0
        gallery.onOpenChat = { _ in opened += 1 }

        let photoId: String = photo.uniqueIdentifier
        gallery.showInChat(photoId)
        spin(0.8)
        XCTAssertTrue(navigation.topViewController === conversation, "the gallery did not go back to the conversation")
        XCTAssertEqual(opened, 0, "a second conversation opened")
        XCTAssertEqual(GlobalSearchScrollTarget.pending?.chatId, chat.uniqueIdentifier)
        XCTAssertEqual(GlobalSearchScrollTarget.pending?.messageId, photoId,
                       "the conversation was not handed the message to bring up")
        // Both conversations are ones the gallery goes back to.
        XCTAssertTrue((ChatPrivateController.self as Any) is ChatGalleryConversation.Type)
        XCTAssertTrue((ChatGroupController.self as Any) is ChatGalleryConversation.Type)
    }

    /// Where no conversation stands under it (the group dossier opened from the list), Show in chat opens the chat's
    /// conversation with the message to bring up; so does a tap on an item that is not here where the screen that opened
    /// the gallery gave it no way to download (section 6, item 5).
    func testShowInChatOpensTheConversationWhereNoneStandsUnder() throws {
        let (objects, realm, amina, chat) = try profile()
        let offered = try file(in: chat, from: amina, name: "IMG_0042.jpg", path: nil, at: start, type: .waitingConfirmation)
        try add(to: realm, [offered])
        let (gallery, _) = try host(chat: chat, objects: objects)
        var opened: [OCTChat] = []
        gallery.onOpenChat = { opened.append($0) }

        let entry = try XCTUnwrap(gallery.entries.first)
        XCTAssertEqual([entry.state.rawValue, entry.tap.rawValue], ["waiting", "message"])
        gallery.act(on: entry)
        XCTAssertEqual(opened.count, 1)
        XCTAssertTrue(opened.first == chat)
        let offeredId: String = offered.uniqueIdentifier
        XCTAssertEqual(GlobalSearchScrollTarget.pending?.chatId, chat.uniqueIdentifier)
        XCTAssertEqual(GlobalSearchScrollTarget.pending?.messageId, offeredId)
    }

    /// The long press offers Show in chat, and nothing else.
    func testALongPressOffersShowInChat() throws {
        let (objects, realm, amina, chat) = try profile()
        try add(to: realm, [try file(in: chat, from: amina, name: "sea.png", path: try picture("sea.png"), at: start)])
        let (gallery, _) = try host(chat: chat, objects: objects)
        XCTAssertNotNil(gallery.collectionView(gallery.collectionView,
                                               contextMenuConfigurationForItemAt: IndexPath(item: 0, section: 0),
                                               point: .zero))
        XCTAssertNil(gallery.collectionView(gallery.collectionView,
                                            contextMenuConfigurationForItemAt: IndexPath(item: 3, section: 0),
                                            point: .zero))
    }

    /// Section 7, item 2: as the lock asks for the PIN, what the gallery opened closes, and the gallery with it.
    func testTheLockClosesTheGalleryAndWhatItOpened() throws {
        let (objects, realm, amina, chat) = try profile()
        try add(to: realm, [try file(in: chat, from: amina, name: "sea.png", path: try picture("sea.png"), at: start)])
        let root = UIViewController()
        let (gallery, navigation) = try host(chat: chat, objects: objects, under: root)
        gallery.present(UIViewController(), animated: false)
        XCTAssertNotNil(gallery.presentedViewController)

        NotificationCenter.default.post(name: .khandaqLockDidEngage, object: nil)
        spin(0.5)
        XCTAssertNil(gallery.presentedViewController, "a viewer stayed open over the lock")
        XCTAssertEqual(navigation.viewControllers.count, 1)
        XCTAssertTrue(navigation.topViewController === root, "the gallery stayed under the lock")
    }

    // MARK: - Helpers

    /// The gallery in a window over `under` (a plain screen when nil), once its first read came back.
    @discardableResult
    private func host(chat: OCTChat, objects: OCTSubmanagerObjects, under: UIViewController? = nil,
                      prepare: (ChatAttachmentsController) -> Void = { _ in }) throws
        -> (ChatAttachmentsController, UINavigationController) {
        let gallery = ChatAttachmentsController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerObjects: objects)
        gallery.now = { [start] in Date(timeIntervalSince1970: start + 3600) }
        prepare(gallery)
        let navigation = UINavigationController(rootViewController: under ?? UIViewController())
        navigation.pushViewController(gallery, animated: false)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = navigation
        window.isHidden = false
        // The direction of the language, as the app gives its windows (AppLanguage.applyDirection) and as
        // ChatGallerySnapshotTest does: the grid lays its tiles out by the window's, a gallery in Arabic from the right.
        AppLanguage.applyDirection(to: window)
        self.window = window
        navigation.view.layoutIfNeeded()
        let deadline = Date(timeIntervalSinceNow: 5)
        while !gallery.hasRead, Date() < deadline {
            spin(0.05)
        }
        XCTAssertTrue(gallery.hasRead, "the gallery did not read the chat")
        gallery.collectionView.layoutIfNeeded()
        return (gallery, navigation)
    }

    private func spin(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: seconds))
    }

    private func find(_ identifier: String, in view: UIView) -> UIView? {
        if view.accessibilityIdentifier == identifier {
            return view
        }
        for child in view.subviews {
            if let found = find(identifier, in: child) {
                return found
            }
        }
        return nil
    }

    /// The viewer's pages: its collection that pages.
    private func pager(in view: UIView) -> UICollectionView? {
        if let pages = view as? UICollectionView, pages.isPagingEnabled {
            return pages
        }
        for child in view.subviews {
            if let found = pager(in: child) {
                return found
            }
        }
        return nil
    }

    private func allLabels(in view: UIView) -> [UILabel] {
        var found: [UILabel] = []
        if let label = view as? UILabel {
            found.append(label)
        }
        for child in view.subviews {
            found += allLabels(in: child)
        }
        return found
    }

    private func folder() throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("chat-gallery-\(UUID().uuidString)",
                                                                                      isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        return directory
    }

    private func picture(_ name: String) throws -> String {
        let url = try folder().appendingPathComponent(name)
        let image = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8)).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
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
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "B2", count: 28) + "BBBB0004"
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        return (objects, realmManager.realm, friend, chat)
    }

    private func add(to realm: RLMRealm, _ messages: [OCTMessageAbstract]) throws {
        realm.beginWriteTransaction()
        messages.forEach { realm.add($0) }
        try realm.commitWriteTransaction()
    }

    private func file(in chat: OCTChat, from person: OCTFriend?, name: String, path: String?, at date: TimeInterval,
                      type: OCTMessageFileType = .ready) throws -> OCTMessageAbstract {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.fileSize = 2048
        file.fileType = type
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

/// A conversation of a chat, as the gallery finds one under it.
private final class Conversation: UIViewController, ChatGalleryConversation {
    let chat: OCTChat

    init(chat: OCTChat) {
        self.chat = chat
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}
