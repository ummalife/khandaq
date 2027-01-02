// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import ImageIO
import MobileCoreServices
import PhotosUI
import QuickLook
import UniformTypeIdentifiers
import UserNotifications
import XCTest
@testable import Antidote

/// objcTox and Realm are linked into this test bundle as well as into the app, and the two copies do not mix
/// (OwnCaptionOrderTests): every objcTox object of these tests is made from the class of its name.
private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
    let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
    return unsafeBitCast(cls, to: type)
}

private func defaultTheme() throws -> Theme {
    let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
    return try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
}

private func hexData(_ hex: String) -> Data {
    var data = Data()
    var index = hex.startIndex
    while index < hex.endIndex {
        let next = hex.index(index, offsetBy: 2)
        data.append(UInt8(hex[index..<next], radix: 16) ?? 0)
        index = next
    }
    return data
}

private func photo(_ color: UIColor = .systemTeal) -> UIImage {
    let format = UIGraphicsImageRendererFormat.default()
    format.scale = 1
    return UIGraphicsImageRenderer(size: CGSize(width: 40, height: 30), format: format).image { context in
        color.setFill()
        context.fill(CGRect(x: 0, y: 0, width: 40, height: 30))
    }
}

/// A row of a chat with a person as objcTox keeps it, not stored: a file with `fileId`, or a text with `textId`; the
/// friend's unless `outgoing`.
private func storedRow(fileId: String? = nil, textId: String? = nil, text: String? = nil, at time: TimeInterval,
                       outgoing: Bool = false) throws -> OCTMessageAbstract {
    let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
    message.dateInterval = time
    message.sortTimestamp = time
    message.senderUniqueIdentifier = outgoing ? nil : "friend"
    if let fileId = fileId {
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileIdHex = fileId
        file.fileName = "photo.jpg"
        message.messageFile = file
    }
    else {
        let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = text
        messageText.msgv3HashHex = textId
        message.messageText = messageText
    }
    return message
}

// MARK: - Tags, plans and the caption

/// KHANDAQ (media albums, DESIGN-media-albums.md 2.1 and 2.5): what a send of an album puts on the wire.
final class MediaAlbumPlanTests: XCTestCase {
    func testAPlanTagsEachItemByItsPlaceAndTheCaptionByFF() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 1, hasCaption: true))
        XCTAssertEqual(plan.itemIds.count, 3)
        for (index, id) in plan.itemIds.enumerated() {
            XCTAssertEqual(id.count, 64, "an item's id is not a Tox id of 32 bytes")
            let tag = try XCTUnwrap(MediaAlbum.readTag(id, at: .file))
            XCTAssertEqual(tag.index, index)
            XCTAssertEqual(tag.album, plan.shape.album)
            XCTAssertEqual(tag.count, 3)
            XCTAssertEqual(tag.videos, 1)
            XCTAssertTrue(tag.hasCaption)
            XCTAssertNil(MediaAlbum.readTag(id, at: .text), "an item's id read as a caption")
        }
        XCTAssertEqual(Set(plan.itemIds).count, 3, "two items of one album share an id")
        let caption = try XCTUnwrap(MediaAlbum.readTag(plan.captionId, at: .text))
        XCTAssertTrue(caption.isCaption)
        XCTAssertEqual(caption.album, plan.shape.album)
        XCTAssertNil(MediaAlbum.readTag(plan.captionId, at: .file), "the caption's id read as an item")
    }

    func testAnAlbumWithoutCaptionHasNoCaptionId() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: false))
        XCTAssertNil(plan.captionId)
        XCTAssertEqual(MediaAlbum.readTag(plan.itemIds[0], at: .file)?.hasCaption, false)
    }

    /// KHANDAQ (task 14, 03.12.2026): 2 to 20 items, read and laid out by the same count.
    func testAnAlbumHoldsTwoToTwentyItems() throws {
        XCTAssertNil(MediaAlbum.plan(count: 1, videos: 0, hasCaption: false))
        XCTAssertNil(MediaAlbum.plan(count: 21, videos: 0, hasCaption: false))
        XCTAssertNotNil(MediaAlbum.plan(count: 10, videos: 10, hasCaption: true))
        XCTAssertNil(MediaAlbum.plan(count: 3, videos: 4, hasCaption: false))
        for count in [11, 20] {
            let plan = try XCTUnwrap(MediaAlbum.plan(count: count, videos: 7, hasCaption: true), "no album of \(count)")
            XCTAssertEqual(plan.itemIds.compactMap { MediaAlbum.readTag($0, at: .file)?.index }, Array(0..<count))
            XCTAssertEqual(MediaAlbum.gridCells(count).cells.count, count, "the grid of \(count)")
        }
        XCTAssertEqual(ChatInputViewManager.mediaPerSendLimit, MediaAlbum.maxCount,
                       "one send takes other than an album holds")
    }

    func testTwoAlbumsHaveTwoIds() throws {
        let first = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: false))
        let second = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: false))
        XCTAssertNotEqual(first.shape.album, second.shape.album)
    }

    func testTheCaptionOfAnAlbumFitsOneMessage() {
        XCTAssertTrue(MediaAlbum.captionFits(String(repeating: "a", count: 1334)))
        XCTAssertFalse(MediaAlbum.captionFits(String(repeating: "a", count: 1335)))
        // Two bytes a letter: the limit is of bytes.
        XCTAssertTrue(MediaAlbum.captionFits(String(repeating: "я", count: 667)))
        XCTAssertFalse(MediaAlbum.captionFits(String(repeating: "я", count: 668)))
    }
}

// MARK: - Old clients

/// KHANDAQ (media albums, DESIGN-media-albums.md 6): an album is nothing but files and a text with ids chosen by the
/// sender, so a client that does not read the tags shows each item as a file and the caption as a text; and this client
/// shows a tag of a version it does not know as such.
final class MediaAlbumOldClientTests: XCTestCase {
    private var kept: [AnyObject] = []
    /// Let go before `kept`: an input manager says "not typing" through its submanagers as it goes.
    private var screens: [AnyObject] = []
    private var directories: [URL] = []
    private var window: UIWindow?

    override func tearDown() {
        window?.isHidden = true
        window = nil
        screens.removeAll()
        kept.removeAll()
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories.removeAll()
        super.tearDown()
    }

    func testAnAlbumToAPersonGoesAsSeparateFilesAndAPlainText() throws {
        let (screen, files, chats) = try personScreen()
        screen.sendConfirmedPreviewItems([.image(photo(.systemTeal), fileName: "IMG_1.jpg"),
                                          .image(photo(.systemPink), fileName: "IMG_1.jpg"),
                                          .image(photo(.systemOrange), fileName: "IMG_2.jpg")],
                                         caption: "  Trip to Alanya  ", asAlbum: true)
        wait(until: "the three photos went") { files.sentFileIds.count == 3 && chats.sentAlbumCaptions.count == 1 }

        // Three files, each an ordinary Tox file with an id of 32 bytes and a name of its own.
        let ids = files.sentFileIds.compactMap { $0.fileIdHex }
        XCTAssertEqual(ids.count, 3)
        XCTAssertTrue(ids.allSatisfy { $0.count == 64 && hexData($0).count == 32 })
        XCTAssertEqual(Set(files.sentFileIds.map { $0.file.lowercased() }).count, 3, "two files of the album share a name")
        let tags = ids.compactMap { MediaAlbum.readTag($0, at: .file) }
        XCTAssertEqual(tags.map { $0.index }, [0, 1, 2], "the items did not go in the order of the preview")
        XCTAssertEqual(Set(tags.map { $0.album }).count, 1)
        // The caption: its words alone, as any text, with the album's tag as its msgV3 id.
        let caption = try XCTUnwrap(chats.sentAlbumCaptions.first)
        XCTAssertEqual(caption.text, "Trip to Alanya")
        let captionTag = try XCTUnwrap(MediaAlbum.readTag(caption.messageIdHex, at: .text))
        XCTAssertEqual(captionTag.album, tags.first?.album)
    }

    func testWithGroupOffTheItemsGoAsBefore() throws {
        let (screen, files, chats) = try personScreen()
        screen.sendConfirmedPreviewItems([.image(photo(), fileName: "a.jpg"), .image(photo(), fileName: "b.jpg")],
                                         caption: "Hi", asAlbum: false)
        wait(until: "the two photos went") { files.sentFileIds.count == 2 }
        XCTAssertEqual(files.sentFileIds.map { $0.fileIdHex }, [nil, nil], "a photo sent on its own carries a tag")
        XCTAssertEqual(chats.sentAlbumCaptions.count, 0)
    }

    func testAnAlbumToAGroupGoesWithTheTagsAsTheIdsOfItsFiles() throws {
        let (screen, groups) = try groupScreen()
        screen.sendConfirmedPreviewItems([.image(photo(.systemTeal), fileName: nil),
                                          .image(photo(.systemPink), fileName: nil),
                                          .image(photo(.systemOrange), fileName: nil)],
                                         caption: "", asAlbum: true)
        wait(until: "the three photos went") { groups.sentFileMsgIds.count == 3 }
        let tags = groups.sentFileMsgIds.compactMap { MediaAlbum.readTag($0, at: .file) }
        XCTAssertEqual(tags.map { $0.index }, [0, 1, 2])
        XCTAssertEqual(tags.map { $0.hasCaption }, [false, false, false])
    }

    func testTheRowsOfATagOfAnotherVersionStandOnTheirOwn() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: false))
        // Version 2, which this client does not know: "KQA" 02.
        let later = plan.itemIds.map { "4B514102" + $0.dropFirst(8) }
        XCTAssertNil(MediaAlbum.readTag(later[0], at: .file))
        let rows = later.enumerated().map { index, id in
            MediaAlbum.Row(n: index, isFile: true, author: "them", id: id, timeMs: 1_000 + Int64(index), plain: false, movedMs: nil)
        }
        let assembly = MediaAlbum.assemble(personChat: true, nowMs: 10_000, rows: rows)
        XCTAssertEqual(assembly.grids, [])
        XCTAssertEqual(assembly.hidden, [])
    }

    // MARK: - Helpers

    private func profileWithChat() throws -> (OCTChat, RLMRealm) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("album-send-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        realmManager.add(chat)
        kept.append(realmManager)
        return (chat, realmManager.realm)
    }

    private func presenter() -> UIViewController {
        let presenter = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = presenter
        window.isHidden = false
        self.window = window
        return presenter
    }

    private func personScreen() throws -> (ChatInputViewManager, OCTSubmanagerFilesMock, OCTSubmanagerChatsMock) {
        let (chat, realm) = try profileWithChat()
        let theme = try defaultTheme()
        let input = ChatInputView(theme: theme)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let presenter = self.presenter()
        let screen = ChatInputViewManager(inputView: input,
                                          theme: theme,
                                          chat: chat,
                                          submanagerChats: chats,
                                          submanagerFiles: files,
                                          submanagerObjects: objects,
                                          presentingViewController: presenter)
        kept += [input, chats, files, objects, presenter]
        screens.append(screen)
        return (screen, files, chats)
    }

    private func groupScreen() throws -> (ChatGroupInputViewManager, OCTSubmanagerGroupsMock) {
        let (chat, realm) = try profileWithChat()
        let input = ChatInputView(theme: try defaultTheme())
        let groups = OCTSubmanagerGroupsMock()
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let presenter = self.presenter()
        let screen = ChatGroupInputViewManager(inputView: input,
                                               chat: chat,
                                               submanagerGroups: groups,
                                               submanagerObjects: objects,
                                               presentingViewController: presenter)
        kept += [input, groups, objects, presenter]
        screens.append(screen)
        return (screen, groups)
    }

    /// Lets the main loop run until `condition` holds; the photos are encoded off the main queue.
    private func wait(until what: String, timeout: TimeInterval = 15, _ condition: @escaping () -> Bool) {
        let done = expectation(description: what)
        func check() {
            if condition() {
                done.fulfill()
            }
            else {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.05, execute: check)
            }
        }
        check()
        wait(for: [done], timeout: timeout)
    }
}

// MARK: - One notification

/// KHANDAQ (media albums, DESIGN-media-albums.md 5.6): an album alerts once, for the first of its rows to come, and
/// says what it holds; the push of its item 0 stands for all of it.
final class MediaAlbumNotificationTests: XCTestCase {
    private let chat = "chat-1"
    private let t0: Int64 = 1_764_500_000_000

    func testAnAlbumAlertsOnceForItsFirstItem() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 1, hasCaption: true))
        let gate = MediaAlbumAlertGate()
        let first = gate.file(chat: chat, author: "them", id: plan.itemIds[0], nowMs: t0)
        XCTAssertTrue(first.alerts)
        XCTAssertEqual(first.album?.count, 3)
        XCTAssertEqual(first.album?.videos, 1)
        XCTAssertFalse(gate.file(chat: chat, author: "them", id: plan.itemIds[1], nowMs: t0 + 400).alerts)
        XCTAssertFalse(gate.file(chat: chat, author: "them", id: plan.itemIds[2], nowMs: t0 + 900).alerts)
        let caption = gate.personText(chat: chat, author: "them", wireId: plan.captionId, words: "Trip", nowMs: t0 + 1_000)
        XCTAssertFalse(caption.alerts)
        XCTAssertEqual(caption.caption, "Trip")
    }

    func testItemsInAnyOrderAlertOnce() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        let gate = MediaAlbumAlertGate()
        XCTAssertTrue(gate.file(chat: chat, author: "them", id: plan.itemIds[2], nowMs: t0).alerts)
        XCTAssertFalse(gate.file(chat: chat, author: "them", id: plan.itemIds[0], nowMs: t0 + 10).alerts)
        XCTAssertFalse(gate.file(chat: chat, author: "them", id: plan.itemIds[1], nowMs: t0 + 20).alerts)
    }

    func testACaptionThatComesFirstAlertsAndItsItemsDoNot() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let gate = MediaAlbumAlertGate()
        let caption = gate.personText(chat: chat, author: "them", wireId: plan.captionId, words: "Trip", nowMs: t0)
        XCTAssertTrue(caption.alerts)
        XCTAssertEqual(caption.album?.album, plan.shape.album)
        let item = gate.file(chat: chat, author: "them", id: plan.itemIds[0], nowMs: t0 + 10)
        XCTAssertFalse(item.alerts)
        XCTAssertEqual(item.caption, "Trip")
    }

    func testAnotherAuthorAnotherChatOrAnotherShapeIsAnotherAlert() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        let gate = MediaAlbumAlertGate()
        XCTAssertTrue(gate.file(chat: chat, author: "AA", id: plan.itemIds[0], nowMs: t0).alerts)
        XCTAssertTrue(gate.file(chat: chat, author: "BB", id: plan.itemIds[1], nowMs: t0).alerts, "another author's copy")
        XCTAssertTrue(gate.file(chat: "chat-2", author: "AA", id: plan.itemIds[1], nowMs: t0).alerts, "another chat")
        // An item of the same album id that says another count is shown, and alerts, on its own.
        var other = plan.shape
        other.index = 1
        other.count = 4
        let stray = try XCTUnwrap(MediaAlbum.makeTag(other))
        XCTAssertTrue(gate.file(chat: chat, author: "AA", id: stray, nowMs: t0 + 5).alerts)
        // Ordinary rows alert as always.
        XCTAssertTrue(gate.file(chat: chat, author: "AA", id: String(repeating: "AB", count: 32), nowMs: t0).alerts)
        XCTAssertNil(gate.file(chat: chat, author: "AA", id: nil, nowMs: t0).album)
        XCTAssertTrue(gate.personText(chat: chat, author: "AA", wireId: nil, words: "Hi", nowMs: t0).alerts)
    }

    func testTheGroupCaptionWithinFiveSecondsOfTheLastItemAlertsNobody() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let gate = MediaAlbumAlertGate()
        XCTAssertTrue(gate.file(chat: chat, author: "AA", id: plan.itemIds[0], nowMs: t0).alerts)
        XCTAssertFalse(gate.file(chat: chat, author: "AA", id: plan.itemIds[1], nowMs: t0 + 1_000).alerts)
        XCTAssertTrue(gate.groupText(chat: chat, author: "BB", plain: true, words: "Nice", nowMs: t0 + 2_000).alerts,
                      "another member's text taken for the caption")
        XCTAssertTrue(gate.groupText(chat: chat, author: "AA", plain: false, words: "here", nowMs: t0 + 2_000).alerts,
                      "a place or a private text taken for the caption")
        let caption = gate.groupText(chat: chat, author: "AA", plain: true, words: "Trip", nowMs: t0 + 6_000)
        XCTAssertFalse(caption.alerts)
        XCTAssertEqual(caption.caption, "Trip")
        XCTAssertTrue(gate.groupText(chat: chat, author: "AA", plain: true, words: "And more", nowMs: t0 + 6_500).alerts,
                      "a second text taken for the caption")
    }

    func testAGroupTextLaterThanFiveSecondsIsNoCaption() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let gate = MediaAlbumAlertGate()
        _ = gate.file(chat: chat, author: "AA", id: plan.itemIds[0], nowMs: t0)
        _ = gate.file(chat: chat, author: "AA", id: plan.itemIds[1], nowMs: t0 + 1_000)
        XCTAssertTrue(gate.groupText(chat: chat, author: "AA", plain: true, words: "Late", nowMs: t0 + 6_001).alerts)
    }

    func testAnAlbumQuietForHalfAnHourIsForgotten() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: false))
        let gate = MediaAlbumAlertGate()
        XCTAssertTrue(gate.file(chat: chat, author: "AA", id: plan.itemIds[0], nowMs: t0).alerts)
        XCTAssertTrue(gate.file(chat: chat, author: "AA", id: plan.itemIds[1], nowMs: t0 + MediaAlbumAlertGate.forgetMs + 1).alerts)
    }

    /// The new rows of a change (task 48): those dated after the newest message known before it, newest first; on a tie
    /// the one the change lists first.
    func testTheNewRowsOfAChangeAreThoseNewerThanEverythingKnownBefore() {
        XCTAssertEqual(NotificationCoordinator.freshRows(dates: [102, 104, 103, 99], after: 100), [1, 2, 0])
        XCTAssertEqual(NotificationCoordinator.freshRows(dates: [99, 100], after: 100), [])
        XCTAssertEqual(NotificationCoordinator.freshRows(dates: [], after: 100), [])
        XCTAssertEqual(NotificationCoordinator.freshRows(dates: [101, 102, 101], after: 100), [1, 0, 2])
        XCTAssertEqual(NotificationCoordinator.newestFirst([99, 104, 99]), [1, 0, 2])
    }

    func testOnlyItem0OfAnAlbumWakes() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: false))
        XCTAssertTrue(OCTPushPreview.albumFileWakes(plan.itemIds[0]))
        XCTAssertFalse(OCTPushPreview.albumFileWakes(plan.itemIds[1]))
        XCTAssertFalse(OCTPushPreview.albumFileWakes(plan.itemIds[2]))
        XCTAssertTrue(OCTPushPreview.albumFileWakes(String(repeating: "AB", count: 32)), "an ordinary file stopped waking")
    }

    /// The wake of item 0 carries what the album holds and its caption; the push extension shows it in the language of
    /// the phone and names the album, so that the app skips its own notification for every row of it.
    func testThePushOfItem0SaysWhatTheAlbumHoldsInEachLanguage() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 1, hasCaption: true))
        OCTPushPreview.setAlbumCaption("Поездка", forAlbumIdHex: plan.shape.album)
        defer { OCTPushPreview.setAlbumCaption(nil, forAlbumIdHex: plan.shape.album) }
        let fields = NSMutableDictionary(dictionary: ["k": "photo", "b": "IMG_1.jpg", "n": "Amina",
                                                      "ts": NSNumber(value: Int64(sentAt)),
                                                      "h": "f:" + plan.itemIds[0].uppercased()])
        OCTPushPreview.addAlbumWakeFields(fields, forFileIdHex: plan.itemIds[0])
        XCTAssertNil(fields["b"], "the file name of item 0 went in the album's push")
        XCTAssertEqual(fields["al"] as? String, plan.shape.album)
        XCTAssertEqual((fields["an"] as? NSNumber)?.intValue, 3)
        XCTAssertEqual((fields["av"] as? NSNumber)?.intValue, 1)

        let expected = ["en": "\u{1F4F7} Album: 2 photos, 1 video\nПоездка",
                        "ru": "\u{1F4F7} Альбом: 2 фото, 1 видео\nПоездка",
                        "ar": "\u{1F4F7} ألبوم: صورتان، فيديو واحد\nПоездка",
                        "zh": "\u{1F4F7} 相册：2 张照片，1 个视频\nПоездка"]
        for (language, body) in expected {
            let plaintext = try XCTUnwrap(OCTPushPreview.plaintext(withFields: fields as? [String: Any] ?? [:]))
            let sealed = try XCTUnwrap(OCTPushPreview.sealPlaintext(plaintext, key: hexData(contactKey), nonce: nil))
            let content = UNMutableNotificationContent()
            XCTAssertTrue(PushPreviewPresenter.apply(to: content,
                                                     userInfo: ["khq_pv": sealed, "sender_pubkey": publicKey],
                                                     masterKey: hexData(masterKey),
                                                     allowedSenders: hexData(publicKey),
                                                     showsContent: true,
                                                     language: language,
                                                     now: Date(timeIntervalSince1970: sentAt + 60)), language)
            XCTAssertEqual(content.body, body, language)
            XCTAssertEqual(content.userInfo[PushPreviewPresenter.albumKey] as? String, plan.shape.album, language)
        }
    }

    /// KHANDAQ (task 14, 03.12.2026): the push of an album of 20 says what it holds, as one of 3 does.
    func testThePushOfAnAlbumOfTwentySaysWhatItHolds() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 20, videos: 7, hasCaption: false))
        let fields = NSMutableDictionary(dictionary: ["k": "photo", "b": "IMG_1.jpg", "n": "Amina",
                                                      "ts": NSNumber(value: Int64(sentAt)),
                                                      "h": "f:" + plan.itemIds[0].uppercased()])
        OCTPushPreview.addAlbumWakeFields(fields, forFileIdHex: plan.itemIds[0])
        XCTAssertEqual(fields["al"] as? String, plan.shape.album, "the push of item 0 names no album of 20")
        XCTAssertEqual((fields["an"] as? NSNumber)?.intValue, 20)
        XCTAssertEqual((fields["av"] as? NSNumber)?.intValue, 7)

        // Russian, Arabic and Chinese as Unicode scalars: 13 photos and 7 videos in the words of PushPreviewText,
        // the counts in Arabic-Indic digits in Arabic (CNT-10).
        let expected: [String: String] = ["en": "\u{1F4F7} Album: 13 photos, 7 videos",
                                          "ru": "\u{1F4F7} \u{410}\u{43B}\u{44C}\u{431}\u{43E}\u{43C}: "
                                              + "13 \u{444}\u{43E}\u{442}\u{43E}, 7 \u{432}\u{438}\u{434}\u{435}\u{43E}",
                                          "ar": "\u{1F4F7} \u{623}\u{644}\u{628}\u{648}\u{645}: "
                                              + "\u{661}\u{663} \u{635}\u{648}\u{631}\u{629}\u{60C} "
                                              + "\u{667} \u{641}\u{64A}\u{62F}\u{64A}\u{648}\u{647}\u{627}\u{62A}",
                                          "zh": "\u{1F4F7} \u{76F8}\u{518C}\u{FF1A}13 \u{5F20}\u{7167}\u{7247}\u{FF0C}"
                                              + "7 \u{4E2A}\u{89C6}\u{9891}"]
        for (language, body) in expected {
            let plaintext = try XCTUnwrap(OCTPushPreview.plaintext(withFields: fields as? [String: Any] ?? [:]))
            let sealed = try XCTUnwrap(OCTPushPreview.sealPlaintext(plaintext, key: hexData(contactKey), nonce: nil))
            let content = UNMutableNotificationContent()
            XCTAssertTrue(PushPreviewPresenter.apply(to: content,
                                                     userInfo: ["khq_pv": sealed, "sender_pubkey": publicKey],
                                                     masterKey: hexData(masterKey),
                                                     allowedSenders: hexData(publicKey),
                                                     showsContent: true,
                                                     language: language,
                                                     now: Date(timeIntervalSince1970: sentAt + 60)), language)
            XCTAssertEqual(content.body, body, language)
            XCTAssertEqual(content.userInfo[PushPreviewPresenter.albumKey] as? String, plan.shape.album, language)
        }
    }

    func testAnAlbumOfVideosIsMarkedAsVideo() {
        XCTAssertEqual(PushPreviewText.albumBody(count: 2, videos: 2, language: "en"), "\u{1F3AC} Album: 2 videos")
        XCTAssertEqual(PushPreviewText.albumBody(count: 4, videos: 0, language: "ru"), "\u{1F4F7} Альбом: 4 фото")
        XCTAssertEqual(PushPreviewText.albumBody(count: 5, videos: 0, language: "zh"), "\u{1F4F7} 相册：5 张照片")
    }

    // The keys of PushPreviewTests: a contact's key is derived from the master key and the contact's public key.
    private let masterKey = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"
    private let publicKey = "7E5A6B1C2D3E4F50617283940A1B2C3D4E5F60718293A4B5C6D7E8F901122334"
    private let contactKey = "76437c9f9a1e86d7731ab94a0b7329c55129122bd40e4f05c71c22a7b3d88e75"
    private let sentAt: TimeInterval = 1_763_571_600
}

// MARK: - The list of chats

/// KHANDAQ (media albums, DESIGN-media-albums.md 5.5): an album with its caption is one unread message, and the list
/// names it by its caption or by what it holds.
final class MediaAlbumListTests: XCTestCase {
    func testAnAlbumWithItsCaptionCountsOnceUnread() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        let t: TimeInterval = 1_764_500_000
        let rows = [try storedRow(fileId: plan.itemIds[0], at: t),
                    try storedRow(fileId: plan.itemIds[1], at: t + 1),
                    try storedRow(fileId: plan.itemIds[2], at: t + 2),
                    try storedRow(textId: plan.captionId, text: "Trip", at: t + 3),
                    try storedRow(textId: String(repeating: "AB", count: 32), text: "Hello", at: t + 4)]
        XCTAssertEqual(MediaAlbumLog.unreadCount(of: rows, isGroup: false, countsAsUnread: { _ in true }, withheld: { _ in false }), 2)
        XCTAssertEqual(MediaAlbumLog.unreadCount(of: Array(rows[3...]), isGroup: false, countsAsUnread: { _ in true },
                                                 withheld: { _ in false }), 2,
                       "a caption whose items have not come counted as nothing")
        XCTAssertEqual(MediaAlbumLog.unreadCount(of: rows, isGroup: false, countsAsUnread: { !$0.isOutgoing() && $0.messageFile == nil },
                                                 withheld: { _ in false }), 2)
    }

    func testTheListNamesAnAlbumByWhatItHolds() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 1, hasCaption: false))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        let item = try storedRow(fileId: plan.itemIds[1], at: 1_764_500_000)
        XCTAssertEqual(MediaAlbumLog.listPreview(of: item, in: chat), MediaAlbum.title(count: 3, videos: 1))
        let ordinary = try storedRow(fileId: String(repeating: "AB", count: 32), at: 1_764_500_000)
        XCTAssertNil(MediaAlbumLog.listPreview(of: ordinary, in: chat))
    }
}

// MARK: - The menu

/// KHANDAQ (media albums, DESIGN-media-albums.md 1.4): the menu of an album acts on all of it.
final class MediaAlbumMenuTests: XCTestCase {
    func testTheMenuOfAnAlbumCopiesItsCaptionAndSavesAndDownloadsAll() {
        var facts = ChatMessageMenuFacts()
        facts.canReply = true
        facts.copied = .photo(path: "/tmp/photo.jpg")
        facts.canForward = true
        facts.album = ChatMessageMenuAlbum(caption: "Trip", canSave: true, canDownload: true)
        // KHANDAQ (X-1, docs/MESSAGE-MENU.md section 2.1): Download all before Save all; no Forward while an item of it
        // waits to come (an album is here when every item of it is).
        XCTAssertEqual(ChatMessageMenu.items(for: facts),
                       [.reply, .pin, .copyCaption, .downloadAll, .saveAll, .delete, .select])
        facts.album = ChatMessageMenuAlbum(caption: "Trip", canSave: true, isHere: true)
        facts.canTranslate = true
        XCTAssertEqual(ChatMessageMenu.items(for: facts),
                       [.reply, .pin, .copyCaption, .translate, .forward, .saveToSaved, .saveAll, .delete, .select],
                       "an album here goes on whole, and its caption translates")
    }

    func testAnAlbumWithoutCaptionOrFilesHasNothingToCopySaveOrDownload() {
        var facts = ChatMessageMenuFacts()
        facts.copied = .text("Trip")
        facts.album = ChatMessageMenuAlbum(caption: nil, canSave: false, canDownload: false)
        // Nor the words of the row the menu was opened on: an album's copy is its caption. Nothing of it here: no Forward.
        XCTAssertEqual(ChatMessageMenu.items(for: facts), [.reply, .pin, .delete, .select])
    }

