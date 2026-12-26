// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (APP-13 i14, docs/SPOKEN.md sections 6 and 7; Android's AirChatSpeechTest, A-10): what VoiceOver is told by
 itself of a message of theirs that comes into the conversation in front (AirChatSpeech), as Android tells TalkBack:
 once, after what VoiceOver says, the newest of messages close together, at Android's waits; nothing while the
 conversation is not in front, and nothing after of what waited then. Then the two conversations of the app, in a
 profile of the test's own made from the app's classes as AirAbsenceTests makes it. The waits run on the test's own
 clock (AirChatSpeech.now and runAfter); what is told is heard through AirChatSpeech.post. Under a lock,
 LockQuietTests.
 */
final class AirChatSpeechTests: XCTestCase {
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var listeningBefore: (() -> Bool)?
    private var appActiveBefore: (() -> Bool)?
    private var spaceBefore: (() -> String?)?
    private var nowBefore: (() -> TimeInterval)?
    private var runAfterBefore: ((TimeInterval, @escaping () -> Void) -> Void)?

    /// What VoiceOver was told, in order, and whether each waited for what VoiceOver says.
    private var told: [String] = []
    private var queued: [Bool] = []
    /// The test's clock, in seconds, and the blocks that wait on it.
    private var clock: TimeInterval = 1_000
    private var waits: [(due: TimeInterval, order: Int, block: () -> Void)] = []
    private var waitsMade = 0
    /// The app as AirChatSpeech sees it: active or not, and the space open.
    private var active = true
    private var openSpace: String?
    /// Whether the conversation of a speech the test makes is in front.
    private var front = true
    private let center = NotificationCenter()

    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var savedLanguage: Any?
    private var savedNetwork = AirSelfNetwork.state

