// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import MobileCoreServices
import XCTest
@testable import Antidote

/// KHANDAQ (redesign v2, MED-29, docs/CHAT-GALLERY.md sections 2 to 6 and 10 for iOS): what the gallery of a chat reads.
/// Its rules are those of the vectors (ChatGalleryVectorTests); here, how iOS reads a file message into them: its tab and
/// kind as the log draws its entry, where its bytes are, what a tap does, the rows the log shows, the days.
final class ChatGalleryReadingTests: XCTestCase {
    private let start: TimeInterval = 1_800_000_000
    private var directories: [URL] = []
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept.removeAll()
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories.removeAll()
        super.tearDown()
    }

    // MARK: - Files on this device

    private func folder() throws -> URL {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("chat-gallery-\(UUID().uuidString)",
                                                                                      isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        return directory
    }

    /// A picture's bytes under `name`.
    private func picture(_ name: String) throws -> String {
        let url = try folder().appendingPathComponent(name)
        let image = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8)).image { context in
            UIColor.systemTeal.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
        }
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: url)
        return url.path
    }

    /// Bytes that are no picture under `name`.
    private func bytes(_ name: String) throws -> String {
        let url = try folder().appendingPathComponent(name)
        try Data("not a picture".utf8).write(to: url)
        return url.path
    }

    private func row(_ name: String?, path: String? = nil, ours: Bool = false, transfer: ChatGallery.Transfer = .done,
                     circleMs: Int? = nil, voice: Bool = false, unshown: Bool = false, uti: String? = nil,
                     album: String? = nil, index: Int = 0, at time: TimeInterval = 1_800_000_000,
                     endMs: Int64 = 0, previewOnly: Bool = false) -> ChatGalleryRow {
        let kept = uti ?? name.flatMap { name -> String? in
            let ext = (name as NSString).pathExtension
            guard !ext.isEmpty else {
                return nil
            }
            return UTTypeCreatePreferredIdentifierForTag(kUTTagClassFilenameExtension, ext as CFString, nil)?
                .takeRetainedValue() as String?
        }
        return ChatGalleryRow(messageId: UUID().uuidString, fileName: name, uti: kept, size: 2048, path: path, ours: ours,
                              circleMs: circleMs, voice: voice, transfer: transfer, unshown: unshown,
                              date: Date(timeIntervalSince1970: time), endMs: endMs, albumKey: album, albumIndex: index,
                              author: nil, progress: 0.4, previewOnly: previewOnly)
    }

    /// A photo and a video that are here stand in Photos and videos and open in the viewer; a document stands in Files and
    /// opens in its reader.
    func testWhatIsHereStandsInItsTabAndOpens() throws {
        let photo = ChatGalleryReading.entry(row("sea.png", path: try picture("sea.png")), decodesAVIF: true)
        XCTAssertEqual([photo.tab.rawValue, photo.kind.rawValue, photo.state.rawValue, photo.tap.rawValue],
                       ["media", "photo", "here", "view"])
        XCTAssertNotNil(photo.path)

        let video = ChatGalleryReading.entry(row("walk.mp4", path: try bytes("walk.mp4")), decodesAVIF: true)
        XCTAssertEqual([video.tab.rawValue, video.kind.rawValue, video.tap.rawValue], ["media", "video", "view"])

        let report = ChatGalleryReading.entry(row("report.pdf", path: try bytes("report.pdf")), decodesAVIF: true)
        XCTAssertEqual([report.tab.rawValue, report.kind.rawValue, report.tap.rawValue], ["files", "file", "open"])
        XCTAssertEqual(report.name, "report.pdf")
        XCTAssertFalse(report.playsInRow)
    }

    /// Before its bytes, a photo or a video by the letters of its name; it is waiting, shows nothing of the file and goes
    /// to its message.
    func testBeforeItsBytesAPictureIsToldByItsNameAndGoesToItsMessage() {
        let offered = ChatGalleryReading.entry(row("IMG_0042.jpg", transfer: .offered), decodesAVIF: true)
        XCTAssertEqual([offered.tab.rawValue, offered.kind.rawValue, offered.state.rawValue, offered.tap.rawValue],
                       ["media", "photo", "waiting", "message"])
        XCTAssertNil(offered.path)

        let coming = ChatGalleryReading.entry(row("trip.mov", transfer: .moving), decodesAVIF: true)
        XCTAssertEqual([coming.kind.rawValue, coming.state.rawValue], ["video", "coming"])
        XCTAssertEqual(coming.progress, 0.4, accuracy: 0.0001)

        let stopped = ChatGalleryReading.entry(row("notes.zip", transfer: .stopped), decodesAVIF: true)
        XCTAssertEqual([stopped.tab.rawValue, stopped.state.rawValue, stopped.tap.rawValue], ["files", "stopped", "message"])

        // An AVIF is a photo only where the device decodes it.
        XCTAssertEqual(ChatGalleryReading.entry(row("photo.avif", transfer: .offered), decodesAVIF: true).tab, .media)
        XCTAssertEqual(ChatGalleryReading.entry(row("photo.avif", transfer: .offered), decodesAVIF: false).tab, .files)
    }

    /// A file of theirs accepted while its sender is away waits for them with its progress kept, as its entry shows it
    /// (ChatGenericFileCellModel.waitingState): coming, not offered again, so a download started from the gallery stands
    /// with its ring (section 6, item 5).
    func testAFileAcceptedWhileItsSenderIsAwayIsComing() throws {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileType = .waitingConfirmation
        XCTAssertEqual(ChatGalleryReading.transfer(of: file, hold: .none), .offered)
        file.pausedBy = .connection
        XCTAssertEqual(ChatGalleryReading.transfer(of: file, hold: .none), .waitsConnection)
        XCTAssertEqual(ChatGallery.state(kind: .photo, ours: false, transfer: .waitsConnection).state, .coming)
    }

    /// Section 10: once the bytes are here, a file whose name gives no type is drawn by its bytes, as the log draws it: a
    /// picture is a photo, anything else a file.
    func testAFileWhoseNameGivesNoTypeIsTakenByItsBytes() throws {
        let picture = ChatGalleryReading.entry(row("noname", path: try picture("noname")), decodesAVIF: true)
        XCTAssertEqual([picture.tab.rawValue, picture.kind.rawValue], ["media", "photo"])
        let text = ChatGalleryReading.entry(row("noname", path: try bytes("noname")), decodesAVIF: true)
        XCTAssertEqual([text.tab.rawValue, text.kind.rawValue], ["files", "file"])
        XCTAssertEqual(ChatGalleryReading.entry(row("", path: try bytes("x")), decodesAVIF: true).name,
                       String(localized: "media_label_file"), "a file without a name is File")
    }

    /// KHANDAQ (inbox #176, 21.12.2026): a picture sent as a file, with File, stands in the grid of Photos and videos,
    /// as the log draws it, before its bytes and once they are here; only what the log draws as a file stands in Files.
    /// The names: the tester's (Photo_ and the time), a camera's and a computer's screenshot.
    func testAPictureSentAsAFileStandsInPhotosAndVideos() throws {
        for name in ["Photo_20261204_101112.jpg", "IMG_0001.JPG", "Screenshot 2026-12-04 at 10.11.12.png"] {
            let before = ChatGalleryReading.entry(row(name, transfer: .offered), decodesAVIF: true)
            XCTAssertEqual([before.tab.rawValue, before.kind.rawValue], ["media", "photo"], name)
            let here = ChatGalleryReading.entry(row(name, path: try picture(name)), decodesAVIF: true)
            XCTAssertEqual([here.tab.rawValue, here.kind.rawValue, here.state.rawValue, here.tap.rawValue],
                           ["media", "photo", "here", "view"], name)
        }
    }

    /// KHANDAQ (inbox #176): a picture named without a known extension waits in Files, the name giving no type, and goes
    /// to Photos and videos once its bytes are here, as the log draws it then. objcTox gives such a file the type the
    /// system makes up for the name ("dyn."), which says nothing of the file: it stood in Files.
    func testAPictureWithoutAKnownExtensionGoesToTheGridOnceItsBytesAreHere() throws {
        for name in ["Photo_20261204_101112", "photo.kqx"] {
            let ext = (name as NSString).pathExtension
            let madeUp = try XCTUnwrap(UTTypeCreatePreferredIdentifierForTag(kUTTagClassFilenameExtension, ext as CFString,
                                                                             nil)?.takeRetainedValue() as String?)
            XCTAssertTrue(ChatGalleryReading.isMadeUpType(madeUp), "\(name): the system knows a type for it: \(madeUp)")

            let before = ChatGalleryReading.entry(row(name, transfer: .offered, uti: madeUp), decodesAVIF: true)
            XCTAssertEqual([before.tab.rawValue, before.kind.rawValue], ["files", "file"], name)
            let here = ChatGalleryReading.entry(row(name, path: try picture(name), uti: madeUp), decodesAVIF: true)
            XCTAssertEqual([here.tab.rawValue, here.kind.rawValue, here.tap.rawValue], ["media", "photo", "view"], name)
            let text = ChatGalleryReading.entry(row(name, path: try bytes(name), uti: madeUp), decodesAVIF: true)
            XCTAssertEqual([text.tab.rawValue, text.kind.rawValue], ["files", "file"], "\(name): bytes that are no picture")
        }
        XCTAssertFalse(ChatGalleryReading.isMadeUpType("public.jpeg"))
        XCTAssertFalse(ChatGalleryReading.isMadeUpType("com.adobe.pdf"))
    }

    /// A voice note by its name and a circle by its tag stand in Voice messages: the note plays in its row, the circle
    /// goes to its message, its length known from its tag; an audio file stands in Files and plays in its row.
    func testVoiceNotesCirclesAndAudioFiles() throws {
        let note = ChatGalleryReading.entry(row("voice_1a2b.file.m4a", path: try bytes("voice_1a2b.file.m4a"), voice: true),
                                            decodesAVIF: true)
        XCTAssertEqual([note.tab.rawValue, note.kind.rawValue, note.tap.rawValue], ["voice", "voice", "play"])

        let circle = ChatGalleryReading.entry(row("circle.mp4", path: try bytes("circle.mp4"), circleMs: 12_400),
                                              decodesAVIF: true)
        XCTAssertEqual([circle.tab.rawValue, circle.kind.rawValue, circle.tap.rawValue], ["voice", "circle", "message"])
        XCTAssertEqual(circle.seconds ?? 0, 12.4, accuracy: 0.001)

        let song = ChatGalleryReading.entry(row("song.mp3", path: try bytes("song.mp3")), decodesAVIF: true)
        XCTAssertEqual([song.tab.rawValue, song.kind.rawValue, song.tap.rawValue], ["files", "file", "play"])
        XCTAssertTrue(song.playsInRow)
        let notHere = ChatGalleryReading.entry(row("song.mp3", transfer: .offered), decodesAVIF: true)
        XCTAssertEqual([notHere.tab.rawValue, notHere.tap.rawValue], ["files", "message"])
        XCTAssertFalse(notHere.playsInRow)
    }

    /// Ours is here once its copy is made whatever its sending does; one whose copy went has nothing to open and goes to
    /// its message. A file of Khandaq Community held until its Show is unshown and goes to its message.
    func testOursAndAHeldFileOfTheCommunity() throws {
        let sending = ChatGalleryReading.entry(row("plan.png", path: try picture("plan.png"), ours: true, transfer: .moving),
                                               decodesAVIF: true)
        XCTAssertEqual([sending.state.rawValue, sending.tap.rawValue], ["here", "view"])

        let gone = ChatGalleryReading.entry(row("plan.png", path: "/nowhere/plan.png", ours: true), decodesAVIF: true)
        XCTAssertEqual([gone.state.rawValue, gone.tap.rawValue], ["here", "message"])
        XCTAssertNil(gone.path)

        let held = ChatGalleryReading.entry(row("map.png", path: try picture("map.png"), unshown: true), decodesAVIF: true)
        XCTAssertEqual([held.state.rawValue, held.tap.rawValue], ["unshown", "message"])
        XCTAssertNil(held.path, "a held file shows nothing of itself")
    }

    /// A picture a new member got as a preview says so; a file never does.
    func testAPreviewOfANewMemberIsAPictureThatSaysSo() throws {
        XCTAssertTrue(ChatGalleryReading.entry(row("a.png", path: try picture("a.png"), previewOnly: true),
                                               decodesAVIF: true).previewOnly)
        XCTAssertFalse(ChatGalleryReading.entry(row("a.pdf", path: try bytes("a.pdf"), previewOnly: true),
                                                decodesAVIF: true).previewOnly)
    }

    /// A row's second line keeps the order of its parts in the direction of the app's language: each part isolated, and a
    /// right-to-left mark first in Arabic, where a line starting with a Latin type laid out from the left.
    func testARowsSecondLineReadsInTheLanguagesDirection() {
        let parts = ["PDF", "1.3 MB", "11:02"]
        let left = ChatGalleryWords.line(parts, rightToLeft: false)
        XCTAssertEqual(left, parts.map { KhandaqNames.isolate($0) }.joined(separator: ForwardHeaders.dot))
        XCTAssertEqual(ChatGalleryWords.line(parts, rightToLeft: true), "\u{200F}" + left)
        XCTAssertEqual(ChatGalleryWords.line(["", "11:02"], rightToLeft: false), KhandaqNames.isolate("11:02"))
    }

    /// Section 2, item 4: the next end of an auto-delete among the rows shown.
    func testTheNextEndOfAnAutoDelete() {
        let rows = [row("a.png", endMs: 0), row("b.png", endMs: 5_000), row("c.png", endMs: 9_000), row("d.png", endMs: 1_000)]
        XCTAssertEqual(ChatGalleryReading.nextEndMs(rows, nowMs: 2_000), 5_000)
        XCTAssertNil(ChatGalleryReading.nextEndMs(rows, nowMs: 9_000))
    }

    /// Section 4: a tab's items by day, newest first; an album together in its order under the day of its earliest row.
    func testATabsItemsByDay() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let day = 86_400.0
        let rows = [row("a.png", at: start),
                    row("b.png", album: "A1", index: 1, at: start + day),
                    row("c.png", album: "A1", index: 0, at: start + day + 30),
                    row("d.pdf", transfer: .offered, at: start + day + 60),
                    row("e.png", at: start + 2 * day)]
        let entries = rows.map { ChatGalleryReading.entry($0, decodesAVIF: true) }
        let sections = ChatGalleryReading.sections(entries, tab: .media, now: Date(timeIntervalSince1970: start + 2 * day),
                                                   calendar: calendar)
        XCTAssertEqual(sections.map { $0.day.mark }, [.today, .yesterday, .sameYear])
        XCTAssertEqual(sections.map { $0.items.map { $0.name } }, [["e.png"], ["c.png", "b.png"], ["a.png"]])
        let files = ChatGalleryReading.sections(entries, tab: .files, now: Date(timeIntervalSince1970: start + 2 * day),
                                                calendar: calendar)
        XCTAssertEqual(files.map { $0.items.map { $0.name } }, [["d.pdf"]])
    }

    /// Section 5: each day's block of tiles is rounded at its corners: the first row's ends, the foot of the last full
    /// column over an empty cell, the last tile; in a language written right to left the block's own corners too, its first
    /// tile at the right.
    func testTheCornersOfADaysBlock() {
        func corners(_ index: Int, of count: Int, newest: Bool = false, rightToLeft: Bool = false) -> CACornerMask {
            return ChatGalleryLayout.corners(index: index, in: ChatGalleryLayout.places(count: count, newest: newest),
                                             rightToLeft: rightToLeft)
        }
        let all: CACornerMask = [.layerMinXMinYCorner, .layerMaxXMinYCorner, .layerMinXMaxYCorner, .layerMaxXMaxYCorner]
        XCTAssertEqual(corners(0, of: 1), all)
        XCTAssertEqual(corners(0, of: 2), [.layerMinXMinYCorner, .layerMinXMaxYCorner])
        XCTAssertEqual(corners(1, of: 2), [.layerMaxXMinYCorner, .layerMaxXMaxYCorner])
        XCTAssertEqual(corners(2, of: 3), [.layerMaxXMinYCorner, .layerMaxXMaxYCorner])
        // Four: the end of the first row stands over an empty cell.
        XCTAssertEqual(corners(2, of: 4), [.layerMaxXMinYCorner, .layerMaxXMaxYCorner])
        XCTAssertEqual(corners(3, of: 4), [.layerMinXMaxYCorner, .layerMaxXMaxYCorner])
        XCTAssertEqual(corners(1, of: 4), [])
        // Six: two full rows.
        XCTAssertEqual(corners(2, of: 6), [.layerMaxXMinYCorner])
        XCTAssertEqual(corners(3, of: 6), [.layerMinXMaxYCorner])
        XCTAssertEqual(corners(5, of: 6), [.layerMaxXMaxYCorner])
        XCTAssertEqual(corners(6, of: 6), [])
        // The mosaic: three fill its head, five its last row with a wide one.
        XCTAssertEqual((0..<3).map { corners($0, of: 3, newest: true) },
                       [[.layerMinXMinYCorner, .layerMinXMaxYCorner], [.layerMaxXMinYCorner], [.layerMaxXMaxYCorner]])
        XCTAssertEqual((0..<5).map { corners($0, of: 5, newest: true) },
                       [[.layerMinXMinYCorner], [.layerMaxXMinYCorner], [], [.layerMinXMaxYCorner], [.layerMaxXMaxYCorner]])
        // Right to left the first tile stands at the right. They stayed at the left of each tile there, inside the block.
        XCTAssertEqual(corners(0, of: 4, rightToLeft: true), [.layerMaxXMinYCorner])
        XCTAssertEqual(corners(2, of: 4, rightToLeft: true), [.layerMinXMinYCorner, .layerMinXMaxYCorner])
        XCTAssertEqual(corners(4, of: 5, newest: true, rightToLeft: true), [.layerMinXMaxYCorner])
    }

    /// KHANDAQ (redesign v2, C05; Android's ChatGalleryMosaicTest): the newest day is the kit's mosaic: its first tile two
    /// columns and two rows, the next two beside it, then three to a row, a last one that would leave one cell of its row
    /// empty two columns wide; a newest day of one or two tiles and every other day the plain grid.
    func testTheNewestDayIsTheKitsMosaic() {
        typealias Place = ChatGalleryLayout.Place
        let head = [Place(column: 0, row: 0, columns: 2, rows: 2), Place(column: 2, row: 0), Place(column: 2, row: 1)]
        XCTAssertEqual(ChatGalleryLayout.places(count: 3, newest: true), head)
        XCTAssertEqual(ChatGalleryLayout.places(count: 4, newest: true), head + [Place(column: 0, row: 2)])
        // The kit's Today.
        XCTAssertEqual(ChatGalleryLayout.places(count: 5, newest: true),
                       head + [Place(column: 0, row: 2), Place(column: 1, row: 2, columns: 2)])
        XCTAssertEqual(ChatGalleryLayout.places(count: 6, newest: true), head + (0..<3).map { Place(column: $0, row: 2) })
        XCTAssertEqual(ChatGalleryLayout.places(count: 8, newest: true).last, Place(column: 1, row: 3, columns: 2))

        XCTAssertEqual(ChatGalleryLayout.places(count: 2, newest: true), [Place(column: 0, row: 0), Place(column: 1, row: 0)])
        XCTAssertEqual(ChatGalleryLayout.places(count: 4, newest: false),
                       (0..<3).map { Place(column: $0, row: 0) } + [Place(column: 0, row: 1)])
        XCTAssertEqual(ChatGalleryLayout.places(count: 0, newest: true), [])

        // Its tiles stand on the columns and the rows of the grid, 3 apart; on whole pixels of a screen of two as well.
        for scale: CGFloat in [2, 3] {
            let grid = ChatGalleryLayout.frames(of: ChatGalleryLayout.places(count: 9, newest: false), width: 343, scale: scale)
            let mosaic = ChatGalleryLayout.frames(of: ChatGalleryLayout.places(count: 5, newest: true), width: 343, scale: scale)
            let expected = [grid[0].union(grid[4]), grid[2], grid[5], grid[6], grid[7].union(grid[8])]
            XCTAssertEqual(mosaic.count, expected.count)
            for (tile, frame) in zip(mosaic, expected) {
                XCTAssertEqual(tile.minX, frame.minX, accuracy: 0.001)
                XCTAssertEqual(tile.minY, frame.minY, accuracy: 0.001)
                XCTAssertEqual(tile.maxX, frame.maxX, accuracy: 0.001)
                XCTAssertEqual(tile.maxY, frame.maxY, accuracy: 0.001)
                XCTAssertEqual((tile.minX * scale).rounded(), tile.minX * scale, accuracy: 0.001)
            }
            XCTAssertEqual(grid[8].maxX, 343, accuracy: 0.001)
            XCTAssertEqual(grid[1].minX - grid[0].maxX, KQSpacing.mediaGap, accuracy: 1 / scale)
        }
    }

    // MARK: - Rows of the store

    /// A person's file messages as the log has them: the oldest first, less the rows the tray holds; ours with its copy
    /// whatever its transfer, theirs once whole; dated as the log dates them.
    func testTheRowsOfAPersonsChat() throws {
        let (objects, realm, amina, chat) = try profile()
        let photoPath = try picture("sea.png")
        realm.beginWriteTransaction()
        let theirs = try file(in: chat, from: amina, name: "sea.png", path: photoPath, type: .ready, at: start)
        let coming = try file(in: chat, from: amina, name: "trip.mov", path: try bytes("trip.mov"), type: .loading,
                              at: start + 10, size: 1000, transferred: 250)
        let ours = try file(in: chat, from: nil, name: "plan.pdf", path: try bytes("plan.pdf"), type: .loading, at: start + 20)
        let inTray = try file(in: chat, from: nil, name: "late.pdf", path: try bytes("late.pdf"), type: .waitingConfirmation,
                              at: start + 30)
        for message in [theirs, coming, ours, inTray] {
            realm.add(message)
        }
        try realm.commitWriteTransaction()

        let messages = objects.messages(predicate: ChatGalleryReading.predicate(chatId: chat.uniqueIdentifier, isGroup: false))
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))
        let rows = ChatGalleryReading.rows(messages, isGroup: false, tray: [inTray.uniqueIdentifier],
                                           hold: { _ in .none })
        XCTAssertEqual(rows.map { $0.fileName ?? "" }, ["sea.png", "trip.mov", "plan.pdf"])
        XCTAssertEqual(rows[0].path, photoPath)
        XCTAssertEqual(rows[0].transfer, .done)
        XCTAssertNil(rows[1].path, "theirs has no bytes to show before it is whole")
        XCTAssertEqual(rows[1].transfer, .moving)
        XCTAssertEqual(rows[1].progress, 0.25, accuracy: 0.0001)
        XCTAssertNotNil(rows[2].path, "ours is here from its copy")
        XCTAssertTrue(rows[2].ours)
        XCTAssertEqual(rows[0].date.timeIntervalSince1970, theirs.shownDate().timeIntervalSince1970, accuracy: 0.001)
        XCTAssertEqual(ChatGalleryReading.entry(rows[2], decodesAVIF: true).state, .here)
    }

    // MARK: - The profile

    private func profile() throws -> (OCTSubmanagerObjects, RLMRealm, OCTFriend, OCTChat) {
        let directory = try folder()
        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(managerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                           encryptionKey: nil))
        kept.append(realmManager)
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "B2", count: 28) + "BBBB0003"
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        return (objects, realmManager.realm, friend, chat)
    }

    private func file(in chat: OCTChat, from person: OCTFriend?, name: String, path: String?, type: OCTMessageFileType,
                      at date: TimeInterval, size: Int64 = 2048, transferred: Int64 = 0) throws -> OCTMessageAbstract {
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