    /// The link Copy Link takes is the caption's, the words the menu copies: the one the long press was on, else the
    /// first, as a text's; a caption without a link, or no caption, has no Copy Link, whatever the row's own words said.
    func testTheMenuOfAnAlbumCopiesALinkOfItsCaption() throws {
        let link = "https://khandaq.org/u#1A5A1A5A"
        let words = "Old site https://example.com/old, new " + link
        func items(_ caption: String?, pressed: String?) throws -> (items: [ChatMessageMenuItem], link: String?) {
            var facts = ChatMessageMenuFacts()
            facts.copied = .text("the row of the first photo https://example.com/row")
            facts.link = "https://example.com/row"
            MediaAlbumActions.fill(&facts, with: try album(caption: caption), tiles: [], pressedLink: pressed)
            return (ChatMessageMenu.items(for: facts), facts.link)
        }
        // No item of the album is here (no tiles): no Forward (MESSAGE-MENU.md section 2.1).
        let first = try items(words, pressed: nil)
        XCTAssertEqual(first.items, [.reply, .pin, .copyCaption, .copyLink, .delete, .select])
        XCTAssertEqual(first.link, "https://example.com/old")
        XCTAssertEqual(try items(words, pressed: link).link, link)
        XCTAssertEqual(try items(words, pressed: "https://example.com/other").link, "https://example.com/old",
                       "a link of other words is not one of the caption's")
        let plain = try items("Trip to Alanya", pressed: nil)
        XCTAssertEqual(plain.items, [.reply, .pin, .copyCaption, .delete, .select])
        XCTAssertNil(plain.link)
        let none = try items(nil, pressed: link)
        XCTAssertEqual(none.items, [.reply, .pin, .delete, .select])
        XCTAssertNil(none.link)
    }

    /// KHANDAQ (task 25, docs/APP-LANGUAGES.md decision 5): the quote of a reply to an album travels, so a device in a
    /// language other than those every client reads writes it in English; a caption is the person's words.
    func testTheQuoteOfAnAlbumIsWrittenInWordsEveryClientReads() throws {
        let plain = try self.album(caption: nil)
        XCTAssertEqual(MediaAlbumActions.quote(of: plain, language: "fa"), "Album: 2 photos")
        XCTAssertEqual(MediaAlbumActions.quote(of: plain, language: "de"), "Album: 2 photos")
        XCTAssertEqual(MediaAlbumActions.quote(of: plain, language: "en"), "Album: 2 photos")
        XCTAssertEqual(MediaAlbumActions.quote(of: plain, language: "ru"), "Альбом: 2 фото")
        XCTAssertEqual(MediaAlbumActions.quote(of: plain, language: "ar"), "ألبوم: صورتان")
        XCTAssertEqual(MediaAlbumActions.quote(of: plain, language: "zh"), "相册：2 张照片")
        XCTAssertEqual(MediaAlbumActions.quote(of: try self.album(caption: "Trip to Alanya"), language: "fa"), "Trip to Alanya")
    }

    /// An album of two photos with `caption`, as the log reads it.
    private func album(caption words: String?) throws -> MediaAlbumLog.Album {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: words != nil))
        let items = try (0..<2).map { try storedRow(fileId: plan.itemIds[$0], at: 1 + TimeInterval($0)) }
        let caption = try words.map { try storedRow(textId: plan.captionId, text: $0, at: 3) }
        let grid = MediaAlbum.Grid(anchor: 0, shape: plan.shape, author: "them", cells: [0, 1], caption: caption == nil ? nil : 2,
                                   items: [0, 1], copies: [])
        return MediaAlbumLog.Album(grid: grid, anchor: items[0], cells: items, items: items, copies: [], caption: caption)
    }

    func testAMessageOutOfAnAlbumHasNoneOfItsItems() {
        var facts = ChatMessageMenuFacts()
        facts.copied = .photo(path: "/tmp/photo.jpg")
        let items = ChatMessageMenu.items(for: facts)
        XCTAssertTrue(items.contains(.copyPhoto))
        XCTAssertFalse(items.contains(.copyCaption) || items.contains(.saveAll) || items.contains(.downloadAll))
    }

    func testTheItemsOfTheAlbumAreWordedInEachLanguage() throws {
        let keys = ["media_album_copy_caption", "media_album_save_all", "media_album_download_all", "media_album_counter_format",
                    "media_album_group_switch", "media_album_limit", "media_album_caption_too_long", "media_send_remove",
                    "media_album_move_earlier", "media_album_move_later", "media_send_summary_format",
                    "media_send_chosen_format",
                    "media_album_sending_format", "media_album_received_format", "media_album_not_sent_format"]
        let english = try strings("en")
        for language in ["en", "ru", "ar", "zh"] {
            let table = try strings(language)
            for key in keys {
                let words = try XCTUnwrap(table[key], "\(language) has no \(key)")
                XCTAssertFalse(words.isEmpty, "\(language): \(key)")
                XCTAssertEqual(placeholders(words), placeholders(english[key] ?? ""), "\(language): \(key)")
            }
        }
        XCTAssertEqual(ChatMessageMenuItem.copyCaption.title, String(localized: "media_album_copy_caption"))
    }

    /// KHANDAQ (task 14, 03.12.2026): the 21st is refused in every language with 20 in its words, as Android words it
    /// (strings_album.xml, album_too_many). Russian, Arabic and Chinese as Unicode scalars.
    func testTheLimitSaysTwentyInEachLanguage() throws {
        let expected: [String: String] = [
            "en": "Up to 20 photos and videos at once",
            "ru": "\u{41D}\u{435} \u{431}\u{43E}\u{43B}\u{44C}\u{448}\u{435} 20 "
                + "\u{444}\u{43E}\u{442}\u{43E} \u{438} "
                + "\u{432}\u{438}\u{434}\u{435}\u{43E} \u{437}\u{430} "
                + "\u{440}\u{430}\u{437}",
            "ar": "\u{62D}\u{62A}\u{649} 20 \u{635}\u{648}\u{631}\u{629} "
                + "\u{648}\u{645}\u{642}\u{637}\u{639} "
                + "\u{641}\u{64A}\u{62F}\u{64A}\u{648} \u{641}\u{64A} "
                + "\u{627}\u{644}\u{645}\u{631}\u{629} "
                + "\u{627}\u{644}\u{648}\u{627}\u{62D}\u{62F}\u{629}",
            "zh": "\u{4E00}\u{6B21}\u{6700}\u{591A} 20 "
                + "\u{5F20}\u{7167}\u{7247}\u{548C}\u{89C6}\u{9891}"]
        for (language, words) in expected {
            XCTAssertEqual(try strings(language)["media_album_limit"], words, language)
        }
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.5): the counter of the preview in each language. Russian, Arabic and
    /// Chinese as Unicode scalars.
    func testTheCounterIsWordedInEachLanguage() throws {
        let expected: [String: String] = [
            "en": "Chosen: %1$d of %2$d",
            "ru": "\u{412}\u{44B}\u{431}\u{440}\u{430}\u{43D}\u{43E}: %1$d \u{438}\u{437} %2$d",
            "ar": "\u{627}\u{644}\u{645}\u{62D}\u{62F}\u{62F}: %1$d \u{645}\u{646} %2$d",
            "zh": "\u{5DF2}\u{9009}\u{FF1A}%1$d / %2$d"]
        for (language, words) in expected {
            XCTAssertEqual(try strings(language)["media_send_chosen_format"], words, language)
        }
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.5): the progress of an album in each language. Russian, Arabic and
    /// Chinese as Unicode scalars.
    func testTheProgressIsWordedInEachLanguage() throws {
        let expected: [String: [String: String]] = [
            "media_album_sending_format": [
                "en": "Sending: %1$d of %2$d, %3$d%%",
                "ru": "\u{41E}\u{442}\u{43F}\u{440}\u{430}\u{432}\u{43A}\u{430}: %1$d \u{438}\u{437} %2$d, %3$d%%",
                "ar": "\u{62C}\u{627}\u{631}\u{64D} \u{627}\u{644}\u{625}\u{631}\u{633}\u{627}\u{644}: %1$d \u{645}\u{646} %2$d\u{60C} %3$d%%",
                "zh": "\u{6B63}\u{5728}\u{53D1}\u{9001}\u{FF1A}%1$d / %2$d\u{FF0C}%3$d%%"],
            "media_album_received_format": [
                "en": "Received: %1$d of %2$d",
                "ru": "\u{41F}\u{43E}\u{43B}\u{443}\u{447}\u{435}\u{43D}\u{43E}: %1$d \u{438}\u{437} %2$d",
                "ar": "\u{62A}\u{645} \u{627}\u{644}\u{627}\u{633}\u{62A}\u{644}\u{627}\u{645}: %1$d \u{645}\u{646} %2$d",
                "zh": "\u{5DF2}\u{63A5}\u{6536}\u{FF1A}%1$d / %2$d"],
            "media_album_not_sent_format": [
                "en": "Not sent: %1$d",
                "ru": "\u{41D}\u{435} \u{43E}\u{442}\u{43F}\u{440}\u{430}\u{432}\u{43B}\u{435}\u{43D}\u{43E}: %1$d",
                "ar": "\u{644}\u{645} \u{64A}\u{64F}\u{631}\u{633}\u{644}: %1$d",
                "zh": "\u{672A}\u{53D1}\u{9001}\u{FF1A}%1$d"]]
        for (key, languages) in expected {
            for (language, words) in languages {
                XCTAssertEqual(try strings(language)[key], words, "\(language): \(key)")
            }
        }
    }

    /// KHANDAQ (task 14): what failed, in one place (OCTMessageAbstract.isFailedOutgoingFile): a file of ours cancelled
    /// without the mark of a person's cancel. Not one called off, not one that went or goes, not one of theirs. A file
    /// cancelled before the mark was kept has none, and counts as failed.
    func testAFileOfOursFailedWhenNobodyCalledItOff() throws {
        func row(_ type: OCTMessageFileType, _ pausedBy: OCTMessageFilePausedBy, theirs: Bool = false) throws -> OCTMessageAbstract {
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileType = type
            file.pausedBy = pausedBy
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.senderUniqueIdentifier = theirs ? "friend" : nil
            message.messageFile = file
            return message
        }
        let none = OCTMessageFilePausedBy.none
        XCTAssertTrue(try row(.canceled, none).isFailedOutgoingFile, "a file of ours that failed")
        XCTAssertTrue(try row(.canceled, .connection).isFailedOutgoingFile, "a file of ours that failed while it waited")
        XCTAssertFalse(try row(.canceled, .userCancel).isFailedOutgoingFile, "a file of ours a person called off failed")
        for type in [OCTMessageFileType.waitingConfirmation, .loading, .paused, .ready] {
            XCTAssertFalse(try row(type, none).isFailedOutgoingFile, "a file of ours of type \(type.rawValue) failed")
        }
        XCTAssertFalse(try row(.canceled, none, theirs: true).isFailedOutgoingFile, "a file of theirs failed")
        let text = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        XCTAssertFalse(text.isFailedOutgoingFile, "a message with no file failed")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2 and 1.4), as the desktop's test of the grid: the album's menu has
    /// Send again while an item of ours failed, and it sends those alone, each as a tap on its cell does; one a person
    /// called off (its cell has no Send again) and one that went are not sent. "Not sent" counts both that did not go.
    func testSendAgainOfAnAlbumSendsTheItemsOfOursThatFailed() throws {
        var sent: [String] = []
        func tile(_ id: String, _ state: ChatGenericFileCellModel.State, again: Bool = true,
                  incoming: Bool = false) -> MediaAlbumTileModel {
            var tile = MediaAlbumTileModel()
            tile.messageId = id
            tile.state = state
            tile.incoming = incoming
            tile.bytes = 64_000
            if again {
                tile.retryHandle = { sent.append(id) }
            }
            return tile
        }
        func offers(_ tiles: [MediaAlbumTileModel]) throws -> Bool {
            return MediaAlbumActions.menuFacts(for: try album(caption: nil), tiles: tiles).canSendAgain
        }
        let going = [tile("a", .done), tile("b", .loading), tile("c", .waitingConfirmation)]
        XCTAssertFalse(try offers(going), "Send again while nothing failed")
        MediaAlbumActions.sendAgainAll(tiles: going)
        XCTAssertEqual(sent, [], "an item that went or goes was sent again")

        let failed = [tile("a", .done), tile("b", .cancelled), tile("c", .done)]
        XCTAssertEqual(MediaAlbumProgress.of(failed, count: 3, incoming: false), .notSent(1))
        XCTAssertTrue(try offers(failed), "no Send again for an item that failed")
        MediaAlbumActions.sendAgainAll(tiles: failed)
        XCTAssertEqual(sent, ["b"])

        sent = []
        let calledOff = [tile("a", .done), tile("b", .cancelled, again: false), tile("c", .done)]
        XCTAssertEqual(MediaAlbumProgress.of(calledOff, count: 3, incoming: false), .notSent(1))
        XCTAssertFalse(try offers(calledOff), "Send again for an item the person called off")
        MediaAlbumActions.sendAgainAll(tiles: calledOff)
        XCTAssertEqual(sent, [])

        let both = [tile("a", .cancelled), tile("b", .cancelled, again: false), tile("c", .done), .empty]
        XCTAssertEqual(MediaAlbumProgress.of(both, count: 4, incoming: false), .notSent(2))
        MediaAlbumActions.sendAgainAll(tiles: both)
        XCTAssertEqual(sent, ["a"])

        // Theirs that stopped coming is Download all's.
        sent = []
        let theirs = [tile("a", .cancelled, incoming: true), tile("b", .done, incoming: true)]
        XCTAssertFalse(try offers(theirs), "Send again for an item of theirs")
        MediaAlbumActions.sendAgainAll(tiles: theirs)
        XCTAssertEqual(sent, [])

        var menu = ChatMessageMenuFacts()
        menu.album = ChatMessageMenuAlbum(caption: nil, canSave: true, canDownload: true, canShowAll: false, canSendAgain: true)
        XCTAssertEqual(ChatMessageMenu.items(for: menu),
                       [.reply, .pin, .downloadAll, .saveAll, .sendAgain, .delete, .select])
        XCTAssertEqual(ChatMessageMenuItem.sendAgain.title, String(localized: "air_file_retry_outgoing"))
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md sections 1 and 2.2): an album is here when every item of it is, so Forward
    /// takes it whole; Cancel sending stops every item of ours that still goes or waits to go, as the Cancel of its own
    /// cell does, and nothing of theirs, nothing that went and nothing that failed.
    func testAnAlbumHereGoesOnAndCancelSendingStopsOursOnTheirWay() throws {
        var stopped: [String] = []
        func tile(_ id: String, _ state: ChatGenericFileCellModel.State, incoming: Bool = false,
                  path: String? = "/tmp/item.jpg") -> MediaAlbumTileModel {
            var tile = MediaAlbumTileModel()
            tile.messageId = id
            tile.state = state
            tile.incoming = incoming
            tile.path = path
            tile.cancelHandle = { stopped.append(id) }
            return tile
        }
        let album = try self.album(caption: nil)
        let ours = [tile("a", .done), tile("b", .loading), tile("c", .waitingConfirmation), tile("d", .cancelled)]
        let facts = MediaAlbumActions.menuFacts(for: album, tiles: ours)
        XCTAssertTrue(facts.isHere, "every item of ours is here")
        XCTAssertTrue(facts.canCancelSending)
        MediaAlbumActions.cancelSendingAll(tiles: ours)
        XCTAssertEqual(stopped, ["b", "c"])

        stopped = []
        let theirs = [tile("a", .done, incoming: true), tile("b", .loading, incoming: true, path: nil)]
        let theirFacts = MediaAlbumActions.menuFacts(for: album, tiles: theirs)
        XCTAssertFalse(theirFacts.isHere, "an item still coming is not here")
        XCTAssertFalse(theirFacts.canCancelSending, "Cancel sending for items of theirs")
        MediaAlbumActions.cancelSendingAll(tiles: theirs)
        XCTAssertEqual(stopped, [])
        XCTAssertTrue(MediaAlbumActions.menuFacts(for: album, tiles: [tile("a", .done, incoming: true),
                                                                     tile("b", .done, incoming: true)]).isHere)
        XCTAssertFalse(MediaAlbumActions.menuFacts(for: album, tiles: [tile("a", .done), .empty]).isHere,
                       "an album still moving into its cells")

        var menu = ChatMessageMenuFacts()
        menu.album = ChatMessageMenuAlbum(caption: nil, canSave: true, canSendAgain: true, isHere: true, canCancelSending: true)
        XCTAssertEqual(ChatMessageMenu.items(for: menu),
                       [.reply, .pin, .forward, .saveToSaved, .saveAll, .sendAgain, .cancelSending, .delete, .select])
        XCTAssertEqual(ChatMessageMenuItem.cancelSending.title, String(localized: "air_tray_cancel"))
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.5): Send again of the menu in each language, the words of a file's
    /// own Send again. Russian, Arabic and Chinese as Unicode scalars.
    func testSendAgainIsWordedInEachLanguage() throws {
        let expected: [String: String] = [
            "en": "Send again",
            "ru": "\u{41E}\u{442}\u{43F}\u{440}\u{430}\u{432}\u{438}\u{442}\u{44C} \u{441}\u{43D}\u{43E}\u{432}\u{430}",
            "ar": "\u{627}\u{644}\u{625}\u{631}\u{633}\u{627}\u{644} \u{645}\u{62C}\u{62F}\u{62F}\u{64B}\u{627}",
            "zh": "\u{91CD}\u{65B0}\u{53D1}\u{9001}"]
        for (language, words) in expected {
            XCTAssertEqual(try strings(language)["air_file_retry_outgoing"], words, language)
        }
    }

    /// Download all starts every item that waits for Accept or stopped coming, and nothing else.
    func testDownloadAllStartsTheItemsThatWait() throws {
        var started: [String] = []
        func tile(_ id: String, _ state: ChatGenericFileCellModel.State, incoming: Bool = true) -> MediaAlbumTileModel {
            var tile = MediaAlbumTileModel()
            tile.messageId = id
            tile.state = state
            tile.incoming = incoming
            tile.startLoadingHandle = { started.append(id) }
            tile.retryHandle = { started.append(id + " again") }
            return tile
        }
        let tiles = [tile("a", .waitingConfirmation), tile("b", .done), tile("c", .cancelled), tile("d", .loading),
                     tile("e", .waitingConfirmation, incoming: false), .empty]
        MediaAlbumActions.downloadAll(tiles: tiles)
        XCTAssertEqual(started, ["a", "c again"])
    }

    /// KHANDAQ (02.12.2026, inbox #106): an album with items of Khandaq Community that are here already offers Show
    /// all, which shows those and nothing else; Download all keeps to the items that have to come. Each such cell says
    /// that it waits for the tap.
    func testShowAllShowsTheItemsOfTheCommunityThatAreHere() throws {
        var done: [String] = []
        func tile(_ id: String, _ state: ChatGenericFileCellModel.State,
                  showsOnTap: Bool = false) -> MediaAlbumTileModel {
            var tile = MediaAlbumTileModel()
            tile.messageId = id
            tile.state = state
            tile.showsOnTap = showsOnTap
            tile.startLoadingHandle = { done.append(id) }
            tile.retryHandle = { done.append(id + " again") }
            return tile
        }
        let here = [tile("a", .waitingConfirmation, showsOnTap: true), tile("b", .done),
                    tile("c", .waitingConfirmation, showsOnTap: true)]
        let facts = MediaAlbumActions.menuFacts(for: try album(caption: nil), tiles: here)
        XCTAssertTrue(facts.canShowAll)
        XCTAssertFalse(facts.canDownload, "a file here already has nothing to download")
        MediaAlbumActions.showAll(tiles: here)
        XCTAssertEqual(done, ["a", "c"])

        done = []
        let mixed = here + [tile("d", .waitingConfirmation), tile("e", .cancelled)]
        XCTAssertTrue(MediaAlbumActions.menuFacts(for: try album(caption: nil), tiles: mixed).canDownload)
        MediaAlbumActions.downloadAll(tiles: mixed)
        XCTAssertEqual(done, ["d", "e again"])
        let toCome = [tile("d", .waitingConfirmation)]
        XCTAssertFalse(MediaAlbumActions.menuFacts(for: try album(caption: nil), tiles: toCome).canShowAll)

        var menu = ChatMessageMenuFacts()
        menu.album = ChatMessageMenuAlbum(caption: nil, canSave: true, canDownload: true, canShowAll: true)
        XCTAssertEqual(ChatMessageMenu.items(for: menu),
                       [.reply, .pin, .downloadAll, .showAll, .saveAll, .delete, .select])
        XCTAssertEqual(ChatMessageMenuItem.showAll.title, String(localized: "media_album_show_all"))

        // A cell of a group's album is filled as the item's own entry is (ChatGroupController.albumTile).
        let entry = ChatIncomingFileCellModel()
        KhandaqCommunity.shapeEntry(entry, hold: .held) {}
        let filled = MediaAlbumTileModel(file: entry, messageId: "a", path: nil, isVideo: false, incoming: true)
        XCTAssertTrue(filled.showsOnTap, "the cell of an item here already does not say Show")

        let cell = MediaAlbumTileView()
        cell.configure(tile("a", .waitingConfirmation, showsOnTap: true))
        XCTAssertEqual(cell.accessibilityValue, String(localized: "air_file_waits_tap"))
        cell.configure(tile("d", .waitingConfirmation))
        XCTAssertEqual(cell.accessibilityValue, String(localized: "air_file_accept"))

        for language in ["en", "ru", "ar", "zh"] {
            let table = try strings(language)
            for key in ["media_album_show_all", "air_file_show", "air_file_waits_tap"] {
                XCTAssertFalse((table[key] ?? "").isEmpty, "\(language) has no \(key)")
            }
        }
    }

    private func strings(_ language: String) throws -> [String: String] {
        let folder = try XCTUnwrap(Bundle.main.path(forResource: language, ofType: "lproj"), "no \(language).lproj")
        let table = try XCTUnwrap(NSDictionary(contentsOfFile: folder + "/Localizable.strings") as? [String: String])
        return table
    }

    private func placeholders(_ format: String) -> [String] {
        let pattern = try! NSRegularExpression(pattern: "%[0-9]+\\$[@d]|%[@d]")
        let range = NSRange(format.startIndex..., in: format)
        return pattern.matches(in: format, range: range).compactMap { Range($0.range, in: format).map { String(format[$0]) } }.sorted()
    }
}

// MARK: - The grid

/// KHANDAQ (media albums, DESIGN-media-albums.md 4): the grid draws the cells of the vectors at 300 pt, the box of a
/// photo alone (MED-28), and at the width it stands at where that is less, from the right in Arabic, and says which of
/// how many each cell is.
final class MediaAlbumGridTests: XCTestCase {
    func testTheGridDrawsTheCellsOfTheVectors() {
        for n in MediaAlbum.minCount...MediaAlbum.maxCount {
            let grid = laidOutGrid(n, rightToLeft: false)
            let drawn = MediaAlbum.drawnCells(n, width: 300, mirrored: false)
            XCTAssertEqual(grid.intrinsicContentSize, CGSize(width: 300, height: drawn.height), "the size of \(n)")
            XCTAssertEqual(grid.tiles.prefix(n).map { $0.frame }, drawn.cells.map { CGRect(x: $0.x, y: $0.y, width: $0.w, height: $0.h) },
                           "the cells of \(n)")
        }
    }

    func testTheGridRunsFromTheRightInArabic() {
        for n in [2, 3, 5, 7] {
            let grid = laidOutGrid(n, rightToLeft: true)
            let mirrored = MediaAlbum.drawnCells(n, width: 300, mirrored: true)
            XCTAssertEqual(grid.tiles.prefix(n).map { $0.frame }, mirrored.cells.map { CGRect(x: $0.x, y: $0.y, width: $0.w, height: $0.h) },
                           "the cells of \(n) from the right")
        }
        // Item 0 of three, the large cell, stands at the right edge.
        let three = laidOutGrid(3, rightToLeft: true)
        XCTAssertEqual(three.tiles[0].frame.maxX, 300)
    }

    /// KHANDAQ (MED-28, DESIGN-media-albums.md 4.1): a grid that stands narrower than 300, in a bubble with less room,
    /// draws its cells at the width it stands at, square and by the shapes of their pictures, as Android lays the grid
    /// out at the width its bubble gives it: they meet its edges, and nothing of them is cut.
    func testAGridNarrowerThanItsWidestDrawsItsCellsAtItsWidth() {
        // The room of a bubble on a phone 320 wide: 94 % of the column between its margins of 12, less the insets of 4.
        let width = 270
        var albums: [[Int?]] = (MediaAlbum.minCount...MediaAlbum.maxCount).map { Array(repeating: nil, count: $0) }
        albums.append([500, 924])
        for shapes in albums {
            let n = shapes.count
            let shaped = shapes.contains(where: { $0 != nil }) ? " by their shapes" : ""
            let what = "\(n)\(shaped) at \(width)"
            let drawn = MediaAlbum.drawnCells(n, shapes: shapes, width: width, mirrored: false)
            let grid = laidOutGrid(n, rightToLeft: false, shapes: shapes)
            grid.frame = CGRect(x: 0, y: 0, width: CGFloat(width), height: CGFloat(drawn.height))
            grid.layoutIfNeeded()
            let cells = drawn.cells.map { CGRect(x: $0.x, y: $0.y, width: $0.w, height: $0.h) }
            XCTAssertEqual(grid.tiles.prefix(n).map { $0.frame }, cells, "the cells of \(what)")
        }
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 4.3): once every cell has the shape of its picture, the grid is laid out
    /// by them, from the left and from the right; while one has none, as section 4.1 draws it.
    func testTheGridTakesTheShapesOnceEveryCellHasOne() {
        let shapes = [1333, 750, 1778, 563, 1000]
        for rightToLeft in [false, true] {
            let grid = laidOutGrid(5, rightToLeft: rightToLeft, shapes: shapes)
            let drawn = MediaAlbum.drawnCells(5, shapes: shapes, width: 300, mirrored: rightToLeft)
            XCTAssertEqual(drawn.cells, MediaAlbum.drawnShapedCells(shapes, width: 300, mirrored: rightToLeft).cells)
            XCTAssertNotEqual(drawn.cells, MediaAlbum.drawnCells(5, width: 300, mirrored: rightToLeft).cells)
            XCTAssertEqual(grid.intrinsicContentSize, CGSize(width: 300, height: drawn.height), "the size by the shapes")
            XCTAssertEqual(grid.tiles.prefix(5).map { $0.frame }, drawn.cells.map { CGRect(x: $0.x, y: $0.y, width: $0.w, height: $0.h) },
                           "the cells by the shapes" + (rightToLeft ? " from the right" : ""))
        }
        var missing: [Int?] = shapes
        missing[3] = nil
        let grid = laidOutGrid(5, rightToLeft: false, shapes: missing)
        let square = MediaAlbum.drawnCells(5, width: 300, mirrored: false)
        XCTAssertEqual(MediaAlbum.drawnCells(5, shapes: missing, width: 300, mirrored: false).cells, square.cells)
        XCTAssertEqual(grid.intrinsicContentSize, CGSize(width: 300, height: square.height), "a cell without a shape")
        XCTAssertEqual(grid.tiles.prefix(5).map { $0.frame }, square.cells.map { CGRect(x: $0.x, y: $0.y, width: $0.w, height: $0.h) },
                       "the cells while one has no shape")
    }

    func testAGridDrawnAgainWithFewerItemsHidesTheRest() {
        let grid = laidOutGrid(5, rightToLeft: false)
        grid.configure(Array(repeating: tile(), count: 2))
        grid.layoutIfNeeded()
        XCTAssertEqual(grid.cellCount, 2)
        XCTAssertEqual(grid.tiles.filter { !$0.isHidden }.count, 2)
    }

    func testEachCellSaysWhichOfHowManyItIs() {
        let grid = laidOutGrid(3, rightToLeft: false)
        XCTAssertEqual(grid.tiles[1].accessibilityLabel,
                       String(localized: "media_label_photo") + ", " + String(localized: "media_album_counter_format", 2, 3))
        var empty = grid.tiles.map { $0.model }
        empty[2] = .empty
        grid.configure(empty)
        XCTAssertEqual(grid.tiles[2].accessibilityLabel, String(localized: "media_album_counter_format", 3, 3))
        XCTAssertEqual(grid.tiles[2].accessibilityTraits, UIAccessibilityTraitNone)
    }

