// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (02.12.2026, inbox #104): where "Unread messages" goes as a conversation that was off the screen is back
 (AirAbsence), against the cases the clients share, read from the repository (tools/absence/absence_vectors.json), never
 from a copy; then what AirAbsenceMark does round it (when a conversation is left and back, whether the app was cut off,
 the first touch), and the two conversations of the app, with the line on the screen.
 */
final class AirAbsenceTests: XCTestCase {
    private static let second: Int64 = 1_000
    /// When the conversation is left.
    private static let leaving: Int64 = 1_764_576_000_000

    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var savedLanguage: Any?
    private var savedNetwork = AirSelfNetwork.state

    // The clocks and the app as AirAbsenceMark sees them.
    private var nowMs = AirAbsenceTests.leaving
    private var runMs: Int64 = 0
    private var shown = true
    private var online = true
    private let center = NotificationCenter()

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedNetwork = AirSelfNetwork.state
        AppLanguage.set("en")
    }

    override func tearDown() {
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        // What `kept` holds stays as long as the test case, as XCTest keeps it: a screen typed in ends its typing
        // later (ChatInputViewManager's timer, its deinit), through the submanager of chats it holds weakly.
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        AirSelfNetwork.update(savedNetwork)
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The cases of the clients

    func testTheTimesAreThoseOfTheRule() throws {
        let doc = try AirAbsenceTests.vectors()
        XCTAssertEqual(try AirAbsenceTests.int64(doc["slackMs"]), AirAbsence.slackMs)
        XCTAssertEqual(try AirAbsenceTests.int64(doc["catchUpMs"]), AirAbsence.catchUpMs)
    }

    func testEveryCaseOfTheClients() throws {
        let cases = try XCTUnwrap(try AirAbsenceTests.vectors()["cases"] as? [[String: Any]])
        XCTAssertFalse(cases.isEmpty)
        for vector in cases {
            let says = "\(vector["letter"] as? String ?? "?"): \(vector["says"] as? String ?? "")"
            let how = try XCTUnwrap(vector["absence"] as? [String: Any], says)
            var absence = AirAbsence(nextArrival: Int(try AirAbsenceTests.int64(how["nextArrival"])),
                                     leftMs: try AirAbsenceTests.int64(how["leftMs"]),
                                     atEnd: try XCTUnwrap(how["atEnd"] as? Bool, says))
            absence.back(atMs: try AirAbsenceTests.int64(how["backMs"]),
                         cutOff: try XCTUnwrap(how["catchesUp"] as? Bool, says))
            absence.touched = try XCTUnwrap(how["touched"] as? Bool, says)
            let shown = try XCTUnwrap(vector["shown"] as? [[String: Any]], says).map { row in
                AirAbsence.Row(arrival: Int(try AirAbsenceTests.int64(row["arrival"])),
                               dateMs: try AirAbsenceTests.int64(row["dateMs"]),
                               counts: try XCTUnwrap(row["counts"] as? Bool, says),
                               entry: try AirAbsenceTests.int64(row["entry"]))
            }
            let nowMs = try AirAbsenceTests.int64(vector["nowMs"])
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any], says)

            let line = absence.line(shown, nowMs: nowMs)
            XCTAssertEqual(line.count, Int(try AirAbsenceTests.int64(expect["count"])), says)
            XCTAssertEqual(line.entry ?? -1, try AirAbsenceTests.int64(expect["entry"]), says)
            XCTAssertEqual(line.moves, try XCTUnwrap(expect["moves"] as? Bool, says), says)
            XCTAssertEqual(absence.goesOn(nowMs), try XCTUnwrap(expect["goesOn"] as? Bool, says), says)
        }
    }

    // MARK: - Left and back (AirAbsenceMark)

    /// The app goes to the background with the conversation in front, or another screen stands over it: it is left,
    /// and two of these at once are one absence. Not in front, the background leaves nothing.
    func testLeaving_theBackgroundOrAnotherScreenLeavesTheConversation() throws {
        let desk = try Desk(self)
        try desk.say("Before", at: AirAbsenceTests.leaving - 60 * AirAbsenceTests.second)
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        XCTAssertEqual(desk.mark.absence?.leftMs, AirAbsenceTests.leaving)
        try desk.say("Came 1", at: nowMs + AirAbsenceTests.second)
        try desk.say("Came 2", at: nowMs + 2 * AirAbsenceTests.second)
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(desk.conversation.puts, [Put(over: "Came 1", moves: true, returning: true)])

        // Another screen over it, then the background: one absence, from the first.
        nowMs += 60 * AirAbsenceTests.second
        let covered = nowMs
        desk.mark.left()
        desk.conversation.absenceOnScreen = false
        try desk.say("Under the other screen", at: nowMs + AirAbsenceTests.second)
        nowMs += 10 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        XCTAssertEqual(desk.mark.absence?.leftMs, covered, "the background made a second absence of one")
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        desk.conversation.absenceOnScreen = true
        desk.mark.backIfShown()
        XCTAssertEqual(desk.conversation.puts.last, Put(over: "Under the other screen", moves: true, returning: true))

        // Another screen over it as the window tells, then the background under it: one absence, from the screen.
        nowMs += 60 * AirAbsenceTests.second
        let coveredByTheWindow = nowMs
        desk.conversation.absenceCovered = true
        center.post(name: .airWindowPresentationsChanged, object: nil)
        settle(for: 0.05)
        try desk.say("Under the window's screen", at: nowMs + AirAbsenceTests.second)
        nowMs += 10 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        XCTAssertEqual(desk.mark.absence?.leftMs, coveredByTheWindow,
                       "the background under another screen made a second absence of one")
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        desk.conversation.absenceCovered = false
        center.post(name: .airWindowPresentationsChanged, object: nil)
        settle(for: 0.05)
        XCTAssertEqual(desk.conversation.puts.last,
                       Put(over: "Under the window's screen", moves: true, returning: true))

        // The background with no conversation in front leaves none.
        let puts = desk.conversation.puts.count
        desk.conversation.absenceOnScreen = false
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        try desk.say("To nobody", at: nowMs + AirAbsenceTests.second)
        desk.conversation.absenceOnScreen = true
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(desk.conversation.puts.count, puts)
    }

    /// Back is in front again: out of the background, no PIN lock over it, no other screen over it. The line is put
    /// once for an absence.
    func testReturn_backInFrontWithNothingOverIt() throws {
        let desk = try Desk(self)
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        try desk.say("Came", at: nowMs + AirAbsenceTests.second)
        nowMs += 60 * AirAbsenceTests.second

        shown = false
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(desk.conversation.puts, [], "back behind the PIN lock")
        shown = true
        desk.conversation.absenceOnScreen = false
        center.post(name: .khandaqLockScreenDidHide, object: nil)
        XCTAssertEqual(desk.conversation.puts, [], "back under another screen")
        desk.conversation.absenceOnScreen = true
        desk.mark.backIfShown()
        XCTAssertEqual(desk.conversation.puts, [Put(over: "Came", moves: true, returning: true)])
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        center.post(name: .khandaqLockScreenDidHide, object: nil)
        XCTAssertEqual(desk.conversation.puts.count, 1, "the line was put twice for an absence")
    }

    /// Inactive alone (the notification centre, a call over it) the conversation stays on the screen.
    func testC_inactiveAloneStaysOnTheScreen() throws {
        let desk = try Desk(self)
        center.post(name: .UIApplicationWillResignActive, object: nil)
        try desk.say("Came", at: nowMs + AirAbsenceTests.second)
        nowMs += 10 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertNil(desk.mark.absence)
        XCTAssertEqual(desk.conversation.puts, [])
    }

    /// Another screen over the conversation (as the window tells) leaves it, and the conversation is back once that
    /// goes, not before; a part over it leaves it in front.
    func testCover_anotherScreenOverItLeavesItUntilItGoes() throws {
        let desk = try Desk(self)
        desk.conversation.absenceCovered = true
        center.post(name: .airWindowPresentationsChanged, object: nil)
        settle(for: 0.05)
        XCTAssertEqual(desk.mark.absence?.leftMs, AirAbsenceTests.leaving, "another screen over it did not leave it")
        try desk.say("Under the other screen", at: nowMs + AirAbsenceTests.second)
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        desk.mark.backIfShown()
        XCTAssertEqual(desk.conversation.puts, [], "back with the other screen still over it")

        desk.conversation.absenceCovered = false
        center.post(name: .airWindowPresentationsChanged, object: nil)
        settle(for: 0.05)
        XCTAssertEqual(desk.conversation.puts, [Put(over: "Under the other screen", moves: true, returning: true)])

        // A part over it: the window tells, nothing covers it, and what comes is seen as it comes.
        center.post(name: .airWindowPresentationsChanged, object: nil)
        settle(for: 0.05)
        nowMs += 60 * AirAbsenceTests.second
        try desk.say("Under a part", at: nowMs)
        center.post(name: .airWindowPresentationsChanged, object: nil)
        settle(for: 0.05)
        XCTAssertEqual(desk.conversation.puts.count, 1, "a part over it took the line")
    }

    /// What covers a conversation, and what covers a part of it (c): on a phone a sheet at its full height covers it,
    /// as a screen over the whole of it does; a sheet at a smaller height, a sheet on an iPad, a popover, an alert, an
    /// action sheet and a menu cover a part.
    func testCover_whatCoversAConversationAndWhatCoversAPart() throws {
        func presented(_ style: UIModalPresentationStyle,
                       _ sheet: ((UISheetPresentationController) -> Void)? = nil) -> UIViewController {
            let screen = UIViewController()
            screen.modalPresentationStyle = style
            if let sheet = sheet, let controller = screen.sheetPresentationController {
                sheet(controller)
            }
            return screen
        }
        let whole: [(String, UIViewController)] = [
            ("a screen over the whole of it", presented(.fullScreen)),
            ("a screen over it with nothing told of it", presented(.overFullScreen)),
            ("a call over it", presented(.overCurrentContext)),
            ("a sheet as it comes", presented(.automatic)),
            ("a page sheet", presented(.pageSheet)),
            ("a form sheet at its full height", presented(.formSheet) { $0.detents = [.large()] }),
            ("a sheet pulled to its full height", presented(.pageSheet) {
                $0.detents = [.medium(), .large()]
                $0.selectedDetentIdentifier = .large
            }),
        ]
        for (what, screen) in whole {
            XCTAssertTrue(AirAbsenceMark.covers(screen, regularWidth: false), "\(what) covers a part on a phone")
        }
        var part: [(String, UIViewController)] = [
            ("a sheet at half the height", presented(.pageSheet) { $0.detents = [.medium(), .large()] }),
            ("a sheet at half the height selected", presented(.formSheet) {
                $0.detents = [.medium(), .large()]
                $0.selectedDetentIdentifier = .medium
            }),
            ("a popover", presented(.popover)),
            ("an alert", UIAlertController(title: "Alert", message: nil, preferredStyle: .alert)),
            ("an action sheet", UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)),
            ("the menu of attachments", AttachmentMenuController(theme: ThemeAppearance.resolvedTheme(), items: [],
                                                                 sourceView: UIView())),
        ]
        if #available(iOS 16.0, *) {
            let own = presented(.pageSheet) { $0.detents = [.custom { _ in 300 }] }
            part.append(("a sheet of a height of its own", own))
        }
        for (what, screen) in part {
            XCTAssertFalse(AirAbsenceMark.covers(screen, regularWidth: false), "\(what) covers it on a phone")
        }
        XCTAssertFalse(AirAbsenceMark.covers(presented(.pageSheet), regularWidth: true), "a sheet covers it on an iPad")
        XCTAssertFalse(AirAbsenceMark.covers(presented(.formSheet), regularWidth: true))
        XCTAssertTrue(AirAbsenceMark.covers(presented(.fullScreen), regularWidth: true))
    }

    /// The window of the app is the one that tells of what is presented in it: the one SceneDelegate puts on the scene
    /// (AppDelegate.attachWindow), the only window the conversations stand in.
    func testCover_theWindowOfTheSceneTellsOfWhatIsPresented() throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let delegate = try XCTUnwrap(scene.delegate as? SceneDelegate, "the scene is not SceneDelegate's")
        XCTAssertTrue(delegate.window is AirWindow, "the window of the scene: \(String(describing: delegate.window))")
        XCTAssertTrue(delegate.window === AppDelegate.shared.window)
        XCTAssertTrue(scene.windows.contains { $0 === delegate.window }, "the window is not on the scene")
    }

    /// A second absence counts from its own leaving and takes the line with it.
    func testF_aSecondAbsenceTakesTheLine() throws {
        let desk = try Desk(self)
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        try desk.say("First 1", at: nowMs + AirAbsenceTests.second)
        try desk.say("First 2", at: nowMs + 2 * AirAbsenceTests.second)
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        try desk.say("Second 1", at: nowMs + AirAbsenceTests.second)
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(desk.conversation.puts, [Put(over: "First 1", moves: true, returning: true),
                                                Put(over: "Second 1", moves: true, returning: true)])
    }

    /// Left while a search shows what it found, the log takes no line; left further up, the view stays.
    func testI_aSearchTakesNoLineAndAViewFurtherUpStays() throws {
        let desk = try Desk(self)
        desk.conversation.absenceLogTakesLine = false
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        try desk.say("Came while searching", at: nowMs + AirAbsenceTests.second)
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(desk.conversation.puts, [])

        desk.conversation.absenceLogTakesLine = true
        desk.conversation.absenceAtEnd = false
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        try desk.say("Came while reading", at: nowMs + AirAbsenceTests.second)
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(desk.conversation.puts, [Put(over: "Came while reading", moves: false, returning: true)])
    }

    /// Back with nothing of others in between, also twice in a row: the line and the view stay where they were.
    func testK_backTwiceWithNothingBetween() throws {
        let desk = try Desk(self)
        try desk.say("Hers, just before", at: nowMs - AirAbsenceTests.second)
        try desk.say("Ours", at: nowMs + AirAbsenceTests.second, ours: true)
        for _ in 0..<2 {
            center.post(name: .UIApplicationDidEnterBackground, object: nil)
            try desk.say("Ours from another device", at: nowMs + AirAbsenceTests.second, ours: true)
            nowMs += 60 * AirAbsenceTests.second
            center.post(name: .UIApplicationDidBecomeActive, object: nil)
        }
        XCTAssertEqual(desk.conversation.puts, [])
    }

    /// Cut off at the return (the app stopped meanwhile, or the node not online), what comes within 30 seconds of it
    /// takes the line too, the view kept at it; not cut off, what comes after the return is seen as it comes.
    func testN_whatWasMissedComesUnderTheLine() throws {
        let desk = try Desk(self)
        // Stopped: the beats of the background stopped for ten seconds.
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        desk.run.wentToTheBackground()
        runMs += 10 * AirAbsenceTests.second
        desk.run.cameToTheForeground()
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(desk.conversation.puts, [], "nothing came yet")
        let back = nowMs
        nowMs = back + 5 * AirAbsenceTests.second
        try desk.say("Missed 1", at: nowMs)
        nowMs = back + 29 * AirAbsenceTests.second
        try desk.say("Missed 2", at: nowMs)
        XCTAssertEqual(desk.conversation.puts, [Put(over: "Missed 1", moves: true, returning: false),
                                                Put(over: "Missed 1", moves: true, returning: false)])
        nowMs = back + AirAbsence.catchUpMs + 1
        try desk.say("Live", at: nowMs)
        XCTAssertEqual(desk.conversation.puts.count, 2, "the absence went on past its 30 seconds")

        // The node not online at the return.
        online = false
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        online = true
        nowMs += 3 * AirAbsenceTests.second
        try desk.say("Missed offline", at: nowMs)
        XCTAssertEqual(desk.conversation.puts.last, Put(over: "Missed offline", moves: true, returning: false))

        // Neither: what comes after the return is seen as it comes.
        let puts = desk.conversation.puts.count
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        desk.run.wentToTheBackground()
        runMs += AirAppRun.beatMs
        desk.run.beat()
        desk.run.cameToTheForeground()
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        nowMs += 3 * AirAbsenceTests.second
        try desk.say("Seen as it comes", at: nowMs)
        XCTAssertEqual(desk.conversation.puts.count, puts)
    }

    /// The first touch of the person ends what was missed: from then on what comes takes no line.
    func testP_theFirstTouchEndsIt() throws {
        let desk = try Desk(self)
        online = false
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        desk.mark.touched()
        nowMs += 3 * AirAbsenceTests.second
        try desk.say("After the touch", at: nowMs)
        XCTAssertEqual(desk.conversation.puts, [])
    }

    /// A message written before the leaving and received after it is dated by its receipt, and shows at the time it was
    /// written: the line is there, over it.
    func testQ_aMessageIsDatedByItsReceipt() throws {
        let desk = try Desk(self)
        try desk.say("Before", at: nowMs - 30 * 60 * AirAbsenceTests.second)
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        try desk.say("Live", at: nowMs + 20 * AirAbsenceTests.second)
        let received = Double(nowMs + 5 * AirAbsenceTests.second) / 1000
        let late = try desk.world.text("Written before", theirs: true, at: received)
        late.sortTimestamp = Double(nowMs - 10 * 60 * AirAbsenceTests.second) / 1000
        try desk.world.write { realm in
            realm.add(late)
        }
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(desk.conversation.puts, [Put(over: "Written before", moves: true, returning: true)])
    }

    /// iOS shows a row of a group's history by the time it was sent: one written before the leaving takes no line,
    /// though it came after it.
    func testR1_aRowOfTheHistoryIsDatedWhenItWasSent() throws {
        let desk = try Desk(self)
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        try desk.say("From the history", at: nowMs - 10 * 60 * AirAbsenceTests.second, history: true)
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(desk.conversation.puts, [])
    }

    /// An entry that came before the leaving is not of the absence, however near it is dated; an item of an album puts
    /// the line over the album.
    func testWhatCameIsWhatWasNotInTheLogAndAnAlbumIsOne() throws {
        let desk = try Desk(self)
        try desk.say("Just before", at: nowMs - AirAbsenceTests.second)
        let anchor = try desk.say("Album, first photo", at: nowMs - 30 * AirAbsenceTests.second)
        center.post(name: .UIApplicationDidEnterBackground, object: nil)
        desk.conversation.anchors["Album, last photo"] = anchor
        try desk.say("Album, last photo", at: nowMs + AirAbsenceTests.second)
        try desk.say("After the album", at: nowMs + 2 * AirAbsenceTests.second)
        nowMs += 60 * AirAbsenceTests.second
        center.post(name: .UIApplicationDidBecomeActive, object: nil)
        XCTAssertEqual(desk.conversation.puts, [Put(over: "Album, first photo", moves: true, returning: true)])
    }

    /// The app was stopped when its beats in the background stopped, or it came back long after the last one.
    func testTheAppStoppedWhereItsBeatsStopped() {
        let run = AirAppRun(clock: { [unowned self] in self.runMs }, center: nil)
        run.wentToTheBackground()
        for _ in 0..<5 {
            runMs += AirAppRun.beatMs
            run.beat()
        }
        runMs += AirAppRun.beatMs + AirAppRun.stoppedMs
        run.beat()
        XCTAssertEqual(run.stops, 0, "a beat a second late is no stop")
        runMs += AirAppRun.beatMs + AirAppRun.stoppedMs + 1
        run.beat()
        XCTAssertEqual(run.stops, 1)
        runMs += 60 * AirAbsenceTests.second
        run.cameToTheForeground()
        XCTAssertEqual(run.stops, 2)
        runMs += 60 * AirAbsenceTests.second
        run.beat()
        XCTAssertEqual(run.stops, 2, "the foreground counted as a stop")
    }

    // MARK: - The conversations of the app

    /// A chat with a person under another screen gets messages; back, the line stands over the first that came, and the
    /// view, which stood at the end, goes to it.
    func testAChatWithAPersonIsBackAtTheFirstThatCame() throws {
        AirSelfNetwork.update(.direct)
        let (screen, world) = try chatWithAmina()
        let navigation = try XCTUnwrap(screen.navigationController)
        navigation.pushViewController(UIViewController(), animated: false)
        settle(for: 0.3)
        let left = Date().timeIntervalSince1970
        try world.write { realm in
            for i in 1...30 {
                realm.add(try world.text("Came \(i)", theirs: true, at: left + Double(i) / 1000))
            }
        }
        settle(for: 0.3)
        navigation.popViewController(animated: false)
        settle(for: 0.6)
        let table = try log(of: screen)
        XCTAssertEqual(try lineOnScreen(in: table, words: { screen.messageEntry(atDisplayIndex: $0).message }),
                       "Came 1")
        XCTAssertFalse(table.showsNewestRow({ _ in false }), "the view stayed at the end")
    }

    /// A sheet at its full height over a chat with a person is another screen over it: back, the line stands over the
    /// first that came.
    func testAChatWithAPersonUnderASheetOfFullHeightIsBackAtTheFirstThatCame() throws {
        AirSelfNetwork.update(.direct)
        let (screen, world) = try chatWithAmina()
        let navigation = try XCTUnwrap(screen.navigationController)
        let sheet = UIViewController()
        sheet.modalPresentationStyle = .pageSheet
        navigation.present(sheet, animated: false)
        settle(for: 0.3)
        try comeInto(world, "Came")
        sheet.dismiss(animated: false)
        settle(for: 0.6)
        XCTAssertEqual(try lineOnScreen(in: try log(of: screen),
                                        words: { screen.messageEntry(atDisplayIndex: $0).message }),
                       "Came 1")
    }

    /// The dossier of the person stands over the whole log of the chat: another screen over it.
    func testAChatWithAPersonUnderItsDossierIsBackAtTheFirstThatCame() throws {
        AirSelfNetwork.update(.direct)
        let (screen, world) = try chatWithAmina()
        try tapTheTitle(of: screen)
        settle(for: 0.6)
        try comeInto(world, "Came")
        // KHANDAQ (redesign v2, C08 `contact`, d084fe695): the contact profile is a page that takes the chat's bar
        // while it stands; it closes by its own way back (air.chat.dossier.close), the title being the chat's again.
        try closeTheContactPage(of: screen)
        settle(for: 0.8)
        XCTAssertEqual(try lineOnScreen(in: try log(of: screen),
                                        words: { screen.messageEntry(atDisplayIndex: $0).message }),
                       "Came 1")
    }

    /// A part over a chat with a person leaves it in front: a sheet at half the height and an action sheet take no
    /// line, and what comes is seen as it comes.
    func testAChatWithAPersonUnderAPartTakesNoLine() throws {
        AirSelfNetwork.update(.direct)
        let (screen, world) = try chatWithAmina()
        let navigation = try XCTUnwrap(screen.navigationController)
        let half = UIViewController()
        half.modalPresentationStyle = .pageSheet
        half.sheetPresentationController?.detents = [.medium()]
        let actions = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        actions.addAction(UIAlertAction(title: "Cancel", style: .cancel))
        let table = try log(of: screen)
        for part in [half, actions] {
            navigation.present(part, animated: false)
            settle(for: 0.3)
            try comeInto(world, "Seen", count: 3)
            part.dismiss(animated: false)
            settle(for: 0.6)
            XCTAssertNil(try lineOnScreen(in: table, words: { screen.messageEntry(atDisplayIndex: $0).message }),
                         "\(type(of: part)) took the line")
            XCTAssertTrue(table.showsNewestRow({ _ in false }), "the view left the end")
        }
    }

    /// A group under a sheet at its full height is left as a chat with a person is.
    func testAGroupUnderASheetOfFullHeightIsBackAtTheFirstThatCame() throws {
        AirSelfNetwork.update(.direct)
        let (screen, world) = try bookClub()
        let navigation = try XCTUnwrap(screen.navigationController)
        let sheet = UIViewController()
        navigation.present(sheet, animated: false)
        settle(for: 0.3)
        try comeInto(world, "Came")
        sheet.dismiss(animated: false)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(try lineOnScreen(in: table, words: { screen.messageEntry(atDisplayIndex: $0).message }),
                       "Came 1")
    }

    /// The node not online, what comes after the return comes under the line, which stays at the top of the view; once
    /// the person types, the line moves with the log.
    func testAChatWithAPersonKeepsTheLineInViewWhileItCatchesUp() throws {
        AirSelfNetwork.update(.offline)
        let (screen, world) = try chatWithAmina()
        let navigation = try XCTUnwrap(screen.navigationController)
        navigation.pushViewController(UIViewController(), animated: false)
        settle(for: 0.3)
        navigation.popViewController(animated: false)
        settle(for: 0.3)
        try world.write { realm in
            realm.add(try world.text("Missed 1", theirs: true, at: Date().timeIntervalSince1970))
        }
        settle(for: 0.4)
        let table = try log(of: screen)
        let words = { (row: Int) in screen.messageEntry(atDisplayIndex: row).message }
        XCTAssertEqual(try lineOnScreen(in: table, words: words), "Missed 1")

        for i in 2...41 {
            try world.write { realm in
                realm.add(try world.text("Missed \(i)", theirs: true, at: Date().timeIntervalSince1970))
            }
            settle(for: 0.05)
        }
        settle(for: 0.4)
        XCTAssertEqual(try lineOnScreen(in: table, words: words), "Missed 1")
        let top = try XCTUnwrap(lineTop(in: table))
        XCTAssertEqual(top, visibleTop(of: table), accuracy: 1.0, "the row of the line is not at the top of the view")

        let field = try XCTUnwrap(screen.view.descendants.compactMap { $0 as? ChatInputView }.first,
                                  "the chat has no field")
        field.text = "S"
        for i in 42...51 {
            try world.write { realm in
                realm.add(try world.text("Missed \(i)", theirs: true, at: Date().timeIntervalSince1970))
            }
            settle(for: 0.05)
        }
        settle(for: 0.4)
        if let after = lineTop(in: table) {
            XCTAssertLessThan(after, visibleTop(of: table) - 1.0, "typing did not end the catching up")
        }
    }

    /// A conversation left for another one goes (ChatsTabCoordinator.showChat); opened again from the list, its unread
    /// count puts the line, and no absence does.
    func testJ_aConversationLeftForAnotherOneOpensByItsUnreadCount() throws {
        AirSelfNetwork.update(.direct)
        let world = try self.world(group: false)
        try fill(world)
        let list = UIViewController()
        try show(list)
        let navigation = try XCTUnwrap(list.navigationController)
        navigation.pushViewController(personChat(world), animated: false)
        settle(for: 0.6)
        let other = try self.world(group: false)
        navigation.popToRootViewController(animated: false)
        navigation.pushViewController(personChat(other), animated: false)
        settle(for: 0.3)
        let left = Date().timeIntervalSince1970
        try world.write { realm in
            for i in 1...30 {
                realm.add(try world.text("Came \(i)", theirs: true, at: left + Double(i) / 1000))
            }
        }
        settle(for: 0.3)
        navigation.popToRootViewController(animated: false)
        let again = personChat(world)
        navigation.pushViewController(again, animated: false)
        settle(for: 0.6)
        let table = try log(of: again)
        XCTAssertEqual(try lineOnScreen(in: table, words: { again.messageEntry(atDisplayIndex: $0).message }), "Came 1")
        XCTAssertFalse(table.showsNewestRow({ _ in false }), "the conversation did not open at its line")
    }

    /// In a group the same, the node not online; a message we send then takes the view to the end and leaves the line
    /// where it is, and ends what was missed: what comes next does not take the view back to the line.
    func testAGroupIsBackAtTheFirstThatCameAndWhatWeSendLeavesTheLine() throws {
        AirSelfNetwork.update(.offline)
        let (screen, world) = try bookClub()
        let navigation = try XCTUnwrap(screen.navigationController)
        navigation.pushViewController(UIViewController(), animated: false)
        settle(for: 0.3)
        let left = Date().timeIntervalSince1970
        var first: String?
        try world.write { realm in
            for i in 1...30 {
                let message = try world.text("Came \(i)", theirs: true, at: left + Double(i) / 1000)
                realm.add(message)
                first = first ?? message.uniqueIdentifier
            }
        }
        settle(for: 0.3)
        navigation.popViewController(animated: false)
        settle(for: 0.6)
        let table = try XCTUnwrap(screen.tableView)
        XCTAssertEqual(try lineOnScreen(in: table, words: { screen.messageEntry(atDisplayIndex: $0).message }),
                       "Came 1")
        XCTAssertFalse(table.showsNewestRow({ _ in false }), "the view stayed at the end")

        try world.write { realm in
            realm.add(try world.text("Ours", theirs: false, at: Date().timeIntervalSince1970))
        }
        settle(for: 0.8)
        XCTAssertTrue(table.showsNewestRow({ _ in false }), "what we sent did not take the view to the end")
        XCTAssertTrue(screen.unreadBand.marks(first), "what we sent moved the line")
        try world.write { realm in
            realm.add(try world.text("Hers after ours", theirs: true, at: Date().timeIntervalSince1970))
        }
        settle(for: 0.6)
        XCTAssertTrue(table.showsNewestRow({ _ in false }), "what came after ours took the view back to the line")
        XCTAssertTrue(screen.unreadBand.marks(first))
    }

    // MARK: - What VoiceOver hears of the line (APP-13 i13)

    /// KHANDAQ (APP-13 i13, docs/SPOKEN.md section 5; Android's AirUnreadMark.openAt): a chat with a person that opens
    /// with messages not read stands at "Unread messages" and says it once, after what VoiceOver says of the screen,
    /// with the line on the screen as it is said. It was not said.
    func testAChatWithAPersonThatOpensAtTheLineSaysItOnceItStandsThere() throws {
        AirSelfNetwork.update(.direct)
        let world = try self.world(group: false)
        try fill(world)
        try comeInto(world, "Came")
        let screen = personChat(world)
        let reader = listenToTheLine(of: screen) { screen.messageEntry(atDisplayIndex: $0).message }
        try show(screen)
        settle(for: 0.3)
        XCTAssertEqual(reader.log, ["said queued, over Came 1"])
    }

    /// A group that opens with messages not read: the same.
    func testAGroupThatOpensAtTheLineSaysItOnceItStandsThere() throws {
        AirSelfNetwork.update(.direct)
        let world = try self.world(group: true)
        try fill(world)
        try comeInto(world, "Came")
        let screen = groupChat(world)
        let reader = listenToTheLine(of: screen) { screen.messageEntry(atDisplayIndex: $0).message }
        try show(screen)
        settle(for: 0.3)
        XCTAssertEqual(reader.log, ["said queued, over Came 1"])
    }

    /// Back from another screen over it, a chat with a person stands at the line over the first that came, and says it
    /// once, as it does when it opens there; it said nothing as it opened at its end.
    func testAChatWithAPersonBackAtTheFirstThatCameSaysTheLineOnce() throws {
        AirSelfNetwork.update(.direct)
        let world = try self.world(group: false)
        try fill(world)
        let screen = personChat(world)
        let reader = listenToTheLine(of: screen) { screen.messageEntry(atDisplayIndex: $0).message }
        try show(screen)
        XCTAssertEqual(reader.log, [], "a chat that opened at its end said the line")
        let navigation = try XCTUnwrap(screen.navigationController)
        navigation.pushViewController(UIViewController(), animated: false)
        settle(for: 0.3)
        try comeInto(world, "Came")
        navigation.popViewController(animated: false)
        settle(for: 0.6)
        XCTAssertEqual(reader.log, ["said queued, over Came 1"])
    }

    /// A chat with nothing not read opens at its end and says nothing of a line.
    func testAChatWithAPersonThatOpensAtItsEndSaysNothingOfALine() throws {
        AirSelfNetwork.update(.direct)
        let world = try self.world(group: false)
        try fill(world)
        let screen = personChat(world)
        let reader = listenToTheLine(of: screen) { screen.messageEntry(atDisplayIndex: $0).message }
        try show(screen)
        settle(for: 0.3)
        XCTAssertEqual(reader.log, [])
    }

    /// What the lock's gate tells VoiceOver of "Unread messages" from now on: each time, whether the words wait for
    /// what is said before them, and the entry under the line on the screen as they are said (`words` gives the
    /// message of a row of the log of `screen`). Other words of the gate are not the line's.
    private func listenToTheLine(of screen: UIViewController,
                                 words: @escaping (Int) -> OCTMessageAbstract) -> LineReader {
        let reader = LineReader()
        let post = SpokenGate.post
        SpokenGate.post = { [weak self] notification, argument in
            var under = "nothing"
            if let self = self, let table = screen.view.descendants.compactMap({ $0 as? UITableView }).first {
                do {
                    under = try self.lineOnScreen(in: table, words: words) ?? "nothing"
                }
                catch {
                    under = "nothing"
                }
            }
            reader.hear(notification, argument, under: under)
        }
        addTeardownBlock {
            SpokenGate.post = post
        }
        return reader
    }

    // MARK: - The desk

    private struct Put: Equatable {
        let over: String
        let moves: Bool
        let returning: Bool
    }

    /// A conversation as AirAbsenceMark sees it.
    private final class Conversation: AirAbsenceHost {
        let absenceMessages: Results<OCTMessageAbstract>
        var absenceOnScreen = true
        var absenceCovered = false
        var absenceLogTakesLine = true
        var absenceAtEnd = true
        /// The words of an item of an album, and the anchor of the album.
        var anchors: [String: OCTMessageAbstract] = [:]
        private(set) var puts: [Put] = []

        init(messages: Results<OCTMessageAbstract>) {
            absenceMessages = messages
        }

        func absenceEntry(of message: OCTMessageAbstract) -> OCTMessageAbstract {
            return anchors[message.messageText?.text ?? ""] ?? message
        }

        func absencePut(over entry: OCTMessageAbstract, moves: Bool, returning: Bool) {
            puts.append(Put(over: entry.messageText?.text ?? "", moves: moves, returning: returning))
        }
    }

    /// A group of a profile of the test's own as AirAbsenceMark sees it, on the clocks and the app of the test.
    private final class Desk {
        let world: World
        let conversation: Conversation
        let run: AirAppRun
        let mark: AirAbsenceMark

        init(_ test: AirAbsenceTests) throws {
            world = try test.world(group: true)
            conversation = Conversation(messages: world.messages)
            run = AirAppRun(clock: { [unowned test] in test.runMs }, center: nil)
            mark = AirAbsenceMark(host: conversation, run: run, center: test.center,
                                  shown: { [unowned test] in test.shown },
                                  online: { [unowned test] in test.online },
                                  clock: { [unowned test] in test.nowMs })
        }

        /// A text of someone else's, ours, or of the history, dated `atMs`, stored as the log hears it.
        @discardableResult
        func say(_ words: String, at atMs: Int64, ours: Bool = false,
                 history: Bool = false) throws -> OCTMessageAbstract {
            let message = try world.text(words, theirs: !ours, at: Double(atMs) / 1000)
            if history {
                message.groupHistorySync = true
                message.groupSenderPeerId = 0
                message.messageText?.groupSenderPubkey = String(repeating: "A1", count: 32)
            }
            try world.write { realm in
                realm.add(message)
            }
            mark.messagesChanged()
            return message
        }
    }

    /// A profile of the test's own with a chat with Amina, or a group with her.
    private final class World {
        let realmManager: OCTRealmManager
        let chat: OCTChat
        let friend: OCTFriend?
        let messages: Results<OCTMessageAbstract>
        let objects: OCTSubmanagerObjectsMock

        init(realmManager: OCTRealmManager, chat: OCTChat, friend: OCTFriend?) {
            self.realmManager = realmManager
            self.chat = chat
            self.friend = friend
            let realm: RLMRealm = realmManager.realm
            objects = OCTSubmanagerObjectsMock(realm: realm)
            // The order of the log of a conversation (ChatPrivateController, ChatGroupController), newest first.
            let ofTheChat = NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier)
            messages = objects.messages(predicate: ofTheChat)
                .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
        }

        /// A text of Amina's (`theirs`) or ours, delivered, dated `date`.
        func text(_ words: String, theirs: Bool, at date: TimeInterval) throws -> OCTMessageAbstract {
            let messageText = try AirAbsenceTests.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            messageText.text = words
            messageText.isDelivered = true
            let message = try AirAbsenceTests.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            if chat.isGroup {
                message.groupSenderPeerId = theirs ? 7 : 0
            }
            else {
                message.senderUniqueIdentifier = theirs ? friend?.uniqueIdentifier : nil
            }
            message.dateInterval = date
            message.sortTimestamp = date
            message.messageText = messageText
            return message
        }

        func write(_ body: (RLMRealm) throws -> Void) throws {
            let realm: RLMRealm = realmManager.realm
            realm.beginWriteTransaction()
            do {
                try body(realm)
            }
            catch {
                realm.cancelWriteTransaction()
                throw error
            }
            try realm.commitWriteTransaction()
        }
    }

    private func world(group: Bool) throws -> World {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("absence-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try AirAbsenceTests.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        kept.append(realmManager)
        if group {
            let chat = try AirAbsenceTests.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isGroup = true
            chat.groupNumber = 12
            chat.groupName = "Book club"
            chat.groupPeerCount = 2
            chat.lastReadDateInterval = Date().timeIntervalSince1970
            realmManager.add(chat)
            let world = World(realmManager: realmManager, chat: chat, friend: nil)
            kept.append(world.objects)
            try world.write { realm in
                let amina = try AirAbsenceTests.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
                amina.chatUniqueIdentifier = chat.uniqueIdentifier
                amina.peerId = 7
                amina.peerName = "Amina"
                amina.peerPublicKeyHex = String(repeating: "A1", count: 32)
                realm.add(amina)
            }
            return world
        }
        let friend = try AirAbsenceTests.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let world = World(realmManager: realmManager, chat: chat, friend: friend)
        kept.append(world.objects)
        return world
    }

    /// Sixty texts read before, Amina's and ours by turns, a minute apart up to an hour ago.
    /// `count` texts of Amina's, `words` and their number, that come into the log now one after the other.
    private func comeInto(_ world: World, _ words: String, count: Int = 30) throws {
        let now = Date().timeIntervalSince1970
        try world.write { realm in
            for i in 1...count {
                realm.add(try world.text("\(words) \(i)", theirs: true, at: now + Double(i) / 1000))
            }
        }
        settle(for: 0.3)
    }

    private func fill(_ world: World) throws {
        let start = Date().timeIntervalSince1970 - 3_600
        try world.write { realm in
            for i in 0..<60 {
                realm.add(try world.text("Before \(i)", theirs: i % 2 == 0, at: start + Double(i) * 60))
            }
        }
        try world.write { _ in
            world.chat.lastReadDateInterval = Date().timeIntervalSince1970
        }
    }

    /// The chat with Amina on the screen of a window, at the end of its log.
    private func chatWithAmina() throws -> (ChatPrivateController, World) {
        let world = try self.world(group: false)
        try fill(world)
        let screen = personChat(world)
        try show(screen)
        return (screen, world)
    }

    /// A screen of the chat of `world`, not shown yet.
    private func personChat(_ world: World) -> ChatPrivateController {
        let realm: RLMRealm = world.realmManager.realm
        let user = OCTSubmanagerUserMock()
        user.publicKey = String(repeating: "C0DE", count: 16)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let delegate = QuietPersonChat()
        kept += [chats, files, user, delegate]
        return ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                     chat: world.chat,
                                     submanagerChats: chats,
                                     submanagerObjects: world.objects,
                                     submanagerFiles: files,
                                     submanagerUser: user,
                                     delegate: delegate)
    }

    /// The group with Amina on the screen of a window, at the end of its log.
    private func bookClub() throws -> (ChatGroupController, World) {
        let world = try self.world(group: true)
        try fill(world)
        let screen = groupChat(world)
        try show(screen)
        return (screen, world)
    }

    /// A screen of the group of `world`, not shown yet.
    private func groupChat(_ world: World) -> ChatGroupController {
        let realm: RLMRealm = world.realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.selfPublicKey = String(repeating: "C0DE", count: 16)
        groups.onlinePeers[world.chat.groupNumber] = [7]
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietGroupChat()
        kept += [groups, friends, chats, user, delegate]
        return ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                   chat: world.chat,
                                   submanagerGroups: groups,
                                   submanagerObjects: world.objects,
                                   submanagerFriends: friends,
                                   submanagerChats: chats,
                                   submanagerUser: user,
                                   delegate: delegate)
    }

    private func show(_ screen: UIViewController) throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        // The window of the app, which tells of what is presented in it.
        let window = AirWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        settle(for: 0.6)
    }

    // MARK: - What the screen shows

    /// A tap on the name and picture at the top of a chat with a person, as a finger gives it: it opens the dossier
    /// and, again, closes it.
    private func tapTheTitle(of screen: ChatPrivateController) throws {
        let title = try XCTUnwrap(screen.navigationItem.leftBarButtonItems?
            .compactMap { $0.customView as? ChatPrivateTitleView }.first)
        title.sendActions(for: .touchUpInside)
    }

    /// The way back of the contact profile, in the bar the page took from the chat.
    private func closeTheContactPage(of screen: ChatPrivateController) throws {
        let back = try XCTUnwrap(screen.navigationItem.leftBarButtonItems?
            .first { $0.accessibilityIdentifier == "air.chat.dossier.close" }, "the contact profile is not open")
        _ = (back.target as? NSObject)?.perform(try XCTUnwrap(back.action))
        XCTAssertTrue(screen.navigationItem.leftBarButtonItems?.contains { $0.customView is ChatPrivateTitleView } ?? false,
                      "the chat did not get its bar back")
    }

    /// The words of the entry under "Unread messages" on the screen, nil with none there.
    private func lineOnScreen(in table: UITableView, words: (Int) -> OCTMessageAbstract) throws -> String? {
        table.layoutIfNeeded()
        let unread = String(localized: "unread_messages_separator")
        for path in table.indexPathsForVisibleRows ?? [] {
            guard let cell = table.cellForRow(at: path),
                  cell.descendantLabels.contains(where: { $0.text == unread && $0.isShown }) else {
                continue
            }
            return words(path.row).messageText?.text
        }
        return nil
    }

    /// The top of the row "Unread messages" stands at the top of, on the screen of the window; nil when it is not
    /// drawn.
    private func lineTop(in table: UITableView) -> CGFloat? {
        table.layoutIfNeeded()
        let unread = String(localized: "unread_messages_separator")
        let cell = table.visibleCells.first { $0.descendantLabels.contains { $0.text == unread && $0.isShown } }
        return cell.map { $0.convert($0.bounds, to: nil).minY }
    }

    /// The log of a conversation on the screen.
    private func log(of screen: UIViewController) throws -> UITableView {
        return try XCTUnwrap(screen.view.descendants.compactMap { $0 as? UITableView }.first,
                             "the conversation has no log")
    }

    /// The top of what the log shows, on the screen of the window.
    private func visibleTop(of table: UITableView) -> CGFloat {
        let shown = UIEdgeInsetsInsetRect(table.bounds, table.adjustedContentInset)
        return table.convert(shown, to: nil).minY
    }

    private func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    // MARK: - Reading the vectors

    /// tools/absence/absence_vectors.json in the checkout the tests were built from.
    private static func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/absence/absence_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path),
                                 "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private static func int64(_ value: Any?) throws -> Int64 {
        return try XCTUnwrap(value as? NSNumber, "not a number: \(String(describing: value))").int64Value
    }

    fileprivate static func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }
}

