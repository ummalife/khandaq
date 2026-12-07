// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import XCTest
@testable import Antidote

/// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a conversation with circles of theirs and ours, as a person
/// sees it, and the line of the chat list, in English and Arabic, light and dark. The circles are made by the test (a
/// square of shapes and colours, never a person) and carry the tag of a circle as their file id. With
/// TEST_RUNNER_VIDEO_MESSAGE_SHOTS naming a folder, the pictures are written there for the eyes; in any case the
/// conversation holds its rows and the list names the last message.
///
/// The class reads only what the app had before circles (a conversation, the list's line), so the same pictures can be
/// taken of the app before them.
final class VideoMessageShotsTests: XCTestCase {
    private var directories: [URL] = []
    private var languageBefore: Any?

    override func setUp() {
        super.setUp()
        languageBefore = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
    }

    override func tearDown() {
        Bundle.setLanguageBundle(nil)
        UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        UIView.appearance().semanticContentAttribute = .unspecified
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        super.tearDown()
    }

    func testAConversationWithCircles() throws {
        let shots = ProcessInfo.processInfo.environment["VIDEO_MESSAGE_SHOTS"].map { URL(fileURLWithPath: $0) }
        for language in ["en", "ar"] {
            for dark in [false, true] {
                try drawConversation(language: language, dark: dark, shots: shots)
            }
        }
    }

