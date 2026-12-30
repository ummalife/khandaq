// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (inbox #122, docs/DESIGN-forward-multi.md): the glue of a forward to several chats on iOS, as
/// tools/forward-targets names it: the picker lists the chats of the profile in the order of the rule and dims a group
/// where we may only read; a tap marks a row, the 21st is refused; Send hands every chat chosen its comment and its
/// messages, each as a message of its own, through that chat's own path; a part a group refuses is named (G4); the
/// Select bar of a group offers Forward (G3).
final class ForwardPickerTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var screen: ChatGroupController?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        // The screen of a group polls every 2 seconds from viewWillAppear to viewWillDisappear, through its submanagers:
        // it leaves the window before they go, as GroupSystemLineScreenTests lets it go.
        window?.rootViewController?.dismiss(animated: false)
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        screen = nil
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        kept = []
        super.tearDown()
    }

    // MARK: - The list

    /// Saved Messages first, then the chats by their latest message, then the contacts without one; a group where we
    /// may only read stays in its place, dimmed with its words.
    func testTheChatsOfTheListBecomeTheRowsOfThePicker() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        _ = try bed.friend(name: "Bilal", key: String(repeating: "B2", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let lessons = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let study = try bed.group(named: "Study circle", number: 4, latest: 1000)
        bed.groups.selfRoles[lessons.groupNumber] = .observer

        let rows = ForwardTargets.rows(MessageForwarder.targets(manager: bed.manager).map { $0.chat }, privateOf: nil, query: nil)
        XCTAssertEqual(rows.map { $0.title }, ["Saved Messages", "Lessons", "Amina", "Study circle", "Bilal"])
        XCTAssertEqual(rows.map { $0.dimmed }, [false, true, false, false, false])
        XCTAssertEqual(rows[1].refusal, "Read only")
        XCTAssertEqual(rows[2].id, aminaChat.uniqueIdentifier)
        XCTAssertEqual(rows[3].id, study.uniqueIdentifier)
        XCTAssertEqual(rows[4].id, String(repeating: "B2", count: 32), "a contact without a conversation by its key")
    }

    /// KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): a group stands in the picker under its photo, the one without a
    /// photo under its initials.
    func testAGroupStandsInThePickerUnderItsPhoto() throws {
        let bed = try PickerBed(test: self)
        let lessons = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let study = try bed.group(named: "Study circle", number: 4, latest: 1000)
        let jpeg = try GroupPhotoScreensTests.jpeg(GroupPhotoScreensTests.picture())
        let state = OCTGroupPhotoState.photo(jpeg, setAt: 1_765_000_000)
        bed.realmManager.realm.beginWriteTransaction()
        lessons.groupPhotoSetAt = Int64(bitPattern: state.setAt)
        lessons.groupPhotoSize = Int32(state.size)
        lessons.groupPhotoHash = state.digest
        lessons.groupPhotoData = jpeg
        try bed.realmManager.realm.commitWriteTransaction()

        let targets = MessageForwarder.targets(manager: bed.manager)
        let withPhoto = try XCTUnwrap(targets.first { $0.chat.id == lessons.uniqueIdentifier })
        XCTAssertNotNil(withPhoto.tile.photo)
        XCTAssertTrue(withPhoto.tile.photo === AirGroupPhoto.image(of: lessons))
        let without = try XCTUnwrap(targets.first { $0.chat.id == study.uniqueIdentifier })
        XCTAssertNil(without.tile.photo)
    }

    /// Presence plays no part: a person who comes online moves no row while a person chooses.
    func testTheRowsKeepTheirPlaceWhenPresenceChanges() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let bilal = try bed.friend(name: "Bilal", key: String(repeating: "B2", count: 32))
        _ = try bed.chat(with: amina, latest: 2000)
        _ = try bed.chat(with: bilal, latest: 2000)
        let before = ForwardTargets.rows(MessageForwarder.targets(manager: bed.manager).map { $0.chat }, privateOf: nil, query: nil)

        bed.realmManager.realm.beginWriteTransaction()
        bilal.connectionStatus = .UDP
        try bed.realmManager.realm.commitWriteTransaction()
        let after = ForwardTargets.rows(MessageForwarder.targets(manager: bed.manager).map { $0.chat }, privateOf: nil, query: nil)
        XCTAssertEqual(after.map { $0.id }, before.map { $0.id })
        XCTAssertEqual(after.map { $0.title }, ["Saved Messages", "Amina", "Bilal"])
    }

    /// KHANDAQ (PRS-01, inbox #127, docs/DESIGN-online-badge.md section 3): whose presence the rows show: the contact of
    /// each person's chat, those without a conversation too, of no group and not of Saved Messages.
    func testThePeopleOfThePickerAreTheContactsOfTheirChats() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        _ = try bed.friend(name: "Bilal", key: String(repeating: "B2", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        _ = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let targets = MessageForwarder.targets(manager: bed.manager)
        XCTAssertEqual(targets.count, 4)
        XCTAssertEqual(MessageForwarder.people(of: targets), [aminaChat.uniqueIdentifier: String(repeating: "A1", count: 32),
                                                              String(repeating: "B2", count: 32): String(repeating: "B2", count: 32)])
    }

    /// KHANDAQ (22.12.2026, docs/DESIGN-forward-multi.md section 4 and G11): a group we left is gone from the chats
    /// of the pickers, as Android marks it (Gone.LEFT): no picker lists it, a forward's, a share's from another app
    /// or Apply to chats of auto-delete, no search finds it, and a mark it had goes with it. Left with its history its
    /// number is -1, and the core then reads our right to write there as a member's: it stood as a group that takes a
    /// forward.
    func testAGroupWeLeftIsListedByNoPicker() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        _ = try bed.chat(with: amina, latest: 2000)
        let lessons = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let study = try bed.group(named: "Study circle", number: 4, latest: 1000)
        try bed.groups.leaveGroupKeepingHistory(in: lessons)
        XCTAssertEqual(lessons.groupNumber, -1)

        let targets = MessageForwarder.targets(manager: bed.manager)
        let left = try XCTUnwrap(targets.first { $0.chat.id == lessons.uniqueIdentifier }).chat
        XCTAssertEqual(left.gone, .left)
        XCTAssertEqual(left.refusal, "")
        XCTAssertEqual(try XCTUnwrap(targets.first { $0.chat.id == study.uniqueIdentifier }).chat.gone, .none)
        let chats = targets.map { $0.chat }
        let listed = ["Saved Messages", "Amina", "Study circle"]
        XCTAssertEqual(ForwardTargets.rows(chats, privateOf: nil, query: nil).map { $0.title }, listed, "a forward")
        XCTAssertEqual(ForwardTargets.rows(chats, privateOf: nil, query: "less").count, 0,
                       "the search finds a group we left")
        let marks = [lessons.uniqueIdentifier ?? "", study.uniqueIdentifier ?? ""]
        XCTAssertEqual(ForwardTargets.marked(marks, chats: chats, privateOf: nil), [study.uniqueIdentifier ?? ""],
                       "a group we left keeps its mark")

        let item = ShareInboxItem(type: .text, text: "Salam", fileName: nil, relativePath: nil)
        let payload = ShareInboxPayload(version: 1, createdAt: 0, items: [item])
        let share = ActiveSessionCoordinator.sharePicker(for: payload, manager: bed.manager, chosen: { _, _, _ in },
                                                         left: {})
        XCTAssertEqual(share.choice.rows.map { $0.title }, listed, "a share from another app")

        let apply = AutoDeleteApply.targets(targets).map { $0.chat }
        XCTAssertEqual(ForwardTargets.rows(apply, privateOf: nil, query: nil).map { $0.title },
                       ["Amina", "Study circle"], "Apply to chats of auto-delete")
    }

    // MARK: - Choosing

    func testATapMarksARowAndTheBarCountsThem() {
        var choice = ForwardPicker.Choice(chats: [chat("a", "Amina"), chat("b", "Bilal"), chat("c", "Lessons")], privateOf: nil)
        XCTAssertEqual(choice.tap(chat("b", "Bilal")), .marked)
        XCTAssertEqual(choice.tap(chat("a", "Amina")), .marked)
        XCTAssertEqual(choice.marked.map { $0.title }, ["Bilal", "Amina"], "in the order they were marked")
        XCTAssertEqual(ForwardPicker.sendTitle(count: choice.marked.count), "Send (2)")
        XCTAssertEqual(ForwardPicker.sendSpoken(count: choice.marked.count), "Send to chats: 2")
        let names = ForwardPicker.names(of: choice.marked)
        XCTAssertTrue(names.contains("Bilal") && names.contains("Amina"), names)
        XCTAssertEqual(choice.tap(chat("b", "Bilal")), .unmarked)
        XCTAssertEqual(choice.marked.map { $0.title }, ["Amina"])
    }

    func testADimmedRowTakesNoMark() {
        let lessons = chat("c", "Lessons", refusal: "Read only")
        var choice = ForwardPicker.Choice(chats: [chat("a", "Amina"), lessons], privateOf: nil)
        XCTAssertEqual(choice.tap(lessons), .dimmed)
        XCTAssertTrue(choice.marked.isEmpty)
    }

    func testTheTwentyFirstChatIsRefused() {
        let chats = (0..<21).map { chat("id\($0)", "Chat \($0)") }
        var choice = ForwardPicker.Choice(chats: chats, privateOf: nil)
        for one in chats.prefix(20) {
            XCTAssertEqual(choice.tap(one), .marked)
        }
        XCTAssertEqual(choice.tap(chats[20]), .full)
        XCTAssertEqual(choice.marked.count, ForwardTargets.maxChats)
        XCTAssertEqual(String(localized: "air_forward_full"), "You can choose up to 20 chats")
    }

    func testTheMarksStayWhileTheSearchHidesThemAndGoWithTheirChat() {
        let amina = chat("a", "Amina")
        let bilal = chat("b", "Bilal")
        var choice = ForwardPicker.Choice(chats: [amina, bilal], privateOf: nil)
        _ = choice.tap(amina)
        _ = choice.tap(bilal)
        choice.query = "bil"
        XCTAssertEqual(choice.rows.map { $0.id }, ["b"])
        XCTAssertEqual(choice.marked.map { $0.id }, ["a", "b"], "a search hides no mark")
        choice.fill([bilal])
        XCTAssertEqual(choice.marked.map { $0.id }, ["b"], "a chat that went takes its mark with it")
    }

    // MARK: - Send

    /// The comment first, then each message as a message of its own, to a group, a person and Saved Messages, each once.
    func testAForwardGoesToEveryChatChosenEachOnce() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let bilal = try bed.friend(name: "Bilal", key: String(repeating: "B2", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        _ = try bed.chat(with: bilal, latest: 1000)
        _ = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let first = try bed.text("Salam", in: aminaChat, from: amina)
        let second = try bed.text("Second", in: aminaChat, from: amina)

        let targets = MessageForwarder.targets(manager: bed.manager)
        let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
        let chosen = ["Lessons", "Bilal", "Saved Messages"].compactMap { title in targets.first { $0.chat.title == title }?.chat }
        XCTAssertEqual(chosen.count, 3)
        var late: [String] = []
        let result = MessageForwarder.send([.message(first), .message(second)], to: chosen, comment: "  Look  ",
                                           targets: byId, manager: bed.manager, late: { title, _ in late.append(title) })

        XCTAssertEqual(bed.groups.sent, ["Look", "\u{21AA} Forwarded from Amina\nSalam", "\u{21AA} Forwarded from Amina\nSecond"])
        XCTAssertEqual(bed.chats.sent, ["Look", "\u{21AA} Forwarded from Amina\nSalam", "\u{21AA} Forwarded from Amina\nSecond"])
        // KHANDAQ (task 14, part 2): Saved Messages writes the forward in its turn, as one send.
        let written = expectation(description: "Saved Messages wrote the forward")
        SavedMessagesQueue.shared.afterAll { written.fulfill() }
        wait(for: [written], timeout: 10)
        XCTAssertEqual(bed.objects.saved.count, 3)
        XCTAssertEqual(bed.objects.saved.first, "Look")
        XCTAssertTrue(late.isEmpty)
        XCTAssertNil(result.open)
        XCTAssertTrue(result.sound)
        XCTAssertFalse(result.held)
        XCTAssertEqual(MessageForwarder.toastText(result), "Forwarded to chats: 3")
    }

    /// KHANDAQ (inbox #153, docs/DESIGN-forward-multi.md section 5): a photo forwarded with the caption the chat shows
    /// under it goes as one message: to a person the file, then its caption; to a group the caption once the file's offer
    /// went, and a text forwarded after them only after that caption, so that nothing comes between a picture and its
    /// caption; into Saved Messages the copy, then the caption as a note. KHANDAQ (15.12.2026, section 5.1, inbox #171):
    /// the caption is the words of the line of the file, "Forwarded from" and the name over them, tied to the file by the
    /// forward tag of one forward id: to a person the tag of the line is the msgV3 id of its text, in a group the line is
    /// the first text after the file's offer, in Saved Messages the copy keeps the tag of the file.
    func testAPictureGoesWithItsCaption() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        _ = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let photo = try bed.photo(in: aminaChat, from: amina, test: self)
        let caption = try bed.text("How is your winter going?", in: aminaChat, from: amina)
        let later = try bed.text("Salam", in: aminaChat, from: amina)
        guard case .picture = MessageForwarder.picked(photo, caption: caption) else {
            return XCTFail("a photo with a caption is picked with it")
        }
        guard case .message = MessageForwarder.picked(later, caption: caption) else {
            return XCTFail("a text is picked alone")
        }

        let targets = MessageForwarder.targets(manager: bed.manager)
        let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
        let chosen = ["Lessons", "Amina", "Saved Messages"].compactMap { title in targets.first { $0.chat.title == title }?.chat }
        XCTAssertEqual(chosen.count, 3)
        var late: [String] = []
        let result = MessageForwarder.send([MessageForwarder.picked(photo, caption: caption), .message(later)], to: chosen,
                                           comment: "", targets: byId, manager: bed.manager,
                                           late: { title, reason in late.append(title + ": " + reason) })
        XCTAssertTrue(result.sound)

        let line = "\u{21AA} Forwarded from Amina\nHow is your winter going?"
        XCTAssertEqual(bed.files.sentFilePaths.count, 1)
        let fileTag = ForwardLine.readTag(hex: try XCTUnwrap(bed.files.sentFileIds.first?.fileIdHex, "the file went with no id"))
        XCTAssertEqual(fileTag.kind, .forward)
        XCTAssertEqual(fileTag.index, ForwardLine.fileIndex)
        XCTAssertEqual(bed.chats.sentAlbumCaptions.map { $0.text }, [line])
        XCTAssertTrue(ForwardLine.isLineOfPersonFile(fileHex: bed.files.sentFileIds.first?.fileIdHex,
                                                     textHex: bed.chats.sentAlbumCaptions.first?.messageIdHex),
                      "the line is not tied to its file")
        XCTAssertEqual(bed.chats.sent, ["\u{21AA} Forwarded from Amina\nSalam"])
        XCTAssertEqual(bed.objects.captions, 0, "a line is no caption marked so")
        let deadline = Date().addingTimeInterval(10)
        while bed.groups.sent.count < 2 && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertEqual(bed.groups.sentFilePaths.count, 1)
        XCTAssertTrue(ForwardLine.saysALineFollows(bed.groups.sentFileMsgIds.first ?? nil), "the group's file says no line follows")
        XCTAssertEqual(bed.groups.sent, [line, "\u{21AA} Forwarded from Amina\nSalam"])

        let written = expectation(description: "Saved Messages wrote the forward")
        SavedMessagesQueue.shared.afterAll { written.fulfill() }
        wait(for: [written], timeout: 10)
        XCTAssertEqual(bed.objects.savedFiles, 1)
        XCTAssertTrue(ForwardLine.saysALineFollows(bed.objects.savedFileIds.first ?? nil), "the copy says no line follows")
        XCTAssertEqual(bed.objects.saved, [line, "\u{21AA} Forwarded from Amina\nSalam"])
        XCTAssertTrue(late.isEmpty, late.joined(separator: "\n"))
    }

    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a file of ours goes to people under our name
    /// and into Saved Messages as it is, with no line; a file that came with a line, picked with it, goes under the name
    /// of the one it came from, whatever its line says, and a forward of ours goes on with the line it went with.
    func testAFileGoesWithTheLineItsRowWrites() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let photo = try bed.photo(in: aminaChat, from: amina, test: self)
        let forward = try XCTUnwrap(ForwardLine.newForwardId())
        let theirLine = try bed.text("\u{21AA} Forwarded from Bilal\nThe sea", in: aminaChat, from: amina,
                                     id: try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.lineIndex)))
        let mine = try bed.photo(in: aminaChat, from: nil, test: self)
        let ours = try bed.photo(in: aminaChat, from: nil, test: self)
        let ourLine = try bed.text("\u{21AA} Forwarded from Bilal\nThe dune", in: aminaChat, from: nil)
        guard case .lined = MessageForwarder.picked(photo, caption: nil, line: theirLine) else {
            return XCTFail("a file with its line is picked with it")
        }
        let targets = MessageForwarder.targets(manager: bed.manager)
        let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
        let chosen = ["Amina", "Saved Messages"].compactMap { title in targets.first { $0.chat.title == title }?.chat }
        XCTAssertEqual(chosen.count, 2)
        let result = MessageForwarder.send([.message(mine),
                                            MessageForwarder.picked(photo, caption: nil, line: theirLine),
                                            MessageForwarder.picked(ours, caption: nil, line: ourLine)],
                                           to: chosen, comment: "", targets: byId, manager: bed.manager, late: { _, _ in })
        XCTAssertTrue(result.sound)
        XCTAssertEqual(bed.chats.sentAlbumCaptions.map { $0.text },
                       ["\u{21AA} Forwarded from Yusuf", "\u{21AA} Forwarded from Amina\nThe sea",
                        "\u{21AA} Forwarded from Bilal\nThe dune"])
        let ids = bed.files.sentFileIds.map { $0.fileIdHex }
        XCTAssertEqual(ids.count, 3)
        for (file, line) in zip(ids, bed.chats.sentAlbumCaptions.map { $0.messageIdHex }) {
            XCTAssertTrue(ForwardLine.isLineOfPersonFile(fileHex: file, textHex: line), "a line is not tied to its file")
        }
        XCTAssertEqual(Set(ids.compactMap { ForwardLine.readTag(hex: $0).forwardId }).count, 3, "two files share a forward id")

        let written = expectation(description: "Saved Messages wrote the forward")
        SavedMessagesQueue.shared.afterAll { written.fulfill() }
        wait(for: [written], timeout: 10)
        XCTAssertEqual(bed.objects.savedFiles, 3)
        XCTAssertEqual(bed.objects.savedFileIds.map { ForwardLine.saysALineFollows($0) }, [false, true, true],
                       "only a file with a line is kept with the tag that says so")
        XCTAssertEqual(bed.objects.saved, ["\u{21AA} Forwarded from Amina\nThe sea", "\u{21AA} Forwarded from Bilal\nThe dune"])
    }

    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): an album forwarded with its line goes under
    /// the tags of a new album that say so (flags bit 1), its caption its line, tied to it by the album's caption tag.
    func testAnAlbumGoesWithItsLineUnderTagsThatSaySo() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let first = try bed.photo(in: aminaChat, from: amina, test: self)
        let second = try bed.photo(in: aminaChat, from: amina, test: self)
        let line = "\u{21AA} Forwarded from Amina\nThe garden"
        XCTAssertTrue(MessageForwarder.forwardAlbum([first, second], caption: line, isLine: true, to: aminaChat,
                                                    manager: bed.manager))
        let ids = bed.files.sentFileIds.map { $0.fileIdHex }
        XCTAssertEqual(ids.count, 2)
        for id in ids {
            XCTAssertNotNil(MediaAlbum.readTag(id, at: .file), "an item went with no album tag")
            XCTAssertTrue(ForwardLine.readTag(hex: id).forwarded, "an item does not say it was forwarded")
        }
        XCTAssertEqual(bed.chats.sentAlbumCaptions.map { $0.text }, [line])
        let caption = try XCTUnwrap(bed.chats.sentAlbumCaptions.first?.messageIdHex)
        XCTAssertTrue(ForwardLine.readTag(hex: caption).forwarded, "the caption does not say it is the album's line")
        XCTAssertEqual(MediaAlbum.readTag(caption, at: .text)?.album, MediaAlbum.readTag(ids.first ?? nil, at: .file)?.album)
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1, the glue "tied" of tools/forwards): a forward of a file
    /// sends it under the forward tag of a new forward id and its line right after it under the tag of the line, of the
    /// same forward id, a new one at each forward; a circle under a new circle tag of its length and side that says so
    /// and carries the forward id of its line. An album: testAnAlbumGoesWithItsLineUnderTagsThatSaySo; a file without a
    /// line (ours into Saved Messages): testAFileGoesWithTheLineItsRowWrites.
    func testAForwardedFileGoesWithItsLineTiedToItByItsTag() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let photo = try bed.photo(in: aminaChat, from: amina, test: self)
        let circleTag = try XCTUnwrap(VideoMessage.newTagHex(durationMs: 4_000))
        let circle = try bed.circle(in: aminaChat, from: amina, tag: circleTag, test: self)
        for file in [photo, photo, circle] {
            XCTAssertTrue(MessageForwarder.forwardWithLine(file, line: nil, caption: nil, to: aminaChat,
                                                           manager: bed.manager), "a forward did not go")
        }
        let files = bed.files.sentFileIds.map { $0.fileIdHex }
        let lines = bed.chats.sentAlbumCaptions
        XCTAssertEqual(files.count, 3)
        XCTAssertEqual(lines.map { $0.text }, [String](repeating: "\u{21AA} Forwarded from Amina", count: 3),
                       "a file goes without its line right after it")
        guard files.count == 3, lines.count == 3 else {
            return
        }
        for (file, line) in zip(files, lines.map { $0.messageIdHex }) {
            let fileTag = ForwardLine.readTag(hex: file)
            let lineTag = ForwardLine.readTag(hex: line)
            XCTAssertEqual(lineTag.kind, .forward, "the line goes under no forward tag")
            XCTAssertEqual(lineTag.index, ForwardLine.lineIndex, "the line goes under the tag of a file")
            XCTAssertTrue(fileTag.forwarded, "the file does not say a line follows")
            XCTAssertNotNil(lineTag.forwardId)
            XCTAssertEqual(fileTag.forwardId, lineTag.forwardId, "a file and its line have two forward ids")
            XCTAssertTrue(ForwardLine.isLineOfPersonFile(fileHex: file, textHex: line),
                          "a line is not tied to its file")
        }
        let first = ForwardLine.readTag(hex: files[0])
        XCTAssertEqual(first.kind, .forward)
        XCTAssertEqual(first.index, ForwardLine.fileIndex)
        XCTAssertNotEqual(first.forwardId, ForwardLine.readTag(hex: files[1]).forwardId,
                          "two forwards share a forward id")
        let round = try XCTUnwrap(files[2])
        XCTAssertEqual(ForwardLine.readTag(hex: round).kind, .circle, "a circle forwarded goes as no circle")
        let read = try XCTUnwrap(VideoMessage.readTag(hex: round), "a reader of circles does not take it")
        XCTAssertEqual(read.durationMs, 4_000)
        XCTAssertNotEqual(round.uppercased(), circleTag.uppercased(), "a circle forwarded is not a new circle")
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): in a group what comes after an album of one Send waits
    /// for the album's line, its caption, which waits for the offer of its last item: the core gets an album, its
    /// line, and only then what comes next, another album or a file, so that none of them takes the line of another
    /// (the group takes the first text of their author after a file as its line). Whether the core holds the line
    /// written ahead or gets it once the offer went.
    func testInAGroupWhatComesAfterAnAlbumWaitsForItsLine() throws {
        for holds in [false, true] {
            let bed = try PickerBed(test: self)
            bed.groups.holds = holds
            let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
            let aminaChat = try bed.chat(with: amina, latest: 2000)
            _ = try bed.group(named: "Lessons", number: 3, latest: 3000)
            let garden = try bed.album(of: amina, words: "The garden", in: aminaChat, test: self)
            let sea = try bed.album(of: amina, words: "The sea", in: aminaChat, test: self)
            let photo = try bed.photo(in: aminaChat, from: amina, test: self)
            let targets = MessageForwarder.targets(manager: bed.manager)
            let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
            let lessons = try XCTUnwrap(targets.first { $0.chat.title == "Lessons" }?.chat)
            let result = MessageForwarder.send([.album(garden), .album(sea), .message(photo)], to: [lessons],
                                               comment: "", targets: byId, manager: bed.manager, late: { _, _ in })
            XCTAssertTrue(result.sound)
            bed.waitForGroup(handed: 8)
            XCTAssertEqual(bed.groupSaid, ["file", "file", "\u{21AA} Forwarded from Amina\nThe garden",
                                           "file", "file", "\u{21AA} Forwarded from Amina\nThe sea",
                                           "file", "\u{21AA} Forwarded from Amina"],
                           "something came between an album and its line (the core holds: \(holds))")
            let files = bed.groups.handed.filter { $0.kind == "file" }.map { ForwardLine.readTag(hex: $0.value) }
            XCTAssertEqual(files.map { $0.kind }, [.album, .album, .album, .album, .forward])
            XCTAssertTrue(files.allSatisfy { $0.forwarded }, "a file does not say its line follows")
            XCTAssertFalse(bed.groups.releasesWake.contains(true), "a line woke the away contacts")
        }
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): an album of a line that goes as files of their own
    /// (one item alone here, or more than an album holds) sends each with a line of its own tied to it by its tag:
    /// the header over each, the album's words in the line of the last, as an album's caption goes with its last
    /// file; in a group each file's line right after it, before the next file. They went as files with no tag, the
    /// line a text after them.
    func testAnAlbumThatGoesAsFilesSendsEachWithItsLine() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let lessons = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let header = "\u{21AA} Forwarded from Amina"
        let line = header + "\nThe garden"
        let one = try bed.photo(in: aminaChat, from: amina, test: self)
        var many: [OCTMessageAbstract] = []
        for _ in 0...MediaAlbum.maxCount {
            many.append(try bed.photo(in: aminaChat, from: amina, test: self))
        }
        for items in [[one], many] {
            XCTAssertTrue(MessageForwarder.forwardAlbum(items, caption: line, isLine: true, header: header,
                                                        to: aminaChat, manager: bed.manager))
        }
        let files = bed.files.sentFileIds.map { $0.fileIdHex }
        let lines = bed.chats.sentAlbumCaptions
        XCTAssertEqual(lines.map { $0.text }, [line] + [String](repeating: header, count: MediaAlbum.maxCount) + [line])
        XCTAssertEqual(files.count, lines.count)
        for (file, said) in zip(files, lines) {
            XCTAssertTrue(ForwardLine.isLineOfPersonFile(fileHex: file, textHex: said.messageIdHex),
                          "a file goes without its line tied to it")
        }
        XCTAssertTrue(bed.chats.sent.isEmpty, "a line went as a text of its own: \(bed.chats.sent)")

        var went = false
        XCTAssertTrue(MessageForwarder.forwardAlbum(many, caption: line, isLine: true, header: header, to: lessons,
                                                    manager: bed.manager, then: { went = true }))
        bed.waitForGroup(handed: 2 * many.count)
        let deadline = Date().addingTimeInterval(5)
        while !went && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertTrue(went, "the rest of the forward never goes")
        let alone = [[String]](repeating: ["file", header], count: MediaAlbum.maxCount).flatMap { $0 }
        XCTAssertEqual(bed.groupSaid, alone + ["file", line], "a file and its line went apart in the group")
        XCTAssertTrue(bed.groups.sentFileMsgIds.allSatisfy { ForwardLine.saysALineFollows($0) },
                      "a file in the group does not say its line follows")
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1, docs/MEDIA-METADATA.md section 6): a photo of a forward
    /// that cannot be cleaned does not go, and the question after the forward hears of the line it was to go with:
    /// the line of a file, the album's line for the last item of an album that goes item by item. Sent as a file it
    /// goes as it is, with that line tied to it as the line of any file forwarded is; in a group each file's line
    /// right after it, before the next file. One without a line goes alone, as before. It went without its line.
    func testAPhotoThatCannotBeCleanedGoesAsAFileWithItsLine() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let lessons = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let header = "\u{21AA} Forwarded from Amina"
        let line = header + "\nThe garden"
        let sunset = try bed.uncleanPhoto("sunset.jpg", in: aminaChat, from: amina, test: self)
        let dawn = try bed.uncleanPhoto("dawn.jpg", in: aminaChat, from: amina, test: self)
        let photo = try bed.photo(in: aminaChat, from: amina, test: self)

        var heard: [(file: String, line: String?)] = []
        let hear: MessageForwarder.Unprepared = { heard.append((file: $0.uniqueIdentifier, line: $1)) }
        XCTAssertFalse(MessageForwarder.forwardWithLine(sunset, line: nil, caption: nil, to: aminaChat,
                                                        manager: bed.manager, unprepared: hear))
        XCTAssertTrue(MessageForwarder.forwardAlbum([photo, dawn], caption: line, isLine: true, header: header,
                                                    to: aminaChat, manager: bed.manager, unprepared: hear))
        XCTAssertEqual(heard.map { $0.file }, [sunset.uniqueIdentifier, dawn.uniqueIdentifier])
        XCTAssertEqual(heard.map { $0.line }, [header, line], "the question hears of no line a file was to go with")
        let filesBefore = bed.files.sentFileIds.count
        let linesBefore = bed.chats.sentAlbumCaptions.count

        XCTAssertTrue(MessageForwarder.sendAsFiles([(message: sunset, chat: aminaChat, title: "Amina", line: header),
                                                    (message: sunset, chat: lessons, title: "Lessons", line: header),
                                                    (message: dawn, chat: lessons, title: "Lessons", line: line),
                                                    (message: dawn, chat: aminaChat, title: "Amina", line: nil)],
                                                   manager: bed.manager, late: { _, _ in }))
        bed.waitForGroup(handed: 4)
        let deadline = Date().addingTimeInterval(5)
        while bed.files.sentFileIds.count < filesBefore + 2 && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertEqual(bed.groupSaid, ["file", header, "file", line], "a file sent as a file went apart from its line")
        XCTAssertTrue(bed.groups.sentFileMsgIds.allSatisfy { ForwardLine.saysALineFollows($0) },
                      "a file sent as a file in the group does not say its line follows")
        let files = Array(bed.files.sentFileIds.dropFirst(filesBefore))
        let lines = Array(bed.chats.sentAlbumCaptions.dropFirst(linesBefore))
        XCTAssertEqual(files.count, 2)
        XCTAssertEqual(lines.map { $0.text }, [header], "a file sent as a file went without its line")
        XCTAssertTrue(ForwardLine.isLineOfPersonFile(fileHex: files.first?.fileIdHex,
                                                     textHex: lines.first?.messageIdHex),
                      "a file sent as a file goes without its line tied to it")
        XCTAssertNil(files.last?.fileIdHex, "a file without a line went under the tag of a forward")
        for sent in files {
            let bytes = try Data(contentsOf: URL(fileURLWithPath: sent.file))
            XCTAssertTrue(String(decoding: bytes, as: UTF8.self).hasPrefix("not a picture"),
                          "a file did not go as it is")
        }
    }

    /// KHANDAQ (16.12.2026, docs/PUSH_PREVIEWS.md): in a group the line of a file that fits one message wakes nobody,
    /// however long (here past the 900 bytes of a wake), and the wake of its file says whom it names (fn); a line
    /// longer than one message wakes as any text, and the wake of its file says nothing of a line. It woke nobody
    /// either way.
    func testInAGroupALineLongerThanOneMessageWakesAsAnyText() throws {
        let bed = try PickerBed(test: self)
        bed.groups.holds = true
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let lessons = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let header = "\u{21AA} Forwarded from Amina\n"
        let fits = header + String(repeating: "The sea ", count: 120)
        let long = header + String(repeating: "The sea ", count: 180)
        XCTAssertGreaterThan(fits.utf8.count, 900)
        XCTAssertTrue(MediaAlbum.captionFits(fits))
        XCTAssertFalse(MediaAlbum.captionFits(long))
        for (line, wakes) in [(fits, false), (long, true)] {
            let photo = try bed.photo(in: aminaChat, from: amina, test: self)
            let forwardId = try XCTUnwrap(ForwardLine.newForwardId())
            let lineTag = try XCTUnwrap(ForwardLine.tagHex(forwardId: forwardId, index: ForwardLine.lineIndex))
            var went = false
            XCTAssertTrue(MessageForwarder.forward(photo, line: line, forwardId: forwardId, lineTag: lineTag,
                                                   to: lessons, manager: bed.manager, failed: nil, unprepared: nil,
                                                   then: { went = true }))
            // Whom the wake of the file names, read as the file is handed over and through the app's own copy of
            // objcTox (SpaceObjcToxHeld): this bundle has a copy of its own, which the app never writes to.
            let fileTag = try XCTUnwrap(bed.groups.sentFileMsgIds.last ?? nil, "the file went with no id")
            let named = SpaceObjcToxHeld.forwardWakeName(of: fileTag)
            let deadline = Date().addingTimeInterval(10)
            while !went && Date() < deadline {
                RunLoop.main.run(until: Date().addingTimeInterval(0.05))
            }
            XCTAssertTrue(went, "the line never went")
            XCTAssertEqual(bed.groups.releasesWake.last, wakes,
                           "the line of \(line.utf8.count) bytes woke as it should not")
            if wakes {
                XCTAssertNil(named, "the wake of the file names a line that wakes on its own")
            }
            else {
                XCTAssertEqual(named, "Amina", "the wake of the file does not name whom its line came from")
            }
        }
    }

    /// KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 29.12.2026): in a group whose core writes
    /// no caption ahead, the caption of a photo forwarded with it, the line of a file and the caption of an album go to
    /// the core first as a caption under rule 7 once the offer of their file went: under that file, by the id its
    /// offer told, the last file of an album, in the parts they go in, each waking as before, a line longer than one
    /// message as any text and the rest nobody. The core taking them, none goes as a text.
    func testInAGroupACaptionWhoseRowsWereNotWrittenGoesUnderRule7UnderItsFile() throws {
        let bed = try PickerBed(test: self)
        bed.groups.offersRows = true
        bed.groups.takesUnderRule7 = true
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let lessons = try bed.group(named: "Lessons", number: 3, latest: 3000)
        var went = 0
        let waitForIt = { (count: Int) in
            let deadline = Date().addingTimeInterval(10)
            while went < count && Date() < deadline {
                RunLoop.main.run(until: Date().addingTimeInterval(0.05))
            }
        }

        let photo = try bed.photo(in: aminaChat, from: amina, test: self)
        let caption = try bed.text("How is your winter going?", in: aminaChat, from: amina)
        XCTAssertTrue(MessageForwarder.forward(photo, caption: caption, to: lessons, manager: bed.manager,
                                               then: { went += 1 }))
        waitForIt(1)
        let header = "\u{21AA} Forwarded from Amina\n"
        for (index, line) in [header + "The sea", header + String(repeating: "The sea ", count: 180)].enumerated() {
            let file = try bed.photo(in: aminaChat, from: amina, test: self)
            let forwardId = try XCTUnwrap(ForwardLine.newForwardId())
            let lineTag = try XCTUnwrap(ForwardLine.tagHex(forwardId: forwardId, index: ForwardLine.lineIndex))
            XCTAssertTrue(MessageForwarder.forward(file, line: line, forwardId: forwardId, lineTag: lineTag,
                                                   to: lessons, manager: bed.manager, failed: nil, unprepared: nil,
                                                   then: { went += 1 }))
            waitForIt(2 + index)
        }
        let items = [try bed.photo(in: aminaChat, from: amina, test: self),
                     try bed.photo(in: aminaChat, from: amina, test: self)]
        XCTAssertTrue(MessageForwarder.forwardAlbum(items, caption: "Our trip", to: lessons, manager: bed.manager,
                                                    then: { went += 1 }))
        waitForIt(4)

        XCTAssertEqual(went, 4, "a forward did not end")
        let said = bed.groups.rule7Captions.map { taken -> String in
            let file = bed.groups.rowIds.firstIndex(of: taken.file).map { "\($0)" } ?? "none"
            return "\(taken.parts.count) under file \(file), " + (taken.wakeAway ? "waking" : "waking nobody")
        }
        XCTAssertEqual(said + ["texts \(bed.groups.sent.count)"],
                       ["1 under file 0, waking nobody", "1 under file 1, waking nobody", "2 under file 2, waking",
                        "1 under file 4, waking nobody", "texts 0"],
                       "a caption did not go to the core under rule 7 under its file")
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): what comes after an album in a group goes on when the
    /// album has no line to wait for: its line longer than one message, which goes after it as plain text, or an
    /// album the group refused on the spot.
    func testInAGroupTheRestGoesOnWhenAnAlbumHasNoLineToWaitFor() throws {
        for refusing in [false, true] {
            let bed = try PickerBed(test: self)
            bed.groups.refusesFiles = refusing
            let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
            let aminaChat = try bed.chat(with: amina, latest: 2000)
            _ = try bed.group(named: "Lessons", number: 3, latest: 3000)
            let words = refusing ? "The garden" : String(repeating: "The garden ", count: 130)
            let garden = try bed.album(of: amina, words: words, in: aminaChat, test: self)
            let photo = try bed.photo(in: aminaChat, from: amina, test: self)
            let targets = MessageForwarder.targets(manager: bed.manager)
            let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
            let lessons = try XCTUnwrap(targets.first { $0.chat.title == "Lessons" }?.chat)
            _ = MessageForwarder.send([.album(garden), .message(photo)], to: [lessons], comment: "", targets: byId,
                                      manager: bed.manager, late: { _, _ in })
            let deadline = Date().addingTimeInterval(10)
            while bed.groups.handed.filter({ $0.kind == "file" }).count < (refusing ? 2 : 3) && Date() < deadline {
                RunLoop.main.run(until: Date().addingTimeInterval(0.05))
            }
            let files = bed.groups.handed.filter { $0.kind == "file" }.map { ForwardLine.readTag(hex: $0.value) }
            XCTAssertEqual(files.last?.kind, .forward, "the photo after the album never went (refused: \(refusing))")
            if !refusing {
                let photoAt = try XCTUnwrap(bed.groups.handed.lastIndex { $0.kind == "file" })
                let longLine = "\u{21AA} Forwarded from Amina\nThe"
                XCTAssertTrue(bed.groups.handed[..<photoAt].contains { $0.value.hasPrefix(longLine) },
                              "the long line of the album went after the next file")
            }
        }
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1, G5): an album forwarded into Saved Messages is kept as an
    /// album, as Android and the desktop keep one: its items under the tags of a new album, its caption the note after
    /// them under the tag of its caption; one of somebody else with its line, under tags that say so, one of ours with
    /// its words, under tags that do not. It was kept as its files and its words, with no line.
    func testAnAlbumIsKeptInSavedMessagesAsAnAlbumWithItsLine() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let theirs = try bed.album(of: amina, words: "The garden", in: aminaChat, test: self)
        let ours = try bed.album(of: nil, words: "Our trip", in: aminaChat, test: self)
        let targets = MessageForwarder.targets(manager: bed.manager)
        let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
        let saved = try XCTUnwrap(targets.first { $0.chat.title == "Saved Messages" }?.chat)
        let result = MessageForwarder.send([.album(theirs), .album(ours)], to: [saved], comment: "", targets: byId,
                                           manager: bed.manager, late: { _, _ in })
        XCTAssertTrue(result.sound)
        let written = expectation(description: "Saved Messages wrote the forward")
        SavedMessagesQueue.shared.afterAll { written.fulfill() }
        wait(for: [written], timeout: 10)

        XCTAssertEqual(bed.objects.saved, ["\u{21AA} Forwarded from Amina\nThe garden", "Our trip"])
        let files = bed.objects.savedFileIds
        let notes = bed.objects.savedTextIds
        XCTAssertEqual(files.count, 4)
        XCTAssertEqual(notes.count, 2)
        guard files.count == 4, notes.count == 2 else {
            return
        }
        for (album, forwarded) in [(0, true), (1, false)] {
            let kept = try XCTUnwrap(MediaAlbum.readTag(notes[album], at: .text), "a caption kept under no tag of one")
            XCTAssertEqual(ForwardLine.readTag(hex: notes[album]).forwarded, forwarded, "the caption of album \(album)")
            for item in files[(album * 2)..<(album * 2 + 2)] {
                XCTAssertEqual(MediaAlbum.readTag(item, at: .file)?.album, kept.album,
                               "an item kept apart from its album")
                XCTAssertEqual(ForwardLine.readTag(hex: item).forwarded, forwarded, "an item of album \(album)")
            }
        }
        let first = MediaAlbum.readTag(theirs.anchor.messageFile?.fileIdHex, at: .file)?.album
        XCTAssertNotEqual(MediaAlbum.readTag(notes[0], at: .text)?.album, first, "kept under the id it came with")
    }

    /// KHANDAQ (inbox #153, G9): the choice of Select goes in the order of the log, the oldest first: the newest message
    /// is at storage index 0 and at the row 0 of a group, and the choice went the newest first.
    func testTheChoiceOfSelectGoesTheOldestFirst() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let older = try bed.text("First", in: aminaChat, from: amina)
        let newer = try bed.text("Second", in: aminaChat, from: amina)
        let entries = ChatPrivateController.oldestFirst([(message: newer, storageIndex: 0), (message: older, storageIndex: 1)])
        XCTAssertEqual(entries.map { $0.storageIndex }, [1, 0])
        XCTAssertEqual(ChatGroupController.oldestFirst([IndexPath(row: 0, section: 0), IndexPath(row: 4, section: 0),
                                                        IndexPath(row: 2, section: 0)]).map { $0.row }, [4, 2, 0])
    }

    /// KHANDAQ (inbox #153, design/DESIGN.md "Pinned messages"): the plate of a pinned photo says the caption under it,
    /// as its bubble does; one without a caption says what it said before.
    func testThePlateOfAPinnedPictureSaysItsCaption() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let photo = try bed.photo(in: aminaChat, from: amina, test: self)
        let caption = try bed.text("How is your winter going?", in: aminaChat, from: amina)
        XCTAssertEqual(ChatPrivateController.pinnedPreview(for: photo, caption: caption), "How is your winter going?")
        XCTAssertEqual(ChatGroupController.pinnedPreview(for: photo, caption: caption), "How is your winter going?")
        XCTAssertEqual(ChatPrivateController.pinnedPreview(for: photo), "winter.png")
        XCTAssertEqual(ChatPrivateController.pinnedPreview(for: caption, caption: nil), "How is your winter going?")
    }

    /// KHANDAQ (MED-14, docs/LARGE-FILES.md section 2): an empty file forwarded is refused for each chat by its name,
    /// to a person and in a group, before the core takes it, and nothing of it goes, its line neither; the photo after
    /// it goes with its line, and its sound plays.
    func testAnEmptyFileForwardedIsRefusedByItsNameAndTheFileAfterItGoes() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        _ = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let empty = try bed.document("notes.txt", bytes: 0, in: aminaChat, from: amina, test: self)
        let photo = try bed.photo(in: aminaChat, from: amina, test: self)

        let targets = MessageForwarder.targets(manager: bed.manager)
        let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
        let chosen = ["Lessons", "Amina"].compactMap { title in targets.first { $0.chat.title == title }?.chat }
        XCTAssertEqual(chosen.count, 2)
        var late: [String] = []
        let result = MessageForwarder.send([.message(empty), .message(photo)], to: chosen, comment: "", targets: byId,
                                           manager: bed.manager,
                                           late: { title, reason in late.append(title + ": " + reason) })

        let words = "\u{2068}notes.txt\u{2069} is empty: there is nothing to send."
        XCTAssertEqual(result.lines.filter { $0.kind == .notSent }.map { $0.title + ": " + $0.refusal }.sorted(),
                       ["Amina: " + words, "Lessons: " + words])
        XCTAssertTrue(result.sound, "the photo after it went")
        let line = "\u{21AA} Forwarded from Amina"
        XCTAssertEqual(bed.files.sentFilePaths.count, 1, "the empty file went to the person")
        XCTAssertFalse(bed.files.sentFilePaths.contains { $0.hasSuffix("notes.txt") },
                       "the empty file went to the person")
        XCTAssertEqual(bed.chats.sentAlbumCaptions.map { $0.text }, [line])
        let deadline = Date().addingTimeInterval(10)
        while bed.groups.sent.isEmpty && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertEqual(bed.groups.sentFilePaths.count, 1, "the empty file was handed to the group")
        XCTAssertFalse(bed.groups.sentFilePaths.contains { $0.hasSuffix("notes.txt") },
                       "the empty file was handed to the group")
        XCTAssertEqual(bed.groups.sent, [line])
        XCTAssertTrue(late.isEmpty, late.joined(separator: "\n"))
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1, docs/DESIGN-forward-multi.md section 6): an album forwarded to a group
    /// whose first item the core refused on the spot, for the group or for its size, goes nowhere, as on Android: no
    /// item and not its line, longer than an album's caption, which went after it in parts as a text of ours with no
    /// file; the chat is named, a file over the limit by its name, its size and the limit, as Android names it, and the
    /// sound of a send does not play. Before, the album was said to have gone.
    func testAnAlbumWhoseFirstItemTheGroupRefusedGoesNowhereAndItsChatIsNamed() throws {
        for refusal in [Self.refusedForTheGroup, Self.refusedForItsSize] {
            let bed = try PickerBed(test: self)
            bed.groups.refusesFiles = true
            bed.groups.fileRefusal = refusal
            let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
            let aminaChat = try bed.chat(with: amina, latest: 2000)
            _ = try bed.group(named: "Lessons", number: 3, latest: 3000)
            let garden = try bed.album(of: amina, words: String(repeating: "The garden ", count: 130), in: aminaChat,
                                       test: self)
            let targets = MessageForwarder.targets(manager: bed.manager)
            let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
            let lessons = try XCTUnwrap(targets.first { $0.chat.title == "Lessons" }?.chat)
            var late: [String] = []
            let result = MessageForwarder.send([.album(garden)], to: [lessons], comment: "", targets: byId,
                                               manager: bed.manager,
                                               late: { title, reason in late.append(title + ": " + reason) })
            RunLoop.main.run(until: Date().addingTimeInterval(0.5))

            let cause = refusal.domain
            XCTAssertEqual(bed.groupSaid, ["file"], "more than the item refused was handed over (\(cause))")
            XCTAssertEqual(bed.groups.sent, [], "the line of an album that went nowhere went (\(cause))")
            XCTAssertEqual(result.lines.filter { $0.kind == .notSent }.map { $0.title + ": " + $0.refusal },
                           ["Lessons: " + (try Self.refusalWords(refusal, of: bed))],
                           "the chat the album did not go to is not named with why (\(cause))")
            XCTAssertFalse(result.sound, "the sound of a send played for an album that went nowhere (\(cause))")
            XCTAssertTrue(late.isEmpty, late.joined(separator: "\n"))
        }
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1, docs/DESIGN-forward-multi.md section 6, G4): an album forwarded to a
    /// group whose second item the core refused on the spot goes as far as it went: its first item, then its line
    /// longer than an album's caption, in parts of their own as the caption of a file that went; the chat is named
    /// with why, as for a file forwarded alone. Nothing named it.
    func testAnAlbumWhoseSecondItemTheGroupRefusedNamesItsChat() throws {
        for refusal in [Self.refusedForTheGroup, Self.refusedForItsSize] {
            let bed = try PickerBed(test: self)
            bed.groups.refusesFiles = true
            bed.groups.refusesFilesFrom = 1
            bed.groups.fileRefusal = refusal
            let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
            let aminaChat = try bed.chat(with: amina, latest: 2000)
            _ = try bed.group(named: "Lessons", number: 3, latest: 3000)
            let garden = try bed.album(of: amina, words: String(repeating: "The garden ", count: 130), in: aminaChat,
                                       test: self)
            let targets = MessageForwarder.targets(manager: bed.manager)
            let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
            let lessons = try XCTUnwrap(targets.first { $0.chat.title == "Lessons" }?.chat)
            var late: [String] = []
            let result = MessageForwarder.send([.album(garden)], to: [lessons], comment: "", targets: byId,
                                               manager: bed.manager,
                                               late: { title, reason in late.append(title + ": " + reason) })
            RunLoop.main.run(until: Date().addingTimeInterval(0.5))

            let cause = refusal.domain
            XCTAssertEqual(Array(bed.groupSaid.prefix(2)), ["file", "file"], "the album was not handed over (\(cause))")
            XCTAssertTrue(bed.groups.sent.first?.hasPrefix("\u{21AA} Forwarded from Amina\nThe garden") ?? false,
                          "the line did not go after the item that went (\(cause))")
            XCTAssertEqual(late, ["Lessons: " + (try Self.refusalWords(refusal, of: bed))],
                           "the chat is not named with why (\(cause))")
            XCTAssertTrue(result.sound, "its first item went (\(cause))")
        }
    }

    /// KHANDAQ (task 50, docs/DESIGN-forward-multi.md section 6): a file forwarded to a group with its line, which the
    /// core refused on the spot, goes nowhere, its line neither, and the chat is named: a file over the limit by its
    /// name, its size and the limit, as Android names it, where it was said that the file could not be sent; one the
    /// group refused, as a file not sent.
    func testAFileTheGroupRefusedGoesNowhereWithItsLineAndItsChatIsNamedWithWhy() throws {
        for refusal in [Self.refusedForTheGroup, Self.refusedForItsSize] {
            let bed = try PickerBed(test: self)
            bed.groups.refusesFiles = true
            bed.groups.fileRefusal = refusal
            let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
            let aminaChat = try bed.chat(with: amina, latest: 2000)
            _ = try bed.group(named: "Lessons", number: 3, latest: 3000)
            let notes = try bed.document("notes.pdf", bytes: 64, in: aminaChat, from: amina, test: self)
            let targets = MessageForwarder.targets(manager: bed.manager)
            let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
            let lessons = try XCTUnwrap(targets.first { $0.chat.title == "Lessons" }?.chat)
            var late: [String] = []
            _ = MessageForwarder.send([.message(notes)], to: [lessons], comment: "", targets: byId,
                                      manager: bed.manager,
                                      late: { title, reason in late.append(title + ": " + reason) })
            RunLoop.main.run(until: Date().addingTimeInterval(0.5))

            let cause = refusal.domain
            XCTAssertEqual(bed.groupSaid, ["file"], "more than the file refused was handed over (\(cause))")
            XCTAssertEqual(late, ["Lessons: " + (try Self.refusalWords(refusal, of: bed))],
                           "the chat is not named with why (\(cause))")
        }
    }

    /// KHANDAQ (task 50): the core's refusals of a file on the spot: for the group (we left it, we may only read) and
    /// for its size (FileTooLarge of OCTNgcGroupFileTransferErrorDomain).
    private static let refusedForTheGroup = NSError(domain: "OCTSubmanagerGroupsErrorDomain", code: 1, userInfo: nil)
    private static let refusedForItsSize = NSError(domain: "OCTNgcGroupFileTransferErrorDomain", code: 1, userInfo: nil)

    /// KHANDAQ (task 50): the words that name a chat whose group refused the first file it refused with `refusal`: one
    /// over the limit by its name, its size and the limit (MED-14), as Android names it; any other as a file not sent.
    private static func refusalWords(_ refusal: NSError, of bed: PickerBed) throws -> String {
        guard refusal === refusedForItsSize else {
            return "Could not send the file."
        }
        let path = try XCTUnwrap(bed.groups.refusedPaths.first, "no file was refused")
        return AirFileLimits.tooLargeText(name: (path as NSString).lastPathComponent,
                                          bytes: AirFileLimits.byteCount(atPath: path),
                                          capBytes: AirFileLimits.groupCapBytes)
    }

    /// G4: a group that refuses what it was handed is named with why, and the others still get theirs.
    func testAChatThatFailsIsNamedAndTheOthersGetTheirs() throws {
        let bed = try PickerBed(test: self, groupsRefuse: true)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        _ = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let text = try bed.text("Salam", in: aminaChat, from: amina)

        let targets = MessageForwarder.targets(manager: bed.manager)
        let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
        let chosen = ["Lessons", "Amina"].compactMap { title in targets.first { $0.chat.title == title }?.chat }
        var late: [String] = []
        let result = MessageForwarder.send([.message(text)], to: chosen, comment: "", targets: byId, manager: bed.manager,
                                           late: { title, reason in late.append(title + ": " + reason) })

        XCTAssertEqual(late, ["Lessons: Could not send the group message."])
        XCTAssertEqual(bed.chats.sent, ["\u{21AA} Forwarded from Amina\nSalam"])
        XCTAssertTrue(result.sound)
        XCTAssertEqual(String(localized: "air_forward_not_sent", NameDisplay.isolate("Lessons"), "Read only"),
                       "Not sent to \(NameDisplay.isolate("Lessons")): Read only")
    }

    /// A message deleted while the picker was open is left out, said once; nothing went, so no sound and no chat opens.
    func testADeletedMessageIsLeftOutAndNothingPlays() throws {
        let bed = try PickerBed(test: self)
        let amina = try bed.friend(name: "Amina", key: String(repeating: "A1", count: 32))
        let aminaChat = try bed.chat(with: amina, latest: 2000)
        let text = try bed.text("Salam", in: aminaChat, from: amina)
        let targets = MessageForwarder.targets(manager: bed.manager)
        let byId = Dictionary(targets.map { ($0.chat.id, $0) }, uniquingKeysWith: { first, _ in first })
        let chosen = targets.filter { $0.chat.title == "Amina" }.map { $0.chat }

        bed.realmManager.realm.beginWriteTransaction()
        bed.realmManager.realm.delete(text)
        try bed.realmManager.realm.commitWriteTransaction()
        let result = MessageForwarder.send([.message(text)], to: chosen, comment: "", targets: byId, manager: bed.manager,
                                           late: { _, _ in })
        XCTAssertTrue(bed.chats.sent.isEmpty)
        XCTAssertFalse(result.sound)
        XCTAssertNil(result.open)
        XCTAssertEqual(MessageForwarder.toastText(result), "A deleted message was not forwarded")
    }

    // MARK: - The Select bar of a group (G3)

    func testTheSelectBarOfAGroupOffersForward() throws {
        let bed = try PickerBed(test: self)
        let lessons = try bed.group(named: "Lessons", number: 3, latest: 3000)
        let objects = OCTSubmanagerObjectsMock(realm: bed.realmManager.realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: bed.realmManager.realm)
        let user = OCTSubmanagerUserMock()
        let delegate = PickerGroupDelegate()
        kept += [bed, bed.groups, objects, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: lessons,
                                         submanagerGroups: bed.groups,
                                         submanagerObjects: objects,
                                         submanagerFriends: friends,
                                         submanagerChats: chats,
                                         submanagerUser: user,
                                         delegate: delegate)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first, "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        self.screen = screen

        let actions = (screen.editMessagesToolbar.items ?? []).compactMap { $0.action }
        XCTAssertTrue(actions.contains(#selector(ChatGroupController.editMessagesForwardButtonPressed)), "\(actions)")
        let item = screen.editMessagesToolbar.items?.first { $0.action == #selector(ChatGroupController.editMessagesForwardButtonPressed) }
        XCTAssertEqual(item?.accessibilityLabel, "Forward")
    }

    // MARK: - Helpers

    private func chat(_ id: String, _ title: String, refusal: String = "") -> ForwardTargets.Chat {
        return ForwardTargets.Chat(id: id, kind: .person, title: title, pinned: false, pinIndex: -1, latestMs: 1,
                                   refusal: refusal, gone: .none)
    }

    fileprivate func temporaryDirectory() throws -> URL {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("forward-picker-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        return directory
    }

    fileprivate func keep(_ object: AnyObject) {
        kept.append(object)
    }
}

// MARK: - A profile that records

/// A profile of the test's own whose core records what it is handed, and whose Saved Messages record what they keep.
private final class PickerBed {
    let realmManager: OCTRealmManager
    let chats: PickerChats
    let groups: PickerGroups
    let objects: PickerObjects
    let manager: PickerManager
    /// KHANDAQ (inbox #153): the files sent to a person.
    let files = OCTSubmanagerFilesMock()

    init(test: ForwardPickerTests, groupsRefuse: Bool = false) throws {
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: try test.temporaryDirectory().appendingPathComponent("profile.realm"),
                                                            encryptionKey: nil))
        let realm: RLMRealm = realmManager.realm
        chats = PickerChats(realm: realm)
        groups = PickerGroups()
        groups.realm = realm
        groups.refuses = groupsRefuse
        objects = PickerObjects(realm: realm)
        let user = OCTSubmanagerUserMock()
        try user.setUserName("Yusuf")
        manager = PickerManager(chats: chats, groups: groups, objects: objects, user: user)
        manager.files = files
        test.keep(realmManager)
        test.keep(manager)
    }

    func friend(name: String, key: String) throws -> OCTFriend {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.name = name
        friend.nickname = ""
        friend.publicKey = key
        friend.capabilities2 = ""
        realmManager.add(friend)
        return friend
    }

    func chat(with friend: OCTFriend, latest: TimeInterval) throws -> OCTChat {
        let chat: OCTChat = realmManager.getOrCreateChat(with: friend)
        realmManager.realm.beginWriteTransaction()
        chat.lastActivityDateInterval = latest
        try realmManager.realm.commitWriteTransaction()
        return chat
    }

    func group(named name: String, number: Int32, latest: TimeInterval) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = number
        chat.groupName = name
        chat.groupChatIdHex = String(repeating: String(format: "%02X", number), count: 32)
        chat.lastActivityDateInterval = latest
        realmManager.add(chat)
        return chat
    }

    /// KHANDAQ (inbox #153): a photo of `friend` in `chat`, here: a small picture in the folder of the test; ours for nil.
    func photo(in chat: OCTChat, from friend: OCTFriend?, test: ForwardPickerTests) throws -> OCTMessageAbstract {
        let size = CGSize(width: 8, height: 8)
        let image = UIGraphicsImageRenderer(size: size).image { context in
            UIColor.gray.setFill()
            context.fill(CGRect(origin: .zero, size: size))
        }
        let url = try test.temporaryDirectory().appendingPathComponent(friend == nil ? "dune.png" : "winter.png")
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: url)
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = url.lastPathComponent
        file.internalSetFilePath(url.path)
        file.fileSize = Int64((try? Data(contentsOf: url))?.count ?? 0)
        file.fileType = .ready
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.messageFile = file
        message.senderUniqueIdentifier = friend?.uniqueIdentifier
        realmManager.add(message)
        return message
    }

    /// KHANDAQ (MED-14): a document `name` of `friend` in `chat`, of `bytes` bytes, in the folder of the test.
    func document(_ name: String, bytes: Int, in chat: OCTChat, from friend: OCTFriend,
                  test: ForwardPickerTests) throws -> OCTMessageAbstract {
        let url = try test.temporaryDirectory().appendingPathComponent(name)
        try Data(repeating: 0x5A, count: bytes).write(to: url)
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.internalSetFilePath(url.path)
        file.fileSize = Int64(bytes)
        file.fileType = .ready
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.messageFile = file
        message.senderUniqueIdentifier = friend.uniqueIdentifier
        realmManager.add(message)
        return message
    }

    /// KHANDAQ (16.12.2026): a "photo" of `friend` in `chat` that cannot be cleaned (docs/MEDIA-METADATA.md section
    /// 6), here: words under the name of a JPEG in the folder of the test, `name`.
    func uncleanPhoto(_ name: String, in chat: OCTChat, from friend: OCTFriend,
                      test: ForwardPickerTests) throws -> OCTMessageAbstract {
        let url = try test.temporaryDirectory().appendingPathComponent(name)
        try Data("not a picture: \(name)".utf8).write(to: url)
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.internalSetFilePath(url.path)
        file.fileSize = Int64((try? Data(contentsOf: url))?.count ?? 0)
        file.fileType = .ready
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.messageFile = file
        message.senderUniqueIdentifier = friend.uniqueIdentifier
        realmManager.add(message)
        return message
    }

    /// KHANDAQ (16.12.2026): a circle of `friend` in `chat` under the circle tag `tag`, here: a clip of a second in
    /// the folder of the test (ShotCircleClip), which a forward cleans as it cleans any circle.
    func circle(in chat: OCTChat, from friend: OCTFriend, tag: String,
                test: ForwardPickerTests) throws -> OCTMessageAbstract {
        let url = try test.temporaryDirectory().appendingPathComponent("circle_1a2b3c4d.mp4")
        try ShotCircleClip.write(to: url, hue: 0.3, seconds: 1)
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = url.lastPathComponent
        file.internalSetFilePath(url.path)
        file.fileSize = Int64((try? Data(contentsOf: url))?.count ?? 0)
        file.fileType = .ready
        file.fileIdHex = tag
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.messageFile = file
        message.senderUniqueIdentifier = friend.uniqueIdentifier
        realmManager.add(message)
        XCTAssertNotNil(VideoMessage.circleTag(of: message), "the circle of the test is no circle")
        return message
    }

    /// KHANDAQ (16.12.2026): an album of two photos of `friend` in `chat`, ours for nil, with `words` as its caption,
    /// as the log reads it.
    func album(of friend: OCTFriend?, words: String, in chat: OCTChat,
               test: ForwardPickerTests) throws -> MediaAlbumLog.Album {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: true))
        let items = [try photo(in: chat, from: friend, test: test), try photo(in: chat, from: friend, test: test)]
        let caption = try text(words, in: chat, from: friend, id: plan.captionId)
        realmManager.realm.beginWriteTransaction()
        for (item, id) in zip(items, plan.itemIds) {
            item.messageFile?.fileIdHex = id
        }
        try realmManager.realm.commitWriteTransaction()
        let grid = MediaAlbum.Grid(anchor: 0, shape: plan.shape, author: friend == nil ? "self" : "them", cells: [0, 1],
                                   caption: 2, items: [0, 1], copies: [])
        return MediaAlbumLog.Album(grid: grid, anchor: items[0], cells: items, items: items, copies: [],
                                   caption: caption)
    }

    /// A text of `friend` in `chat`, ours for nil; `id`, its msgV3 id.
    func text(_ words: String, in chat: OCTChat, from friend: OCTFriend?, id: String? = nil) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.msgv3HashHex = id
        text.isDelivered = true
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.messageText = text
        message.senderUniqueIdentifier = friend?.uniqueIdentifier
        realmManager.add(message)
        return message
    }

    /// KHANDAQ (16.12.2026): runs the main queue until the group was handed `count` files and texts, or 20 s went.
    func waitForGroup(handed count: Int) {
        let deadline = Date().addingTimeInterval(20)
        while groups.handed.count < count && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
    }

    /// KHANDAQ (16.12.2026): what the group was handed, a file as "file", a text as its words.
    var groupSaid: [String] {
        return groups.handed.map { $0.kind == "file" ? "file" : $0.value }
    }
}