    /// A cell crops the picture, never the length of its video: the badge stands whole inside the cell, with the gap of
    /// the rest of the corner, in every grid and for a length that is wider than the cell. KHANDAQ (redesign v2, C05;
    /// Android's air_media_length_play): the play glyph stands before the length on a plate with round ends, and gives
    /// way where the cell is too small for both.
    func testTheLengthOfAVideoShowsWholeInsideItsCell() throws {
        for n in MediaAlbum.minCount...MediaAlbum.maxCount {
            let grid = laidOutGrid(n, rightToLeft: false)
            for tile in grid.tiles.prefix(n) {
                tile.setThumbnail(photo(), duration: "1:02:03")
                tile.layoutIfNeeded()
                let badge = try XCTUnwrap(tile.subviews.first { $0.subviews.contains { ($0 as? UILabel)?.text == "1:02:03" } })
                XCTAssertFalse(badge.isHidden)
                XCTAssertTrue(tile.bounds.contains(badge.frame), "the badge of a cell of \(n) goes out of it")
                XCTAssertEqual(badge.layer.cornerRadius, badge.bounds.height / 2, accuracy: 0.5, "the plate has no round ends")
                let glyph = try XCTUnwrap(badge.subviews.first { $0 is UIImageView })
                let words = try XCTUnwrap(badge.subviews.compactMap { $0 as? UILabel }.first)
                if !glyph.isHidden {
                    XCTAssertLessThanOrEqual(glyph.frame.maxX, words.frame.minX, "the glyph does not stand before the length")
                }
            }
        }
        let tiny = MediaAlbumTileView(frame: CGRect(x: 0, y: 0, width: 36, height: 36))
        tiny.setThumbnail(photo(), duration: "11:02:03")
        tiny.layoutIfNeeded()
        let badge = try XCTUnwrap(tiny.subviews.first { $0.subviews.contains { $0 is UILabel } })
        XCTAssertTrue(tiny.bounds.contains(badge.frame), "a length wider than the cell goes out of it")
        let label = try XCTUnwrap(badge.subviews.compactMap { $0 as? UILabel }.first)
        XCTAssertTrue(label.adjustsFontSizeToFitWidth, "a length wider than the cell is cut")
        XCTAssertTrue(badge.bounds.contains(label.frame))
        XCTAssertGreaterThan(label.frame.width, 0, "the length gave way to the glyph")
        XCTAssertTrue(try XCTUnwrap(badge.subviews.first { $0 is UIImageView }).isHidden, "the glyph took the room of the length")
    }

    /// KHANDAQ (redesign v2, C05; Android's air_media_length_play): a video's length on its picture: the play glyph as
    /// tall as the words' size before the digits, in Arabic too (a time), on a plate of the media shade with round ends.
    func testTheLengthOfAVideoHasThePlayGlyphBeforeIt() throws {
        for direction in [UISemanticContentAttribute.forceLeftToRight, .forceRightToLeft] {
            let holder = UIView(frame: CGRect(x: 0, y: 0, width: 200, height: 100))
            holder.semanticContentAttribute = direction
            let length = AirMediaLengthView()
            holder.addSubview(length)
            length.text = "0:42"
            let size = length.sizeThatFits(.zero)
            length.frame = CGRect(origin: .zero, size: size)
            length.layoutIfNeeded()
            let glyph = try XCTUnwrap(length.subviews.first { $0 is UIImageView })
            let words = try XCTUnwrap(length.subviews.compactMap { $0 as? UILabel }.first)
            XCTAssertFalse(glyph.isHidden, "\(direction.rawValue)")
            XCTAssertEqual(glyph.frame.width, length.glyphSide)
            XCTAssertEqual(glyph.frame.minX, AirMediaLengthView.padding.width)
            XCTAssertEqual(words.frame.minX, glyph.frame.maxX + AirMediaLengthView.gap, "\(direction.rawValue)")
            XCTAssertEqual(length.layer.cornerRadius, size.height / 2, accuracy: 0.01)
            XCTAssertTrue(length.backgroundColor === KQColor.mediaShade)
            XCTAssertEqual(words.text, "0:42")
        }
    }

    func testTheEntryOfAnAlbumIsAsFarAlongAsItsSlowestItem() {
        XCTAssertEqual(ChatAlbumCellModel.entryState([.done, .loading, .done]), .loading)
        XCTAssertEqual(ChatAlbumCellModel.entryState([.done, .cancelled, .loading]), .cancelled)
        XCTAssertEqual(ChatAlbumCellModel.entryState([.done, .waitingConfirmation]), .waitingConfirmation)
        XCTAssertEqual(ChatAlbumCellModel.entryState([.done, .done]), .done)
        XCTAssertEqual(ChatAlbumCellModel.entryState([]), .loading)
    }

    private func tile() -> MediaAlbumTileModel {
        var tile = MediaAlbumTileModel()
        tile.messageId = UUID().uuidString
        tile.state = .done
        return tile
    }

    private func laidOutGrid(_ n: Int, rightToLeft: Bool, shapes: [Int?]? = nil) -> MediaAlbumGridView {
        let grid = MediaAlbumGridView()
        grid.configure((0..<n).map { index in
            var item = tile()
            item.shape = shapes?[index]
            return item
        })
        grid.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
        grid.frame = CGRect(origin: .zero, size: grid.intrinsicContentSize)
        grid.layoutIfNeeded()
        return grid
    }
}

/// KHANDAQ (task 14, DESIGN-media-albums.md 4.3): the shape of a cell's picture is read from its file as it is shown: a
/// photo after its EXIF turn, a video after the rotation of its header; a file that gives no size has none.
final class MediaAlbumShapesTests: XCTestCase {
    private var directory: URL!

    override func setUpWithError() throws {
        try super.setUpWithError()
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("album-shapes-\(UUID().uuidString)",
                                                                                 isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
    }

    override func tearDown() {
        try? FileManager.default.removeItem(at: directory)
        super.tearDown()
    }

    func testAPhotoIsReadAfterItsTurn() throws {
        XCTAssertEqual(MediaAlbumShapes.shape(ofFileAt: try photo(orientation: 1), isVideo: false), 1333)
        XCTAssertEqual(MediaAlbumShapes.shape(ofFileAt: try photo(orientation: 6), isVideo: false), 750,
                       "a photo turned by its EXIF is read as it lies")
        XCTAssertNil(MediaAlbumShapes.shape(ofFileAt: directory.appendingPathComponent("none.jpg").path, isVideo: false))
    }

    func testAVideoIsReadAfterItsRotation() throws {
        XCTAssertEqual(MediaAlbumShapes.shape(ofFileAt: try video(turned: false), isVideo: true), 2000)
        XCTAssertEqual(MediaAlbumShapes.shape(ofFileAt: try video(turned: true), isVideo: true), 500,
                       "a video turned by its header is read as it lies")
    }

    /// A JPEG of 40 by 30 pixels with the EXIF `orientation`.
    private func photo(orientation: Int) throws -> String {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: CGSize(width: 40, height: 30), format: format).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 40, height: 30))
        }
        let url = directory.appendingPathComponent("photo-\(orientation).jpg")
        let destination = try XCTUnwrap(CGImageDestinationCreateWithURL(url as CFURL, "public.jpeg" as CFString, 1, nil))
        CGImageDestinationAddImage(destination, try XCTUnwrap(image.cgImage),
                                   [kCGImagePropertyOrientation: orientation] as CFDictionary)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
        return url.path
    }

    /// An H.264 video of 64 by 32 pixels, two frames, its header turned by a quarter when `turned`.
    private func video(turned: Bool) throws -> String {
        let url = directory.appendingPathComponent("clip-\(turned).mp4")
        let width = 64
        let height = 32
        let writer = try AVAssetWriter(outputURL: url, fileType: AVFileType.mp4)
        let input = AVAssetWriterInput(mediaType: AVMediaType.video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264,
            AVVideoWidthKey: width,
            AVVideoHeightKey: height,
        ])
        input.transform = turned ? CGAffineTransform(rotationAngle: .pi / 2) : .identity
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width,
            kCVPixelBufferHeightKey as String: height,
        ])
        writer.add(input)
        XCTAssertTrue(writer.startWriting(), "the writer did not start: \(String(describing: writer.error))")
        writer.startSession(atSourceTime: kCMTimeZero)
        for frame in 0..<2 {
            while !input.isReadyForMoreMediaData {
                Thread.sleep(forTimeInterval: 0.01)
            }
            var buffer: CVPixelBuffer?
            guard let pool = adaptor.pixelBufferPool,
                  CVPixelBufferPoolCreatePixelBuffer(nil, pool, &buffer) == kCVReturnSuccess,
                  let pixels = buffer else {
                XCTFail("no pixel buffer for frame \(frame)")
                break
            }
            CVPixelBufferLockBaseAddress(pixels, [])
            if let base = CVPixelBufferGetBaseAddress(pixels) {
                memset(base, Int32(frame * 64), CVPixelBufferGetDataSize(pixels))
            }
            CVPixelBufferUnlockBaseAddress(pixels, [])
            XCTAssertTrue(adaptor.append(pixels, withPresentationTime: CMTimeMake(Int64(frame), 10)))
        }
        input.markAsFinished()
        writer.endSession(atSourceTime: CMTimeMake(2, 10))
        let written = expectation(description: "the video is written")
        writer.finishWriting {
            written.fulfill()
        }
        wait(for: [written], timeout: 20)
        XCTAssertEqual(writer.status, .completed, "\(String(describing: writer.error))")
        return url.path
    }
}

// MARK: - The pictures of the cells

/// KHANDAQ (MED-28b, DESIGN-media-albums.md 4.2): a cell reads its photo for itself, at the size it is drawn at, as
/// Android's Glide reads one for the view of its cell: its points times the screen's scale, each side rounded up,
/// covered by the photo; off the main thread, a layout only starting the read and none reading again what was asked
/// for; one picture of a file kept, which a smaller cell takes as it is; never the picture of a file the cell left.
final class MediaAlbumThumbnailTests: XCTestCase {
    private var directory: URL!
    private var readPhoto: ((String, CGSize) -> UIImage?)!
    private let lock = NSLock()
    /// The reads of photos the cells asked for, in their order: the file, the box, whether on the main thread.
    private var asked: [(path: String, box: CGSize, onMain: Bool)] = []
    /// The file whose reads wait until the test opens the gate.
    private var gated: String?
    private let gate = DispatchGroup()
    private var gateClosed = false
    private let scale = UIScreen.main.scale

    override func setUpWithError() throws {
        try super.setUpWithError()
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("album-pictures-\(UUID().uuidString)",
                                                                                 isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        MediaAlbumTileView.forgetPictures()
        readPhoto = MediaAlbumTileView.readPhoto
        let read: (String, CGSize) -> UIImage? = MediaAlbumTileView.readPhoto
        let gate = self.gate
        MediaAlbumTileView.readPhoto = { [weak self] path, box in
            var waits = false
            if let self = self {
                self.lock.lock()
                self.asked.append((path, box, Thread.isMainThread))
                waits = path == self.gated
                self.lock.unlock()
            }
            if waits {
                _ = gate.wait(timeout: .now() + 5)
            }
            return read(path, box)
        }
    }

    override func tearDown() {
        openGate()
        MediaAlbumTileView.readPhoto = readPhoto
        MediaAlbumTileView.forgetPictures()
        try? FileManager.default.removeItem(at: directory)
        super.tearDown()
    }

    /// The box of a cell is its points times the screen's scale, each side rounded up.
    func testTheBoxOfACellIsItsPointsTimesTheScaleRoundedUp() {
        XCTAssertEqual(MediaAlbumTileView.pixelBox(of: CGSize(width: 200, height: 133), scale: 3),
                       CGSize(width: 600, height: 399))
        XCTAssertEqual(MediaAlbumTileView.pixelBox(of: CGSize(width: 67.4, height: 50.1), scale: 3),
                       CGSize(width: 203, height: 151))
        XCTAssertEqual(MediaAlbumTileView.pixelBox(of: CGSize(width: 67.4, height: 50.1), scale: 2),
                       CGSize(width: 135, height: 101))
    }

    /// A photo covers the box it is read for, cut to its middle: its longer side as long as that takes, a panorama's at
    /// most three times the box's longer side, and that side for a file that gives no size.
    func testAPhotoIsReadDownToTheLongerSideThatCoversTheBox() throws {
        let photo = try self.photo("four-three.jpg", width: 1200, height: 900)
        XCTAssertEqual(ChatFileMediaLoader.longerSide(ofPhotoAt: photo, covering: CGSize(width: 600, height: 600)), 800,
                       accuracy: 0.001, "a photo of 4:3 in a square: as tall as the box")
        XCTAssertEqual(ChatFileMediaLoader.longerSide(ofPhotoAt: photo, covering: CGSize(width: 600, height: 300)), 600,
                       accuracy: 0.001, "a wide box: as wide as the box")
        let panorama = try self.photo("panorama.jpg", width: 1200, height: 200)
        let square = CGSize(width: 100, height: 100)
        XCTAssertEqual(ChatFileMediaLoader.longerSide(ofPhotoAt: panorama, covering: square), 300, accuracy: 0.001,
                       "a panorama stops at three times the box")
        let none = directory.appendingPathComponent("none.jpg").path
        XCTAssertEqual(ChatFileMediaLoader.longerSide(ofPhotoAt: none, covering: CGSize(width: 201, height: 150)), 201)
    }

    /// A cell reads its photo for its own pixels once it is laid out, off the main thread: a photo of 4:3 in a cell of
    /// 200 points as tall as the cell's pixels and a third wider, not 160 points on its longer side.
    func testACellReadsItsPhotoForItsOwnPixelsOffTheMainThread() throws {
        let path = try photo("photo.jpg", width: 1200, height: 900)
        let tile = cell(path, CGSize(width: 200, height: 200))
        XCTAssertNil(picture(of: tile), "the layout read the photo itself")
        let shown = pixels(of: try shownPicture(of: tile))
        XCTAssertEqual(reads().map { $0.box }, [box(200, 200)])
        XCTAssertEqual(reads().map { $0.onMain }, [false], "a photo was read on the main thread")
        let side = box(200, 200).height
        XCTAssertEqual(shown.height, side, accuracy: 1)
        XCTAssertEqual(shown.width, side * 4 / 3, accuracy: 1)
    }

    /// In an album of 20 a cell stands about 67 points on a phone 320 wide: each reads its photo for its own pixels,
    /// less than the 160 points every cell read before.
    func testTheCellsOfAnAlbumOfTwentyReadLessThanBefore() throws {
        let bytes = try Data(contentsOf: URL(fileURLWithPath: try photo("photo.jpg", width: 1200, height: 900)))
        var models: [MediaAlbumTileModel] = []
        for index in 0..<20 {
            let url = directory.appendingPathComponent("item-\(index).jpg")
            try bytes.write(to: url)
            var model = MediaAlbumTileModel()
            model.messageId = "item-\(index)"
            model.state = .done
            model.path = url.path
            models.append(model)
        }
        let drawn = MediaAlbum.drawnCells(20, width: 270, mirrored: false)
        let grid = MediaAlbumGridView()
        grid.configure(models)
        grid.frame = CGRect(x: 0, y: 0, width: 270, height: CGFloat(drawn.height))
        grid.layoutIfNeeded()
        wait(until: "every cell shows its photo") { grid.tiles.prefix(20).allSatisfy { picture(of: $0) != nil } }
        let before = 160 * scale * (160 * scale * 3 / 4)
        for (index, cell) in drawn.cells.enumerated() {
            let own = box(CGFloat(cell.w), CGFloat(cell.h))
            let boxes = reads().filter { $0.path == models[index].path }.map { $0.box }
            XCTAssertEqual(boxes, [own], "the box of cell \(index)")
            let shown = pixels(of: try XCTUnwrap(picture(of: grid.tiles[index])))
            XCTAssertTrue(shown.width >= own.width - 1 && shown.height >= own.height - 1,
                          "cell \(index) is not covered")
            XCTAssertLessThan(shown.width * shown.height, before, "cell \(index) holds as much as before")
        }
    }

    /// A cell that grows past the box of its picture reads its photo again and keeps its picture meanwhile; a smaller
    /// cell takes the picture kept as it is, with no read: one picture of a file is kept, not one of each size.
    func testACellThatGrowsReadsAgainAndASmallerOneTakesThePictureKept() throws {
        let path = try photo("photo.jpg", width: 1200, height: 900)
        let tile = cell(path, CGSize(width: 67, height: 67))
        let small = try shownPicture(of: tile)
        tile.frame = CGRect(x: 0, y: 0, width: 200, height: 200)
        tile.layoutIfNeeded()
        XCTAssertTrue(picture(of: tile) === small, "the cell let its picture go while it reads a larger one")
        wait(until: "the cell shows a larger picture") { picture(of: tile) !== small }
        let large = try XCTUnwrap(picture(of: tile))
        XCTAssertEqual(reads().map { $0.box }, [box(67, 67), box(200, 200)])
        XCTAssertGreaterThan(pixels(of: large).width, pixels(of: small).width)

        let other = cell(path, CGSize(width: 67, height: 67))
        XCTAssertTrue(picture(of: other) === large, "a smaller cell did not take the picture kept")
        RunLoop.main.run(until: Date().addingTimeInterval(0.2))
        XCTAssertTrue(picture(of: other) === large, "a smaller cell read a picture of its own")
        XCTAssertEqual(reads().count, 2, "a smaller cell read the photo again")
    }

    /// A cell of another shape than the box of the picture kept reads for both boxes together, so that the first shape
    /// again reads nothing.
    func testACellOfAnotherShapeReadsForBothBoxes() throws {
        let path = try photo("photo.jpg", width: 1200, height: 900)
        let first = try shownPicture(of: cell(path, CGSize(width: 200, height: 100)))
        let tall = cell(path, CGSize(width: 100, height: 200))
        XCTAssertTrue(picture(of: tall) === first, "the picture kept does not show at once")
        wait(until: "the tall cell shows its own picture") { picture(of: tall) !== first }
        XCTAssertEqual(reads().map { $0.box }, [box(200, 100), box(200, 200)])
        let wide = cell(path, CGSize(width: 200, height: 100))
        XCTAssertTrue(picture(of: wide) === picture(of: tall), "the wide cell does not take the picture of both boxes")
        RunLoop.main.run(until: Date().addingTimeInterval(0.2))
        XCTAssertEqual(reads().count, 2, "the wide cell read the photo again")
    }

    /// No layout reads again: not while the cell's read is on its way, not once it ended, not a file that gives no
    /// picture. A cell filled again with that file reads it once more, as before.
    func testALayoutReadsNothingAgain() throws {
        let path = try photo("photo.jpg", width: 1200, height: 900)
        closeGate(for: path)
        let tile = cell(path, CGSize(width: 200, height: 200))
        wait(until: "the cell's read starts") { reads().count == 1 }
        layOutAgain(tile)
        XCTAssertEqual(reads().count, 1, "a layout read the photo again while its read was on its way")
        openGate()
        _ = try shownPicture(of: tile)
        layOutAgain(tile)
        XCTAssertEqual(reads().count, 1, "a layout read the photo again")

        let broken = directory.appendingPathComponent("broken.jpg")
        try Data("not a photo".utf8).write(to: broken)
        let empty = cell(broken.path, CGSize(width: 200, height: 200))
        wait(until: "the file that gives no picture is read") { reads().count == 2 }
        RunLoop.main.run(until: Date().addingTimeInterval(0.3))
        layOutAgain(empty)
        XCTAssertEqual(reads().count, 2, "a layout read a file that gives no picture again")
        XCTAssertNil(picture(of: empty))
        cell(broken.path, CGSize(width: 200, height: 200), tile: empty)
        wait(until: "a cell filled again reads its file again") { reads().count == 3 }
    }

    /// A cell given another file before the read of the one before ends never shows the picture of that read, which is
    /// kept for a cell of that file; it reads its new file for the box it is drawn at now.
    func testACellGivenAnotherFileNeverShowsThePictureOfTheOneBefore() throws {
        let left = try photo("left.jpg", width: 1200, height: 900)
        let next = try photo("next.jpg", width: 900, height: 1200)
        closeGate(for: left)
        let tile = cell(left, CGSize(width: 67, height: 67))
        cell(next, CGSize(width: 200, height: 200), tile: tile)
        let shown = try shownPicture(of: tile)
        openGate()
        let probe = MediaAlbumTileView()
        wait(until: "the read of the file the cell left ends") {
            var model = MediaAlbumTileModel()
            model.messageId = "probe"
            model.path = left
            probe.configure(model)
            return picture(of: probe) != nil
        }
        RunLoop.main.run(until: Date().addingTimeInterval(0.2))
        XCTAssertTrue(picture(of: tile) === shown, "the cell shows the picture of the file it left")
        XCTAssertEqual(reads().filter { $0.path == next }.map { $0.box }, [box(200, 200)],
                       "the new file was not read for the box the cell is drawn at")
        let side = box(200, 200).width
        XCTAssertEqual(pixels(of: shown).width, side, accuracy: 1)
        XCTAssertEqual(pixels(of: shown).height, side * 4 / 3, accuracy: 1)
    }

    // MARK: - Helpers

    /// A JPEG of `width` by `height` pixels.
    private func photo(_ name: String, width: Int, height: Int) throws -> String {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let size = CGSize(width: width, height: height)
        let image = UIGraphicsImageRenderer(size: size, format: format).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(origin: .zero, size: size))
        }
        let url = directory.appendingPathComponent(name)
        let destination = try XCTUnwrap(CGImageDestinationCreateWithURL(url as CFURL, "public.jpeg" as CFString, 1,
                                                                        nil))
        CGImageDestinationAddImage(destination, try XCTUnwrap(image.cgImage), nil)
        XCTAssertTrue(CGImageDestinationFinalize(destination))
        return url.path
    }

    /// A cell `size` points large that shows the photo at `path`, laid out; `tile` filled again when given.
    @discardableResult
    private func cell(_ path: String, _ size: CGSize,
                      tile: MediaAlbumTileView = MediaAlbumTileView()) -> MediaAlbumTileView {
        var model = MediaAlbumTileModel()
        model.messageId = UUID().uuidString
        model.state = .done
        model.path = path
        tile.configure(model)
        tile.frame = CGRect(origin: .zero, size: size)
        tile.layoutIfNeeded()
        return tile
    }

    /// Five layouts of `tile`, the main loop run after each.
    private func layOutAgain(_ tile: MediaAlbumTileView) {
        for _ in 0..<5 {
            tile.setNeedsLayout()
            tile.layoutIfNeeded()
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        }
    }

    /// The picture a cell shows: its view that fills it, not the mark in its middle.
    private func picture(of tile: MediaAlbumTileView) -> UIImage? {
        return tile.subviews.compactMap { $0 as? UIImageView }.first { $0.contentMode == .scaleAspectFill }?.image
    }

    private func shownPicture(of tile: MediaAlbumTileView) throws -> UIImage {
        wait(until: "the cell shows a picture") { picture(of: tile) != nil }
        return try XCTUnwrap(picture(of: tile))
    }

    private func pixels(of image: UIImage) -> CGSize {
        return CGSize(width: image.size.width * image.scale, height: image.size.height * image.scale)
    }

    /// The pixels of a cell `width` by `height` points on this screen.
    private func box(_ width: CGFloat, _ height: CGFloat) -> CGSize {
        return CGSize(width: (width * scale).rounded(.up), height: (height * scale).rounded(.up))
    }

    private func reads() -> [(path: String, box: CGSize, onMain: Bool)] {
        lock.lock()
        defer {
            lock.unlock()
        }
        return asked
    }

    private func closeGate(for path: String) {
        lock.lock()
        gated = path
        lock.unlock()
        gate.enter()
        gateClosed = true
    }

    private func openGate() {
        if gateClosed {
            gateClosed = false
            gate.leave()
        }
    }

    /// Runs the main loop until `condition` holds, for at most `timeout` seconds.
    private func wait(until what: String, timeout: TimeInterval = 10, _ condition: () -> Bool) {
        let end = Date().addingTimeInterval(timeout)
        while !condition(), Date() < end {
            RunLoop.main.run(until: Date().addingTimeInterval(0.01))
        }
        XCTAssertTrue(condition(), "never: \(what)")
    }
}

// MARK: - The viewer

/// KHANDAQ (media albums, DESIGN-media-albums.md 5.5): the viewer says which of the album's items it shows, and its
/// caption.
final class MediaAlbumViewerTests: XCTestCase {
    func testTheViewerSaysWhichItemOfTheAlbumItShowsAndTheCaption() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("album-\(UUID().uuidString).png")
        try XCTUnwrap(UIImagePNGRepresentation(photo())).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let date = Date(timeIntervalSince1970: 1_790_000_000)
        let items = [GalleryItem(url: url, isVideo: false, senderName: "Amina", date: date),
                     GalleryItem(url: url, isVideo: false, senderName: "Amina", date: date,
                                 album: GalleryAlbumPlace(place: 1, count: 2, caption: "Trip")),
                     GalleryItem(url: url, isVideo: false, senderName: "Amina", date: date,
                                 album: GalleryAlbumPlace(place: 2, count: 2, caption: "Trip"))]
        let gallery = MediaGalleryViewController(items: items, startIndex: 2)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = gallery
        window.isHidden = false
        defer { window.isHidden = true }
        let shown = expectation(description: "the gallery showed its item")
        DispatchQueue.main.async { shown.fulfill() }
        wait(for: [shown], timeout: 5)