    func testTheLineOfTheChatList() throws {
        let shots = ProcessInfo.processInfo.environment["VIDEO_MESSAGE_SHOTS"].map { URL(fileURLWithPath: $0) }
        for language in ["en", "ar"] {
            use(language)
            let world = try makeWorld()
            let ours = try XCTUnwrap(world.ourCircle)
            world.realm.beginWriteTransaction()
            world.chat.lastMessage = ours
            try world.realm.commitWriteTransaction()
            let line = ChatListContent.preview(in: world.chat, friend: nil).text
            XCTAssertFalse(line.isEmpty, language)
            for dark in [false, true] {
                let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
                cell.show(density: .regular)
                cell.configure(with: AirEntry(id: "p1", kind: .direct, title: "Amina", reach: .direct, preview: line,
                                              previewStyle: .message, lastDelivery: .seen, timeText: "10:04", activity: 1,
                                              transitCount: 0, unreadCount: 0, isFavorite: false, avatarData: nil,
                                              tone: 2),
                               photo: nil)
                let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 88))
                window.overrideUserInterfaceStyle = dark ? .dark : .light
                let ground = UIView(frame: window.bounds)
                ground.backgroundColor = KQColor.bg
                if language == "ar" {
                    cell.forceRightToLeft()
                }
                cell.frame = CGRect(x: 0, y: 10, width: 390, height: 68)
                ground.addSubview(cell)
                window.addSubview(ground)
                window.isHidden = false
                cell.layoutIfNeeded()
                if let folder = shots {
                    try write(window, to: folder.appendingPathComponent("list-\(language)-\(dark ? "dark" : "light").png"))
                }
                window.isHidden = true
            }
            world.held.removeAll()
        }
    }

    // MARK: - The conversation

    private func drawConversation(language: String, dark: Bool, shots: URL?) throws {
        use(language)
        weak var gone: ChatPrivateController?
        var held: [AnyObject] = []
        try autoreleasepool {
            let world = try makeWorld()
            held = world.held
            let user = OCTSubmanagerUserMock()
            let chats = OCTSubmanagerChatsMock(realm: world.realm)
            let objects = OCTSubmanagerObjectsMock(realm: world.realm)
            let files = OCTSubmanagerFilesMock()
            let delegate = QuietCircleConversation()
            held += [chats, objects, files, user, delegate]
            let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: world.chat, submanagerChats: chats,
                                               submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                               delegate: delegate)
            gone = screen
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
            window.overrideUserInterfaceStyle = dark ? .dark : .light
            window.rootViewController = UINavigationController(rootViewController: screen)
            window.isHidden = false
            defer {
                window.rootViewController = nil
                window.isHidden = true
            }
            window.layoutIfNeeded()
            // The pictures of the circles that are here load off the main queue.
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 1.5))
            window.layoutIfNeeded()
            let table = try XCTUnwrap(firstView(UITableView.self, in: screen.view), "no log")
            XCTAssertEqual(table.numberOfRows(inSection: 0), world.rows, "\(language)")
            if let folder = shots {
                try write(window, to: folder.appendingPathComponent("conversation-\(language)-\(dark ? "dark" : "light").png"))
            }
        }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        XCTAssertNil(gone, "\(language): the conversation outlived its test")
        held.removeAll()
    }

    private final class World {
        let realm: RLMRealm
        let chat: OCTChat
        var held: [AnyObject]
        let rows: Int
        let ourCircle: OCTMessageAbstract?

        init(realm: RLMRealm, chat: OCTChat, held: [AnyObject], rows: Int, ourCircle: OCTMessageAbstract?) {
            self.realm = realm
            self.chat = chat
            self.held = held
            self.rows = rows
            self.ourCircle = ourCircle
        }
    }

    /// Amina's conversation: a text, a circle of hers that is not here yet, one that is here and not played, one of ours,
    /// and our reply that quotes her circle.
    private func makeWorld() throws -> World {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("circles-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let theirClip = directory.appendingPathComponent("circle_5a0c3e11.mp4")
        let ourClip = directory.appendingPathComponent("circle_77aa01b2.mp4")
        try ShotCircleClip.write(to: theirClip, hue: 0.52)
        try ShotCircleClip.write(to: ourClip, hue: 0.08)

        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "2B6B", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        let start: TimeInterval = 1_800_000_000

        func message(_ index: Int, ours: Bool) throws -> OCTMessageAbstract {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = ours ? nil : friend.uniqueIdentifier
            message.dateInterval = start + 60 * TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            return message
        }
        func text(_ index: Int, _ words: String, ours: Bool) throws -> OCTMessageAbstract {
            let row = try message(index, ours: ours)
            let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            messageText.text = words
            messageText.isDelivered = ours
            row.messageText = messageText
            return row
        }
        func circle(_ index: Int, ours: Bool, here: URL?, seconds: Int, size: Int64) throws -> OCTMessageAbstract {
            let row = try message(index, ours: ours)
            let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
            file.fileName = here?.lastPathComponent ?? "circle_1a2b3c4d.mp4"
            file.fileSize = size
            file.fileType = here == nil ? .waitingConfirmation : .ready
            file.fileIdHex = ShotCircleClip.tagHex(durationMs: seconds * 1_000 + 300)
            file.isDelivered = ours
            if let here = here {
                file.internalSetFilePath(here.path)
            }
            row.messageFile = file
            return row
        }

        realm.beginWriteTransaction()
        let rows = [
            try text(0, "As-salamu alaykum! A quick hello from the market", ours: false),
            try circle(1, ours: false, here: nil, seconds: 12, size: 1_600_000),
            try circle(2, ours: false, here: theirClip, seconds: 2, size: Int64(ShotCircleClip.size(of: theirClip))),
            try circle(3, ours: true, here: ourClip, seconds: 2, size: Int64(ShotCircleClip.size(of: ourClip))),
        ]
        rows.forEach { realm.add($0) }
        try realm.commitWriteTransaction()

        // Our reply quotes her circle that is here, as a reply made on this build quotes it.
        let quoted = rows[2]
        var meta = MessageReplyHelper.ReplyMeta()
        meta.localMessageId = MessageReplyHelper.stableLocalId(quoted.uniqueIdentifier)
        meta.sortTimestampMs = Int64(quoted.dateInterval * 1000)
        meta.senderName = "Amina"
        meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(friend.publicKey)
        meta.previewText = MessageReplyHelper.previewText(for: quoted) ?? ""
        realm.beginWriteTransaction()
        let reply = try text(4, MessageReplyHelper.encode(meta, bodyText: "Wa alaykum as-salam, see you soon"), ours: true)
        realm.add(reply)
        chat.lastReadDateInterval = start + 60 * 5
        try realm.commitWriteTransaction()
        return World(realm: realm, chat: chat, held: [realmManager], rows: rows.count + 1, ourCircle: rows[3])
    }

    // MARK: - Helpers

    private func use(_ language: String) {
        Bundle.setLanguageBundle(Bundle.main.path(forResource: language, ofType: "lproj").flatMap(Bundle.init(path:)))
        UserDefaults.standard.set(language, forKey: AppLanguage.storageKey)
        UIView.appearance().semanticContentAttribute = language == "ar" ? .forceRightToLeft : .forceLeftToRight
    }

    private func write(_ window: UIWindow, to url: URL) throws {
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        format.preferredRange = .standard
        let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
            window.layer.render(in: context.cgContext)
        }
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: url)
    }

    private func firstView<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        for subview in view.subviews {
            if let match = subview as? T ?? firstView(type, in: subview) {
                return match
            }
        }
        return nil
    }
}