private final class PickerManager: NSObject, OCTManager {
    var bootstrap: OCTSubmanagerBootstrap = OCTSubmanagerBootstrapMock()
    var calls: OCTSubmanagerCalls = OCTSubmanagerCallsMock()
    var chats: OCTSubmanagerChats
    var files: OCTSubmanagerFiles = OCTSubmanagerFilesMock()
    var friends: OCTSubmanagerFriends = OCTSubmanagerFriendsMock()
    var groups: OCTSubmanagerGroups
    var objects: OCTSubmanagerObjects
    var user: OCTSubmanagerUser

    init(chats: OCTSubmanagerChats, groups: OCTSubmanagerGroups, objects: OCTSubmanagerObjects, user: OCTSubmanagerUser) {
        self.chats = chats
        self.groups = groups
        self.objects = objects
        self.user = user
        super.init()
    }

    func configuration() -> OCTManagerConfiguration {
        return OCTManagerConfiguration()
    }

    func exportToxSaveFile() throws -> String {
        return ""
    }

    func changeEncryptPassword(_ newPassword: String, oldPassword: String) -> Bool {
        return false
    }

    func isManagerEncrypted(withPassword password: String) -> Bool {
        return false
    }

    /// KHANDAQ (task 10, power P5): the pace of tox_iterate, which these tests do not run.
    func setIdleIteration(allowed: Bool) {}
    func holdToxcorePace() {}
}

