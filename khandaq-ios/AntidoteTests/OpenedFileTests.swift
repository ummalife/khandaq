// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (21.12.2026): a file opened in Khandaq from another app. iOS gives the app a copy of it, which stayed on the
 device when nothing was sent. Cancel and a swipe down take it away at every step (OpenedFileQuestion), so does a chat that
 refused the file, and so do the pages of an import once they are left (LoginCoordinator). What was left behind before
 goes at a start, but neither a file a message shows nor one that has just come (OpenedFileCopies).

 KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): Send to group asks a group with topics for its place, as a
 forward and a share do, and the file goes into it; a topic closed to us since it was chosen takes nothing. Hence the
 rules of the topics for each test (ForumTopicTestCase).
 */
final class OpenedFileTests: ForumTopicTestCase {
    private typealias Bed = ForumTopicBed

    private var directory: URL!
    /// Named as the system's own.
    private var folder: URL!
    private var window: UIWindow!
    private var tabs: UIViewController!
    private var profile: PickProfile!
    private lazy var theme = ThemeAppearance.resolvedTheme()

    private var movedIn: [URL] = []
    /// Whom a file went to, and whether the chat took it.
    private var sent: [String] = []
    /// The place each file handed to a group went with, in their order: nil for none.
    private var placesSent: [ForumTopicPlace?] = []
    private var takes = true