    override func setUp() {
        super.setUp()
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown, "a lock of another test is still up")
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedNetwork = AirSelfNetwork.state
        AppLanguage.set("en")
        told = []
        queued = []
        clock = 1_000
        waits = []
        active = true
        openSpace = nil
        front = true
        postBefore = AirChatSpeech.post
        listeningBefore = AirChatSpeech.listening
        appActiveBefore = AirChatSpeech.appActive
        spaceBefore = AirChatSpeech.space
        nowBefore = AirChatSpeech.now
        runAfterBefore = AirChatSpeech.runAfter
        AirChatSpeech.post = { [weak self] notification, argument in
            guard let self = self, notification == UIAccessibilityAnnouncementNotification else {
                return
            }
            let words = argument as? NSAttributedString
            self.told.append(words?.string ?? (argument as? String) ?? String(describing: argument))
            self.queued.append(words.map { $0.isEqual(to: TheirVideosAskedFor.queued($0.string)) } ?? false)
        }
        AirChatSpeech.listening = { true }
        AirChatSpeech.appActive = { [weak self] in
            return self?.active ?? false
        }
        AirChatSpeech.space = { [weak self] in
            return self?.openSpace
        }
        AirChatSpeech.now = { [weak self] in
            return self?.clock ?? 0
        }
        AirChatSpeech.runAfter = { [weak self] seconds, block in
            guard let self = self else {
                return
            }
            self.waitsMade += 1
            self.waits.append((due: self.clock + seconds, order: self.waitsMade, block: block))
        }
    }

    override func tearDown() {
        for window in windows {
            window.rootViewController?.dismiss(animated: false)
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        if let post = postBefore, let listening = listeningBefore, let appActive = appActiveBefore,
           let space = spaceBefore, let now = nowBefore, let runAfter = runAfterBefore {
            AirChatSpeech.post = post
            AirChatSpeech.listening = listening
            AirChatSpeech.appActive = appActive
            AirChatSpeech.space = space
            AirChatSpeech.now = now
            AirChatSpeech.runAfter = runAfter
        }
        waits = []
        // What `kept` holds stays as long as the test case, as XCTest keeps it (AirAbsenceTests says why).
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        AirSelfNetwork.update(savedNetwork)
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The waits, as Android's

    func testTheWaitsAreThoseOfAndroid() {
        XCTAssertEqual(AirChatSpeech.settle, 0.6, "Android's SETTLE_MS")
        XCTAssertEqual(AirChatSpeech.longestWait, 2, "Android's LONGEST_WAIT_MS")
    }

    func testOneOfTheirsThatComesIsToldOnceWhenNoOtherFollows() throws {
        let log = try logOnAScreen()
        let speech = makeSpeech()
        speech.came("Amina: Salam", from: log)
        advance(AirChatSpeech.settle - 0.1)
        XCTAssertEqual(told, [], "it did not wait for another")
        advance(0.2)
        XCTAssertEqual(told, ["Amina: Salam"])
        XCTAssertEqual(queued, [true], "it was told over what VoiceOver says")
        advance(10)
        XCTAssertEqual(told, ["Amina: Salam"], "told more than once")
    }

    func testABurstIsToldOnceAsItsNewest() throws {
        let log = try logOnAScreen()
        let speech = makeSpeech()
        for i in 1...30 {
            speech.came("Yusuf: message \(i)", from: log)
            advance(0.05)
        }
        advance(10)
        XCTAssertEqual(told, ["Yusuf: message 30"], "a queue of thirty")
    }

    func testTwoThatComeApartAreToldEach() throws {
        let log = try logOnAScreen()
        let speech = makeSpeech()
        speech.came("Amina: Salam", from: log)
        advance(AirChatSpeech.settle + 0.1)
        speech.came("Amina: how are you?", from: log)
        advance(AirChatSpeech.settle + 0.1)
        XCTAssertEqual(told, ["Amina: Salam", "Amina: how are you?"])
    }

    /// One every 450 ms for 4.5 s: each comes before the one before it is told. The newest is told 2 s after the first
    /// not told yet: at 2000 ms the fifth (it came at 1800), at 4250 the tenth (4050), then the last.
    func testABurstThatGoesOnKeepsVoiceOverWaitingNoLongerThanTheLongestWait() throws {
        let log = try logOnAScreen()
        let speech = makeSpeech()
        for i in 0...10 {
            speech.came("Yusuf: \(i)", from: log)
            if i == 4 {
                XCTAssertEqual(told, [])
            }
            advance(0.45)
        }
        advance(10)
        XCTAssertEqual(told, ["Yusuf: 4", "Yusuf: 9", "Yusuf: 10"], "not three of eleven")
    }

    // MARK: - Nothing while the conversation is not in front

    /// Another screen over the conversation, its dossier, the app in the background: the conversation goes out of
    /// front (viewWillDisappear, the dossier, stops it). What waited is not told, even when it is back before its
    /// time, and nothing is told while it is not in front.
    func testNothingIsToldOnceTheConversationWentAway() throws {
        let log = try logOnAScreen()
        let speech = makeSpeech()
        speech.came("Amina: Salam", from: log)
        speech.stop()
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "what waited as the conversation went was told")

        front = false
        XCTAssertFalse(speech.isOpen(log))
        speech.came("Amina: are you there?", from: log)
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "told while the conversation was not in front")

        front = true
        speech.came("Amina: one more", from: log)
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, ["Amina: one more"])
    }

    /// The app not active: nothing is told. What waits as the app leaves the screen is not told, even when it is back
    /// before its time.
    func testNothingIsToldWhileTheAppIsNotActiveNorOnceItLeft() throws {
        let log = try logOnAScreen()
        let speech = makeSpeech()
        active = false
        XCTAssertFalse(speech.isOpen(log))
        speech.came("Amina: Salam", from: log)
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "told with the app not active")

        active = true
        speech.came("Amina: are you there?", from: log)
        center.post(name: .UIApplicationWillResignActive, object: nil)
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "what waited as the app left was told")

        speech.came("Amina: one more", from: log)
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, ["Amina: one more"])
    }

    /// A lock that comes or goes ends the wait: nothing that waited then is told, now or after (under a lock itself,
    /// LockQuietTests).
    func testALockThatComesOrGoesEndsTheWait() throws {
        let log = try logOnAScreen()
        let speech = makeSpeech()
        speech.came("Amina: Salam", from: log)
        center.post(name: .khandaqLockCoverDidChange, object: nil)
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "what waited as a lock came was told")

        speech.came("Amina: one more", from: log)
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, ["Amina: one more"])
    }

    /// Another screen presented over the conversation ends the wait once what is presented settled, a turn of the main
    /// queue after the window tells of it, even when it went again before the time; a part over it, which leaves the
    /// conversation in front (AirAbsenceMark.isCovered), does not.
    func testAnotherScreenThatComesOverTheConversationEndsTheWait() throws {
        let log = try logOnAScreen()
        let speech = makeSpeech()
        speech.came("Amina: Salam", from: log)
        front = false
        center.post(name: .airWindowPresentationsChanged, object: nil)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        front = true
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "what waited as another screen came over the conversation was told")

        speech.came("Amina: one more", from: log)
        center.post(name: .airWindowPresentationsChanged, object: nil)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, ["Amina: one more"], "a part over the conversation ended the wait")
    }

    func testNothingIsToldFromALogOffTheScreenOrInAnotherSpace() throws {
        let log = try logOnAScreen()
        let speech = makeSpeech()
        speech.came("Amina: Salam", from: log)
        log.isHidden = true
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "told from a log hidden")

        log.isHidden = false
        speech.came("Amina: are you there?", from: log)
        openSpace = "B7C1"
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "told in another space than the one it came in")

        speech.came("Amina: hello?", from: log)
        log.removeFromSuperview()
        advance(AirChatSpeech.longestWait)
        XCTAssertFalse(speech.isOpen(log))
        XCTAssertEqual(told, [], "told from a log out of its window")
    }

    // MARK: - What is told

    /// Who wrote it, isolated, and the start of its words as its row in the list of chats says them: on one line,
    /// 120 characters at most (ChatListContent.spokenStart); the words alone with no name; nothing with no words.
    func testWhatIsToldOfAMessageIsWhoAndTheWordsOfItsRow() {
        let english = SpokenJoin.english
        XCTAssertEqual(AirChatSpeech.words(author: "Amina", line: "Salam alaykum", join: english),
                       "\u{2068}Amina\u{2069}: Salam alaykum")
        let photo = ChatListContent.fileLine(fileName: "IMG_0001.jpg", outgoing: false)
        XCTAssertEqual(photo, String(localized: "media_label_photo"))
        XCTAssertEqual(AirChatSpeech.words(author: "Amina", line: photo, join: english),
                       "\u{2068}Amina\u{2069}: " + photo)
        XCTAssertEqual(AirChatSpeech.words(author: "", line: "Salam alaykum", join: english), "Salam alaykum")
        XCTAssertNil(AirChatSpeech.words(author: "Amina", line: " \n ", join: english))
        XCTAssertEqual(AirChatSpeech.words(author: "Amina", line: "  See you\nat five  ", join: english),
                       "\u{2068}Amina\u{2069}: See you at five")
        let long = String(repeating: "word ", count: 40)
        XCTAssertEqual(AirChatSpeech.words(author: "Amina", line: long, join: english),
                       "\u{2068}Amina\u{2069}: " + String(long.prefix(117)) + "...")
        let flag = "\u{1F1F7}\u{1F1FA}"
        XCTAssertEqual(ChatListContent.spokenStart(String(repeating: flag, count: 130)),
                       String(repeating: flag, count: 117) + "...")
        let whole = String(repeating: "a", count: 120)
        XCTAssertEqual(ChatListContent.spokenStart(whole), whole, "120 characters clipped")
    }

    func testWhatIsToldIsOnlyTheirsAndNoServiceRow() throws {
        let person = try makeChat(group: false)
        XCTAssertTrue(AirChatSpeech.speaks(try message(in: person, theirs: true), in: person))
        XCTAssertFalse(AirChatSpeech.speaks(try message(in: person, theirs: false), in: person), "ours")
        let call = try message(in: person, theirs: true)
        call.messageText = nil
        call.messageCall = try GroupTestBed.appClass("OCTMessageCall", as: OCTMessageCall.Type.self).init()
        XCTAssertFalse(AirChatSpeech.speaks(call, in: person), "the row of a call")
        let saved = try makeChat(group: false)
        saved.isSavedMessages = true
        XCTAssertFalse(AirChatSpeech.speaks(try message(in: saved, theirs: true), in: saved), "Saved Messages")
        let timer = try message(in: person, theirs: true)
        timer.groupSystemMessage = true
        XCTAssertFalse(AirChatSpeech.speaks(timer, in: person), "a service line")

        let group = try makeChat(group: true)
        XCTAssertTrue(AirChatSpeech.speaks(try message(in: group, theirs: true), in: group))
        XCTAssertFalse(AirChatSpeech.speaks(try message(in: group, theirs: false), in: group), "ours")
        let synced = try message(in: group, theirs: true)
        synced.groupHistorySync = true
        XCTAssertFalse(AirChatSpeech.speaks(synced, in: group), "history a member kept")
        let line = try message(in: group, theirs: true)
        line.groupSystemMessage = true
        XCTAssertFalse(AirChatSpeech.speaks(line, in: group), "a service line")
    }

    // MARK: - The conversations of the app

    /// A message of Amina's that comes into the chat in front is told once, after what VoiceOver says: her name and
    /// its words; of three that come at once, the newest.
    func testAMessageOfThePersonsThatComesIsToldOnce() throws {
        AirSelfNetwork.update(.direct)
        let (_, world) = try chatWithAmina()
        try come(into: world, "Salam alaykum")
        XCTAssertEqual(told, [], "it did not wait for another")
        advance(AirChatSpeech.settle)
        XCTAssertEqual(told, [heard("Amina", "Salam alaykum")])
        XCTAssertEqual(queued, [true], "it was told over what VoiceOver says")

        let now = Date().timeIntervalSince1970
        try world.write { realm in
            for i in 1...3 {
                realm.add(try world.text("Came \(i)", theirs: true, at: now + Double(i) / 1000))
            }
        }
        settle(for: 0.3)
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [heard("Amina", "Salam alaykum"), heard("Amina", "Came 3")])
    }

    /// Ours and a service line are not told, nor anything while VoiceOver does not run.
    func testOursAServiceLineAndAnythingWithNoScreenReaderAreNotTold() throws {
        AirSelfNetwork.update(.direct)
        let (_, world) = try chatWithAmina()
        try come(into: world, "See you at five", theirs: false)
        let line = try world.text("The timer changed", theirs: true, at: Date().timeIntervalSince1970)
        line.groupSystemMessage = true
        try world.write { realm in
            realm.add(line)
        }
        settle(for: 0.3)
        AirChatSpeech.listening = { false }
        try come(into: world, "Salam alaykum")
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "ours, a service line, or a message with no screen reader was told")
    }

    /// What waits as another screen comes over the chat, and what comes while it stands over it, is not told, then or
    /// once the chat is back; what comes after is.
    func testNothingIsToldOfWhatComesUnderAnotherScreen() throws {
        AirSelfNetwork.update(.direct)
        let (screen, world) = try chatWithAmina()
        let navigation = try XCTUnwrap(screen.navigationController)
        try come(into: world, "As another screen came")
        navigation.pushViewController(UIViewController(), animated: false)
        settle(for: 0.3)
        try come(into: world, "Under another screen")
        navigation.popViewController(animated: false)
        settle(for: 0.6)
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "what waited as another screen came, or came under it, was told")

        try come(into: world, "In front")
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [heard("Amina", "In front")])
    }

    /// What waits as the dossier of the person opens over the chat, and what comes while it stands over it, is not
    /// told, then or once it closed.
    func testNothingIsToldOfWhatComesUnderTheDossier() throws {
        AirSelfNetwork.update(.direct)
        let (screen, world) = try chatWithAmina()
        try come(into: world, "As the dossier opened")
        try tapTheTitle(of: screen)
        settle(for: 0.6)
        try come(into: world, "Under the dossier")
        try closeTheContactPage(of: screen)
        settle(for: 0.8)
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "what waited as the dossier opened, or came under it, was told")
    }

    /// What waits as a screen is presented over the chat that leaves it in its window, and what comes while it stands
    /// over it, is not told, then or once it went: a screen over the full screen, one over the context of the chat's
    /// navigation, and a sheet at its full height, none of which makes the chat disappear. What comes after is told.
    func testNothingIsToldOfWhatComesUnderAScreenPresentedOverTheChat() throws {
        AirSelfNetwork.update(.direct)
        let (screen, world) = try chatWithAmina()
        let navigation = try XCTUnwrap(screen.navigationController)
        let styles: [(String, UIModalPresentationStyle)] = [("over the full screen", .overFullScreen),
                                                            ("over the context", .overCurrentContext),
                                                            ("a sheet at its full height", .pageSheet)]
        for (name, style) in styles {
            told = []
            try come(into: world, "As a screen came over")
            let over = UIViewController()
            over.modalPresentationStyle = style
            navigation.present(over, animated: false)
            settle(for: 0.3)
            XCTAssertNotNil(screen.view.window, "\(name): the chat left its window")
            try come(into: world, "Under the screen over it")
            advance(AirChatSpeech.longestWait)
            XCTAssertEqual(told, [], "\(name): what waited as it came over the chat, or came under it, was told")

            over.dismiss(animated: false)
            settle(for: 0.6)
            advance(AirChatSpeech.longestWait)
            XCTAssertEqual(told, [], "\(name): what waited as it came, or came under it, was told once it went")

            try come(into: world, "In front")
            advance(AirChatSpeech.longestWait)
            XCTAssertEqual(told, [heard("Amina", "In front")], "\(name): what came once it went")
        }
    }

    /// Back with the node not online, what was missed comes under "Unread messages", which tells of it: none of it is
    /// told by itself. Once the person types, what comes is told.
    func testWhatWasMissedIsToldByItsLineNotByItself() throws {
        AirSelfNetwork.update(.offline)
        let (screen, world) = try chatWithAmina()
        let navigation = try XCTUnwrap(screen.navigationController)
        navigation.pushViewController(UIViewController(), animated: false)
        settle(for: 0.3)
        navigation.popViewController(animated: false)
        settle(for: 0.3)
        try come(into: world, "Missed 1")
        try come(into: world, "Missed 2")
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "what was missed was told by itself")

        let field = try XCTUnwrap(firstView(ChatInputView.self, in: screen.view), "the chat has no field")
        field.text = "S"
        try come(into: world, "Salam alaykum")
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [heard("Amina", "Salam alaykum")])
    }

    /// A member's message that comes into the group in front is told once, after what VoiceOver says: the member's
    /// name and its words.
    func testAMembersMessageThatComesIntoTheGroupIsToldOnce() throws {
        AirSelfNetwork.update(.direct)
        let (_, world) = try bookClub()
        try come(into: world, "Salam alaykum")
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [heard("Amina", "Salam alaykum")])
        XCTAssertEqual(queued, [true], "it was told over what VoiceOver says")
    }

    /// Ours in a group is not told, nor a row the history brought, nor anything while VoiceOver does not run.
    func testOursAndTheHistoryOfAGroupAndAnythingWithNoScreenReaderAreNotTold() throws {
        AirSelfNetwork.update(.direct)
        let (_, world) = try bookClub()
        try come(into: world, "See you at five", theirs: false)
        let history = try world.text("From before", theirs: true, at: Date().timeIntervalSince1970)
        history.groupHistorySync = true
        history.groupSenderPeerId = 0
        history.messageText?.groupSenderPubkey = String(repeating: "A1", count: 32)
        try world.write { realm in
            realm.add(history)
        }
        settle(for: 0.3)
        AirChatSpeech.listening = { false }
        try come(into: world, "Are you there?")
        advance(AirChatSpeech.longestWait)
        XCTAssertEqual(told, [], "ours, the history, or a message with no screen reader was told")
    }

    // MARK: - The clock

    /// The test's clock moved on by `seconds`: each block due by then runs, in the order of when it is due, the clock
    /// at its time.
    private func advance(_ seconds: TimeInterval) {
        let end = clock + seconds
        while let next = waits.enumerated().filter({ $0.element.due <= end })
            .min(by: { ($0.element.due, $0.element.order) < ($1.element.due, $1.element.order) }) {
            waits.remove(at: next.offset)
            clock = max(clock, next.element.due)
            next.element.block()
        }
        clock = end
    }

    /// The main loop run for `seconds`: what Realm tells of a write comes.
    private func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    // MARK: - A speech of the test's own

    private func makeSpeech() -> AirChatSpeech {
        let speech = AirChatSpeech(center: center) { [weak self] in
            return self?.front ?? false
        }
        kept.append(speech)
        return speech
    }

    /// The log of a screen in a window of the test's own.
    private func logOnAScreen() throws -> UIView {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        let screen = UIViewController()
        window.rootViewController = screen
        window.isHidden = false
        let log = UITableView(frame: CGRect(x: 0, y: 100, width: 390, height: 600))
        screen.view.addSubview(log)
        windows.append(window)
        return log
    }

    /// What VoiceOver is told of a message of `author`'s with `words`, in the app's language.
    private func heard(_ author: String, _ words: String) -> String {
        return NameDisplay.spokenName(author) + SpokenJoin.current.afterLabel + words
    }

    private func makeChat(group: Bool) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = group
        chat.uniqueIdentifier = UUID().uuidString
        return chat
    }

    /// A text of theirs or ours in `chat`, not stored.
    private func message(in chat: OCTChat, theirs: Bool) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "Salam"
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        if chat.isGroup {
            message.groupSenderPeerId = theirs ? 7 : 0
        }
        else {
            message.senderUniqueIdentifier = theirs ? "1A5A" : nil
        }
        message.messageText = text
        return message
    }

    // MARK: - The conversations

    /// A profile of the test's own with a chat with Amina, or a group with her.
    private final class World {
        let realmManager: OCTRealmManager
        let chat: OCTChat
        let friend: OCTFriend?
        let objects: OCTSubmanagerObjectsMock

        init(realmManager: OCTRealmManager, chat: OCTChat, friend: OCTFriend?) {
            self.realmManager = realmManager
            self.chat = chat
            self.friend = friend
            objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        }

        /// A text of Amina's (`theirs`) or ours, delivered, dated `date`.
        func text(_ words: String, theirs: Bool, at date: TimeInterval) throws -> OCTMessageAbstract {
            let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            messageText.text = words
            messageText.isDelivered = true
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            if chat.isGroup {
                message.groupSenderPeerId = theirs ? 7 : 0
                messageText.groupPeerName = theirs ? "Amina" : nil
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
            .appendingPathComponent("chat-speech-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        kept.append(realmManager)
        if group {
            let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.isGroup = true
            chat.groupNumber = 12
            chat.groupName = "Book club"
            chat.groupPeerCount = 2
            chat.lastReadDateInterval = Date().timeIntervalSince1970
            realmManager.add(chat)
            let world = World(realmManager: realmManager, chat: chat, friend: nil)
            kept.append(world.objects)
            try world.write { realm in
                let amina = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
                amina.chatUniqueIdentifier = chat.uniqueIdentifier
                amina.peerId = 7
                amina.peerName = "Amina"
                amina.peerPublicKeyHex = String(repeating: "A1", count: 32)
                realm.add(amina)
            }
            return world
        }
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let world = World(realmManager: realmManager, chat: chat, friend: friend)
        kept.append(world.objects)
        return world
    }

    /// Twenty texts read before, Amina's and ours by turns, a minute apart up to twenty minutes ago.
    private func fill(_ world: World) throws {
        let start = Date().timeIntervalSince1970 - 1_200
        try world.write { realm in
            for i in 0..<20 {
                realm.add(try world.text("Before \(i)", theirs: i % 2 == 0, at: start + Double(i) * 60))
            }
        }
        try world.write { _ in
            world.chat.lastReadDateInterval = Date().timeIntervalSince1970
        }
    }

    /// A text of Amina's, or ours, that comes into the log of `world` now, and what Realm tells of it heard.
    private func come(into world: World, _ words: String, theirs: Bool = true) throws {
        try world.write { realm in
            realm.add(try world.text(words, theirs: theirs, at: Date().timeIntervalSince1970))
        }
        settle(for: 0.3)
    }

    /// The chat with Amina on the screen of a window, at the end of its log.
    private func chatWithAmina() throws -> (ChatPrivateController, World) {
        let world = try self.world(group: false)
        try fill(world)
        let realm: RLMRealm = world.realmManager.realm
        let user = OCTSubmanagerUserMock()
        user.publicKey = String(repeating: "C0DE", count: 16)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let delegate = QuietSpeechConversation()
        kept += [chats, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: world.chat,
                                           submanagerChats: chats,
                                           submanagerObjects: world.objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        try show(screen)
        return (screen, world)
    }

    /// The group with Amina on the screen of a window, at the end of its log.
    private func bookClub() throws -> (ChatGroupController, World) {
        let world = try self.world(group: true)
        try fill(world)
        let realm: RLMRealm = world.realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.selfPublicKey = String(repeating: "C0DE", count: 16)
        groups.onlinePeers[world.chat.groupNumber] = [7]
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietSpeechGroup()
        kept += [groups, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: world.chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: world.objects,
                                         submanagerFriends: friends,
                                         submanagerChats: chats,
                                         submanagerUser: user,
                                         delegate: delegate)
        try show(screen)
        return (screen, world)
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
        windows.append(window)
        settle(for: 0.6)
    }

    /// A tap on the name and picture at the top of a chat with a person, as a finger gives it: it opens the dossier.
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

private final class QuietSpeechConversation: ChatPrivateControllerDelegate {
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

private final class QuietSpeechGroup: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