        let counter = try XCTUnwrap(label("media.gallery.album.counter", in: gallery.view))
        XCTAssertFalse(counter.isHidden)
        XCTAssertEqual(counter.text, String(localized: "media_album_counter_format", 2, 2))
        let caption = try XCTUnwrap(label("media.gallery.album.caption", in: gallery.view))
        XCTAssertEqual(caption.text, "Trip")
        XCTAssertFalse(try XCTUnwrap(caption.superview).isHidden)
    }

    /// KHANDAQ (APP-13 i5, accessibility A-12, docs/SPOKEN.md section 5): VoiceOver's scroll of three fingers says the
    /// place of the album the counter shows, "2 of 2", where it would say "Page 3 of 3" by its own words; the counter
    /// follows the page first. A page out of an album and the strip of thumbnails keep VoiceOver's own words. Asked as
    /// VoiceOver asks it, of the delegate of the pages.
    func testVoiceOversScrollOfTheViewerSaysThePlaceTheCounterShows() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("album-\(UUID().uuidString).png")
        try XCTUnwrap(UIImagePNGRepresentation(photo())).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let date = Date(timeIntervalSince1970: 1_790_000_000)
        let items = [GalleryItem(url: url, isVideo: false, senderName: "Amina", date: date),
                     GalleryItem(url: url, isVideo: false, senderName: "Amina", date: date,
                                 album: GalleryAlbumPlace(place: 1, count: 2, caption: "Trip")),
                     GalleryItem(url: url, isVideo: false, senderName: "Amina", date: date,
                                 album: GalleryAlbumPlace(place: 2, count: 2, caption: "Trip"))]
        let gallery = MediaGalleryViewController(items: items, startIndex: 1)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = gallery
        window.isHidden = false
        defer { window.isHidden = true }
        let shown = expectation(description: "the gallery showed its item")
        DispatchQueue.main.async { shown.fulfill() }
        wait(for: [shown], timeout: 5)
        window.layoutIfNeeded()

        func collections(in view: UIView) -> [UICollectionView] {
            return (view as? UICollectionView).map { [$0] } ?? view.subviews.flatMap { collections(in: $0) }
        }
        let all = collections(in: gallery.view)
        let pages = try XCTUnwrap(all.first { $0.isPagingEnabled }, "the viewer has no pages")
        let thumbs = try XCTUnwrap(all.first { !$0.isPagingEnabled }, "the viewer has no thumbnails")
        let status = try XCTUnwrap(pages.delegate as? UIScrollViewAccessibilityDelegate,
                                   "VoiceOver finds no words for its scroll")
        let counter = try XCTUnwrap(label("media.gallery.album.counter", in: gallery.view))
        XCTAssertEqual(counter.text, String(localized: "media_album_counter_format", 1, 2))

        pages.contentOffset = CGPoint(x: pages.bounds.width * 2, y: 0)
        let place = String(localized: "media_album_counter_format", 2, 2)
        XCTAssertEqual(status.accessibilityScrollStatus?(for: pages), place,
                       "VoiceOver's scroll does not say the album's place")
        XCTAssertEqual(counter.text, place, "the counter stayed behind")
        XCTAssertFalse(counter.isHidden)

        pages.contentOffset = .zero
        XCTAssertNil(status.accessibilityScrollStatus?(for: pages), "a page out of an album lost VoiceOver's own words")
        XCTAssertTrue(counter.isHidden, "the counter of the album stays over a page out of it")
        XCTAssertNil(status.accessibilityScrollStatus?(for: thumbs), "the thumbnails lost VoiceOver's own words")
    }

    /// KHANDAQ (accessibility I-14, WCAG 1.1.1; docs/DESIGN-history-new-members.md rule 31): the photo of a page is
    /// VoiceOver's element, "Photo", an image VoiceOver can describe; a preview a new member got says so after it.
    /// VoiceOver's double tap on the photo does nothing: a tap on it would hide the bars and the buttons of the viewer,
    /// where VoiceOver no longer finds them. The frame of a video, not a preview, is no element: its page has its own
    /// controls.
    func testThePhotoOfAPageIsVoiceOversImageAndAPreviewSaysSo() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("page-\(UUID().uuidString).png")
        try XCTUnwrap(UIImagePNGRepresentation(photo())).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let date = Date(timeIntervalSince1970: 1_790_000_000)
        let page = MediaPageCell(frame: CGRect(x: 0, y: 0, width: 390, height: 844))

        page.configure(with: GalleryItem(url: url, isVideo: false, senderName: "Contact", date: date))
        let shown = try XCTUnwrap(voiceOverElements(in: page.contentView).first, "VoiceOver finds nothing on the page")
        XCTAssertEqual(voiceOverElements(in: page.contentView).count, 1)
        XCTAssertEqual(shown.accessibilityLabel, String(localized: "media_label_photo"))
        XCTAssertNil(shown.accessibilityValue)
        XCTAssertTrue(shown.accessibilityTraits & UIAccessibilityTraitImage != 0, "the photo is no image to VoiceOver")
        // Handled, VoiceOver sends no tap of its own to the photo.
        XCTAssertTrue(shown.accessibilityActivate(), "VoiceOver's double tap would tap the photo and hide the bars")

        page.prepareForReuse()
        page.configure(with: GalleryItem(url: url, isVideo: false, senderName: "Contact", date: date,
                                         previewOnlyNote: AirNewMemberHistory.previewOnly))
        let preview = try XCTUnwrap(voiceOverElements(in: page.contentView).first, "VoiceOver finds no preview")
        XCTAssertEqual(preview.accessibilityLabel, String(localized: "media_label_photo"))
        XCTAssertEqual(preview.accessibilityValue, AirNewMemberHistory.previewOnly)

        page.prepareForReuse()
        let clip = FileManager.default.temporaryDirectory.appendingPathComponent("page-\(UUID().uuidString).mov")
        page.configure(with: GalleryItem(url: clip, isVideo: true, senderName: "Contact", date: date))
        let spoken = voiceOverElements(in: page.contentView)
        XCTAssertFalse(spoken.contains { $0.accessibilityTraits & UIAccessibilityTraitImage != 0 },
                       "the frame of a video is an image to VoiceOver")
        XCTAssertEqual(spoken.map(voiceOverWords), [String(localized: "media_file_unavailable")],
                       "a video not on this device says that it is not, and nothing else")
    }

    /// KHANDAQ (accessibility I-41, as the preview's strip, A-14): each thumbnail of the strip is VoiceOver's button,
    /// its kind and its place among the items, "Photo, 2 of 3", the one shown selected; the glyph of a video says
    /// nothing of its own.
    func testEachThumbnailSaysItsKindAndItsPlaceAndTheOneShownIsSelected() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("thumb-\(UUID().uuidString).png")
        try XCTUnwrap(UIImagePNGRepresentation(photo())).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let date = Date(timeIntervalSince1970: 1_790_000_000)
        let clip = FileManager.default.temporaryDirectory.appendingPathComponent("thumb-\(UUID().uuidString).mov")
        let items = [GalleryItem(url: url, isVideo: false, senderName: "Contact", date: date),
                     GalleryItem(url: url, isVideo: false, senderName: "Contact", date: date),
                     GalleryItem(url: clip, isVideo: true, senderName: "Contact", date: date)]
        let (gallery, window) = try shownGallery(items, at: 1)
        defer { window.isHidden = true }

        func collections(in view: UIView) -> [UICollectionView] {
            return (view as? UICollectionView).map { [$0] } ?? view.subviews.flatMap { collections(in: $0) }
        }
        let thumbs = try XCTUnwrap(collections(in: gallery.view).first { !$0.isPagingEnabled },
                                   "the viewer has no thumbnails")
        thumbs.layoutIfNeeded()
        let kinds = [String(localized: "media_label_photo"), String(localized: "media_label_photo"),
                     String(localized: "media_label_video")]
        for (index, kind) in kinds.enumerated() {
            let thumb = try XCTUnwrap(thumbs.cellForItem(at: IndexPath(item: index, section: 0)),
                                      "no thumbnail \(index + 1)")
            XCTAssertTrue(thumb.isAccessibilityElement, "VoiceOver cannot reach thumbnail \(index + 1)")
            let place = String(localized: "media_album_counter_format", index + 1, 3)
            XCTAssertEqual(thumb.accessibilityLabel, [kind, place].joined(separator: SpokenJoin.current.parts))
            XCTAssertTrue(thumb.accessibilityTraits & UIAccessibilityTraitButton != 0, "thumbnail \(index + 1)")
            XCTAssertEqual(thumb.accessibilityTraits & UIAccessibilityTraitSelected != 0, index == 1,
                           "the one shown is selected, and only it: thumbnail \(index + 1)")
        }
    }

    /// KHANDAQ (redesign v2, C05 viewer, as Android's fd3ab77a5): under the sender, the day as the log marks it and the
    /// time as the bubble writes it, apart by the app's dot, in the digits of the language; the viewer is drawn in the
    /// dark side of the theme, its second line in media-ink-2.
    func testTheViewerSaysTheDayAndTheTimeInTheDarkSide() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Europe/Istanbul") ?? .current
        let now = Date(timeIntervalSince1970: 1_797_490_000)
        let morning = calendar.date(bySettingHour: 8, minute: 12, second: 0, of: now) ?? now
        let english = Locale(identifier: "en")
        XCTAssertEqual(MediaGalleryViewController.when(morning, now: now, locale: english, calendar: calendar, twentyFourHours: true),
                       String(localized: "air_day_today") + ForwardHeaders.dot + "08:12")
        let yesterday = calendar.date(byAdding: .day, value: -1, to: morning) ?? morning
        XCTAssertEqual(MediaGalleryViewController.when(yesterday, now: now, locale: english, calendar: calendar, twentyFourHours: true),
                       String(localized: "air_day_yesterday") + ForwardHeaders.dot + "08:12")
        // The app's Arabic, its digits named (AppLanguage.locale), as the bubble writes its time.
        let arabicLocale = AppLanguage.locale(forLanguage: "ar", system: Locale(identifier: "en_US"))
        let arabic = MediaGalleryViewController.when(morning, now: now, locale: arabicLocale, calendar: calendar,
                                                     twentyFourHours: true)
        XCTAssertTrue(arabic.contains("\u{0661}\u{0662}"), arabic)
        XCTAssertNil(arabic.rangeOfCharacter(from: CharacterSet(charactersIn: "0123456789")), arabic)

        let gallery = MediaGalleryViewController(items: [], startIndex: 0)
        XCTAssertEqual(gallery.overrideUserInterfaceStyle, .dark)
    }

    /// The caption stands over the thumbnails, and the inline player of a video's page ends over the caption: the player's
    /// own bar at its bottom never lies under the words.
    func testTheCaptionOfAnAlbumStandsOverThePlayersBar() throws {
        func openGallery(caption: String?) throws -> (MediaGalleryViewController, UIWindow) {
            let items = (1...2).map { place in
                GalleryItem(url: URL(fileURLWithPath: "/tmp/album-\(place).jpg"), isVideo: false, senderName: "Amina",
                            date: Date(timeIntervalSince1970: 1_790_000_000),
                            album: GalleryAlbumPlace(place: place, count: 2, caption: caption))
            }
            let gallery = MediaGalleryViewController(items: items, startIndex: 0)
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
            window.rootViewController = gallery
            window.isHidden = false
            let shown = expectation(description: "the gallery showed its item")
            DispatchQueue.main.async { shown.fulfill() }
            wait(for: [shown], timeout: 5)
            window.layoutIfNeeded()
            return (gallery, window)
        }
        let (gallery, window) = try openGallery(caption: "A long caption that goes over two lines of the viewer, so it has the height of both")
        defer { window.isHidden = true }
        let box = try XCTUnwrap(label("media.gallery.album.caption", in: gallery.view)?.superview)
        XCTAssertFalse(box.isHidden)
        XCTAssertGreaterThan(box.frame.height, 40, "the caption has one line")
        let playerBottom = gallery.view.bounds.maxY - gallery.inlinePlayerInsets().bottom
        XCTAssertLessThanOrEqual(playerBottom, box.frame.minY, "the player and its bar lie under the caption")
        XCTAssertGreaterThan(playerBottom, gallery.view.bounds.midY, "the player has no room")

        let (bare, bareWindow) = try openGallery(caption: nil)
        defer { bareWindow.isHidden = true }
        XCTAssertLessThan(bare.inlinePlayerInsets().bottom, gallery.inlinePlayerInsets().bottom,
                          "the caption takes no room from the player")
    }

    /// The names of the viewer pass the rules of names (docs/NAMES.md): a right-to-left override and a zero-width space of
    /// the name as it is kept never reach its title, and the viewer says ours and the contact's as the chat does.
    func testTheViewerNamesTheAuthorsAsTheChatDoes() throws {
        let raw = "Am\u{202E}ina\u{200B}"
        let ours = "Zai\u{202E}nab\u{200B}"
        XCTAssertNotEqual(NameDisplay.clean(raw), raw)
        XCTAssertNotEqual(NameDisplay.clean(ours), ours)
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("album-viewer-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer { try? FileManager.default.removeItem(at: directory) }
        let path = directory.appendingPathComponent("photo.png").path
        try XCTUnwrap(UIImagePNGRepresentation(photo())).write(to: URL(fileURLWithPath: path))
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        realmManager.add(chat)
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = String(repeating: "AB", count: 32)
        friend.nickname = raw
        friend.name = raw
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        realm.add(friend)
        chat.friends.add(friend)
        try realm.commitWriteTransaction()
        for sender in [nil, friend] {
            _ = realmManager.addMessage(withFileNumber: 0, fileType: .ready, fileSize: 1, fileName: "photo.png", filePath: path,
                                        fileUTI: nil, chat: chat, sender: sender)
        }
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let items = FilePreviewControllerDataSource(chat: chat, submanagerObjects: objects).galleryItems(myName: ours)
        XCTAssertEqual(items.count, 2)
        for item in items {
            XCTAssertFalse(item.senderName.isEmpty)
            XCTAssertFalse(item.senderName.contains("\u{202E}") || item.senderName.contains("\u{200B}"), item.senderName)
        }
        XCTAssertTrue(items.contains { $0.senderName == NameDisplay.clean(ours) }, "our own name is not cleaned")
        XCTAssertTrue(items.contains { $0.senderName == friend.displayName }, "the contact's name is not the one the chat shows")
    }

    func testAPhotoOutOfAnAlbumShowsNoCounterAndNoCaption() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("album-\(UUID().uuidString).png")
        try XCTUnwrap(UIImagePNGRepresentation(photo())).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let gallery = MediaGalleryViewController(items: [GalleryItem(url: url, isVideo: false, senderName: "Amina",
                                                                     date: Date(timeIntervalSince1970: 1_790_000_000))],
                                                 startIndex: 0)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = gallery
        window.isHidden = false
        defer { window.isHidden = true }
        let shown = expectation(description: "the gallery showed its item")
        DispatchQueue.main.async { shown.fulfill() }
        wait(for: [shown], timeout: 5)
        XCTAssertTrue(try XCTUnwrap(label("media.gallery.album.counter", in: gallery.view)).isHidden)
        XCTAssertTrue(try XCTUnwrap(label("media.gallery.album.caption", in: gallery.view)?.superview).isHidden)
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.4): Send again on the item shown when it is an item of ours that failed,
    /// and on no other; it sends that item once, and the player of a video ends over it.
    func testTheViewerSendsAgainAnItemOfOursThatFailedOnce() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("album-\(UUID().uuidString).png")
        try XCTUnwrap(UIImagePNGRepresentation(photo())).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let date = Date(timeIntervalSince1970: 1_790_000_000)
        var sent = 0
        var failed = GalleryItem(url: url, isVideo: false, senderName: "Amina", date: date,
                                 album: GalleryAlbumPlace(place: 2, count: 2, caption: nil))
        failed.sendAgain = { sent += 1 }
        let items = [GalleryItem(url: url, isVideo: false, senderName: "Amina", date: date,
                                 album: GalleryAlbumPlace(place: 1, count: 2, caption: nil)), failed]

        let (went, wentWindow) = try shownGallery(items, at: 0)
        defer { wentWindow.isHidden = true }
        XCTAssertTrue(try XCTUnwrap(sendAgainButton(in: went.view)).isHidden, "Send again on an item that went")

        let (gallery, window) = try shownGallery(items, at: 1)
        defer { window.isHidden = true }
        let button = try XCTUnwrap(sendAgainButton(in: gallery.view))
        XCTAssertFalse(button.isHidden, "no Send again on an item of ours that failed")
        XCTAssertEqual(button.configuration?.title, String(localized: "air_file_retry_outgoing"))
        let playerBottom = gallery.view.bounds.maxY - gallery.inlinePlayerInsets().bottom
        XCTAssertLessThanOrEqual(playerBottom, button.frame.minY, "the player's bar lies under Send again")

        button.sendActions(for: .touchUpInside)
        button.sendActions(for: .touchUpInside)

        XCTAssertEqual(sent, 1, "the item was not sent again once")
        XCTAssertTrue(button.isHidden, "Send again stays on an item sent again")
    }

    /// The chat's viewer offers Send again on the items of ours that failed and on no other: not on one a person called
    /// off, one that went or the contact's; and only once the chat gives it a way to send.
    func testTheChatsViewerSendsAgainOnlyTheItemsOfOursThatFailed() throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("album-again-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer { try? FileManager.default.removeItem(at: directory) }
        let path = directory.appendingPathComponent("photo.png").path
        try XCTUnwrap(UIImagePNGRepresentation(photo())).write(to: URL(fileURLWithPath: path))
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        realmManager.add(chat)
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = String(repeating: "AB", count: 32)
        friend.nickname = "Amina"
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        realm.add(friend)
        chat.friends.add(friend)
        try realm.commitWriteTransaction()
        let rows: [(sender: OCTFriend?, type: OCTMessageFileType, pausedBy: OCTMessageFilePausedBy)] = [
            (nil, .ready, OCTMessageFilePausedBy.none),
            (nil, .canceled, OCTMessageFilePausedBy.none),
            (nil, .canceled, .userCancel),
            (friend, .ready, OCTMessageFilePausedBy.none),
        ]
        var failedId: String?
        for (index, row) in rows.enumerated() {
            let added: OCTMessageAbstract? = realmManager.addMessage(withFileNumber: 0, fileType: row.type, fileSize: 1,
                                                                     fileName: "photo.png", filePath: path, fileUTI: nil,
                                                                     chat: chat, sender: row.sender)
            let message = try XCTUnwrap(added)
            realm.beginWriteTransaction()
            message.messageFile?.pausedBy = row.pausedBy
            try realm.commitWriteTransaction()
            if index == 1 {
                failedId = message.uniqueIdentifier
            }
        }
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let source = FilePreviewControllerDataSource(chat: chat, submanagerObjects: objects)
        XCTAssertEqual(source.galleryItems(myName: "Zainab").count, rows.count)
        XCTAssertFalse(source.galleryItems(myName: "Zainab").contains { $0.sendAgain != nil },
                       "Send again with no way to send")

        var asked: [String] = []
        source.sendAgainHandle = { asked.append($0) }
        let offered = source.galleryItems(myName: "Zainab").compactMap { $0.sendAgain }
        XCTAssertEqual(offered.count, 1, "Send again on items that did not fail")
        offered.forEach { $0() }

        XCTAssertEqual(asked, [try XCTUnwrap(failedId)])
    }

    /// KHANDAQ (20.12.2026, main): the viewer's Forward is the glyph of the message menu's Forward and points the way
    /// the button lays itself out, as the menu's points the way the app's language runs (#1898): right in a layout left
    /// to right, left in one right to left, as the screen draws it, whatever the direction of its window's traits (the
    /// language the app started in) and whatever the tests before left. The system's arrow it had pointed right in
    /// Arabic too. Drawn mirrored, not marked to mirror (MediaViewerForwardButton).
    func testForwardOfTheViewerPointsTheWayTheLanguageRuns() throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("album-\(UUID().uuidString).png")
        try XCTUnwrap(UIImagePNGRepresentation(photo())).write(to: url)
        defer { try? FileManager.default.removeItem(at: url) }
        let item = GalleryItem(url: url, isVideo: false, senderName: "Amina",
                               date: Date(timeIntervalSince1970: 1_790_000_000))
        let (gallery, window) = try shownGallery([item], at: 0)
        defer { window.isHidden = true }
        let forward = try XCTUnwrap(forwardButton(in: gallery.view), "the viewer has no Forward")

        // The button waits for its action (hidden), so it is shown here only to be drawn. Each way is set here, not
        // left to the run: the button and the views in it turned as AppLanguage turns every view
        // (semanticContentAttribute), and so in the tests' hand (TestViewDirection.views), in a window whose traits
        // run each way (traitOverrides, iOS 17 on). KHANDAQ (20.12.2026, window ihrj): a view the hand gave a direction
        // as it came into a window takes the hand's again in each window it comes into, and drawing with the screen's
        // updates (drawHierarchy) brings the button's views into one; in the full run of 143048 a test before had
        // left the hand left to right.
        let hidden = forward.isHidden
        let hand = TestViewDirection.views
        forward.isHidden = false
        defer {
            forward.isHidden = hidden
            turn(forward, .unspecified)
            TestViewDirection.views = hand
        }
        let symbol = "arrowshape.turn.up.right"
        let side = MediaGalleryViewController.forwardGlyphSide
        let ways: [(UISemanticContentAttribute, Bool)] = [(.forceLeftToRight, true), (.forceRightToLeft, false)]
        for traits in [UITraitEnvironmentLayoutDirection.leftToRight, .rightToLeft] {
            if #available(iOS 17.0, *) {
                window.traitOverrides.layoutDirection = traits
            }
            for (attribute, pointsRight) in ways {
                let way = (pointsRight ? "left to right" : "right to left")
                    + (traits == .rightToLeft ? " in a window right to left" : " in a window left to right")
                TestViewDirection.views = attribute
                turn(forward, attribute)
                forward.setNeedsLayout()
                forward.layoutIfNeeded()
                let runs: UIUserInterfaceLayoutDirection = pointsRight ? .leftToRight : .rightToLeft
                XCTAssertEqual(forward.effectiveUserInterfaceLayoutDirection, runs, "Forward does not run \(way)")
                let glyph = try XCTUnwrap(forward.image(for: .normal), "Forward has no glyph, \(way)")
                XCTAssertFalse(glyph.flipsForRightToLeftLayoutDirection, "Forward is marked to mirror, \(way)")
                // The menu's glyph drawn that way in the traits of the button, as the button draws its own.
                var menus: UIImage?
                forward.traitCollection.performAsCurrent {
                    menus = ChatReactionPopup.sharedGlyph(for: symbol, side: side, rightToLeft: !pointsRight)
                }
                XCTAssertEqual(try opacity(of: glyph), try opacity(of: XCTUnwrap(menus, "the menu has no Forward")),
                               "Forward of the viewer is not the menu's, \(way)")
                let picture = UIGraphicsImageRenderer(bounds: forward.bounds).image { _ in
                    _ = forward.drawHierarchy(in: forward.bounds, afterScreenUpdates: true)
                }
                XCTAssertEqual(forward.effectiveUserInterfaceLayoutDirection, runs,
                               "Forward was turned back while it was drawn, \(way)")
                let (left, right) = try edgeSpans(ofTheGlyphIn: picture)
                let says = "\(way): the ends of the glyph span \(left) at the left and \(right) at the right"
                if pointsRight {
                    XCTAssertLessThanOrEqual(right * 2, left, "Forward does not point right, \(says)")
                }
                else {
                    XCTAssertLessThanOrEqual(left * 2, right, "Forward does not point left, \(says)")
                }
            }
        }
    }

    // MARK: - A picture named without a known extension (MED-29)

    /// KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 10): a tap in the log on a picture named without a known
    /// extension opens it in the viewer as a tap on a photo does, by its bytes once they are here, as the log draws
    /// it and the menu takes it: theirs with the type the system made up for its name (a person's file), ours with
    /// none. It stands among the photos in the order of the log, and the viewer draws it. Bytes that are no picture,
    /// and a picture's bytes under the name of another type or with another type kept, still open in QuickLook.
    func testATapOnAPictureNamedWithoutAKnownExtensionOpensItInTheViewerByItsBytes() throws {
        let chat = try FileChat(for: self)
        let madeUp = try madeUpType(of: "Photo_20261204_101112")
        let rows: [(name: String, bytes: Data, type: String?, theirs: Bool)] = [
            ("photo.png", try pictureBytes(), nil, false),
            ("Photo_20261204_101112", try pictureBytes(jpeg: true), madeUp, true),
            ("photo.kqx", try pictureBytes(), nil, false),
            ("notes", Data("not a picture".utf8), nil, true),
            ("doc.pdf", try pictureBytes(), nil, false),
            ("song", try pictureBytes(), "public.mp3", true),
        ]
        let messages = try rows.map { row in
            try chat.add(path: chat.kept(row.bytes, as: row.name), name: row.name, type: row.type,
                         theirs: row.theirs)
        }

        let list = chat.viewerList()
        XCTAssertEqual(messages.map { list.indexOfMessage($0) }, [0, 1, 2, 3, 4, 5],
                       "not the files of the log, in its order")
        XCTAssertEqual(messages.map { list.indexOfMessage($0).flatMap(list.galleryStartIndex(forMessageIndex:)) },
                       [0, 1, 2, nil, nil, nil], "the viewer is for photo.png, Photo_20261204_101112 and photo.kqx")
        let items = list.galleryItems(myName: "Self")
        XCTAssertEqual(items.map { $0.url.lastPathComponent }, ["photo.png", "Photo_20261204_101112", "photo.kqx"])
        XCTAssertEqual(items.map { $0.isVideo }, [false, false, false])
        for item in items {
            XCTAssertNotNil(SpaceMedia.image(item.url.path), "the viewer draws no \(item.url.lastPathComponent)")
        }
    }

    /// KHANDAQ (MED-29): Share of the viewer gives the system's sheet such a picture as a link to it under its name
    /// with the extension of its bytes, photo.kqx as photo.kqx.png, as Save to phone gives it
    /// (MediaAlbumActions.sheetFiles): in a folder of its own while the sheet lives, the file left as it is. A photo
    /// whose name gives its type goes as it is.
    func testShareOfTheViewerGivesSuchAPictureUnderTheNameOfItsBytes() throws {
        let chat = try FileChat(for: self)
        let picture = try chat.kept(pictureBytes(), as: "photo.kqx")
        let named = try chat.kept(pictureBytes(), as: "photo.png")
        let date = Date(timeIntervalSince1970: 1_790_000_000)
        let items = [picture, named].map {
            GalleryItem(url: URL(fileURLWithPath: $0), isVideo: false, senderName: "Contact", date: date)
        }

        let before = try sheetFolders()
        let sheet = try XCTUnwrap(MediaGalleryViewController(items: items, startIndex: 0).makeShareSheet())
        try withExtendedLifetime(sheet) {
            let made = try sheetFolders().subtracting(before)
            XCTAssertEqual(made.count, 1, "not one folder of its own for the link")
            guard let folder = made.first else {
                return
            }
            XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath: folder), ["photo.kqx.png"])
            let link = (folder as NSString).appendingPathComponent("photo.kqx.png")
            XCTAssertEqual(FileManager.default.contents(atPath: link), FileManager.default.contents(atPath: picture),
                           "not the bytes of the picture")
        }
        XCTAssertTrue(FileManager.default.fileExists(atPath: picture), "the file shared went")

        let beforeNamed = try sheetFolders()
        let namedSheet = try XCTUnwrap(MediaGalleryViewController(items: items, startIndex: 1).makeShareSheet())
        try withExtendedLifetime(namedSheet) {
            XCTAssertEqual(try sheetFolders().subtracting(beforeNamed), [],
                           "a link for a photo whose name gives its type")
        }
    }

    /// KHANDAQ (MED-29): the list reads such a picture of the open second space by the first chunk of its bytes
    /// alone, never whole (ChatGalleryReading.isPictureByItsHead): it reads every such file of a chat at once, on
    /// the main thread. Two such JPEGs of three chunks and more, the last chunk of one damaged here, so that a whole
    /// read finds no picture in it: both stand in the viewer, which draws the other one.
    func testTheListReadsAPictureOfTheSecondSpaceByTheHeadOfItsBytesAlone() throws {
        let chat = try FileChat(for: self)
        let spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
        let folders = SpaceFolders(support: chat.folder.appendingPathComponent("support", isDirectory: true),
                                   temporary: chat.folder.appendingPathComponent("tmp", isDirectory: true))
        let primitives = SodiumLockPrimitives()
        let space = try XCTUnwrap(OpenSpace.open(id: primitives.random(16), sk: primitives.random(32),
                                                 folders: folders))
        addTeardownBlock {
            OpenSpace.current?.close()
            LockSession.spacesOn = spacesBefore
        }
        let bytes = try noisyJPEG()
        XCTAssertGreaterThan(bytes.count, 2 * Int(kOCTSpaceFilesChunkSize), "the JPEG is not three chunks")
        let paths = try ["Photo_20261204_101112", "Photo_20261204_101113"].map { name -> String in
            let url = space.folder.appendingPathComponent("files/\(name)")
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(),
                                                    withIntermediateDirectories: true)
            try bytes.write(to: url)
            SpaceFiles.seal(url)
            XCTAssertTrue(SpaceMedia.isSealed(url.path), "\(name) is not sealed")
            return url.path
        }
        let damaged = URL(fileURLWithPath: paths[1])
        var sealed = try Data(contentsOf: damaged)
        sealed[sealed.count - 1] ^= 0xFF
        try sealed.write(to: damaged)
        XCTAssertEqual(SpaceMedia.data(paths[0]), bytes, "the whole one does not open")
        XCTAssertNil(SpaceMedia.data(paths[1]), "the damaged one opens whole")
        let type = try madeUpType(of: "Photo_20261204_101112")
        let messages = try paths.map { path in
            try chat.add(path: path, name: (path as NSString).lastPathComponent, type: type, theirs: true)
        }

        let list = chat.viewerList()
        XCTAssertEqual(messages.map { list.indexOfMessage($0).flatMap(list.galleryStartIndex(forMessageIndex:)) },
                       [0, 1], "not in the viewer")
        XCTAssertEqual(list.galleryItems(myName: "Self").map { $0.url.path }, paths)
        XCTAssertNotNil(SpaceMedia.image(paths[0]), "the viewer draws no picture of the whole one")
    }

    // MARK: - A video as the log draws it

    /// KHANDAQ (28.12.2026): a tap in the log on a file the log draws as a video by the type of its name opens it in
    /// the viewer as a video, as a tap on its tile in the gallery of the chat does: an .mpg, a .qt and a .wmv. The
    /// viewer took a video by eight names of its own, so such a file opened in QuickLook.
    func testATapInTheLogOpensAVideoOfATypeInTheViewerAsTheLogDrawsIt() throws {
        let chat = try FileChat(for: self)
        let messages = try ["film.mpg", "old.qt", "talk.wmv"].map { name in
            try chat.add(path: chat.kept(Data("frames".utf8), as: name), name: name, type: nil, theirs: true)
        }
        XCTAssertEqual(try messages.map { try gridKind(of: $0) }, [.video, .video, .video], "the log draws no video")

        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) }, [true, true, true], "not videos in the viewer")
    }

    /// KHANDAQ (28.12.2026): a file with the type of a film kept is a video in the log whatever its name, and so in
    /// the viewer: ours named without an extension, theirs named .bin.
    func testATapInTheLogOpensAVideoByTheTypeItKeptInTheViewer() throws {
        let chat = try FileChat(for: self)
        let rows: [(name: String, type: String, theirs: Bool)] = [
            ("IMG_4417", "com.apple.quicktime-movie", false),
            ("clip.bin", "public.mpeg-4", true),
        ]
        let messages = try rows.map { row in
            try chat.add(path: chat.kept(Data("frames".utf8), as: row.name), name: row.name, type: row.type,
                         theirs: row.theirs)
        }
        XCTAssertEqual(try messages.map { try gridKind(of: $0) }, [.video, .video], "the log draws no video")

        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) }, [true, true], "not videos in the viewer")
    }

    /// KHANDAQ (28.12.2026): an .m2ts and an .mts are files on this phone, as their push and the list of chats name
    /// them: iOS knows no type for either (docs/PUSH_PREVIEWS.md "Kinds from a file"), and the log took them for a
    /// video by a list of names of its own. The gallery puts them with the files, and a tap opens QuickLook.
    func testAnM2tsAndAnMtsAreFilesInTheLogAsInTheirPushAndTheList() throws {
        let chat = try FileChat(for: self)
        var messages: [OCTMessageAbstract] = []
        for name in ["clip.m2ts", "CLIP.MTS"] {
            let type = try madeUpType(of: name)
            XCTAssertEqual(OCTPushPreview.kind(forFileName: name), kOCTPushPreviewKindFile, name)
            let line = ChatListContent.fileLine(fileName: name, outgoing: false)
            XCTAssertTrue(line.contains(name), "\(name): the list of chats does not name it: \(line)")
            XCTAssertFalse(ChatFileMediaLoader.isVideoFile(uti: type, fileName: name), "\(name): a video in the log")
            messages.append(try chat.add(path: chat.kept(Data("frames".utf8), as: name), name: name, type: type,
                                         theirs: true))
        }
        XCTAssertEqual(try messages.map { try gridKind(of: $0) }, [.file, .file], "videos in the gallery")

        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) }, [nil, nil], "in the viewer")
    }

    /// KHANDAQ (28.12.2026): a voice note and a sound are no video in the viewer, as the log draws neither as one: an
    /// .mp4 kept with the type of MPEG-4 audio, which the log's list of names alone takes for a video, among them.
    /// The viewer took it for one by its name.
    func testAVoiceNoteAndASoundAreNoVideoInTheViewer() throws {
        XCTAssertTrue(ChatFileMediaLoader.isVideoFile(uti: "public.mpeg-4-audio", fileName: "talk.mp4"),
                      "the log's list of names takes no .mp4 for a video: talk.mp4 below proves nothing")
        let chat = try FileChat(for: self)
        let rows: [(name: String, type: String?)] = [
            ("talk.mp4", "public.mpeg-4-audio"),
            ("voice_1A2B3C4D.file.m4a", nil),
            ("song.m4a", "public.mpeg-4-audio"),
            ("song.mp3", nil),
        ]
        let messages = try rows.map { row in
            try chat.add(path: chat.kept(Data("sound".utf8), as: row.name), name: row.name, type: row.type,
                         theirs: true)
        }
        XCTAssertEqual(try messages.map { try gridKind(of: $0) }, [.file, .voice, .file, .file])

        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) }, [nil, nil, nil, nil], "a sound in the viewer")
    }

    /// KHANDAQ (28.12.2026): what the viewer took before stays: a photo by its name, and a video of the eight names
    /// it knew, a .3gpp, an .mkv and a .webm among them, which the log draws as videos by its list of names.
    func testAPhotoAndAVideoOfTheEightNamesStayWhatTheyWereInTheViewer() throws {
        let chat = try FileChat(for: self)
        var messages = [try chat.add(path: chat.kept(try pictureBytes(jpeg: true), as: "IMG_0001.jpg"),
                                     name: "IMG_0001.jpg", type: nil, theirs: true)]
        for name in ["clip.mp4", "clip.mov", "clip.m4v", "clip.3gp", "clip.3gpp", "clip.mkv", "clip.webm", "clip.avi"] {
            messages.append(try chat.add(path: chat.kept(Data("frames".utf8), as: name), name: name, type: nil,
                                         theirs: true))
        }
        XCTAssertEqual(try messages.map { try gridKind(of: $0) },
                       [.photo, .video, .video, .video, .video, .video, .video, .video, .video])

        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) },
                       [false, true, true, true, true, true, true, true, true])
    }

    /// KHANDAQ (28.12.2026): one rule of a video for the log, the gallery of the chat and the viewer: a tap in the log
    /// opens as a video in the viewer exactly the files the log draws and the gallery shows as videos, by the type of
    /// their name or the log's list of names. A photo, a document, a sound, a voice note, an .m2ts and an .mts are
    /// none.
    func testTheViewerTakesForAVideoWhatTheLogAndTheGalleryTakeForOne() throws {
        let chat = try FileChat(for: self)
        let videos = ["clip.mp4", "clip.mov", "clip.m4v", "clip.3gp", "clip.3gpp", "clip.mkv", "clip.webm",
                      "clip.avi", "clip.mpg", "clip.mpeg", "clip.mpe", "clip.wmv", "clip.flv", "clip.ts", "clip.qt"]
        let others = ["clip.m2ts", "clip.mts", "IMG_0001.jpg", "scan.png", "report.pdf", "song.mp3", "talk.m4a",
                      "voice_1A2B3C4D.file.m4a"]
        let messages = try (videos + others).map { name in
            try chat.add(path: chat.kept(Data("bytes".utf8), as: name), name: name, type: nil, theirs: true)
        }
        let expected = Array(repeating: true, count: videos.count) + Array(repeating: false, count: others.count)

        XCTAssertEqual(try messages.map { try gridKind(of: $0) == .video }, expected, "the log and the gallery")
        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) == true }, expected, "the viewer")
    }

    // MARK: - A picture as the log draws it

    /// KHANDAQ (28.12.2026, MED-03): a tap in the log on a file the log draws as a picture by the type of its name
    /// opens it in the viewer as a photo, as a tap on its tile in the gallery of the chat does: an .ico, a .jpe, a
    /// .jp2, a .psd and a .dng. The viewer took a photo by ten names of its own, so such a file opened in QuickLook.
    func testATapInTheLogOpensAPictureOfATypeInTheViewerAsTheLogDrawsIt() throws {
        let names = ["favicon.ico", "shot.jpe", "scan.jp2", "layers.psd", "raw.dng"]
        for name in names {
            let type = typeOfName(name)
            XCTAssertTrue(ChatFileMediaLoader.isDrawnImage(uti: type, fileName: name),
                          "\(name): no type of a picture here (\(type ?? "none")), so the test proves nothing")
        }
        let chat = try FileChat(for: self)
        let messages = try names.map { name in
            try chat.add(path: chat.kept(try pictureBytes(), as: name), name: name, type: nil, theirs: true)
        }
        XCTAssertEqual(try messages.map { try gridKind(of: $0) }, [.photo, .photo, .photo, .photo, .photo],
                       "the log draws no picture")

        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) }, [false, false, false, false, false],
                       "not photos in the viewer")
    }

    /// KHANDAQ (28.12.2026, MED-03): a file with the type of a picture kept is a picture in the log whatever its name,
    /// and so in the viewer: ours named without an extension, kept as a HEIC, theirs named .txt, kept as a PNG. The
    /// viewer reads the bytes only of a file whose type says nothing, so both opened in QuickLook.
    func testATapInTheLogOpensAPictureByTheTypeItKeptInTheViewer() throws {
        let chat = try FileChat(for: self)
        let rows: [(name: String, type: String, theirs: Bool)] = [
            ("IMG_4418", "public.heic", false),
            ("scan.txt", "public.png", true),
        ]
        let messages = try rows.map { row in
            try chat.add(path: chat.kept(try pictureBytes(), as: row.name), name: row.name, type: row.type,
                         theirs: row.theirs)
        }
        XCTAssertEqual(try messages.map { try gridKind(of: $0) }, [.photo, .photo], "the log draws no picture")

        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) }, [false, false], "not photos in the viewer")
    }

    /// KHANDAQ (28.12.2026, MED-03): a file named as a picture with the type of a sound kept is a file in the log,
    /// which asks for a sound first, and so in the viewer: a tap opens QuickLook. The viewer took it for a photo by
    /// its name, a page with no picture.
    func testAFileNamedAsAPictureWithASoundKeptIsNoPictureInTheViewer() throws {
        let chat = try FileChat(for: self)
        let rows: [(name: String, type: String)] = [
            ("cover.jpg", "public.mpeg-4-audio"),
            ("art.png", "public.mp3"),
        ]
        let messages = try rows.map { row in
            try chat.add(path: chat.kept(Data("sound".utf8), as: row.name), name: row.name, type: row.type,
                         theirs: true)
        }
        XCTAssertEqual(try messages.map { try gridKind(of: $0) }, [.file, .file], "the log draws a picture")

        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) }, [nil, nil], "photos in the viewer")
    }

    /// KHANDAQ (28.12.2026, MED-03): what the viewer took for a photo before stays one: the ten names it knew, and an
    /// AVIF where the device decodes it, which the log draws as pictures by the type of their names.
    func testAPictureOfTheTenNamesStaysAPictureInTheViewer() throws {
        XCTAssertTrue(LargeFileRules.decodesAVIF, "this simulator decodes no AVIF")
        let chat = try FileChat(for: self)
        let names = ["IMG_0001.jpg", "IMG_0002.jpeg", "scan.png", "loop.gif", "IMG_0003.heic", "IMG_0004.heif",
                     "sticker.webp", "old.bmp", "page.tiff", "page.tif", "photo_7f3a91c0.avif"]
        let messages = try names.map { name in
            try chat.add(path: chat.kept(try pictureBytes(), as: name), name: name, type: nil, theirs: true)
        }
        XCTAssertEqual(try messages.map { try gridKind(of: $0) == .photo },
                       Array(repeating: true, count: names.count), "the log draws no picture")

        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) == false },
                       Array(repeating: true, count: names.count), "not photos in the viewer")
    }

    /// KHANDAQ (28.12.2026, MED-03): one rule of a picture for the log, the gallery of the chat and the viewer: a tap
    /// in the log opens as a photo in the viewer exactly the files the log draws and the gallery shows as pictures by
    /// the type of their name. A video, a document, a sound, a voice note, an .m2ts and an archive are none.
    func testTheViewerTakesForAPictureWhatTheLogAndTheGalleryTakeForOne() throws {
        let chat = try FileChat(for: self)
        let pictures = ["a.jpg", "a.jpeg", "a.jpe", "a.png", "a.gif", "a.heic", "a.heif", "a.webp", "a.bmp", "a.tif",
                        "a.tiff", "a.avif", "a.ico", "a.psd", "a.jp2", "a.dng"]
        let others = ["clip.mp4", "clip.mov", "report.pdf", "notes.txt", "song.mp3", "talk.m4a",
                      "voice_1A2B3C4D.file.m4a", "clip.m2ts", "archive.zip"]
        let messages = try (pictures + others).map { name in
            try chat.add(path: chat.kept(Data("bytes".utf8), as: name), name: name, type: nil, theirs: true)
        }
        let expected = Array(repeating: true, count: pictures.count) + Array(repeating: false, count: others.count)

        XCTAssertEqual(try messages.map { try gridKind(of: $0) == .photo }, expected, "the log and the gallery")
        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) == false }, expected, "the viewer")
    }

    /// KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG is a file in the log, the gallery of the chat and the
    /// viewer, by its name or by the type it kept: the system draws no picture from such a file, and QuickLook shows
    /// it. The log drew it as a picture with none and the gallery stood it among the photos; the viewer alone opened
    /// it in QuickLook, by a rule of its own.
    func testAnSVGIsAFileInTheLogTheGalleryAndTheViewer() throws {
        let chat = try FileChat(for: self)
        let svg = Data(("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"40\" height=\"30\">"
                        + "<rect width=\"40\" height=\"30\" fill=\"#c00\"/></svg>").utf8)
        let rows: [(name: String, type: String?)] = [
            ("drawing.svg", nil),
            ("Plan.SVG", nil),
            ("map.svgz", nil),
            ("drawing", "public.svg-image"),
        ]
        let paths = try rows.map { try chat.kept(svg, as: $0.name) }
        XCTAssertNil(UIImage(contentsOfFile: paths[0]), "the system draws an SVG from a file")
        XCTAssertTrue(QLPreviewController.canPreview(URL(fileURLWithPath: paths[0]) as NSURL), "QuickLook shows no SVG")
        let messages = try zip(rows, paths).map { row, path in
            try chat.add(path: path, name: row.name, type: row.type, theirs: true)
        }

        XCTAssertEqual(try messages.map { try gridKind(of: $0) }, [.file, .file, .file, .file],
                       "the log and the gallery")
        let list = chat.viewerList()
        XCTAssertEqual(messages.map { viewerTakes($0, in: list) }, [nil, nil, nil, nil], "the viewer")
    }

    /// The type the system gives the extension of `name`, as the log infers the type of a file from its name
    /// (ChatFileMediaLoader.inferredUTI); nil for a name without one.
    private func typeOfName(_ name: String) -> String? {
        let ext = (name as NSString).pathExtension
        guard !ext.isEmpty else {
            return nil
        }
        return UTType(tag: ext, tagClass: .filenameExtension, conformingTo: nil)?.identifier
    }

    /// The kind the gallery of the chat gives the file of `message`: as the log draws its entry
    /// (ChatGalleryReading.kind).
    private func gridKind(of message: OCTMessageAbstract) throws -> ChatGallery.Kind {
        let row = try XCTUnwrap(ChatGalleryReading.row(message, isGroup: false, hold: .none))
        return ChatGalleryReading.kind(of: row, path: row.path, decodesAVIF: LargeFileRules.decodesAVIF).kind
    }

    /// Whether a tap in the log on `message` opens it in the viewer as a video (true) or as a picture (false); nil
    /// where it opens in QuickLook.
    private func viewerTakes(_ message: OCTMessageAbstract, in list: FilePreviewControllerDataSource) -> Bool? {
        guard let start = list.indexOfMessage(message).flatMap(list.galleryStartIndex(forMessageIndex:)) else {
            return nil
        }
        let items = list.galleryItems(myName: "Self")
        return items.indices.contains(start) ? items[start].isVideo : nil
    }

    /// KHANDAQ (MED-29): a chat with a person as the store keeps it, whose files the viewer's list reads, in a
    /// folder of the test's own that goes after it.
    private final class FileChat {
        let folder: URL
        private let realmManager: OCTRealmManager
        private let chat: OCTChat
        private let contact: OCTFriend
        private var rows = 0

        init(for test: XCTestCase) throws {
            let folder = FileManager.default.temporaryDirectory.appendingPathComponent("viewer-\(UUID().uuidString)",
                                                                                       isDirectory: true)
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
            test.addTeardownBlock {
                try? FileManager.default.removeItem(at: folder)
            }
            let managerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            let store = folder.appendingPathComponent("profile.realm")
            let realmManager = try XCTUnwrap(managerClass.init(databaseFileURL: store, encryptionKey: nil))
            let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
            realmManager.add(chat)
            let contact = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
            contact.publicKey = String(repeating: "CD", count: 32)
            contact.nickname = "Contact"
            let realm: RLMRealm = realmManager.realm
            realm.beginWriteTransaction()
            realm.add(contact)
            chat.friends.add(contact)
            try realm.commitWriteTransaction()
            self.folder = folder
            self.realmManager = realmManager
            self.chat = chat
            self.contact = contact
        }

        /// `bytes` under `name` in the folder.
        func kept(_ bytes: Data, as name: String) throws -> String {
            let url = folder.appendingPathComponent(name)
            try bytes.write(to: url)
            return url.path
        }

        /// A file of the chat that is here, at `path`, named `name` with the type `type` kept, the contact's when
        /// `theirs`; each after the one added before it in the log.
        func add(path: String, name: String, type: String?, theirs: Bool) throws -> OCTMessageAbstract {
            let sender: OCTFriend? = theirs ? contact : nil
            let added: OCTMessageAbstract? = realmManager.addMessage(withFileNumber: 0, fileType: .ready,
                                                                     fileSize: 1, fileName: name, filePath: path,
                                                                     fileUTI: type, chat: chat, sender: sender)
            let message = try XCTUnwrap(added)
            rows += 1
            let realm: RLMRealm = realmManager.realm
            realm.beginWriteTransaction()
            message.sortTimestamp = 1_790_000_000 + TimeInterval(rows)
            message.dateInterval = message.sortTimestamp
            try realm.commitWriteTransaction()
            return message
        }

        /// The viewer's list of the chat, as a tap in its log makes it.
        func viewerList() -> FilePreviewControllerDataSource {
            let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
            return FilePreviewControllerDataSource(chat: chat, submanagerObjects: objects)
        }
    }

    /// A picture's bytes, a PNG or with `jpeg` a JPEG.
    private func pictureBytes(jpeg: Bool = false) throws -> Data {
        return try XCTUnwrap(jpeg ? UIImageJPEGRepresentation(photo(), 0.9) : UIImagePNGRepresentation(photo()))
    }

    /// A JPEG of noise, which keeps it large: more than two chunks of a sealed file (kOCTSpaceFilesChunkSize), so
    /// that the first chunk holds only its head.
    private func noisyJPEG() throws -> Data {
        let side = 720
        var pixels = [UInt8](repeating: 0, count: side * side * 4)
        arc4random_buf(&pixels, pixels.count)
        let image = pixels.withUnsafeMutableBytes { buffer -> CGImage? in
            CGContext(data: buffer.baseAddress, width: side, height: side, bitsPerComponent: 8,
                      bytesPerRow: side * 4, space: CGColorSpaceCreateDeviceRGB(),
                      bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)?.makeImage()
        }
        return try XCTUnwrap(UIImageJPEGRepresentation(UIImage(cgImage: try XCTUnwrap(image)), 0.9))
    }

    /// The type the system makes up for the extension of `name`, which objcTox keeps for a person's file ("dyn."), by
    /// the call objcTox makes (OCTSubmanagerFilesImpl): UTType makes up none for a name without an extension.
    private func madeUpType(of name: String) throws -> String {
        let ext = (name as NSString).pathExtension as CFString
        let type = try XCTUnwrap(UTTypeCreatePreferredIdentifierForTag(kUTTagClassFilenameExtension, ext, nil)?
            .takeRetainedValue() as String?)
        XCTAssertTrue(ChatGalleryReading.isMadeUpType(type), "\(name): the system knows a type for it: \(type)")
        return type
    }

    /// The folders of the links of the sheets in the temporary folder (SheetPictureLinks).
    private func sheetFolders() throws -> Set<String> {
        let temporary = NSTemporaryDirectory()
        let names = try FileManager.default.contentsOfDirectory(atPath: temporary)
        let folders = names.filter { $0.hasPrefix("sheet-") }
        return Set(folders.map { (temporary as NSString).appendingPathComponent($0) })
    }

    private func shownGallery(_ items: [GalleryItem], at index: Int) throws -> (MediaGalleryViewController, UIWindow) {
        let gallery = MediaGalleryViewController(items: items, startIndex: index)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = gallery
        window.isHidden = false
        let shown = expectation(description: "the gallery showed its item")
        DispatchQueue.main.async { shown.fulfill() }
        wait(for: [shown], timeout: 5)
        window.layoutIfNeeded()
        return (gallery, window)
    }

    private func sendAgainButton(in view: UIView) -> UIButton? {
        if let button = view as? UIButton, button.accessibilityIdentifier == "media.gallery.sendAgain" {
            return button
        }
        return view.subviews.lazy.compactMap { self.sendAgainButton(in: $0) }.first
    }

    private func forwardButton(in view: UIView) -> UIButton? {
        if let button = view as? UIButton, button.accessibilityIdentifier == "media.gallery.forward" {
            return button
        }
        return view.subviews.lazy.compactMap { self.forwardButton(in: $0) }.first
    }

    /// The opacity of each pixel of `image` as it draws itself, row by row.
    private func opacity(of image: UIImage) throws -> [UInt8] {
        let drawn = UIGraphicsImageRenderer(size: image.size).image { _ in
            image.draw(at: .zero)
        }
        let (bytes, _, _) = try bitmap(of: drawn)
        return stride(from: 3, to: bytes.count, by: 4).map { bytes[$0] }
    }

    /// `view` and every view in it turned `attribute`, as UIKit's appearance proxy of AppLanguage turns them.
    private func turn(_ view: UIView, _ attribute: UISemanticContentAttribute) {
        view.semanticContentAttribute = attribute
        view.subviews.forEach { turn($0, attribute) }
    }

    /// How far the glyph of `picture`, a button with an opaque glyph on its see-through plate (0.35), reaches up and
    /// down in the few columns at each end of it: the tip of an arrow spans little, its other end much (as the UI walks
    /// measure the ways back).
    private func edgeSpans(ofTheGlyphIn picture: UIImage) throws -> (left: Int, right: Int) {
        let (bytes, width, height) = try bitmap(of: picture)
        var columns: [Int: (top: Int, bottom: Int)] = [:]
        for y in 0..<height {
            for x in 0..<width where bytes[(y * width + x) * 4 + 3] > 200 {
                let seen = columns[x]
                columns[x] = (min(seen?.top ?? y, y), max(seen?.bottom ?? y, y))
            }
        }
        let xs = columns.keys.sorted()
        let first = try XCTUnwrap(xs.first, "no glyph in the picture")
        let last = try XCTUnwrap(xs.last, "no glyph in the picture")
        let band = max(2, (last - first) * 6 / 100)
        func span(_ range: ClosedRange<Int>) -> Int {
            let ends = range.compactMap { columns[$0] }
            guard let top = ends.map({ $0.top }).min(), let bottom = ends.map({ $0.bottom }).max() else {
                return 0
            }
            return bottom - top + 1
        }
        return (span(first...(first + band)), span((last - band)...last))
    }

    /// The bytes of `image`, red, green, blue and opacity (premultiplied) of each pixel, row by row, with its size.
    private func bitmap(of image: UIImage) throws -> (bytes: [UInt8], width: Int, height: Int) {
        let cgImage = try XCTUnwrap(image.cgImage, "no bitmap")
        let width = cgImage.width
        let height = cgImage.height
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        let space = try XCTUnwrap(CGColorSpace(name: CGColorSpace.sRGB))
        let drawn = bytes.withUnsafeMutableBytes { buffer -> Bool in
            guard let context = CGContext(data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8,
                                          bytesPerRow: width * 4, space: space,
                                          bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else {
                return false
            }
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        XCTAssertTrue(drawn, "the bitmap was not drawn")
        return (bytes, width, height)
    }

    private func label(_ identifier: String, in view: UIView) -> UILabel? {
        if let label = view as? UILabel, label.accessibilityIdentifier == identifier {
            return label
        }
        for subview in view.subviews {
            if let found = label(identifier, in: subview) {
                return found
            }
        }
        return nil
    }

    /// What VoiceOver stops at under `root`, in the order of its views: a hidden or clear view says nothing, neither
    /// does a view under one whose elements are hidden, and an element hides what is under it. A label and a button
    /// count as elements, as VoiceOver counts them: UIKit makes them elements only while an assistive technology runs
    /// (MenuAccessibilityTests), so a unit test does not see them as elements.
    private func voiceOverElements(in root: UIView) -> [UIView] {
        if root.isHidden || root.alpha < 0.01 || root.accessibilityElementsHidden {
            return []
        }
        if root.isAccessibilityElement || root is UILabel || root is UIButton {
            return [root]
        }
        return root.subviews.flatMap { voiceOverElements(in: $0) }
    }

    /// The words VoiceOver says for `element`: its label, else the text of a label or the title of a button.
    private func voiceOverWords(_ element: UIView) -> String {
        if let words = element.accessibilityLabel {
            return words
        }
        return (element as? UILabel)?.text ?? (element as? UIButton)?.currentTitle ?? ""
    }
}

// MARK: - VoiceOver

/// KHANDAQ (media albums, DESIGN-media-albums.md 1.2): VoiceOver says an album whole, its author and its time, what it
/// holds and its caption, then each cell; never only its first photo.
final class MediaAlbumVoiceOverTests: XCTestCase {
    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): while an album moves, VoiceOver reads its line after the cells.
    func testVoiceOverReadsTheLineOfTheAlbumAfterItsCells() throws {
        let model = ChatAlbumCellModel()
        model.incoming = false
        model.state = .loading
        model.timeText = "9:41"
        model.holds = MediaAlbum.title(count: 3, videos: 0, language: "en")
        model.count = 3
        let states: [ChatGenericFileCellModel.State] = [.done, .loading, .waitingConnection]
        model.tiles = states.enumerated().map { index, state in
            var tile = MediaAlbumTileModel()
            tile.messageId = "item-\(index)"
            tile.state = state
            tile.incoming = false
            tile.progress = state == .loading ? 0.5 : 0
            tile.bytes = 1_000
            return tile
        }
        let cell = ChatAlbumCell()
        cell.setupWithTheme(try defaultTheme(), model: model)
        let elements = try XCTUnwrap(cell.accessibilityElements)
        let line = try XCTUnwrap(elements.last as? UILabel, "VoiceOver does not read the line of the album")
        XCTAssertEqual(line.text, "Sending: 1 of 3, 50%")
        XCTAssertTrue(elements.dropLast().last is MediaAlbumTileView, "the line is not read after the cells")
    }

    func testVoiceOverSaysTheAlbumWholeThenEachOfItsItems() throws {
        let holds = MediaAlbum.title(count: 5, videos: 1, language: "en")
        let model = ChatAlbumCellModel()
        model.incoming = true
        model.state = .done
        model.timeText = "9:41"
        model.spokenAuthor = "Amina"
        model.fileName = "IMG_1.jpg"
        model.fileSize = "2.4 MB"
        model.holds = holds
        model.caption = "Trip to Alanya"
        model.tiles = (0..<5).map { index in
            var tile = MediaAlbumTileModel()
            tile.messageId = "item-\(index)"
            tile.state = .done
            tile.isVideo = index == 4
            return tile
        }
        let cell = ChatAlbumCell()
        cell.setupWithTheme(try defaultTheme(), model: model)
        let elements = try XCTUnwrap(cell.accessibilityElements)
        let entry = try XCTUnwrap(elements.first as? UIAccessibilityElement)
        XCTAssertEqual(entry.accessibilityLabel, NameDisplay.isolate("Amina") + ", 9:41")
        let value = try XCTUnwrap(entry.accessibilityValue)
        XCTAssertTrue(value.contains(holds), "VoiceOver does not say what the album holds: \(value)")
        XCTAssertTrue(value.contains("Trip to Alanya"), "VoiceOver does not say the caption: \(value)")
        XCTAssertFalse(value.contains("IMG_1.jpg"), "VoiceOver says the first photo alone: \(value)")
        XCTAssertTrue(holds.contains("4 photos") && holds.contains("1 video"), holds)
        let tiles = elements.compactMap { $0 as? MediaAlbumTileView }
        XCTAssertEqual(tiles.count, 5, "the items of the album are not said one by one")
        XCTAssertEqual(tiles.last?.accessibilityLabel,
                       String(localized: "media_label_video") + ", " + String(localized: "media_album_counter_format", 5, 5))
    }
}