    override func setUpWithError() throws {
        try super.setUpWithError()
        directory = FileManager.default.temporaryDirectory.appendingPathComponent("opened-file-\(UUID().uuidString)", isDirectory: true)
        folder = directory.appendingPathComponent("Inbox", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        profile = try PickProfile()
        try profile.add("Amina", number: 1)
        try profile.addGroup("Book club")
        // In the app's scene: a window of no scene shows nothing over its screen.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        tabs = UIViewController()
        window.rootViewController = tabs
        window.isHidden = false
        window.layoutIfNeeded()
    }

    override func tearDown() {
        window?.rootViewController?.dismiss(animated: false)
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        tabs = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        if let profile = profile {
            try? FileManager.default.removeItem(at: profile.directory)
        }
        profile = nil
        try? FileManager.default.removeItem(at: directory)
        super.tearDown()
    }

    // MARK: - The question

    func testCancelTakesTheCopyAwayAtEveryStep() throws {
        let letter = try ask(about: "letter.pdf")
        XCTAssertEqual(try alert().actions.map { $0.title }, ["file_send_to_contact", "file_send_to_group", "alert_cancel"].map {
            String(localized: $0)
        })
        XCTAssertTrue(isHere(letter))
        try answer("alert_cancel")
        assertGone(letter, "Cancel of the question")

        let save = try ask(about: "amina.tox", isProfile: true)
        try answer("air_share_import_action")
        XCTAssertEqual(try alert().title, String(localized: "import_profile"))
        XCTAssertTrue(isHere(save))
        try answer("alert_cancel")
        assertGone(save, "Cancel of moving a profile in")
        XCTAssertEqual(movedIn, [])

        for step in ["file_send_to_contact", "file_send_to_group"] {
            let file = try ask(about: "letter.pdf")
            try answer(step)
            let list = try self.list()
            XCTAssertTrue(isHere(file))
            (list as? FriendSelectController)?.cancelButtonPressed()
            (list as? GroupSelectController)?.cancelButtonPressed()
            assertGone(file, "Cancel, \(step)")
            waitUntil("the list stayed") { self.tabs.presentedViewController == nil }
        }
        XCTAssertEqual(sent, [])
    }

    /// The list is gone when it hears of the swipe, and what stood under it stays.
    func testASwipeDownTakesTheCopyAway() throws {
        let under = UIViewController()
        tabs.present(under, animated: false)
        for step in ["file_send_to_contact", "file_send_to_group"] {
            let file = try ask(about: "letter.pdf")
            try answer(step)
            let list = try self.list()
            let sheet = try XCTUnwrap(list.navigationController)
            let presentation = try XCTUnwrap(sheet.presentationController)
            XCTAssertTrue(presentation.delegate === list, "nobody hears of a swipe, \(step)")
            sheet.dismiss(animated: false)
            waitUntil("the list stayed") { under.presentedViewController == nil }
            presentation.delegate?.presentationControllerDidDismiss?(presentation)
            assertGone(file, "a swipe down, \(step)")
            XCTAssertTrue(tabs.presentedViewController === under, "the swipe closed what stood under the list, \(step)")
        }
        XCTAssertEqual(sent, [])
    }

    /// It came over the tabs alone: with a screen open over them there was no question, and the copy stayed.
    func testTheQuestionComesOverAScreenThatIsOpen() throws {
        let under = UIViewController()
        tabs.present(under, animated: false)
        let file = try ask(about: "letter.pdf")
        let question = try alert()
        XCTAssertTrue(under.presentedViewController === question)
        try answer("alert_cancel")
        assertGone(file, "Cancel over a screen")
        XCTAssertTrue(tabs.presentedViewController === under)
    }

    func testWithNoPlaceForTheQuestionTheCopyGoes() throws {
        let file = try opened("letter.pdf")
        question(about: file, over: { nil }).ask()
        assertGone(file, "no place for the question")
    }

    // MARK: - The answer

    /// The chat has the file, under its own name; the folder has nothing.
    func testTheChatChosenTakesTheFile() throws {
        for (step, name) in [("file_send_to_contact", "Amina"), ("file_send_to_group", "Book club")] {
            let file = try ask(about: "letter.pdf")
            try answer(step)
            try choose(in: list())
            waitUntil("nothing went, \(step)") { self.sent.last == name }
            XCTAssertNil(tabs.presentedViewController, "the list stands over the chat, \(step)")
            XCTAssertFalse(isHere(file))
            let taken = directory.appendingPathComponent(name + " letter.pdf")
            XCTAssertTrue(isHere(taken), "the file went away with its copy, \(step)")
        }
    }

    /// KHANDAQ (22.12.2026, docs/DESIGN-forward-multi.md G11): Send to group lists the groups we are in: a group we
    /// left is not there, so the file cannot go to it.
    func testSendToGroupListsNoGroupWeLeft() throws {
        let left = try profile.addGroup("Old circle", number: 2)
        try profile.groups.leaveGroupKeepingHistory(in: left)
        let file = try ask(about: "letter.pdf")
        try answer("file_send_to_group")
        let list = try XCTUnwrap(try self.list() as? GroupSelectController)
        XCTAssertEqual(list.shown.map { $0.title }, ["Book club"])
        try choose(in: list)
        waitUntil("nothing went") { self.sent == ["Book club"] }
        assertGone(file, "sent")
    }

    func testAFileTheChatRefusedGoes() throws {
        takes = false
        for step in ["file_send_to_contact", "file_send_to_group"] {
            let file = try ask(about: "letter.pdf")
            try answer(step)
            try choose(in: list())
            assertGone(file, "refused, \(step)")
        }
        XCTAssertEqual(sent, ["Amina", "Book club"])
    }

    /// The pages of the import read it, and let it go themselves.
    func testAProfileToMoveInKeepsItsCopy() throws {
        let save = try ask(about: "amina.tox", isProfile: true)
        try answer("air_share_import_action")
        try answer("air_share_import_verb")
        waitUntil("the import did not start") { self.movedIn == [save] }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
        XCTAssertTrue(isHere(save))
    }

    /// iOS gives the next file of the same name the same place.
    func testAQuestionThatIsOverLeavesTheNextFileAlone() throws {
        let file = try opened("letter.pdf")
        var first: OpenedFileQuestion? = question(about: file)
        let list = FriendSelectController(submanagerObjects: profile.objects)
        first?.friendSelectControllerCancel(list)
        XCTAssertFalse(isHere(file))
        try opened("letter.pdf")
        first?.friendSelectControllerCancel(list)
        first = nil
        XCTAssertTrue(isHere(file), "the end of one question took the file of the next")

        // One whose screens went without an answer.
        var dropped: OpenedFileQuestion? = question(about: file)
        XCTAssertNotNil(dropped)
        dropped = nil
        XCTAssertFalse(isHere(file))
    }

    // MARK: - A group with topics (GRP-16, docs/DESIGN-forward-multi.md section 8)

    /// Send to group asks a group with topics for its place in the sheet of a forward, over the list of groups and
    /// under the group's name: General first, then its topics as their list has them, a topic closed to us dimmed with
    /// why. Nothing goes before a place is chosen, and the copy waits. Before, the file went into General at once.
    func testSendToGroupAsksAGroupWithTopicsForItsPlaceAndSendsNothingBefore() throws {
        let (bed, groups, objects) = try topicProfile("asks")
        let file = try opened("letter.pdf")
        question(about: file, objects: objects, groups: groups).ask()
        try answer("file_send_to_group")
        let list = try XCTUnwrap(try self.list() as? GroupSelectController)
        try choose("Lessons", in: list)
        let sheet = try placeSheet()

        XCTAssertTrue(list.navigationController?.presentedViewController === sheet, "the sheet is not over the list")
        XCTAssertEqual(sheet.groupTitle, "Lessons")
        let offered = ForwardPicker.Place.places(of: bed.chat, groups: groups, objects: objects)
        XCTAssertEqual(sheet.places, offered, "the sheet offers other places than that of a forward")
        XCTAssertEqual(offered.first?.place, .general, "General is not first")
        XCTAssertEqual(offered.filter { !$0.dimmed }.count, 2, "General and Lessons")
        XCTAssertEqual(offered.first { $0.place == .topic(Bed.news) }?.refusal,
                       String(localized: "air_forum_topic_closed"), "News, closed to us")
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.2))
        XCTAssertEqual(sent, [], "the file went before its place was chosen")
        XCTAssertTrue(isHere(file), "the copy went before its place was chosen")
    }

    /// The place chosen closes the sheet and the list, and the file goes with it: into a topic, and into General. A tap
    /// on a topic closed to us chooses nothing. Before, no place went with it.
    func testThePlaceChosenGoesWithTheFileAndATopicClosedToUsIsNotChosen() throws {
        let (_, groups, objects) = try topicProfile("chosen")
        for (turn, target) in [ForumTopicPlace.topic(Bed.lessons), .general].enumerated() {
            let file = try opened("letter \(turn).pdf")
            question(about: file, objects: objects, groups: groups).ask()
            try answer("file_send_to_group")
            try choose("Lessons", in: try XCTUnwrap(try list() as? GroupSelectController))
            let sheet = try placeSheet()
            let closed = try XCTUnwrap(sheet.places.first { $0.dimmed }, "no topic closed to us")
            XCTAssertFalse(sheet.tap(closed), "a topic closed to us was chosen")
            XCTAssertEqual(placesSent.count, turn, "a tap on a topic closed to us sent the file")

            XCTAssertTrue(sheet.tap(try XCTUnwrap(sheet.places.first { $0.place == target })), "\(target)")
            waitUntil("the file did not go, \(target)") { self.placesSent.count == turn + 1 }
            XCTAssertEqual(placesSent.last ?? nil, target)
            waitUntil("the sheet or the list stayed, \(target)") { self.tabs.presentedViewController == nil }
            assertGone(file, "sent, \(target)")
        }
        XCTAssertEqual(sent, ["Lessons", "Lessons"])
    }

    /// Cancel and a swipe of the sheet choose no place: the list stands again and answers again, nothing goes and the
    /// copy waits; the group chosen again asks again. Before, there was no sheet to leave.
    func testCancelOrASwipeOfTheSheetGoesBackToTheListWhichAnswersAgain() throws {
        let (_, groups, objects) = try topicProfile("cancel")
        let file = try opened("letter.pdf")
        question(about: file, objects: objects, groups: groups).ask()
        try answer("file_send_to_group")
        let list = try XCTUnwrap(try self.list() as? GroupSelectController)
        let stack = try XCTUnwrap(list.navigationController)

        try choose("Lessons", in: list)
        let sheet = try placeSheet()
        let cancel = ChatPickRowsTests.views(in: sheet.view)
            .first { $0.accessibilityIdentifier == "forward.places.cancel" }
        try XCTUnwrap(cancel as? UIButton, "no Cancel on the sheet").sendActions(for: .touchUpInside)
        waitUntil("Cancel left the sheet") { stack.presentedViewController == nil }

        // A swipe, as UIKit tells it once the sheet is gone.
        try choose("Lessons", in: list)
        let swiped = try placeSheet()
        let presentation = try XCTUnwrap(swiped.presentationController)
        XCTAssertTrue(presentation.delegate === swiped, "nobody hears of a swipe of the sheet")
        swiped.dismiss(animated: false)
        waitUntil("the sheet stayed") { stack.presentedViewController == nil }
        presentation.delegate?.presentationControllerDidDismiss?(presentation)
        XCTAssertEqual(sent, [], "a sheet left sent the file")
        XCTAssertTrue(isHere(file), "a sheet left took the copy away")

        try choose("Lessons", in: list)
        let again = try placeSheet()
        XCTAssertTrue(again.tap(try XCTUnwrap(again.places.first { $0.place == .general })))
        waitUntil("nothing went") { self.sent == ["Lessons"] }
        XCTAssertEqual(placesSent, [.general])
        assertGone(file, "sent")
    }

    /// A group without topics asks for no place: the file goes to it at once, as before. Holds before its code.
    func testAGroupWithoutTopicsAsksForNoPlace() throws {
        let (_, groups, objects) = try topicProfile("without")
        let file = try opened("letter.pdf")
        question(about: file, objects: objects, groups: groups).ask()
        try answer("file_send_to_group")
        try choose("Hiking", in: try XCTUnwrap(try list() as? GroupSelectController))
        waitUntil("nothing went") { self.sent == ["Hiking"] }
        XCTAssertEqual(placesSent, [nil], "a group without topics went with a place")
        waitUntil("the list stayed") { self.tabs.presentedViewController == nil }
        assertGone(file, "sent")
    }

    /// What the session does with the file and its place: into a topic it goes with the topic, which its id carries as
    /// a file of a share does (sendGroupFiles), and the place opens alone, as after a share; into General with none. A
    /// topic closed to us since it was chosen takes nothing, and its place opens all the same, its bar saying "The
    /// topic is closed"; a moderator still writes there. With no place, a group without topics, it goes and opens as
    /// before. Before, the file went into General and the group opened as from its row.
    func testTheFileGoesIntoThePlaceChosenWhichOpensAlone() throws {
        let (bed, groups, _) = try topicProfile("session")
        let hiking = try bed.otherChat()
        let notes = bed.directory.appendingPathComponent("notes.pdf")
        try Data(repeating: 0x5A, count: 64).write(to: notes)
        var topics: [String?] = []
        func give(_ place: ForumTopicPlace?, to chat: OCTChat) -> ForumTopicOpening.Reason {
            return ActiveSessionCoordinator.openedFile(to: chat, at: place, groups: groups) { topic in
                topics.append(topic)
                ActiveSessionCoordinator.sendGroupFiles([notes.path], to: chat, groups: groups, topic: topic)
            }
        }

        XCTAssertEqual(give(.topic(Bed.lessons), to: bed.chat), .sharedInto(.topic(Bed.lessons)), "the topic")
        XCTAssertEqual(give(.general, to: bed.chat), .sharedInto(.general), "General")
        XCTAssertEqual(topics, [Bed.lessons, nil], "the file went outside the place chosen")

        XCTAssertTrue(ForumTopicScreens.closedToUs(Bed.news, in: bed.chat, groups: groups))
        XCTAssertEqual(give(.topic(Bed.news), to: bed.chat), .sharedInto(.topic(Bed.news)), "a topic closed to us")
        XCTAssertEqual(topics, [Bed.lessons, nil], "a topic closed to us took the file")
        groups.selfRoles[bed.chat.groupNumber] = .moderator
        XCTAssertEqual(give(.topic(Bed.news), to: bed.chat), .sharedInto(.topic(Bed.news)), "a moderator")
        XCTAssertEqual(give(nil, to: hiking), .open, "a group without topics opens otherwise than before")
        XCTAssertEqual(topics, [Bed.lessons, nil, Bed.news, nil], "a moderator, or a group without topics")
        XCTAssertEqual(groups.sentFileMsgIds.map { OCTForumTopicRules.fileTopic(ofId: $0, inGroup: true) },
                       [Bed.lessons, nil, Bed.news, nil], "the id of a file stands outside its place")

        // The session hands the place on, sends the file with the topic told, and opens the chat as told.
        let session = try ForumTopicWiringTests.source("Antidote/ActiveSessionCoordinator.swift")
        try ForumTopicWiringTests.assertInOrder(session, [
            "toGroup: { [weak self] file, chat, place in", "self?.sendOpenedFile(file.path, toGroup: chat, at: place)"])
        let sends = Self.body(of: "    func sendOpenedFile(_ filePath: String, toGroup chat: OCTChat,", in: session)
        try ForumTopicWiringTests.assertInOrder(sends, [
            "at place: ForumTopicPlace? = nil) {",
            "let opening = ActiveSessionCoordinator.openedFile(to: chat, at: place, groups: toxManager.groups) {",
            "self.sendSharePayload(payload, to: chat, openedFile: filePath, topic: topic)",
            "showChat(chat, for: opening)"])
    }

    // MARK: - The pages of an import

    func testThePagesOfAnImportLetTheCopyGo() throws {
        let login = LoginCoordinator(theme: theme, window: window)
        login.startWithOptions(nil)
        let stack = try XCTUnwrap(window.rootViewController as? UINavigationController)
        let first = stack.viewControllers

        let letter = try opened("letter.pdf")
        login.handleInboxURL(letter)
        assertGone(letter, "a file that is no profile, with nobody signed in")

        let broken = try opened("broken.tox", Data("not a profile at all".utf8))
        login.handleInboxURL(broken)
        waitUntil("no page says it") { stack.topViewController is AirImportProblemController }
        assertGone(broken, "a file no profile can be read from")

        // A save with a password: its page waits for it.
        let sealed = Data("toxEsave".utf8) + Data(repeating: 7, count: 512)
        let amina = try opened("amina.tox", sealed)
        login.handleInboxURL(amina)
        waitUntil("no page for the password") { stack.topViewController is AirImportPasswordController }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
        XCTAssertTrue(isHere(amina), "the copy went before the profile was in")
        // Another file instead of it.
        let bilal = try opened("bilal.tox", sealed)
        login.handleInboxURL(bilal)
        assertGone(amina, "another file")
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.6))
        XCTAssertTrue(isHere(bilal))
        stack.popViewController(animated: true)
        assertGone(bilal, "Back")
        XCTAssertEqual(stack.viewControllers, first)
    }

    // MARK: - What was left behind

    /// By the time a copy came, not by its dates: those are of the file it was made of.
    func testTheCopiesLeftBehindGoAtAStart() throws {
        let old = try opened("last year.pdf")
        let year = Date(timeIntervalSinceNow: -365 * 86_400)
        try FileManager.default.setAttributes([.modificationDate: year, .creationDate: year], ofItemAtPath: old.path)
        try opened("letter.pdf")
        let package = folder.appendingPathComponent("notes.pages", isDirectory: true)
        try FileManager.default.createDirectory(at: package, withIntermediateDirectories: true, attributes: nil)
        try Data("notes".utf8).write(to: package.appendingPathComponent("index"))
        let photo = try opened("photo.jpg")
        try profile.addMessage(withFileAt: photo.path)

        OpenedFileCopies.clean(objects: profile.objects, folder: folder)
        XCTAssertEqual(inFolder(), ["last year.pdf", "letter.pdf", "notes.pages", "photo.jpg"], "a file that has just come went")
        let later = Date(timeIntervalSinceNow: OpenedFileCopies.longest + 60)
        OpenedFileCopies.clean(objects: profile.objects, folder: folder, now: later)
        XCTAssertEqual(inFolder(), ["photo.jpg"], "a message shows it")

        // No folder at all: nothing was ever opened.
        OpenedFileCopies.clean(objects: profile.objects, folder: directory.appendingPathComponent("none/Inbox"), now: later)
    }

    /// The system's folder, and nothing outside the app's own container.
    func testOnlyTheAppsOwnFilesAreRemoved() throws {
        XCTAssertEqual(OpenedFileCopies.folder.path, NSHomeDirectory() + "/Documents/Inbox")
        let foreign = URL(fileURLWithPath: "/tmp/opened-file-\(UUID().uuidString)")
        try Data("not ours".utf8).write(to: foreign)
        defer {
            try? FileManager.default.removeItem(at: foreign)
        }
        OpenedFileCopies.remove(foreign)
        XCTAssertTrue(isHere(foreign))
    }

    // MARK: - Helpers

    @discardableResult
    private func opened(_ name: String, _ data: Data = Data("a letter".utf8)) throws -> URL {
        let url = folder.appendingPathComponent(name)
        try data.write(to: url)
        return url
    }

    /// Over the profile of the test, or over `objects` and `groups` when given.
    private func question(about file: URL, isProfile: Bool = false, over root: (() -> UIViewController?)? = nil,
                          objects: OCTSubmanagerObjects? = nil,
                          groups: OCTSubmanagerGroups? = nil) -> OpenedFileQuestion {
        let hand: (URL, String) -> Void = { file, name in
            self.sent.append(name)
            if self.takes {
                let taken = self.directory.appendingPathComponent(name + " " + file.lastPathComponent)
                do {
                    try FileManager.default.moveItem(at: file, to: taken)
                }
                catch {
                    XCTFail("the file was not taken: \(error)")
                }
            }
        }
        let moveIn: ((URL) -> Void)? = isProfile ? { self.movedIn.append($0) } : nil
        let answers = OpenedFileQuestion.Answers(moveIn: moveIn,
                                                 toPerson: { hand($0, $1.nickname) },
                                                 toGroup: { file, chat, place in
                                                     self.placesSent.append(place)
                                                     hand(file, chat.groupName ?? "")
                                                 })
        return OpenedFileQuestion(file: file, objects: objects ?? profile.objects, groups: groups ?? profile.groups,
                                  theme: theme, root: root ?? { self.tabs }, answers: answers)
    }

    /// The question about a file that has just been opened, on the screen; nothing of the test keeps it.
    private func ask(about name: String, isProfile: Bool = false) throws -> URL {
        let file = try opened(name)
        question(about: file, isProfile: isProfile).ask()
        return file
    }

    /// What stands over everything else.
    private func top() -> UIViewController {
        var top: UIViewController = tabs
        while let shown = top.presentedViewController, !shown.isBeingDismissed {
            top = shown
        }
        return top
    }

    private func alert(file: StaticString = #file, line: UInt = #line) throws -> UIAlertController {
        waitUntil("no question came", file: file, line: line) { self.top() is UIAlertController && !self.top().isBeingPresented }
        return try XCTUnwrap(top() as? UIAlertController, file: file, line: line)
    }

    private func list(file: StaticString = #file, line: UInt = #line) throws -> UIViewController {
        waitUntil("no list came", file: file, line: line) { self.top() is UINavigationController && !self.top().isBeingPresented }
        return try XCTUnwrap((top() as? UINavigationController)?.viewControllers.first, file: file, line: line)
    }

    /// The button of the alert on the screen, pressed: UIKit runs its action once the alert is gone.
    private func answer(_ key: String, file: StaticString = #file, line: UInt = #line) throws {
        let alert = try self.alert(file: file, line: line)
        let title = String(localized: key)
        let action = try XCTUnwrap(alert.actions.first { $0.title == title }, "no \(title)", file: file, line: line)
        let block = try XCTUnwrap(action.value(forKey: "handler") as AnyObject?, "\(title) does nothing", file: file, line: line)
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        let handler = unsafeBitCast(block, to: Handler.self)
        var isGone = false
        alert.dismiss(animated: false) {
            isGone = true
        }
        waitUntil("the alert stayed", file: file, line: line) { isGone }
        handler(action)
    }

    /// The first row of `list` tapped.
    private func choose(in list: UIViewController) throws {
        let table: UITableView
        if let people = list as? FriendSelectController {
            waitUntil("nobody to choose") { !people.shown.isEmpty }
            table = people.table
        }
        else {
            table = try XCTUnwrap(list.view.subviews.compactMap { $0 as? UITableView }.first)
        }
        table.delegate?.tableView?(table, didSelectRowAt: IndexPath(row: 0, section: 0))
    }

    /// The row of the group `title` in `list` tapped.
    private func choose(_ title: String, in list: GroupSelectController, file: StaticString = #file,
                        line: UInt = #line) throws {
        let row = try XCTUnwrap(list.shown.firstIndex { $0.title == title }, "no \(title)", file: file, line: line)
        list.table.delegate?.tableView?(list.table, didSelectRowAt: IndexPath(row: row, section: 0))
    }

    /// The sheet of the places of a group, once it is on the screen.
    private func placeSheet(file: StaticString = #file, line: UInt = #line) throws -> ForwardPlaceSheet {
        waitUntil("no sheet of places came", file: file, line: line) {
            self.top() is ForwardPlaceSheet && !self.top().isBeingPresented
        }
        return try XCTUnwrap(top() as? ForwardPlaceSheet, file: file, line: line)
    }

    /// A profile of the test's own with two groups: Lessons, with topics, which holds Lessons, open, and News, closed;
    /// and Hiking, without topics. With the managers the question asks over.
    private func topicProfile(_ name: String) throws
        -> (ForumTopicBed, OCTSubmanagerGroupsMock, OCTSubmanagerObjectsMock) {
        let bed = try makeBed("opened-file-" + name)
        try bed.knowTopics()
        _ = try bed.otherChat()
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        let lessons = try TopicEvents.appTopic(openedAt: 1_798_106_300, opener: Bed.memberA, namedAt: 1_798_106_300,
                                               icon: "\u{1F4DA}", title: "Lessons", stateAt: 1_798_106_300,
                                               closed: false)
        let news = try TopicEvents.appTopic(openedAt: 1_798_106_000, opener: Bed.memberB, namedAt: 1_798_106_000,
                                            icon: nil, title: "News", stateAt: 1_798_106_500, closed: true)
        let hidden = AirHiddenMembers.keys
        AirHiddenMembers.keys = { [] }
        let chatId: String = bed.chat.uniqueIdentifier
        ForumTopicScreens.heldChanged(groupId: nil)
        ForumTopicScreens.forgetLeftGroups()
        addTeardownBlock {
            AirHiddenMembers.keys = hidden
            ForumTopicScreens.groupGone(chatId)
            ForumTopicScreens.heldChanged(groupId: nil)
            ForumTopicScreens.forgetLeftGroups()
        }
        groups.setForumTopicsHeld([Bed.lessons: lessons, Bed.news: news], in: bed.chat)
        return (bed, groups, objects)
    }

    /// The text of the member of `source` whose first line begins with `signature`, from the end of `signature` to the
    /// line that closes it; "" for none.
    private static func body(of signature: String, in source: String) -> String {
        guard let start = source.range(of: signature),
              let end = source.range(of: "\n    }\n", range: start.upperBound ..< source.endIndex) else {
            return ""
        }
        return String(source[start.upperBound ..< end.lowerBound])
    }

    private func isHere(_ url: URL) -> Bool {
        return FileManager.default.fileExists(atPath: url.path)
    }

    private func inFolder() -> [String] {
        return ((try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? []).sorted()
    }

    private func assertGone(_ url: URL, _ what: String, file: StaticString = #file, line: UInt = #line) {
        waitUntil("the copy stayed: \(what)", file: file, line: line) { !self.isHere(url) }
    }

    private func waitUntil(_ what: String, file: StaticString = #file, line: UInt = #line, _ condition: () -> Bool) {
        let end = Date(timeIntervalSinceNow: 8)
        while !condition() && Date() < end {
            RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.02))
        }
        XCTAssertTrue(condition(), what, file: file, line: line)
    }
}