/// A clip made by the test: 480 by 480, 30 frames a second, a disc moving over a ground of one hue; no sound, no person.
enum ShotCircleClip {
    static func write(to url: URL, hue: CGFloat, seconds: Int = 2) throws {
        try? FileManager.default.removeItem(at: url)
        let side = 480
        let writer = try AVAssetWriter(outputURL: url, fileType: .mp4)
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: side, AVVideoHeightKey: side,
        ])
        input.expectsMediaDataInRealTime = false
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: side, kCVPixelBufferHeightKey as String: side,
        ])
        writer.add(input)
        guard writer.startWriting() else {
            throw NSError(domain: "ShotCircleClip", code: 1)
        }
        writer.startSession(atSourceTime: kCMTimeZero)
        for frame in 0..<(seconds * 30) {
            let until = Date(timeIntervalSinceNow: 5)
            while !input.isReadyForMoreMediaData && Date() < until {
                usleep(2_000)
            }
            guard let pool = adaptor.pixelBufferPool, let buffer = picture(frame: frame, side: side, hue: hue, pool: pool) else {
                throw NSError(domain: "ShotCircleClip", code: 2)
            }
            adaptor.append(buffer, withPresentationTime: CMTime(value: CMTimeValue(frame), timescale: 30))
        }
        input.markAsFinished()
        let done = DispatchSemaphore(value: 0)
        writer.finishWriting {
            done.signal()
        }
        done.wait()
        guard writer.status == .completed else {
            throw NSError(domain: "ShotCircleClip", code: 3)
        }
    }

    /// One frame: the ground in `hue`, a lighter band, a disc that moves along it.
    static func picture(frame: Int, side: Int, hue: CGFloat, pool: CVPixelBufferPool) -> CVPixelBuffer? {
        var made: CVPixelBuffer?
        guard CVPixelBufferPoolCreatePixelBuffer(nil, pool, &made) == kCVReturnSuccess, let buffer = made else {
            return nil
        }
        CVPixelBufferLockBaseAddress(buffer, [])
        defer {
            CVPixelBufferUnlockBaseAddress(buffer, [])
        }
        guard let context = CGContext(data: CVPixelBufferGetBaseAddress(buffer), width: side, height: side, bitsPerComponent: 8,
                                      bytesPerRow: CVPixelBufferGetBytesPerRow(buffer), space: CGColorSpaceCreateDeviceRGB(),
                                      bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue) else {
            return nil
        }
        let s = CGFloat(side)
        context.setFillColor(UIColor(hue: hue, saturation: 0.55, brightness: 0.62, alpha: 1).cgColor)
        context.fill(CGRect(x: 0, y: 0, width: s, height: s))
        context.setFillColor(UIColor(hue: hue, saturation: 0.35, brightness: 0.85, alpha: 1).cgColor)
        context.fill(CGRect(x: 0, y: s * 0.38, width: s, height: s * 0.24))
        let x = s * (0.2 + 0.6 * CGFloat(frame % 60) / 59)
        context.setFillColor(UIColor(hue: (hue + 0.5).truncatingRemainder(dividingBy: 1), saturation: 0.7, brightness: 0.95, alpha: 1).cgColor)
        context.fillEllipse(in: CGRect(x: x - s * 0.12, y: s * 0.38, width: s * 0.24, height: s * 0.24))
        return buffer
    }

    /// The 32-byte id of a circle of `durationMs` at 480 (docs/VIDEO-MESSAGES.md section 3), written here so the class
    /// needs nothing of the app's circles: "KQV", 01, the length, the side, two zero bytes, 20 random bytes.
    static func tagHex(durationMs: Int) -> String {
        var bytes: [UInt8] = [0x4B, 0x51, 0x56, 0x01]
        bytes += [UInt8(durationMs >> 24 & 0xFF), UInt8(durationMs >> 16 & 0xFF), UInt8(durationMs >> 8 & 0xFF), UInt8(durationMs & 0xFF)]
        bytes += [0x01, 0xE0, 0x00, 0x00]
        bytes += (0..<20).map { _ in UInt8.random(in: 0...255) }
        return bytes.map { String(format: "%02X", $0) }.joined()
    }

    static func size(of url: URL) -> Int {
        return ((try? FileManager.default.attributesOfItem(atPath: url.path))?[.size] as? NSNumber)?.intValue ?? 0
    }
}

private final class QuietCircleConversation: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}