// MARK: - The end of the log

/// KHANDAQ (media albums): an album's other rows have no height and lie on the end of the log, under its entry: a log that
/// ends with an album is at its end while the album's entry shows.
final class MediaAlbumEndOfLogTests: XCTestCase {
    private final class Rows: NSObject, UITableViewDataSource, UITableViewDelegate {
        let heights: [CGFloat]

        init(heights: [CGFloat]) {
            self.heights = heights
        }

        func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
            return heights.count
        }

        func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
            return UITableViewCell()
        }

        func tableView(_ tableView: UITableView, heightForRowAt indexPath: IndexPath) -> CGFloat {
            return heights[indexPath.row]
        }
    }

    func testALogThatEndsWithAnAlbumIsAtItsEndWhileTheAlbumShows() throws {
        // An album of three and its caption: rows 0 to 2 have no height, row 3 draws the album.
        let heights: [CGFloat] = [0, 0, 0, 240] + Array(repeating: 60, count: 40)
        let rows = Rows(heights: heights)
        let table = UITableView(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        table.dataSource = rows
        table.delegate = rows
        table.estimatedRowHeight = 0
        table.reloadData()
        table.layoutIfNeeded()
        let isFolded: (Int) -> Bool = { $0 < 3 }
        XCTAssertTrue(table.showsNewestRow(isFolded))
        table.contentOffset = CGPoint(x: 0, y: 1_000)
        table.layoutIfNeeded()
        XCTAssertFalse(table.showsNewestRow(isFolded), "the end of the log shows while it is off the screen")
    }

    func testAnEmptyLogShowsItsEnd() {
        let rows = Rows(heights: [])
        let table = UITableView(frame: CGRect(x: 0, y: 0, width: 390, height: 600))
        table.dataSource = rows
        table.delegate = rows
        table.reloadData()
        XCTAssertTrue(table.showsNewestRow { _ in true })
    }
}

// MARK: - The send preview

/// KHANDAQ (media albums, DESIGN-media-albums.md 1.1): the preview of a send of two to twenty items: their order,
/// Remove, "Group", the limit of twenty and the caption's.
final class MediaAlbumPreviewTests: XCTestCase {
    func testTheTwentyFirstItemIsRefused() {
        let preview = MediaSendPreviewController(items: (0..<21).map { .image(photo(), fileName: "\($0).jpg") },
                                                 maxItemCount: ChatInputViewManager.mediaPerSendLimit, offersAlbum: true)
        XCTAssertEqual(preview.items.count, 20)
        preview.appendItems([.image(photo(), fileName: "more.jpg")])
        XCTAssertEqual(preview.items.count, 20)
    }

    func testTwoToTwentyItemsGoAsOneAlbumWhileGroupIsOn() {
        for count in [11, 20] {
            let many = MediaSendPreviewController(items: (0..<count).map { .image(photo(), fileName: "\($0).jpg") },
                                                  maxItemCount: ChatInputViewManager.mediaPerSendLimit, offersAlbum: true)
            many.loadViewIfNeeded()
            XCTAssertEqual(many.items.count, count)
            XCTAssertTrue(many.sendsAsAlbum, "\(count) items did not go as one album")
        }
        let preview = make(["a", "b", "c"])
        XCTAssertTrue(preview.sendsAsAlbum)
        preview.groupSwitch.isOn = false
        XCTAssertFalse(preview.sendsAsAlbum)
        XCTAssertFalse(make(["a"]).sendsAsAlbum, "one item went as an album")
        let saved = MediaSendPreviewController(items: [.image(photo(), fileName: "a"), .image(photo(), fileName: "b")],
                                               maxItemCount: 10, offersAlbum: false)
        saved.loadViewIfNeeded()
        XCTAssertFalse(saved.sendsAsAlbum, "Saved Messages offered an album")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): over the preview of an album the counter says how many are chosen
    /// of the twenty one send takes, as items go and come; a send that offers no album keeps the page it shows.
    func testTheCounterSaysHowManyAreChosenOfTwenty() throws {
        let preview = MediaSendPreviewController(items: (0..<7).map { .image(photo(), fileName: "\($0).jpg") },
                                                 maxItemCount: ChatInputViewManager.mediaPerSendLimit, offersAlbum: true)
        preview.imageByteCount = { _ in 1_000 }
        preview.loadViewIfNeeded()
        let counter = try XCTUnwrap(label("media.preview.counter", in: preview.view), "no counter")
        XCTAssertFalse(counter.isHidden)
        XCTAssertEqual(counter.text, "Chosen: 7 of 20")
        preview.removeItem(at: 0)
        XCTAssertEqual(counter.text, "Chosen: 6 of 20")
        preview.appendItems((0..<15).map { .image(photo(), fileName: "more-\($0).jpg") })
        XCTAssertEqual(counter.text, "Chosen: 20 of 20")
        preview.moveItem(from: 0, to: 5)
        XCTAssertEqual(counter.text, "Chosen: 20 of 20")
        for _ in 0..<19 {
            preview.removeItem(at: 0)
        }
        // KHANDAQ (redesign v2, C05 preview, as Android's f7d03dd9e): the counter stands over one item too.
        XCTAssertFalse(counter.isHidden, "no counter over one item")
        XCTAssertEqual(counter.text, "Chosen: 1 of 20")

        let saved = MediaSendPreviewController(items: [.image(photo(), fileName: "a"), .image(photo(), fileName: "b")],
                                               maxItemCount: ChatInputViewManager.mediaPerSendLimit, offersAlbum: false)
        saved.loadViewIfNeeded()
        XCTAssertEqual(label("media.preview.counter", in: saved.view)?.text, "1 / 2")
    }