/// The core of a person's chat: what it is handed, part by part.
private final class PickerChats: OCTSubmanagerChatsMock {
    private(set) var sent: [String] = []

    override func sendMessageParts(to chat: OCTChat!,
                                   parts: [String]!,
                                   type: OCTToxMessageType,
                                   successBlock userSuccessBlock: ((OCTMessageAbstract?, Int) -> Void)!,
                                   failureBlock userFailureBlock: ((Error?, Int) -> Void)!) {
        sent += parts ?? []
        // KHANDAQ (inbox #153): a row for each part, as the core writes it, so that a caption is marked as one.
        for index in 0..<(parts?.count ?? 0) {
            userSuccessBlock?(try? GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init(), index)
        }
    }
}

/// The core of a group: what it is handed, text by text; one that `refuses` turns every text down.
private final class PickerGroups: OCTSubmanagerGroupsMock {
    private(set) var sent: [String] = []
    var refuses = false
    /// KHANDAQ (16.12.2026): the core holds a caption written ahead (GroupMediaBatch) and lets it go when told; else it
    /// writes none ahead, and the caption goes once the file's offer went.
    var holds = false
    /// KHANDAQ (16.12.2026): the core refuses every file on the spot. KHANDAQ (task 50): with `fileRefusal` (nil for no
    /// word), from the file `refusesFilesFrom` on, counted from 0 over the files it was handed; where each file it
    /// refused was, in `refusedPaths`.
    var refusesFiles = false
    var fileRefusal: NSError?
    var refusesFilesFrom = 0
    private(set) var refusedPaths: [String] = []
    /// KHANDAQ (16.12.2026): what the core was handed, in its order: a file with its id, a text with its words.
    private(set) var handed: [(kind: String, value: String)] = []
    /// KHANDAQ (16.12.2026): whether each release of held rows woke the away contacts.
    private(set) var releasesWake: [Bool] = []
    private var held: [String: [String]] = [:]
    private var heldCount = 0
    /// KHANDAQ (GRP-28, rule 7, 29.12.2026): the offer of each file tells a row of it with the id the core gives it,
    /// the one given in upper case or one of its own, as the core's does; else none, as before. Those ids, in the
    /// order the files were handed over.
    var offersRows = false
    private(set) var rowIds: [String] = []
    /// KHANDAQ (GRP-28, rule 7, 29.12.2026): what the core says to a caption under rule 7, and each it was handed: its
    /// parts, its file, whether it wakes.
    var takesUnderRule7 = false
    private(set) var rule7Captions: [(parts: [String], file: String, wakeAway: Bool)] = []