/// KHANDAQ (APP-13 i13): what the lock's gate tells a screen reader of "Unread messages", in order: whether its words
/// wait for what is said before them, and the entry under the line on the screen as they are said.
private final class LineReader {
    private(set) var log: [String] = []

    func hear(_ notification: UIAccessibilityNotifications, _ argument: Any?, under: String) {
        let line = String(localized: "unread_messages_separator")
        guard notification == UIAccessibilityAnnouncementNotification else {
            return
        }
        if let words = argument as? NSAttributedString, words.string == line {
            let queued = words.isEqual(to: TheirVideosAskedFor.queued(line))
            log.append((queued ? "said queued, over " : "said with other attributes, over ") + under)
        }
        else if let words = argument as? String, words == line {
            log.append("said at once, over " + under)
        }
    }
}

private final class QuietPersonChat: ChatPrivateControllerDelegate {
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

private final class QuietGroupChat: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

private extension UIView {
    /// Every label under this one, hidden ones included.
    var descendantLabels: [UILabel] {
        return subviews.compactMap { $0 as? UILabel } + subviews.flatMap { $0.descendantLabels }
    }

    /// Every view under this one.
    var descendants: [UIView] {
        return subviews.flatMap { [$0] + $0.descendants }
    }

    /// Whether it and every view it is in are shown.
    var isShown: Bool {
        var view: UIView? = self
        while let one = view {
            if one.isHidden || one.alpha < 0.01 {
                return false
            }
            view = one.superview
        }
        return true
    }
}