    /// KHANDAQ (redesign v2, C05 preview, as Android's f7d03dd9e; DESIGN.md "Media screens"): "1 / 1" over one item, the
    /// strip of a few in the middle of the screen, Send as the paper plane on the accent plate, all in the dark side.
    func testThePreviewIsTheKitsInTheDarkSide() throws {
        let one = MediaSendPreviewController(items: [.image(photo(), fileName: "a.jpg")], maxItemCount: 10, offersAlbum: false)
        XCTAssertEqual(one.overrideUserInterfaceStyle, .dark)
        one.loadViewIfNeeded()
        let counter = try XCTUnwrap(label("media.preview.counter", in: one.view), "no counter")
        XCTAssertFalse(counter.isHidden, "no counter over one item")
        XCTAssertEqual(counter.text, "1 / 1")

        let three = make(["a", "b", "c"])
        three.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        three.view.layoutIfNeeded()
        let strip = try XCTUnwrap(three.view.subviews.compactMap { $0 as? UICollectionView }
            .first { $0.accessibilityIdentifier == "media.preview.strip" })
        strip.layoutIfNeeded()
        let cells = strip.visibleCells.sorted { $0.frame.minX < $1.frame.minX }
        XCTAssertEqual(cells.count, 3)
        let left = try XCTUnwrap(cells.first).frame.minX
        let right = strip.bounds.width - (try XCTUnwrap(cells.last).frame.maxX)
        XCTAssertEqual(left, right, accuracy: 1, "the strip of three does not stand in the middle")
        XCTAssertEqual(try XCTUnwrap(cells.first).frame.width, KQSize.stripThumb)

        let send = try XCTUnwrap(three.view.subviews.flatMap { [$0] + $0.subviews }.compactMap { $0 as? UIButton }
            .first { $0.accessibilityIdentifier == "media.preview.send" })
        XCTAssertEqual(send.backgroundColor, KQColor.accent)
        XCTAssertEqual(send.image(for: .normal)?.imageOrientation, .up)
        three.view.semanticContentAttribute = .forceRightToLeft
        three.view.setNeedsLayout()
        three.view.layoutIfNeeded()
        XCTAssertEqual(send.image(for: .normal)?.imageOrientation, .upMirrored, "the paper plane is not mirrored right to left")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): the counter's words keep clear of its rounded ends, and on a narrow
    /// screen the counter keeps clear of Close on one side and of Remove and Add on the other.
    func testTheCounterKeepsClearOfItsEndsAndOfTheButtons() throws {
        let width: CGFloat = 300
        let preview = MediaSendPreviewController(items: (0..<20).map { .image(photo(), fileName: "\($0).jpg") },
                                                 maxItemCount: ChatInputViewManager.mediaPerSendLimit, offersAlbum: true)
        preview.imageByteCount = { _ in 1_000 }
        preview.loadViewIfNeeded()
        preview.view.frame = CGRect(x: 0, y: 0, width: width, height: 640)
        preview.view.layoutIfNeeded()
        let counter = try XCTUnwrap(label("media.preview.counter", in: preview.view), "no counter")
        let words = try XCTUnwrap(counter.text) as NSString
        let font = try XCTUnwrap(counter.font)
        let wordsWidth = ceil(words.size(withAttributes: [.font: font]).width)
        XCTAssertGreaterThanOrEqual(counter.intrinsicContentSize.width, wordsWidth + 19, "the words reach the rounded ends")
        XCTAssertLessThanOrEqual(counter.frame.width, width - 224, "the counter runs under the buttons")
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.1): the system picker numbers what is chosen, in the order it goes;
    /// one pick at a time has nothing to number.
    func testThePickerNumbersWhatIsChosen() {
        let delegate = PickerDelegate()
        XCTAssertEqual(PickedMediaLoader.libraryPicker(selectionLimit: 20, delegate: delegate).configuration.selection, .ordered)
        XCTAssertEqual(PickedMediaLoader.libraryPicker(selectionLimit: 3, delegate: delegate).configuration.selection, .ordered)
        XCTAssertEqual(PickedMediaLoader.libraryPicker(selectionLimit: 1, delegate: delegate).configuration.selection, .default)
    }

    func testTheItemsCanBeMovedAndRemoved() {
        let preview = make(["a", "b", "c"])
        preview.moveItem(from: 0, to: 2)
        XCTAssertEqual(names(preview), ["b", "c", "a"])
        XCTAssertEqual(preview.currentIndex, 2, "the item shown did not stay shown")
        preview.removeItem(at: 1)
        XCTAssertEqual(names(preview), ["b", "a"])
        XCTAssertTrue(preview.sendsAsAlbum)
        preview.removeItem(at: 0)
        XCTAssertFalse(preview.sendsAsAlbum)
    }

    func testACaptionLongerThanAnAlbumsHoldsSend() throws {
        let preview = make(["a", "b"])
        let field = try XCTUnwrap(textView(in: preview.view))
        let send = try XCTUnwrap(button("media.preview.send", in: preview.view))
        field.text = String(repeating: "a", count: 1335)
        preview.textViewDidChange(field)
        XCTAssertFalse(preview.captionFits)
        XCTAssertFalse(send.isEnabled)
        XCTAssertEqual(preview.albumSummary, String(localized: "media_album_caption_too_long"))
        // Out of an album a caption goes in parts, as before.
        preview.groupSwitch.isOn = false
        preview.refreshAlbumControls()
        XCTAssertTrue(preview.captionFits)
        XCTAssertTrue(send.isEnabled)
        preview.groupSwitch.isOn = true
        field.text = String(repeating: "a", count: 1334)
        preview.textViewDidChange(field)
        XCTAssertTrue(send.isEnabled)
    }

    /// KHANDAQ (APP-13 i5, accessibility A-13, docs/SPOKEN.md section 5, as Android's refreshCaptionLimit): a caption
    /// too long for the album is said by the line over Send, once as the line comes and after what VoiceOver says (the
    /// key typed), not again at the keys that leave it; a caption that fits again and goes over again is said again,
    /// and so is one that Group makes an album's again. Through SpokenGate, no lock up.
    func testACaptionTooLongForTheAlbumIsSaidOnceAsItsLineComes() throws {
        let ear = AlbumGateEar()
        defer { ear.stop() }
        let preview = make(["a", "b"])
        let field = try XCTUnwrap(textView(in: preview.view))
        let words = String(localized: "media_album_caption_too_long")
        field.text = String(repeating: "a", count: 1334)
        preview.textViewDidChange(field)
        XCTAssertTrue(ear.said.isEmpty, "a caption that fits was said: \(ear.said)")

        field.text = String(repeating: "a", count: 1335)
        preview.textViewDidChange(field)
        XCTAssertEqual(ear.said, [words], "the line that came was not said, or not once")
        XCTAssertEqual(ear.queued, [true], "the words did not wait for what VoiceOver says")
        field.text = String(repeating: "a", count: 1336)
        preview.textViewDidChange(field)
        field.text = String(repeating: "a", count: 1335)
        preview.textViewDidChange(field)
        XCTAssertEqual(ear.said.count, 1, "the keys that left the line as it was said it again")

        field.text = "Trip"
        preview.textViewDidChange(field)
        XCTAssertEqual(ear.said.count, 1, "a caption that fits again was said")
        field.text = String(repeating: "a", count: 1400)
        preview.textViewDidChange(field)
        XCTAssertEqual(ear.said, [words, words], "the line that came again was not said")

        preview.groupSwitch.isOn = false
        preview.refreshAlbumControls()
        XCTAssertEqual(ear.said.count, 2, "the caption out of an album was said")
        preview.groupSwitch.isOn = true
        preview.refreshAlbumControls()
        XCTAssertEqual(ear.said, [words, words, words], "the caption an album's again was not said")
        XCTAssertEqual(ear.queued, [true, true, true])
    }

    /// KHANDAQ (APP-13 i5, accessibility A-13): while the caption is too long for the album the field reads the words
    /// of the line as its hint, as Android's field reads them as its error, its name kept; none once it fits, or the
    /// items go one by one.
    func testTheCaptionFieldReadsTheWordsOfItsLineWhileTheyStay() throws {
        let ear = AlbumGateEar()
        defer { ear.stop() }
        let preview = make(["a", "b"])
        let field = try XCTUnwrap(textView(in: preview.view))
        let words = String(localized: "media_album_caption_too_long")
        XCTAssertNil(field.accessibilityHint)
        field.text = String(repeating: "a", count: 1335)
        preview.textViewDidChange(field)
        XCTAssertEqual(field.accessibilityHint, words, "the field does not read the words of its line")
        XCTAssertEqual(field.accessibilityLabel, String(localized: "media_send_caption_hint"),
                       "the field lost its name")
        XCTAssertEqual(preview.albumSummary, words, "the line does not show the words the field reads")

        preview.groupSwitch.isOn = false
        preview.refreshAlbumControls()
        XCTAssertNil(field.accessibilityHint, "a caption that goes in parts still reads the words")
        preview.groupSwitch.isOn = true
        preview.refreshAlbumControls()
        XCTAssertEqual(field.accessibilityHint, words)
        field.text = "Trip"
        preview.textViewDidChange(field)
        XCTAssertNil(field.accessibilityHint, "a caption that fits still reads the words")
    }

    /// Each key typed in the caption had every photo encoded again until the first count was done.
    func testTheSizeOfEachItemIsCountedOnceWhileTheCaptionIsTyped() throws {
        let preview = MediaSendPreviewController(items: (0..<3).map { .image(photo(), fileName: "\($0).jpg") },
                                                 maxItemCount: 10, offersAlbum: true)
        let lock = NSLock()
        var counts = 0
        preview.imageByteCount = { _ in
            Thread.sleep(forTimeInterval: 0.02)
            lock.lock()
            counts += 1
            lock.unlock()
            return 1_000
        }
        preview.loadViewIfNeeded()
        let field = try XCTUnwrap(textView(in: preview.view))
        for length in 1...20 {
            field.text = String(repeating: "a", count: length)
            preview.textViewDidChange(field)
            preview.refreshAlbumControls()
        }

        let size = AirByteSize.text(3_000)
        let counted = expectation(for: NSPredicate { _, _ in preview.albumSummary?.contains(size) == true }, evaluatedWith: nil)
        wait(for: [counted], timeout: 10)
        // What was queued before the first count was done has run too.
        let queued = expectation(description: "queued")
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) {
            queued.fulfill()
        }
        wait(for: [queued], timeout: 5)
        lock.lock()
        XCTAssertEqual(counts, 3)
        lock.unlock()
    }

    private func make(_ names: [String]) -> MediaSendPreviewController {
        let preview = MediaSendPreviewController(items: names.map { .image(photo(), fileName: $0) }, maxItemCount: 10, offersAlbum: true)
        preview.imageByteCount = { _ in 1_000 }
        preview.loadViewIfNeeded()
        return preview
    }

    private func names(_ preview: MediaSendPreviewController) -> [String] {
        return preview.items.map { item in
            if case .image(_, let name) = item {
                return name ?? ""
            }
            return ""
        }
    }

    private func textView(in view: UIView) -> UITextView? {
        if let field = view as? UITextView {
            return field
        }
        return view.subviews.lazy.compactMap { self.textView(in: $0) }.first
    }

    private func label(_ identifier: String, in view: UIView) -> UILabel? {
        if let label = view as? UILabel, label.accessibilityIdentifier == identifier {
            return label
        }
        return view.subviews.lazy.compactMap { self.label(identifier, in: $0) }.first
    }

    private final class PickerDelegate: NSObject, PHPickerViewControllerDelegate {
        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {}
    }

    private func button(_ identifier: String, in view: UIView) -> UIButton? {
        if let button = view as? UIButton, button.accessibilityIdentifier == identifier {
            return button
        }
        return view.subviews.lazy.compactMap { self.button(identifier, in: $0) }.first
    }
}

// MARK: - Move earlier and Move later

/// KHANDAQ (accessibility A-14, WCAG 2.5.7, as Android's MediaStripSpokenTest and MediaPreviewMovesTest): a
/// thumbnail of the preview's strip says its kind and its place and moves by its actions, Move earlier and Move later,
/// VoiceOver's focus going with the one moved; Move earlier and Move later at the sides of the strip move the item on
/// screen, its new place said once with VoiceOver on, the focus left on the button. What the preview tells VoiceOver is
/// heard through MediaSendPreviewController.post; where VoiceOver's focus stands and whether VoiceOver runs, the test
/// says.
final class MediaPreviewMovesTests: XCTestCase {
    private var window: UIWindow?
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var isFocusedBefore: ((UIView) -> Bool)?
    private var voiceOverBefore: (() -> Bool)?
    private var videos: [URL] = []
    /// What the preview told VoiceOver: each notification and its argument.
    private var sent: [(notification: UIAccessibilityNotifications, argument: AnyObject?)] = []
    /// The element VoiceOver's focus stands on, as the preview asks it.
    private var focus: UIView?
    private var voiceOver = false

    override func setUp() {
        super.setUp()
        postBefore = MediaSendPreviewController.post
        isFocusedBefore = MediaSendPreviewController.isFocused
        voiceOverBefore = MediaSendPreviewController.voiceOverRunning
        sent = []
        focus = nil
        voiceOver = false
        MediaSendPreviewController.post = { [weak self] notification, argument in
            self?.sent.append((notification, argument as AnyObject?))
        }
        MediaSendPreviewController.isFocused = { [weak self] view in
            return self?.focus === view
        }
        MediaSendPreviewController.voiceOverRunning = { [weak self] in
            return self?.voiceOver == true
        }
    }

    override func tearDown() {
        if let post = postBefore {
            MediaSendPreviewController.post = post
        }
        if let isFocused = isFocusedBefore {
            MediaSendPreviewController.isFocused = isFocused
        }
        if let running = voiceOverBefore {
            MediaSendPreviewController.voiceOverRunning = running
        }
        window?.isHidden = true
        window = nil
        videos.forEach { try? FileManager.default.removeItem(at: $0) }
        super.tearDown()
    }

    /// A thumbnail says its kind and its place, "Photo, 2 of 3", the one on screen selected; Move earlier and Move
    /// later are its actions, none past an end, in place of the words of a drag. An action moves it as a drag does: the
    /// item on screen stays on screen, and every thumbnail says its new place. With VoiceOver's focus elsewhere nothing
    /// is told.
    func testTheThumbnailsSayTheirKindAndPlaceAndMoveByTheirActions() throws {
        let preview = try self.preview(["a", "v", "c"])
        let expected: [(words: String, actions: [String])] = [
            (photoWords(place(1, of: 3)), [later]),
            (videoWords(place(2, of: 3)), [earlier, later]),
            (photoWords(place(3, of: 3)), [earlier]),
        ]
        for (index, one) in expected.enumerated() {
            let cell = try thumbnail(index, of: preview)
            XCTAssertEqual(cell.accessibilityLabel, one.words, "thumbnail \(index + 1)")
            XCTAssertNil(cell.accessibilityHint, "thumbnail \(index + 1) still says the words of a drag")
            XCTAssertEqual(actionNames(of: cell), one.actions, "thumbnail \(index + 1)")
            XCTAssertTrue(cell.accessibilityTraits & UIAccessibilityTraitButton != 0,
                          "thumbnail \(index + 1) is no button")
            XCTAssertEqual(cell.accessibilityTraits & UIAccessibilityTraitSelected != 0, index == 0,
                           "thumbnail \(index + 1): selected only while on screen")
        }

        XCTAssertTrue(perform(later, on: try thumbnail(0, of: preview)), "Move later did nothing")
        XCTAssertEqual(names(preview), ["v", "a", "c"])
        XCTAssertEqual(preview.currentIndex, 1, "the item on screen did not stay on screen")
        let moved = try thumbnail(1, of: preview)
        XCTAssertEqual(moved.accessibilityLabel, photoWords(place(2, of: 3)),
                       "the thumbnail moved does not say its new place")
        XCTAssertTrue(moved.accessibilityTraits & UIAccessibilityTraitSelected != 0,
                      "the item on screen is not selected")
        XCTAssertEqual(try thumbnail(0, of: preview).accessibilityLabel, videoWords(place(1, of: 3)))
        XCTAssertEqual(actionNames(of: try thumbnail(0, of: preview)), [later])
        XCTAssertEqual(actionNames(of: moved), [earlier, later])

        XCTAssertTrue(perform(earlier, on: try thumbnail(2, of: preview)), "Move earlier did nothing")
        XCTAssertEqual(names(preview), ["v", "c", "a"])
        XCTAssertEqual(preview.currentIndex, 2, "the item on screen did not stay on screen")
        XCTAssertEqual(try thumbnail(2, of: preview).accessibilityLabel, photoWords(place(3, of: 3)))
        XCTAssertTrue(sent.isEmpty, "a move with VoiceOver's focus elsewhere told VoiceOver: \(sent)")
    }

    /// The thumbnail moved by its action keeps VoiceOver's focus: a layout change names it at its new place, where it
    /// says its words, and nothing else is told; a thumbnail moved with the focus on another moves no focus.
    func testAThumbnailMovedByItsActionKeepsVoiceOversFocus() throws {
        voiceOver = true
        let preview = try self.preview(["a", "b", "c", "d"])
        let first = try thumbnail(0, of: preview)
        focus = first
        XCTAssertTrue(perform(later, on: first), "Move later did nothing")
        XCTAssertEqual(names(preview), ["b", "a", "c", "d"])
        let moved = try thumbnail(1, of: preview)
        XCTAssertEqual(moved.accessibilityLabel, photoWords(place(2, of: 4)))
        XCTAssertEqual(sent.count, 1, "not one change told: \(sent)")
        XCTAssertEqual(sent.first?.notification, UIAccessibilityLayoutChangedNotification, "the focus was not moved")
        XCTAssertTrue(sent.first?.argument === moved, "the focus did not go with the thumbnail moved")

        sent = []
        focus = moved
        XCTAssertTrue(perform(earlier, on: try thumbnail(3, of: preview)), "Move earlier did nothing")
        XCTAssertEqual(names(preview), ["b", "a", "d", "c"])
        XCTAssertTrue(sent.isEmpty, "a thumbnail moved with the focus on another moved the focus: \(sent)")
    }

    /// Move earlier and Move later stand at the sides of the strip, in its row and no higher than it, a finger's target
    /// each, with their arrows, named with the words of the thumbnails' actions. A tap moves the item on screen one
    /// place: it stays on screen, the ring and the places follow it, and so do the buttons, each off and dimmed at its
    /// end and still an element for VoiceOver. Without VoiceOver nothing is told.
    func testMoveEarlierAndLaterAtTheSidesMoveTheItemOnScreen() throws {
        let preview = try self.preview(["a", "b", "c"])
        let strip = try self.strip(of: preview)
        let earlierButton = try button("media.preview.earlier", of: preview)
        let laterButton = try button("media.preview.later", of: preview)
        XCTAssertEqual(earlierButton.accessibilityLabel, earlier)
        XCTAssertEqual(laterButton.accessibilityLabel, later)
        for button in [earlierButton, laterButton] {
            XCTAssertFalse(button.isHidden, "\(button.accessibilityLabel ?? "") does not show")
            XCTAssertEqual(button.frame.size, CGSize(width: KQSize.targetIos, height: KQSize.targetIos))
            XCTAssertEqual(button.frame.midY, strip.frame.midY, accuracy: 0.5, "a button out of the strip's row")
            XCTAssertLessThanOrEqual(button.frame.height, strip.frame.height, "the row is higher than the strip")
            XCTAssertNotNil(button.image(for: .normal), "a button with no arrow")
        }
        XCTAssertLessThanOrEqual(earlierButton.frame.maxX, strip.frame.minX, "Move earlier is not before the strip")
        XCTAssertGreaterThanOrEqual(laterButton.frame.minX, strip.frame.maxX, "Move later is not after the strip")

        XCTAssertFalse(earlierButton.isEnabled, "Move earlier is on for the first item")
        XCTAssertEqual(earlierButton.alpha, 0.4, accuracy: 0.01, "Move earlier off is not dimmed")
        XCTAssertTrue(laterButton.isEnabled)
        XCTAssertEqual(laterButton.alpha, 1)

        laterButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(names(preview), ["b", "a", "c"])
        XCTAssertEqual(preview.currentIndex, 1, "the item on screen did not stay on screen")
        XCTAssertTrue(earlierButton.isEnabled && laterButton.isEnabled)
        let ring = try thumbnail(1, of: preview)
        XCTAssertTrue(ring.accessibilityTraits & UIAccessibilityTraitSelected != 0, "the ring did not follow the item")
        XCTAssertEqual(ring.accessibilityLabel, photoWords(place(2, of: 3)))

        laterButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(names(preview), ["b", "c", "a"])
        XCTAssertEqual(preview.currentIndex, 2)
        XCTAssertFalse(laterButton.isEnabled, "Move later is on at the end")
        XCTAssertEqual(laterButton.alpha, 0.4, accuracy: 0.01, "Move later off is not dimmed")
        XCTAssertTrue(laterButton.isAccessibilityElement && !laterButton.isHidden,
                      "VoiceOver loses the button that is off")
        laterButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(names(preview), ["b", "c", "a"], "Move later moved past the end")
        earlierButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(names(preview), ["b", "a", "c"])
        XCTAssertEqual(preview.currentIndex, 1)
        XCTAssertTrue(sent.isEmpty, "a move without VoiceOver told VoiceOver: \(sent)")
    }

    /// With VoiceOver on, the new place of the item on screen is said once each move, after what VoiceOver says, in the
    /// words a thumbnail says its place with ("2 of 3"); VoiceOver's focus stays on the button, also at the end, where
    /// a tap on the button off says nothing.
    func testWithVoiceOverTheNewPlaceIsSaidOnceAndTheFocusStaysOnTheButton() throws {
        voiceOver = true
        let preview = try self.preview(["a", "b", "c"])
        let laterButton = try button("media.preview.later", of: preview)
        focus = laterButton
        laterButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(sent.count, 1, "not one word told: \(sent)")
        XCTAssertEqual(sent.first?.notification, UIAccessibilityAnnouncementNotification)
        let words = try XCTUnwrap(sent.first?.argument as? NSAttributedString, "the words do not wait for VoiceOver")
        XCTAssertEqual(words.string, place(2, of: 3))
        XCTAssertTrue(words.isEqual(to: TheirVideosAskedFor.queued(words.string)),
                      "the words do not wait for what VoiceOver says")

        laterButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(sent.map { ($0.argument as? NSAttributedString)?.string ?? "" },
                       [place(2, of: 3), place(3, of: 3)])
        XCTAssertEqual(sent.map { $0.notification }, [UIAccessibilityAnnouncementNotification,
                                                      UIAccessibilityAnnouncementNotification],
                       "VoiceOver's focus was moved off the button")
        laterButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(sent.count, 2, "Move later off at the end told VoiceOver: \(sent)")
    }

    /// With one item neither button shows, and with two they do; right to left Move earlier stands at the right, where
    /// the strip starts, and both arrows turn.
    func testWithOneItemNeitherShowsAndRightToLeftTheyStandMirrored() throws {
        let preview = try self.preview(["a"])
        let earlierButton = try button("media.preview.earlier", of: preview)
        let laterButton = try button("media.preview.later", of: preview)
        XCTAssertTrue(earlierButton.isHidden && laterButton.isHidden, "a button shows for one item")

        preview.appendItems([.image(photo(), fileName: "b")])
        preview.view.layoutIfNeeded()
        XCTAssertFalse(earlierButton.isHidden || laterButton.isHidden, "the buttons do not show for two items")
        XCTAssertEqual(preview.currentIndex, 1)
        XCTAssertTrue(earlierButton.isEnabled)
        XCTAssertFalse(laterButton.isEnabled)
        XCTAssertLessThan(earlierButton.frame.minX, laterButton.frame.minX)
        let leftToRight = arrows(of: [earlierButton, laterButton])

        forceRightToLeft(preview.view)
        preview.view.setNeedsLayout()
        preview.view.layoutIfNeeded()
        XCTAssertGreaterThan(earlierButton.frame.minX, laterButton.frame.minX,
                             "Move earlier does not stand where the strip starts right to left")
        let rightToLeft = arrows(of: [earlierButton, laterButton])
        XCTAssertNotNil(rightToLeft[0])
        XCTAssertNotEqual(rightToLeft[0], leftToRight[0], "the arrow of Move earlier does not turn right to left")
        XCTAssertNotEqual(rightToLeft[1], leftToRight[1], "the arrow of Move later does not turn right to left")

        preview.removeItem(at: 0)
        XCTAssertTrue(earlierButton.isHidden && laterButton.isHidden, "a button shows for the one item left")
    }

    private var earlier: String {
        return String(localized: "media_album_move_earlier")
    }

    private var later: String {
        return String(localized: "media_album_move_later")
    }

    private func place(_ place: Int, of count: Int) -> String {
        return String(localized: "media_album_counter_format", place, count)
    }

    private func photoWords(_ place: String) -> String {
        return String(localized: "media_label_photo") + SpokenJoin.current.parts + place
    }

    private func videoWords(_ place: String) -> String {
        return String(localized: "media_label_video") + SpokenJoin.current.parts + place
    }

    /// A preview of an album on the screen of a phone, one item a name: a video for a name that starts with "v", a
    /// photo for any other.
    private func preview(_ names: [String]) throws -> MediaSendPreviewController {
        var items: [MediaSendPreviewItem] = []
        for name in names {
            guard name.hasPrefix("v") else {
                items.append(.image(photo(), fileName: name))
                continue
            }
            let url = FileManager.default.temporaryDirectory.appendingPathComponent("moves-\(UUID().uuidString).mov")
            try Data([0]).write(to: url)
            videos.append(url)
            items.append(.video(url, fileName: name))
        }
        let preview = MediaSendPreviewController(items: items, maxItemCount: ChatInputViewManager.mediaPerSendLimit,
                                                 offersAlbum: true)
        preview.imageByteCount = { _ in 1_000 }
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        window.rootViewController = preview
        window.isHidden = false
        preview.view.frame = window.bounds
        self.window = window
        preview.view.layoutIfNeeded()
        try strip(of: preview).layoutIfNeeded()
        return preview
    }

    private func strip(of preview: MediaSendPreviewController) throws -> UICollectionView {
        return try XCTUnwrap(preview.view.subviews.compactMap { $0 as? UICollectionView }
            .first { $0.accessibilityIdentifier == "media.preview.strip" }, "no strip")
    }

    private func button(_ identifier: String, of preview: MediaSendPreviewController) throws -> UIButton {
        return try XCTUnwrap(preview.view.subviews.compactMap { $0 as? UIButton }
            .first { $0.accessibilityIdentifier == identifier }, "no button \(identifier)")
    }

    /// The thumbnail at `index` as the strip lays it out now.
    private func thumbnail(_ index: Int, of preview: MediaSendPreviewController) throws -> UICollectionViewCell {
        let strip = try self.strip(of: preview)
        strip.layoutIfNeeded()
        return try XCTUnwrap(strip.cellForItem(at: IndexPath(item: index, section: 0)), "no thumbnail \(index + 1)")
    }

    /// The arrows of `buttons`, drawn as PNG.
    private func arrows(of buttons: [UIButton]) -> [Data?] {
        return buttons.map { $0.image(for: .normal).flatMap { UIImagePNGRepresentation($0) } }
    }

    private func actionNames(of cell: UIView) -> [String] {
        return (cell.accessibilityCustomActions ?? []).map { $0.name }
    }

    /// The action `name` of `cell` done as VoiceOver does it; false when it has none so named.
    private func perform(_ name: String, on cell: UIView) -> Bool {
        guard let action = cell.accessibilityCustomActions?.first(where: { $0.name == name }),
              let handler = action.actionHandler else {
            return false
        }
        return handler(action)
    }

    private func names(_ preview: MediaSendPreviewController) -> [String] {
        return preview.items.map { item in
            switch item {
                case .image(_, let name), .video(_, let name):
                    return name ?? ""
            }
        }
    }