    override func sendGroupCaptionUnderRule7(withParts parts: [String], ofFileWithMsgIdHex msgIdHex: String,
                                             to chat: OCTChat, wakeAway: Bool) -> Bool {
        rule7Captions.append((parts: parts, file: msgIdHex, wakeAway: wakeAway))
        return takesUnderRule7
    }

    override func sendMessage(to chat: OCTChat!,
                              text: String!,
                              type: OCTToxMessageType,
                              successBlock: ((OCTMessageAbstract?) -> Void)!,
                              failureBlock: ((Error?) -> Void)!) {
        if refuses {
            failureBlock?(nil)
            return
        }
        sent.append(text ?? "")
        handed.append((kind: "text", value: text ?? ""))
    }

    override func addHeldGroupCaption(withParts parts: [String]!, to chat: OCTChat!) -> [String]? {
        guard holds, let parts = parts, !parts.isEmpty else {
            return super.addHeldGroupCaption(withParts: parts, to: chat)
        }
        heldCount += 1
        let identifier = "held-\(heldCount)"
        held[identifier] = parts
        return [identifier]
    }

    override func releaseHeldGroupMessages(withIdentifiers identifiers: [String]!, in chat: OCTChat!, wakeAway: Bool) {
        releasesWake.append(wakeAway)
        for identifier in identifiers ?? [] {
            for part in held.removeValue(forKey: identifier) ?? [] {
                sent.append(part)
                handed.append((kind: "text", value: part))
            }
        }
    }