    private func forceRightToLeft(_ view: UIView) {
        view.semanticContentAttribute = .forceRightToLeft
        view.subviews.forEach { forceRightToLeft($0) }
    }
}

// MARK: - A photo of the preview that could not be edited

/// KHANDAQ (APP-13 i9, docs/SPOKEN.md section 5, as Android's sayEditFailed): a photo of the preview that could not be
/// edited shows "Couldn't edit photo" on the plate of the counter, in place of the general alert, said once after what
/// VoiceOver says; the counter comes back six seconds after the last failure. The markup cannot start for a photo with
/// no pixels to hand QuickLook; QuickLook itself is not shown, and its calls are made as QuickLook makes them.
final class MediaPreviewEditFailedTests: XCTestCase {
    private var window: UIWindow?
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var runAfterBefore: ((TimeInterval, @escaping () -> Void) -> Void)?
    /// What the preview told VoiceOver: each notification, its argument and whether it came on the main thread.
    private var sent: [(notification: UIAccessibilityNotifications, argument: AnyObject?, onMain: Bool)] = []
    /// What the preview asked to run later and after how many seconds, the oldest first.
    private var waiting: [(seconds: TimeInterval, block: () -> Void)] = []

    override func setUp() {
        super.setUp()
        postBefore = MediaSendPreviewController.post
        runAfterBefore = MediaSendPreviewController.runAfter
        sent = []
        waiting = []
        MediaSendPreviewController.post = { [weak self] notification, argument in
            self?.sent.append((notification, argument as AnyObject?, Thread.isMainThread))
        }
        MediaSendPreviewController.runAfter = { [weak self] seconds, block in
            self?.waiting.append((seconds, block))
        }
    }

    override func tearDown() {
        if let post = postBefore {
            MediaSendPreviewController.post = post
        }
        if let runAfter = runAfterBefore {
            MediaSendPreviewController.runAfter = runAfter
        }
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    /// The markup that cannot start: the words on the plate in place of the counter, said once after what VoiceOver
    /// says, and nothing over the preview. Six seconds later the counter is back on its one line, and that is not said.
    func testAMarkupThatCannotStartSaysSoOnThePlateOnce() throws {
        let preview = try self.preview([.image(UIImage(), fileName: "empty"), .image(photo(), fileName: "b")])
        let plate = try counter(of: preview)
        let chosen = String(localized: "media_send_chosen_format", 2, ChatInputViewManager.mediaPerSendLimit)
        XCTAssertEqual(plate.text, chosen)

        preview.openMarkupEditor()

        XCTAssertNil(preview.markupEditor, "the markup started")
        XCTAssertNil(preview.presentedViewController, "something came over the preview")
        XCTAssertEqual(plate.text, failed, "the plate does not show the words")
        XCTAssertFalse(plate.isHidden)
        XCTAssertEqual(sent.count, 1, "not said once: \(sent)")
        XCTAssertEqual(sent.first?.notification, UIAccessibilityAnnouncementNotification)
        let words = try XCTUnwrap(sent.first?.argument as? NSAttributedString, "the words do not wait for VoiceOver")
        XCTAssertEqual(words.string, failed)
        XCTAssertTrue(words.isEqual(to: TheirVideosAskedFor.queued(failed)),
                      "the words do not wait for what VoiceOver says")

        XCTAssertEqual(waiting.map { $0.seconds }, [6], "the counter is not asked back after six seconds")
        waiting.removeFirst().block()
        XCTAssertEqual(plate.text, chosen, "the counter did not come back")
        XCTAssertEqual(plate.numberOfLines, 1, "the counter takes more than one line")
        XCTAssertEqual(sent.count, 1, "the counter's return was said")
    }

    /// An edit QuickLook saved that cannot be read: nothing while QuickLook still shows, the words once it has closed,
    /// and once only.
    func testAnEditThatCannotBeReadIsSaidOnceQuickLookHasClosed() throws {
        let preview = try self.preview([.image(photo(), fileName: "a")], inWindow: false)
        let plate = try counter(of: preview)
        let counterWords = plate.text
        preview.openMarkupEditor()
        let editor = try XCTUnwrap(preview.markupEditor, "the markup did not start")
        let quickLook = editor.makePreviewController()

        editor.previewController(quickLook, didSaveEditedCopyOf: editor.fileURL as NSURL, at: missingCopy())
        XCTAssertTrue(sent.isEmpty, "said while QuickLook shows: \(sent)")
        XCTAssertEqual(plate.text, counterWords, "shown under QuickLook")

        editor.previewControllerDidDismiss(quickLook)
        XCTAssertNil(preview.markupEditor)
        XCTAssertEqual(plate.text, failed, "the plate does not show the words")
        XCTAssertEqual(saidWords, [failed])
        editor.previewControllerDidDismiss(quickLook)
        XCTAssertEqual(saidWords, [failed], "said again")
    }

    /// An edit read after one that could not be: the photo is the edit, nothing is lost, and nothing is said.
    func testAnEditReadAfterALostOneLeavesNothingToSay() throws {
        let original = photo()
        let preview = try self.preview([.image(original, fileName: "a")], inWindow: false)
        let plate = try counter(of: preview)
        let counterWords = plate.text
        preview.openMarkupEditor()
        let editor = try XCTUnwrap(preview.markupEditor, "the markup did not start")
        let quickLook = editor.makePreviewController()

        editor.previewController(quickLook, didSaveEditedCopyOf: editor.fileURL as NSURL, at: missingCopy())
        // What QuickLook does when the markup is saved: the copy is overwritten, then the delegate is told.
        try XCTUnwrap(UIImageJPEGRepresentation(photo(.systemRed), 0.95)).write(to: editor.fileURL)
        editor.previewController(quickLook, didUpdateContentsOf: editor.fileURL as NSURL)
        editor.previewControllerDidDismiss(quickLook)

        XCTAssertTrue(sent.isEmpty, "a failure was said after an edit that came: \(sent)")
        XCTAssertEqual(plate.text, counterWords)
        guard case .image(let now, let name) = preview.items[0] else {
            return XCTFail("the photo is gone: \(preview.items)")
        }
        XCTAssertFalse(now === original, "the edit did not take the photo's place")
        XCTAssertEqual(name, "a")
    }

    /// A failure that comes once QuickLook has closed, off the main thread as QuickLook may hand an edit over, is said
    /// at once, from the main thread.
    func testAFailureAfterQuickLookClosedIsSaidAtOnce() throws {
        let preview = try self.preview([.image(photo(), fileName: "a")], inWindow: false)
        let plate = try counter(of: preview)
        preview.openMarkupEditor()
        let editor = try XCTUnwrap(preview.markupEditor, "the markup did not start")
        let quickLook = editor.makePreviewController()
        editor.previewControllerDidDismiss(quickLook)
        XCTAssertTrue(sent.isEmpty, "QuickLook's close was said: \(sent)")

        let missing = missingCopy()
        let handed = expectation(description: "QuickLook's call")
        DispatchQueue.global().async {
            editor.previewController(quickLook, didSaveEditedCopyOf: editor.fileURL as NSURL, at: missing)
            handed.fulfill()
        }
        wait(for: [handed], timeout: 5)
        let deadline = Date().addingTimeInterval(5)
        while sent.isEmpty && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertEqual(saidWords, [failed], "a failure after QuickLook closed was not said once")
        XCTAssertEqual(sent.map { $0.onMain }, [true], "said off the main thread")
        XCTAssertEqual(plate.text, failed)
    }

    /// A second failure before the counter is back holds the words six seconds more; another page brings the counter
    /// back at once, on its one line of 24 points.
    func testTheCounterComesBackAfterTheLastFailureOrWithAnotherPage() throws {
        let preview = try self.preview([.image(UIImage(), fileName: "empty"), .image(photo(), fileName: "b")])
        let plate = try counter(of: preview)
        let chosen = plate.text
        preview.openMarkupEditor()
        preview.openMarkupEditor()
        XCTAssertEqual(saidWords, [failed, failed], "the second failure was not said")
        XCTAssertEqual(waiting.count, 2)
        waiting.removeFirst().block()
        XCTAssertEqual(plate.text, failed, "the counter came back six seconds after the first failure, not the last")
        waiting.removeFirst().block()
        XCTAssertEqual(plate.text, chosen)

        preview.openMarkupEditor()
        XCTAssertEqual(plate.text, failed)
        preview.collectionView(try strip(of: preview), didSelectItemAt: IndexPath(item: 1, section: 0))
        XCTAssertEqual(preview.currentIndex, 1)
        XCTAssertEqual(plate.text, chosen, "another page did not bring the counter back")
        XCTAssertEqual(plate.numberOfLines, 1, "the counter of another page takes more than one line")
        preview.view.layoutIfNeeded()
        XCTAssertEqual(plate.bounds.height, 24, accuracy: 0.5, "the plate of the counter is not 24 points high")
        waiting.removeFirst().block()
        XCTAssertEqual(plate.text, chosen)
    }

    /// The words show whole on the plate in each of the app's 37 languages, on an iPhone 375 points wide: the plate as
    /// high as the lines they take at its own font, not shrunk to fit, and clear of the buttons at its sides. The
    /// English words are Android's.
    func testTheWordsShowWholeOnThePlateInEachLanguage() throws {
        XCTAssertEqual(table("en")["media_send_edit_failed"], "Couldn't edit photo")
        let preview = try self.preview([.image(UIImage(), fileName: "empty")], width: 375)
        let plate = try counter(of: preview)
        preview.openMarkupEditor()
        XCTAssertEqual(plate.text, failed)
        var languages: [String] = []
        // The app's languages, each once: the bundle's own list (Bundle.main.localizations) names each of them twice.
        for language in AppLanguage.supportedCodes {
            guard let words = table(language)["media_send_edit_failed"] else {
                continue
            }
            languages.append(language)
            plate.text = words
            preview.view.layoutIfNeeded()
            let whole = CGRect(x: 0, y: 0, width: plate.bounds.width, height: .greatestFiniteMagnitude)
            let needed = plate.textRect(forBounds: whole, limitedToNumberOfLines: 0)
            XCTAssertGreaterThanOrEqual(plate.bounds.height + 0.5, needed.height,
                                        "\(language): the plate is lower than its words")
            // The label's own measure shrinks the words to fit one line as it may (adjustsFontSizeToFitWidth):
            // measured at its font, they keep their size.
            let font = try XCTUnwrap(plate.font)
            let lines = (words as NSString).boundingRect(
                with: CGSize(width: plate.bounds.width, height: .greatestFiniteMagnitude),
                options: [.usesLineFragmentOrigin], attributes: [.font: font], context: nil)
            XCTAssertGreaterThanOrEqual(plate.bounds.height + 0.5, lines.height,
                                        "\(language): the words are shrunk to fit the plate")
            XCTAssertLessThanOrEqual(plate.bounds.width, 375 - 224 + 0.5, "\(language): the plate reaches the buttons")
        }
        XCTAssertEqual(languages.count, 37, "\(languages)")
    }

    private var failed: String {
        return String(localized: "media_send_edit_failed")
    }

    private var saidWords: [String] {
        return sent.map { ($0.argument as? NSAttributedString)?.string ?? ($0.argument as? String) ?? "" }
    }

    /// The preview of `items`: an album of several, the plain preview of one; in a window of the test's own, or out of
    /// any window, where nothing comes over it (QuickLook).
    private func preview(_ items: [MediaSendPreviewItem], inWindow: Bool = true,
                         width: CGFloat = 393) throws -> MediaSendPreviewController {
        let album = items.count > 1
        let preview = MediaSendPreviewController(items: items,
                                                 maxItemCount: album ? ChatInputViewManager.mediaPerSendLimit : 1,
                                                 offersAlbum: album)
        preview.imageByteCount = { _ in 1_000 }
        let frame = CGRect(x: 0, y: 0, width: width, height: 852)
        if inWindow {
            let window = UIWindow(frame: frame)
            window.rootViewController = preview
            window.isHidden = false
            self.window = window
        }
        else {
            preview.loadViewIfNeeded()
        }
        preview.view.frame = frame
        preview.view.layoutIfNeeded()
        return preview
    }

    private func counter(of preview: MediaSendPreviewController) throws -> UILabel {
        return try XCTUnwrap(preview.view.subviews.compactMap { $0 as? UILabel }
            .first { $0.accessibilityIdentifier == "media.preview.counter" }, "no counter")
    }

    private func strip(of preview: MediaSendPreviewController) throws -> UICollectionView {
        return try XCTUnwrap(preview.view.subviews.compactMap { $0 as? UICollectionView }
            .first { $0.accessibilityIdentifier == "media.preview.strip" }, "no strip")
    }

    /// A copy QuickLook names that is not there to read.
    private func missingCopy() -> URL {
        return FileManager.default.temporaryDirectory.appendingPathComponent("edit-gone-\(UUID().uuidString).jpg")
    }

    /// The words of `language`'s table, read from it rather than through the app's language switch.
    private func table(_ language: String) -> [String: String] {
        guard let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                          forLocalization: language) else {
            return [:]
        }
        return NSDictionary(contentsOfFile: path) as? [String: String] ?? [:]
    }
}

/// What SpokenGate tells VoiceOver while a test of the preview listens (APP-13 i5): the words of each announcement and
/// whether they wait for what VoiceOver says; `stop` gives the gate back what it told before.
private final class AlbumGateEar {
    private(set) var said: [String] = []
    private(set) var queued: [Bool] = []
    private let before = SpokenGate.post

    init() {
        SpokenGate.post = { [weak self] notification, argument in
            guard notification == UIAccessibilityAnnouncementNotification else {
                return
            }
            if let words = argument as? NSAttributedString {
                self?.said.append(words.string)
                self?.queued.append(words.isEqual(to: TheirVideosAskedFor.queued(words.string)))
            }
            else {
                self?.said.append(argument as? String ?? "")
                self?.queued.append(false)
            }
        }
    }

    func stop() {
        SpokenGate.post = before
    }
}

// MARK: - The progress of an album

/// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the progress of the whole album over its grid: what of ours went, what
/// of theirs came, what of ours failed.
final class MediaAlbumProgressTests: XCTestCase {
    func testAnAlbumOfOursSaysHowManyWentAndHowMuch() {
        // 7 of 20 went whole; three go, at three quarters, three quarters and an eighth; ten wait: 8625 of 20000 bytes.
        let tiles = Array(repeating: tile(.done), count: 7) + [tile(.loading, 0.75), tile(.loading, 0.75), tile(.loading, 0.125)]
            + Array(repeating: tile(.waitingConnection), count: 10)
        let progress = MediaAlbumProgress.of(tiles, count: 20, incoming: false)
        XCTAssertEqual(progress, .sending(sent: 7, count: 20, percent: 43))
        XCTAssertEqual(progress?.text, "Sending: 7 of 20, 43%")
        XCTAssertEqual(progress?.fraction, 0.43)
    }

    /// 1996 bytes of 2000 are 99%: never 100% while an item still goes.
    func testTheShareThatWentIsRoundedDown() {
        XCTAssertEqual(MediaAlbumProgress.of([tile(.done), tile(.loading, 0.99609375)], count: 2, incoming: false),
                       .sending(sent: 1, count: 2, percent: 99))
    }

    func testItemsOfOursThatFailedAreSaidOnceNothingElseGoes() {
        let failed = [tile(.done), tile(.cancelled), tile(.done), tile(.cancelled)]
        let progress = MediaAlbumProgress.of(failed, count: 4, incoming: false)
        XCTAssertEqual(progress, .notSent(2))
        XCTAssertEqual(progress?.text, "Not sent: 2")
        XCTAssertNil(progress?.fraction, "a bar under what failed")
        // While another item goes the album still goes; a failed item went none of its bytes.
        XCTAssertEqual(MediaAlbumProgress.of(failed + [tile(.loading, 0.5)], count: 5, incoming: false),
                       .sending(sent: 2, count: 5, percent: 50))
        XCTAssertNil(MediaAlbumProgress.of([tile(.done), tile(.done)], count: 2, incoming: false), "a line under an album that went")
        XCTAssertEqual(MediaAlbumProgress.of([tile(.done), tile(.waitingConnection)], count: 2, incoming: false),
                       .sending(sent: 1, count: 2, percent: 50), "an item that waits for the connection still goes")
    }

    func testAnAlbumThatComesSaysHowManyAreHere() {
        // 7 here, 2 on their way, 3 wait for Accept, 8 not here yet.
        let tiles = Array(repeating: tile(.done, incoming: true), count: 7)
            + [tile(.loading, 0.5, incoming: true), tile(.waitingConnection, incoming: true)]
            + Array(repeating: tile(.waitingConfirmation, incoming: true), count: 3)
            + Array(repeating: MediaAlbumTileModel.empty, count: 8)
        let progress = MediaAlbumProgress.of(tiles, count: 20, incoming: true)
        XCTAssertEqual(progress, .receiving(here: 7, count: 20))
        XCTAssertEqual(progress?.text, "Received: 7 of 20")
        XCTAssertNil(progress?.fraction)
        XCTAssertEqual(MediaAlbumProgress.of([tile(.done, incoming: true), .empty], count: 2, incoming: true),
                       .receiving(here: 1, count: 2), "an item still to come")
        XCTAssertEqual(MediaAlbumProgress.of([tile(.done, incoming: true), tile(.waitingConnection, incoming: true)], count: 2,
                                             incoming: true),
                       .receiving(here: 1, count: 2), "an item that waits for the connection")
        // Nothing moves: every item came, waits for Accept or stopped, or the grid was drawn for the items here.
        XCTAssertNil(MediaAlbumProgress.of(Array(repeating: tile(.done, incoming: true), count: 3), count: 3, incoming: true))
        XCTAssertNil(MediaAlbumProgress.of([tile(.done, incoming: true), tile(.waitingConfirmation, incoming: true),
                                            tile(.cancelled, incoming: true)], count: 5, incoming: true))
    }

    /// The line stands at the grid's bottom start corner, no wider than three fifths of the grid (the time keeps the other
    /// bottom corner), as Android and the desktop draw it; it follows each cell's bar as it moves and goes once every item
    /// went.
    func testTheGridShowsTheProgressAndFollowsItsCells() throws {
        for rightToLeft in [false, true] {
            let grid = MediaAlbumGridView(frame: CGRect(x: 0, y: 0, width: 240, height: 240))
            grid.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
            let bar = MockedChatProgressProtocol()
            var going = tile(.loading, 0)
            going.progressObject = bar
            grid.configure([tile(.done), going, tile(.loading, 0), tile(.waitingConnection)], count: 4, incoming: false)
            grid.layoutIfNeeded()
            let label = try XCTUnwrap(progressLabel(in: grid), "no line over the grid")
            let pill = try XCTUnwrap(label.superview)
            XCTAssertFalse(pill.isHidden)
            XCTAssertEqual(label.text, "Sending: 1 of 4, 25%")
            bar.updateProgress?(0.5)
            XCTAssertEqual(label.text, "Sending: 1 of 4, 37%", "the line does not follow the bar of a cell")
            grid.layoutIfNeeded()
            XCTAssertEqual(pill.frame.maxY, grid.bounds.height - KQSpace.x6, accuracy: 0.5, "the line is not at the grid's bottom")
            XCTAssertLessThanOrEqual(pill.frame.width, grid.bounds.width * 3 / 5 + 0.5, "the line leaves the time no room")
            if rightToLeft {
                XCTAssertEqual(pill.frame.maxX, grid.bounds.width - KQSpace.x6, accuracy: 0.5)
            }
            else {
                XCTAssertEqual(pill.frame.minX, KQSpace.x6, accuracy: 0.5)
            }
            XCTAssertTrue(grid.subviews.last === pill, "a cell stands over the line")

            grid.configure(Array(repeating: tile(.done), count: 4), count: 4, incoming: false)
            XCTAssertTrue(pill.isHidden, "the line stays after every item went")
            grid.configure([tile(.done), tile(.loading, 0.5)])
            XCTAssertTrue(pill.isHidden, "a grid told no count has a line")
        }
    }

    /// On a narrow grid the line keeps inside it: its words shrink instead.
    func testTheLineStaysInsideANarrowGrid() throws {
        let grid = MediaAlbumGridView(frame: CGRect(x: 0, y: 0, width: 100, height: 100))
        grid.semanticContentAttribute = .forceLeftToRight
        grid.configure([tile(.done), tile(.loading, 0.5)], count: 2, incoming: false)
        grid.layoutIfNeeded()
        let pill = try XCTUnwrap(progressLabel(in: grid)?.superview, "no line over the grid")
        XCTAssertFalse(pill.isHidden)
        XCTAssertLessThanOrEqual(pill.frame.maxX, grid.bounds.width - KQSpace.x6)
        XCTAssertLessThanOrEqual(pill.frame.width, grid.bounds.width * 3 / 5 + 0.5)
    }

    /// Nothing of a cell is drawn under the line of the album: its ring, its mark and the length of its video hide while
    /// the line stands over them, not while it stands by, and show again once it goes. A cell of ours that failed under
    /// the line still sends its item again on a tap, says it was not sent and offers Send again to VoiceOver.
    func testNothingOfACellIsDrawnUnderTheLine() throws {
        var going = tile(.loading, 0.5)
        going.isVideo = true
        var sentAgain = 0
        var failed = tile(.cancelled)
        failed.isVideo = true
        failed.retryHandle = { sentAgain += 1 }
        for model in [going, failed] {
            let cell = MediaAlbumTileView(frame: CGRect(x: 0, y: 0, width: 120, height: 120))
            cell.configure(model)
            cell.setThumbnail(UIImage(), duration: "0:12")
            cell.layoutIfNeeded()
            let shown = cell.marks.filter { !$0.isHidden }
            XCTAssertEqual(shown.count, 2, "the marks of a cell \(model.state)")
            cell.lineFrame = CGRect(x: 0, y: 0, width: 120, height: 4)
            cell.layoutIfNeeded()
            XCTAssertEqual(cell.marks.filter { !$0.isHidden }, shown, "hidden by a line that stands by: \(model.state)")
            cell.lineFrame = cell.bounds
            cell.layoutIfNeeded()
            XCTAssertEqual(cell.marks.filter { !$0.isHidden }, [], "drawn under the line: \(model.state)")
            if model.state == .cancelled {
                cell.sendActions(for: .touchUpInside)
                XCTAssertEqual(sentAgain, 1, "a tap under the line does not send the item again")
                XCTAssertEqual(cell.accessibilityValue, String(localized: "air_file_failed_outgoing"))
                XCTAssertNotEqual(cell.accessibilityTraits & UIAccessibilityTraitButton, 0, "not read as a button")
                let action = try XCTUnwrap(cell.accessibilityCustomActions?.first, "VoiceOver is offered no Send again")
                XCTAssertEqual(action.name, String(localized: "air_file_retry_outgoing"))
                XCTAssertEqual(action.actionHandler?(action), true)
                XCTAssertEqual(sentAgain, 2, "Send again of VoiceOver does not send the item again")
            }
            else {
                XCTAssertEqual(cell.accessibilityCustomActions ?? [], [], "Send again for an item that goes")
            }
            cell.lineFrame = nil
            cell.layoutIfNeeded()
            XCTAssertEqual(cell.marks.filter { !$0.isHidden }, shown, "the marks stay hidden once the line went: \(model.state)")
        }
    }

    /// KHANDAQ (task 14, review of 03.12): the mark in the middle and the length of a video never overlap. The mark is
    /// the largest that clears the length, the same in cells of the same height; in a cell too small for both the
    /// length gives way and the mark keeps its size. The length stands at the top start corner, from the right in Arabic.
    func testTheMarkAndTheLengthOfAVideoNeverOverlap() throws {
        var sides: [CGFloat: CGFloat] = [:]
        for height: CGFloat in [36, 59, 60, 80, 94, 120, 160] {
            for width: CGFloat in [height, height * 1.5] {
                for rightToLeft in [false, true] {
                    var video = tile(.done)
                    video.isVideo = true
                    let cell = MediaAlbumTileView(frame: CGRect(x: 0, y: 0, width: width, height: height))
                    cell.semanticContentAttribute = rightToLeft ? .forceRightToLeft : .forceLeftToRight
                    cell.configure(video)
                    cell.setThumbnail(UIImage(), duration: "0:12")
                    cell.layoutIfNeeded()
                    let what = "\(Int(width))x\(Int(height))" + (rightToLeft ? " from the right" : "")
                    let mark = cell.marks[1]
                    let length = cell.marks[2]
                    XCTAssertFalse(mark.isHidden, "no play mark: \(what)")
                    if !length.isHidden {
                        XCTAssertFalse(mark.frame.intersects(length.frame), "the length over the play mark: \(what)")
                    }
                    XCTAssertEqual(length.frame.minY, KQSpace.x6, accuracy: 0.5, "the length not at the top: \(what)")
                    if rightToLeft {
                        XCTAssertEqual(length.frame.maxX, width - KQSpace.x6, accuracy: 0.5, "not at the start: \(what)")
                    }
                    else {
                        XCTAssertEqual(length.frame.minX, KQSpace.x6, accuracy: 0.5, "not at the start: \(what)")
                    }
                    XCTAssertEqual(mark.frame.midY, height / 2, accuracy: 0.5, "the mark is not in the middle: \(what)")
                    XCTAssertLessThanOrEqual(mark.frame.width, max(KQSize.badge, height - 2 * KQSpace.x8),
                                             "the mark runs to the edge of: \(what)")
                    XCTAssertEqual(mark.layer.cornerRadius, mark.frame.width / 2, accuracy: 0.5, "the mark is no circle: \(what)")
                    let glyph = try XCTUnwrap((mark as? UIImageView)?.image, "no symbol in the mark: \(what)")
                    XCTAssertLessThanOrEqual(glyph.size.height, mark.frame.height * 0.6, "the symbol fills the mark: \(what)")
                    if let side = sides[height] {
                        XCTAssertEqual(mark.frame.width, side, "two sizes of the mark at one height: \(what)")
                    }
                    sides[height] = mark.frame.width
                    if height >= 80 {
                        XCTAssertFalse(length.isHidden, "the length gave way in a cell of \(what)")
                    }
                }
            }
        }
        XCTAssertEqual(sides[160], KQSize.control, "a large cell has a small mark")
        XCTAssertLessThan(sides[80] ?? .infinity, KQSize.control, "no mark gave way to a length, so that was not checked")
        XCTAssertEqual(sides[59], KQSize.control, "a mark shrank for a length that gives way all the same")
    }

    /// KHANDAQ (task 14, review of 03.12): every cell of a row has one size of the mark in the middle, the largest all of
    /// them leave room for: Send again of a photo is as small as the play mark of a video next to it whose length it
    /// clears. A row where no length shows keeps the largest, and so does an album that waits for Accept.
    func testEveryCellOfARowHasOneSizeOfTheMark() throws {
        let grid = MediaAlbumGridView(frame: CGRect(x: 0, y: 0, width: 240, height: 240))
        grid.semanticContentAttribute = .forceLeftToRight
        var waiting = (0..<7).map { _ in tile(.waitingConfirmation, incoming: true) }
        for index in waiting.indices {
            waiting[index].startLoadingHandle = {}
        }
        grid.configure(waiting, count: 0, incoming: true)
        grid.layoutIfNeeded()
        for (index, cell) in grid.tiles.enumerated() {
            XCTAssertFalse(cell.marks[1].isHidden, "no arrow on cell \(index)")
            XCTAssertEqual(cell.marks[1].frame.width, KQSize.control, "the arrow of cell \(index) shrank")
        }

        let items = (0..<7).map { index -> MediaAlbumTileModel in
            var model = tile(index < 6 ? .cancelled : .done)
            model.retryHandle = {}
            model.isVideo = index >= 5
            return model
        }
        grid.configure(items, count: 0, incoming: false)
        grid.layoutIfNeeded()
        // The lengths come once the first frames are read, after the grid was laid out.
        for index in [5, 6] {
            grid.tiles[index].setThumbnail(UIImage(), duration: "0:12")
        }
        grid.layoutIfNeeded()
        let bottom = try XCTUnwrap(grid.tiles.map { $0.frame.minY }.max())
        var rows: [CGFloat: Set<CGFloat>] = [:]
        for (index, cell) in grid.tiles.enumerated() {
            let mark = cell.marks[1]
            let length = cell.marks[2]
            XCTAssertFalse(mark.isHidden, "no mark on cell \(index)")
            rows[cell.frame.minY, default: []].insert(mark.frame.width)
            if index >= 5 {
                XCTAssertFalse(length.isHidden, "the length of cell \(index) gave way")
                XCTAssertFalse(mark.frame.intersects(length.frame), "the length over the mark of cell \(index)")
            }
        }
        for (row, widths) in rows {
            XCTAssertEqual(widths.count, 1, "marks of \(widths.sorted()) in the row at \(row)")
            if row == bottom {
                XCTAssertLessThan(widths.first ?? .infinity, KQSize.control, "the row of the videos kept the largest mark")
            }
            else {
                XCTAssertEqual(widths, [KQSize.control], "the row at \(row), with no length, shrank its marks")
            }
        }
    }