    override func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        return false
    }

    /// KHANDAQ (inbox #153): a file's offer goes a moment after it was handed over, as the core sends it.
    override func sendFile(atPath filePath: String!, to chat: OCTChat!, moveToUploads: Bool, replyHeader: String?,
                           msgIdHex: String?, offeredBlock: ((OCTMessageAbstract?) -> Void)?,
                           successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        let index = handed.filter { $0.kind == "file" }.count
        handed.append((kind: "file", value: msgIdHex ?? ""))
        if refusesFiles, index >= refusesFilesFrom {
            refusedPaths.append(filePath ?? "")
            failureBlock?(fileRefusal)
            return
        }
        super.sendFile(atPath: filePath, to: chat, moveToUploads: moveToUploads, replyHeader: replyHeader, msgIdHex: msgIdHex,
                       offeredBlock: offeredBlock, successBlock: successBlock, failureBlock: failureBlock)
        let row = offersRows ? offeredRow(of: msgIdHex) : nil
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
            offeredBlock?(row)
        }
    }

    /// KHANDAQ (GRP-28, rule 7, 29.12.2026): the row of a file handed over, with the id the core gives it, kept in
    /// rowIds: `msgIdHex` in upper case, or one of its own.
    private func offeredRow(of msgIdHex: String?) -> OCTMessageAbstract? {
        let id = msgIdHex?.uppercased() ?? String(repeating: "0", count: 62) + String(format: "%02X", rowIds.count + 1)
        rowIds.append(id)
        let file = try? GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file?.groupMsgIdHashHex = id
        let row = try? GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        row?.messageFile = file
        return row
    }
}