    /// The line takes no tap: one on it reaches the cell under it, which sends its own item again, and no other.
    func testACellThatFailedUnderTheLineSendsItsItemAgainOnATap() throws {
        let grid = MediaAlbumGridView(frame: CGRect(x: 0, y: 0, width: 240, height: 240))
        grid.semanticContentAttribute = .forceLeftToRight
        var sentAgain: [Int] = []
        let tiles = (0..<20).map { index -> MediaAlbumTileModel in
            var model = tile(index >= 17 ? .cancelled : .done)
            model.retryHandle = { sentAgain.append(index) }
            return model
        }
        grid.configure(tiles, count: 20, incoming: false)
        // As tall as its cells: the line stands over the bottom row.
        grid.frame = CGRect(origin: .zero, size: grid.intrinsicContentSize)
        grid.layoutIfNeeded()
        let pill = try XCTUnwrap(progressLabel(in: grid)?.superview, "no line over the grid")
        XCTAssertFalse(pill.isHidden)
        let failed = grid.tiles[17]
        let both = pill.frame.intersection(failed.frame)
        XCTAssertFalse(both.isEmpty, "the line stands over no cell that failed")
        let touched = grid.hitTest(CGPoint(x: both.midX, y: both.midY), with: nil)
        XCTAssertTrue(touched === failed, "a tap on the line reaches \(String(describing: touched)), not the cell under it")
        failed.sendActions(for: .touchUpInside)
        XCTAssertEqual(sentAgain, [17])
    }

    /// KHANDAQ (task 14, DESIGN-media-albums.md 1.2): where the mark in the middle of a cell does not fit above a plate
    /// (here the time, as tall as at the largest text), it is hidden; the cell still says its state to VoiceOver, offers
    /// Send again, and does what it does on a tap. The cells the plate does not stand over keep their marks.
    func testACellWhoseMarkAPlateHidesStillSaysItsStateAndActsOnATap() throws {
        let grid = MediaAlbumGridView(frame: CGRect(x: 0, y: 0, width: 240, height: 240))
        grid.semanticContentAttribute = .forceLeftToRight
        var acted: [Int] = []
        let tiles = (0..<20).map { index -> MediaAlbumTileModel in
            var model = tile(index == 19 ? .cancelled : .done)
            model.isVideo = index >= 15
            model.openHandle = { acted.append(index) }
            model.retryHandle = { acted.append(index) }
            return model
        }
        // No line: the time is the one plate.
        grid.configure(tiles, count: 0, incoming: false)
        grid.frame = CGRect(origin: .zero, size: grid.intrinsicContentSize)
        grid.layoutIfNeeded()
        let covered = [grid.tiles[18], grid.tiles[19]]
        XCTAssertTrue(covered.allSatisfy { !$0.marks[1].isHidden }, "the marks of the bottom cells do not show at first")
        let bottom = covered[0].frame.union(covered[1].frame)
        grid.timeFrame = CGRect(x: bottom.minX, y: bottom.minY + KQSpace.x8, width: bottom.width, height: bottom.height - KQSpace.x8)
        grid.layoutIfNeeded()

        for tile in covered {
            XCTAssertTrue(tile.marks[1].isHidden, "the mark of \(tile.place) shows under the plate")
        }
        XCTAssertEqual(covered[0].accessibilityLabel,
                       String(localized: "media_label_video") + ", " + String(localized: "media_album_counter_format", 19, 20))
        XCTAssertEqual(covered[1].accessibilityValue, String(localized: "air_file_failed_outgoing"))
        XCTAssertEqual(covered[1].accessibilityCustomActions?.map { $0.name },
                       [AirFileEntryText.title(for: .retry, incoming: false)], "no Send again for VoiceOver")
        let sendAgain = try XCTUnwrap(covered[1].accessibilityCustomActions?.first)
        XCTAssertEqual(sendAgain.actionHandler?(sendAgain), true)
        XCTAssertEqual(acted, [19], "Send again of VoiceOver")
        acted.removeAll()
        covered[0].sendActions(for: .touchUpInside)
        covered[1].sendActions(for: .touchUpInside)
        XCTAssertEqual(acted, [18, 19], "a tap on the cells under the plate")
        let others = grid.tiles[15..<18].filter { !$0.frame.intersects(bottom) }
        XCTAssertFalse(others.isEmpty, "every video stands under the plate")
        for tile in others {
            XCTAssertFalse(tile.marks[1].isHidden, "the mark of \(tile.place), no plate over it, is hidden")
            XCTAssertEqual(tile.marks[1].frame.midY, tile.bounds.midY, accuracy: 0.5, "the mark of \(tile.place) moved")
        }
    }

    private func tile(_ state: ChatGenericFileCellModel.State, _ progress: Float = 0, incoming: Bool = false) -> MediaAlbumTileModel {
        var tile = MediaAlbumTileModel()
        tile.messageId = UUID().uuidString
        tile.state = state
        tile.incoming = incoming
        tile.progress = progress
        tile.bytes = 1_000
        return tile
    }

    private func progressLabel(in view: UIView) -> UILabel? {
        if let label = view as? UILabel, label.accessibilityIdentifier == "media.album.progress" {
            return label
        }
        return view.subviews.lazy.compactMap { self.progressLabel(in: $0) }.first
    }
}

// MARK: - The room of a caption in the fields of a BEGIN

/// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): where the caption of a send to a group goes in the fields of
/// the first BEGIN of its last file (MediaSendPreviewController.captionRoom), a caption with no room in them holds Send
/// as a caption too long for an album does: the line over the caption says so, once to VoiceOver as it comes, and the
/// field reads it as its hint; over one item too, in the bar over the caption without the "Group" switch, and with
/// Group off. The group's preview weighs a caption where rule 7 decides for a file sent to the group now, its words
/// alone in the rows a send writes them in, the block of its topic opening each, in the fields of a tail of v1 for
/// every photo and video: the block of the members it mentions is not weighed, as the send leaves it out where it
/// would take their room (CaptionBlockAtSendTests). With the switch off, and where rule 7 decides for no such file, it
/// weighs nothing, and the preview is as before (ChatGroupInputViewManager.mediaPreview(items:)).
final class CaptionRoomPreviewTests: XCTestCase {
    /// A topic of the group, whose block opens each row of a caption sent into it.
    private static let topic = "5e36ec6f20716a9c"

    private var kept: [AnyObject] = []
    /// Let go before `kept`: an input manager says "not typing" through its submanagers as it goes.
    private var screens: [AnyObject] = []
    private var directories: [URL] = []

    override func tearDown() {
        screens.removeAll()
        kept.removeAll()
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories.removeAll()
        super.tearDown()
    }

    /// Over one photo a caption with no room holds Send, and the bar over the caption says why, without the "Group"
    /// switch; the field reads the words as its hint. The room is asked of the caption trimmed, and an empty one takes
    /// none. Once the caption has room the bar goes.
    func testOverOneItemACaptionWithNoRoomHoldsSendAndTheBarSaysWhy() throws {
        var asked: [String] = []
        let preview = make(["IMG_1.jpg"]) { caption in
            asked.append(caption)
            return caption.count <= 5
        }
        let field = try XCTUnwrap(textView(in: preview.view))
        let send = try XCTUnwrap(button("media.preview.send", in: preview.view))
        let summary = try XCTUnwrap(label("media.preview.summary", in: preview.view))
        let bar = try XCTUnwrap(summary.superview)
        let words = String(localized: "media_album_caption_too_long")

        field.text = "  Sea \n"
        preview.textViewDidChange(field)
        XCTAssertEqual(asked.last, "Sea", "the room was not asked of the caption trimmed")
        XCTAssertTrue(send.isEnabled)
        XCTAssertTrue(bar.isHidden, "the bar shows over one item whose caption has room")

        field.text = "Seaside"
        preview.textViewDidChange(field)
        XCTAssertFalse(preview.captionFits)
        XCTAssertFalse(send.isEnabled, "a caption with no room can be sent")
        XCTAssertEqual(send.alpha, 0.4, accuracy: 0.001)
        XCTAssertEqual(preview.albumSummary, words)
        XCTAssertEqual(summary.text, words)
        XCTAssertFalse(bar.isHidden, "the bar does not say why Send is held")
        preview.view.layoutIfNeeded()
        XCTAssertEqual(bar.frame.height, 32, accuracy: 0.5)
        XCTAssertTrue(preview.groupSwitch.isHidden, "the Group switch shows over one item")
        XCTAssertEqual(field.accessibilityHint, words)

        let weighed = asked.count
        field.text = " \n "
        preview.textViewDidChange(field)
        XCTAssertEqual(asked.count, weighed, "an empty caption was weighed")
        XCTAssertTrue(send.isEnabled)
        XCTAssertTrue(bar.isHidden, "the bar stays once the caption has room")
        XCTAssertNil(field.accessibilityHint)
    }

    /// The line that says a caption has no room is said once as it comes, after what VoiceOver says, not again at the
    /// keys that leave it; a caption with room again, then none again, is said again.
    func testACaptionWithNoRoomIsSaidOnceAsItsLineComes() throws {
        let ear = AlbumGateEar()
        defer { ear.stop() }
        let preview = make(["IMG_1.jpg"]) { $0.count <= 5 }
        let field = try XCTUnwrap(textView(in: preview.view))
        let words = String(localized: "media_album_caption_too_long")
        field.text = "Sea"
        preview.textViewDidChange(field)
        XCTAssertTrue(ear.said.isEmpty, "a caption with room was said: \(ear.said)")

        field.text = "Seaside"
        preview.textViewDidChange(field)
        XCTAssertEqual(ear.said, [words], "the line that came was not said, or not once")
        XCTAssertEqual(ear.queued, [true], "the words did not wait for what VoiceOver says")
        field.text = "Seasides"
        preview.textViewDidChange(field)
        XCTAssertEqual(ear.said.count, 1, "the keys that left the line as it was said it again")

        field.text = "Sea"
        preview.textViewDidChange(field)
        field.text = "Seaside"
        preview.textViewDidChange(field)
        XCTAssertEqual(ear.said, [words, words], "the line that came again was not said")
    }

    /// Three photos whose caption has no room: Send is held while they go as an album, the caption fitting the one
    /// message of an album, and with Group off too, the caption then going under the last of them.
    func testAnAlbumAndItsItemsOneByOneAreHeldByTheRoomToo() throws {
        let preview = make(["a.jpg", "b.jpg", "c.jpg"]) { _ in false }
        let field = try XCTUnwrap(textView(in: preview.view))
        let send = try XCTUnwrap(button("media.preview.send", in: preview.view))
        let words = String(localized: "media_album_caption_too_long")
        field.text = "Trip to Alanya"
        preview.textViewDidChange(field)
        XCTAssertTrue(preview.sendsAsAlbum)
        XCTAssertFalse(send.isEnabled, "an album whose caption has no room can be sent")
        XCTAssertEqual(preview.albumSummary, words)

        preview.groupSwitch.isOn = false
        preview.refreshAlbumControls()
        XCTAssertFalse(preview.sendsAsAlbum)
        XCTAssertFalse(send.isEnabled, "the items one by one can be sent with a caption with no room")
        XCTAssertEqual(preview.albumSummary, words)
        XCTAssertFalse(preview.groupSwitch.isHidden)
    }

    /// With no room to weigh, as in a chat with a person, with the switch off and where rule 7 decides for no file sent
    /// now, a long caption over one item goes as before: Send on, no bar, no hint, nothing said.
    func testWithNoRoomToWeighTheCaptionGoesAsBefore() throws {
        let ear = AlbumGateEar()
        defer { ear.stop() }
        let preview = make(["IMG_1.jpg"], room: nil)
        let field = try XCTUnwrap(textView(in: preview.view))
        let send = try XCTUnwrap(button("media.preview.send", in: preview.view))
        let summary = try XCTUnwrap(label("media.preview.summary", in: preview.view))
        field.text = String(repeating: "a", count: 12_267)
        preview.textViewDidChange(field)
        XCTAssertTrue(preview.captionFits)
        XCTAssertTrue(send.isEnabled)
        XCTAssertNil(preview.albumSummary)
        XCTAssertTrue(try XCTUnwrap(summary.superview).isHidden, "the bar shows over one item")
        XCTAssertNil(field.accessibilityHint)
        XCTAssertTrue(ear.said.isEmpty, "something was said: \(ear.said)")
    }

    /// The group's preview weighs a caption where rule 7 decides for a file sent to the group now, asked once as it
    /// opens: its words alone in the rows a send writes them in, within the 12,288 bytes of the fields of a tail of v1,
    /// the block of its topic counted in them and not the block of the members it mentions, for a video over 200 MiB
    /// too. With the switch off, and where rule 7 decides for no such file, it weighs nothing.
    func testTheGroupsPreviewWeighsTheWordsOfACaptionInTheFieldsOfATailOfV1() throws {
        let (screen, groups) = try groupScreen()
        let photos: [MediaSendPreviewItem] = [.image(photo(), fileName: "IMG_1.jpg")]
        groups.ownFileSentNowUnderRule7 = { _ in true }
        XCTAssertNil(screen.mediaPreview(items: photos).captionRoom, "with the switch off")
        groups.groupCaptionFieldsSend = true
        groups.ownFileSentNowUnderRule7 = nil
        XCTAssertNil(screen.mediaPreview(items: photos).captionRoom, "where rule 7 decides for no file sent now")

        var asked = 0
        groups.ownFileSentNowUnderRule7 = { _ in
            asked += 1
            return true
        }
        let room = try XCTUnwrap(screen.mediaPreview(items: photos).captionRoom, "where rule 7 decides")
        XCTAssertEqual(asked, 1, "rule 7 was not asked once as the preview opened")
        XCTAssertTrue(room(String(repeating: "a", count: 12_266)), "all the fields of a tail of v1")
        XCTAssertFalse(room(String(repeating: "a", count: 12_267)), "one byte more")
        XCTAssertEqual(asked, 1, "rule 7 was asked again as the caption was weighed")

        let topic = Self.topic
        XCTAssertEqual(ForumTopicWriting.block(of: topic).utf8.count, 24)
        screen.outgoingTopic = { topic }
        XCTAssertTrue(room(String(repeating: "a", count: 12_050)), "nine rows in a topic")
        XCTAssertFalse(room(String(repeating: "a", count: 12_051)), "one byte more in a topic")
        screen.outgoingTopic = nil

        let sailor = GroupMentionHelper.MentionEntry(pubkey: String(repeating: "A1", count: 32), handle: "sailor")
        let head = GroupMentionHelper.block(for: [sailor])
        screen.captionTextComposer = { head + $0 }
        XCTAssertTrue(room(String(repeating: "a", count: 12_266)), "the block of the members weighed")
        XCTAssertFalse(room(String(repeating: "a", count: 12_267)), "one byte more with a block of the members")
        screen.outgoingTopic = { topic }
        XCTAssertTrue(room(String(repeating: "a", count: 12_050)), "the block of the members weighed in a topic")
        XCTAssertFalse(room(String(repeating: "a", count: 12_051)), "one byte more in a topic with a block")
        screen.outgoingTopic = nil
        screen.captionTextComposer = nil

        let video: [MediaSendPreviewItem] = [.video(try bigVideo(), fileName: "VID_1.mov")]
        let roomOfVideo = try XCTUnwrap(screen.mediaPreview(items: video).captionRoom, "no room weighed for a video")
        XCTAssertFalse(roomOfVideo(String(repeating: "a", count: 12_267)), "a video over 200 MiB weighed as of v2")
    }

    /// With the switch off the group's preview is as before where rule 7 would decide, in a topic, with a block of the
    /// members: a caption no tail holds leaves Send on over one photo and over three sent one by one, no bar over one
    /// item, no hint, the line over the caption the one it had with no caption, and nothing said.
    func testWithTheSwitchOffTheGroupsPreviewIsAsBefore() throws {
        let ear = AlbumGateEar()
        defer { ear.stop() }
        let (screen, groups) = try groupScreen()
        groups.ownFileSentNowUnderRule7 = { _ in true }
        let topic = Self.topic
        screen.outgoingTopic = { topic }
        let sailor = GroupMentionHelper.MentionEntry(pubkey: String(repeating: "A1", count: 32), handle: "sailor")
        let head = GroupMentionHelper.block(for: [sailor])
        screen.captionTextComposer = { head + $0 }
        for names in [["IMG_1.jpg"], ["a.jpg", "b.jpg", "c.jpg"]] {
            let preview = screen.mediaPreview(items: names.map { .image(photo(), fileName: $0) })
            preview.loadViewIfNeeded()
            preview.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
            preview.view.layoutIfNeeded()
            if names.count > 1 {
                preview.groupSwitch.isOn = false
                preview.refreshAlbumControls()
            }
            XCTAssertNil(preview.captionRoom, "a room weighed with the switch off over \(names.count)")
            let field = try XCTUnwrap(textView(in: preview.view))
            let send = try XCTUnwrap(button("media.preview.send", in: preview.view))
            let summary = try XCTUnwrap(label("media.preview.summary", in: preview.view))
            let bar = try XCTUnwrap(summary.superview)
            let before = preview.albumSummary
            let barBefore = bar.isHidden
            field.text = String(repeating: "a", count: 12_267)
            preview.textViewDidChange(field)
            XCTAssertTrue(preview.captionFits, "over \(names.count)")
            XCTAssertTrue(send.isEnabled, "over \(names.count)")
            XCTAssertEqual(preview.albumSummary, before, "the line over the caption changed over \(names.count)")
            XCTAssertEqual(bar.isHidden, barBefore, "the bar changed over \(names.count)")
            XCTAssertNil(field.accessibilityHint, "over \(names.count)")
        }
        XCTAssertTrue(ear.said.isEmpty, "something was said: \(ear.said)")
    }

    // MARK: - Helpers

    /// The preview of `names`, photos, as the group's offers them, the room of its caption weighed by `room`.
    private func make(_ names: [String], room: ((String) -> Bool)?) -> MediaSendPreviewController {
        let preview = MediaSendPreviewController(items: names.map { .image(photo(), fileName: $0) }, maxItemCount: 10,
                                                 offersAlbum: true)
        preview.imageByteCount = { _ in 1_000 }
        preview.captionRoom = room
        preview.loadViewIfNeeded()
        preview.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        preview.view.layoutIfNeeded()
        return preview
    }

    /// The input of a group's screen over a group of a profile of the test's own, its submanagers mocks.
    private func groupScreen() throws -> (ChatGroupInputViewManager, OCTSubmanagerGroupsMock) {
        let groups = OCTSubmanagerGroupsMock()
        let screen = try captionGroupScreen(over: groups, kept: &kept, screens: &screens, directories: &directories)
        return (screen, groups)
    }

    /// A video of 300 MiB in a folder of the test's own, as a file system keeps one whose bytes were never written.
    private func bigVideo() throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("caption-room-video-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let url = directory.appendingPathComponent("VID_1.mov")
        XCTAssertTrue(FileManager.default.createFile(atPath: url.path, contents: nil))
        let handle = try FileHandle(forWritingTo: url)
        try handle.truncate(atOffset: 300 * 1_024 * 1_024)
        try handle.close()
        return url
    }

    private func textView(in view: UIView) -> UITextView? {
        if let field = view as? UITextView {
            return field
        }
        return view.subviews.lazy.compactMap { self.textView(in: $0) }.first
    }

    private func label(_ identifier: String, in view: UIView) -> UILabel? {
        if let label = view as? UILabel, label.accessibilityIdentifier == identifier {
            return label
        }
        return view.subviews.lazy.compactMap { self.label(identifier, in: $0) }.first
    }

    private func button(_ identifier: String, in view: UIView) -> UIButton? {
        if let button = view as? UIButton, button.accessibilityIdentifier == identifier {
            return button
        }
        return view.subviews.lazy.compactMap { self.button(identifier, in: $0) }.first
    }
}

// MARK: - The block of the members in the caption of a send

/// KHANDAQ (GRP-38, docs/PARITY.md; GRP-37, docs/LARGE-FILES.md 11.4, Too long): the caption of a send of files to a
/// group goes with the block of the members it mentions (captionTextComposer), but with groupCaptionFieldsSend on as
/// its words alone, the handles naming the members as words, where the block would take from the fields of a BEGIN of
/// v1 or of v2 the room its words have there, as Android's MediaSendPreviewHelper.groupCaptionAtSend gives it: in the
/// rows it is held in, goes under rule 7 in and keeps the room of its send for (captionParts), sent after its file
/// (sendCaptionMessage) and as a text once no file of its send went (sendCaptionAsText). A caption the group's preview
/// let through so has room in the fields of either version (CaptionRoomPreviewTests). With the switch off it goes as
/// before, byte for byte.
final class CaptionBlockAtSendTests: XCTestCase {
    /// A topic of the group, whose block opens each row of a caption sent into it.
    private static let topic = "5e36ec6f20716a9c"
    /// The block of one member a caption mentions, before its words.
    private static let head = GroupMentionHelper.block(for: [
        GroupMentionHelper.MentionEntry(pubkey: String(repeating: "A1", count: 32), handle: "sailor"),
    ])

    private var kept: [AnyObject] = []
    /// Let go before `kept`: an input manager says "not typing" through its submanagers as it goes.
    private var screens: [AnyObject] = []
    private var directories: [URL] = []

    override func tearDown() {
        screens.removeAll()
        kept.removeAll()
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories.removeAll()
        super.tearDown()
    }

    /// Words that all the fields of a tail of v1 hold, in General and in a topic, go alone where the block would leave
    /// them no room there: in the rows of the caption, sent after the file and as a text.
    func testWhereTheBlockTakesTheRoomItsWordsHaveInV1TheCaptionGoesAsItsWords() throws {
        let (screen, groups) = try sendScreen(switchOn: true)
        for (topic, count) in [(nil, 12_266), (Self.topic, 12_050)] as [(String?, Int)] {
            let words = Self.letters(count)
            XCTAssertEqual(screen.captionParts(words, topic: topic), Self.rows(words, of: words, in: topic),
                           "the rows of \(count) letters in \(topic ?? "General") kept the block")
        }
        let words = Self.letters(12_266)
        let rows = Self.rows(words, of: words, in: nil)
        screen.sendCaptionMessage(words)
        runMainLoop(seconds: 10) { groups.sentTexts.count >= rows.count }
        XCTAssertEqual(groups.sentTexts, rows, "the caption sent after its file kept the block")
        screen.sendCaptionAsText(words, topic: nil)
        XCTAssertEqual(groups.texts.last.map { $0.joined().joined() }, words,
                       "the caption sent as a text kept the block")
    }

    /// Words of fourteen whole messages, which only the fields of a BEGIN of v2 hold, go alone where the block would
    /// make them fifteen.
    func testWhereTheBlockTakesTheRoomItsWordsHaveInV2TheCaptionGoesAsItsWords() throws {
        let (screen, groups) = try sendScreen(switchOn: true)
        let words = Self.letters(14 * 1_372)
        let rows = Self.rows(words, of: words, in: nil)
        XCTAssertEqual(rows.count, 14)
        XCTAssertEqual(Self.rows(Self.head + words, of: words, in: nil).count, 15)
        XCTAssertEqual(screen.captionParts(words, topic: nil), rows, "the rows kept the block")
        screen.sendCaptionMessage(words)
        runMainLoop(seconds: 10) { groups.sentTexts.count >= rows.count }
        XCTAssertEqual(groups.sentTexts, rows, "the caption sent after its file kept the block")
        screen.sendCaptionAsText(words, topic: nil)
        XCTAssertEqual(groups.texts.last.map { $0.joined().joined() }, words,
                       "the caption sent as a text kept the block")
    }

    /// The block stays where its words keep their room with it, in General and in a topic, and where the words alone
    /// have no room in the fields of either version; a caption that mentions nobody goes as it is.
    func testWhereTheBlockLeavesTheWordsTheirRoomOrTheyHaveNoneItStays() throws {
        let (screen, groups) = try sendScreen(switchOn: true)
        let head = Self.head.utf8.count
        let captions: [(String?, Int)] = [(nil, 12_266 - head), (Self.topic, 12_050 - head), (nil, 15 * 1_372)]
        for (topic, count) in captions {
            let words = Self.letters(count)
            XCTAssertEqual(screen.captionParts(words, topic: topic), Self.rows(Self.head + words, of: words, in: topic),
                           "the rows of \(count) letters in \(topic ?? "General") lost the block")
        }
        let words = Self.letters(12_266 - head)
        let rows = Self.rows(Self.head + words, of: words, in: nil)
        screen.sendCaptionMessage(words)
        runMainLoop(seconds: 10) { groups.sentTexts.count >= rows.count }
        XCTAssertEqual(groups.sentTexts, rows, "the caption sent after its file lost the block")
        screen.sendCaptionAsText(words, topic: nil)
        XCTAssertEqual(groups.texts.last.map { $0.joined().joined() }, Self.head + words)

        screen.captionTextComposer = { $0 }
        let long = Self.letters(12_267)
        XCTAssertEqual(screen.captionParts(long, topic: nil), Self.rows(long, of: long, in: nil))
    }

    /// With the switch off the caption of a send goes as before, byte for byte, its block with it, where the block
    /// would take the room of its words in v1 or in v2: in the rows of the caption, sent after the file and as a text.
    func testWithTheSwitchOffTheCaptionOfASendIsAsBefore() throws {
        let (screen, groups) = try sendScreen(switchOn: false)
        for (topic, count) in [(nil, 12_266), (Self.topic, 12_050), (nil, 14 * 1_372)] as [(String?, Int)] {
            let words = Self.letters(count)
            XCTAssertEqual(screen.captionParts(words, topic: topic), Self.rows(Self.head + words, of: words, in: topic),
                           "the rows of \(count) letters in \(topic ?? "General")")
        }
        var sent: [String] = []
        for count in [12_266, 14 * 1_372] {
            let words = Self.letters(count)
            sent += Self.rows(Self.head + words, of: words, in: nil)
            screen.sendCaptionMessage(words)
            runMainLoop(seconds: 10) { groups.sentTexts.count >= sent.count }
            XCTAssertEqual(groups.sentTexts, sent, "the caption of \(count) letters sent after its file")
            screen.sendCaptionAsText(words, topic: nil)
            XCTAssertEqual(groups.texts.last.map { $0.joined().joined() }, Self.head + words,
                           "the caption of \(count) letters sent as a text")
        }
    }

    // MARK: - Helpers

    /// The input of a group's screen that records what it sends, a member mentioned in each caption, the switch as
    /// `switchOn`.
    private func sendScreen(switchOn: Bool) throws -> (ChatGroupInputViewManager, CaptionSendRecorder) {
        let groups = CaptionSendRecorder()
        groups.groupCaptionFieldsSend = switchOn
        let screen = try captionGroupScreen(over: groups, kept: &kept, screens: &screens, directories: &directories)
        screen.captionTextComposer = { Self.head + $0 }
        return (screen, groups)
    }

    /// The rows a caption of `words`, as `outgoing`, was written in before: its parts in the room of a message of the
    /// group, the block of `topic` opening each.
    private static func rows(_ outgoing: String, of words: String, in topic: String?) -> [String] {
        let parts = AirComposeLimit.parts(ofComposed: outgoing, body: words,
                                          maxBytes: AirGroupComposeLimit.room(inTopic: topic))
        return ForumTopicWriting.open(parts, in: topic)
    }

    private static func letters(_ count: Int) -> String {
        return String(repeating: "a", count: count)
    }

    private func runMainLoop(seconds: TimeInterval, until condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !condition() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
    }
}

/// The groups submanager of a test that records each text handed to it, one message at a time or whole.
private final class CaptionSendRecorder: OCTSubmanagerGroupsMock {
    private(set) var sentTexts: [String] = []
    private(set) var texts: [[[String]]] = []

    override func sendMessage(to chat: OCTChat!, text: String!, type: OCTToxMessageType,
                              successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        sentTexts.append(text ?? "")
        successBlock?(nil)
    }

    override func sendText(to chat: OCTChat, messages: [[String]], writtenMs: Int64,
                           successBlock: (([OCTMessageAbstract]) -> Void)?, failureBlock: ((UInt, Error?) -> Void)?) {
        texts.append(messages)
        successBlock?([])
    }
}

/// The input of a group's screen over a group of a profile of the test's own, its submanagers mocks, `groups` among
/// them: `kept` takes what it holds weakly, `screens` the screen, which goes before them, `directories` the profile's.
private func captionGroupScreen(over groups: OCTSubmanagerGroupsMock, kept: inout [AnyObject],
                                screens: inout [AnyObject],
                                directories: inout [URL]) throws -> ChatGroupInputViewManager {
    let directory = FileManager.default.temporaryDirectory
        .appendingPathComponent("caption-room-\(UUID().uuidString)", isDirectory: true)
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
    directories.append(directory)
    let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
    let file = directory.appendingPathComponent("profile.realm")
    let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
    let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
    chat.isGroup = true
    chat.groupNumber = 12
    chat.groupName = "Book club"
    realmManager.add(chat)
    kept.append(realmManager)
    let input = ChatInputView(theme: try defaultTheme())
    let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
    let presenter = UIViewController()
    let screen = ChatGroupInputViewManager(inputView: input,
                                           chat: chat,
                                           submanagerGroups: groups,
                                           submanagerObjects: objects,
                                           presentingViewController: presenter)
    kept += [input, groups, objects, presenter]
    screens.append(screen)
    return screen
}