/// Saved Messages: what they keep.
private final class PickerObjects: OCTSubmanagerObjectsMock {
    private(set) var saved: [String] = []
    /// KHANDAQ (inbox #153): the files kept, and the texts marked as the caption of a file.
    private(set) var savedFiles = 0
    private(set) var captions = 0
    /// KHANDAQ (inbox #171): the id each file was kept with, in order; nil for none.
    private(set) var savedFileIds: [String?] = []

    /// KHANDAQ (16.12.2026): the msgV3 id each note was kept with, in order; nil for none.
    private(set) var savedTextIds: [String?] = []

    override func addSavedTextMessage(_ text: String!, to chat: OCTChat!) -> OCTMessageAbstract! {
        saved.append(text ?? "")
        savedTextIds.append(nil)
        return nil
    }

    override func addSavedTextMessage(_ text: String!, msgv3HashHex: String?,
                                      to chat: OCTChat!) -> OCTMessageAbstract! {
        saved.append(text ?? "")
        savedTextIds.append(msgv3HashHex)
        return nil
    }

    override func addSavedFileMessage(withPath filePath: String!, fileName: String!, fileSize: OCTToxFileSize,
                                      fileUTI: String?, to chat: OCTChat!) -> OCTMessageAbstract! {
        savedFiles += 1
        savedFileIds.append(nil)
        return nil
    }

    override func addSavedFileMessage(withPath filePath: String!, fileName: String!, fileSize: OCTToxFileSize,
                                      fileUTI: String?, fileIdHex: String?, to chat: OCTChat!) -> OCTMessageAbstract! {
        savedFiles += 1
        savedFileIds.append(fileIdHex)
        return nil
    }

    override func markMessage(asCaption message: OCTMessageAbstract!) {
        captions += 1
    }
}

private final class PickerGroupDelegate: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
