// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// What the list and its toast told a screen reader, in order: where layout changes took its focus, and what was said.
private final class AcceptReader {
    /// The view a screen reader's focus stands on; nil for nowhere in the list.
    var focused: UIView?
    /// The elements layout changes took the focus to, in order.
    private(set) var moves: [NSObject?] = []
    /// Each move ("focus") and each announcement, with its words and whether they wait for what is said before them.
    private(set) var log: [String] = []

    func hear(_ notification: UIAccessibilityNotifications, _ argument: Any?) {
        if notification == UIAccessibilityLayoutChangedNotification {
            let element = argument as? NSObject
            moves.append(element)
            focused = element as? UIView
            log.append("focus")
        }
        else if notification == UIAccessibilityAnnouncementNotification {
            if let words = argument as? String {
                log.append("said at once: " + words)
            }
            else if let words = argument as? NSAttributedString {
                let queued = words.isEqual(to: TheirVideosAskedFor.queued(words.string))
                log.append((queued ? "said queued: " : "said with other attributes: ") + words.string)
            }
            else {
                log.append("said: \(String(describing: argument))")
            }
        }
        else {
            log.append("\(notification): \(String(describing: argument))")
        }
    }
}

/// A profile of the test's own: the requests that wait, in the store objcTox keeps them in. Accept takes the request
/// away and adds the contact, as objcTox does (OCTSubmanagerFriendsMock with the store).
private final class AcceptWorld {
    let realmManager: OCTRealmManager
    let groups = OCTSubmanagerGroupsMock()
    let objects: OCTSubmanagerObjectsMock
    let chats: OCTSubmanagerChatsMock
    let friends = OCTSubmanagerFriendsMock()
    let directory: URL
    private(set) var requests: [String: OCTFriendRequest] = [:]

    init() throws {
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("accepted-card-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let file = directory.appendingPathComponent("profile.realm")
        realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: file, encryptionKey: nil))
        groups.realm = realmManager.realm
        objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        chats = OCTSubmanagerChatsMock(realm: realmManager.realm)
        friends.realm = realmManager.realm
    }

    /// The letters of the requests, the newest first: their cards stand in this order, whenever each came.
    static let letters = ["A", "B", "C", "D"]

    /// The key of `letter`'s request: the letter 64 times, the test's own, no person's.
    static func key(_ letter: String) -> String {
        return String(repeating: letter, count: 64)
    }

    /// Requests from each of `letters`, each a minute older than the one before it in `AcceptWorld.letters`.
    func addRequests(_ letters: [String]) throws {
        for letter in letters {
            let age = try XCTUnwrap(AcceptWorld.letters.firstIndex(of: letter), letter)
            let request = try GroupTestBed.appClass("OCTFriendRequest", as: OCTFriendRequest.Type.self).init()
            request.publicKey = AcceptWorld.key(letter)
            request.message = "Hello from " + letter
            request.dateInterval = 1_800_000_000 - 60 * TimeInterval(age)
            realmManager.add(request)
            requests[letter] = request
        }
    }

    /// The request of `letter` taken away, as objcTox takes one away.
    func removeRequest(_ letter: String) {
        guard let request = requests[letter], !request.isInvalidated else {
            return
        }
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        realm.delete(request)
        try? realm.commitWriteTransaction()
    }
}

/// KHANDAQ (accessibility I-56, 23.12.2026; docs/SPOKEN.md sections 5 and 7): Accept on a request's card in the list
/// of chats. The card went with nothing said, while Decline beside it says "Request declined", and VoiceOver's focus,
/// which stood on Accept, went with the card. Now, where the focus stood in the card, it goes to what the list reads in
/// the card's place once the list is built without it (a section's heading, or the first element of a row; with
/// nothing after it, what stands before it), and "Request accepted" comes as the app's toast, queued after what
/// VoiceOver says there. A focus that stood elsewhere stays, and the toast speaks as Decline's does. As
/// Android's (AcceptedCardFocusTest, A-19). The cards are the app's (AirRequestCell) in the app's list
/// (AirListDataSource) over a profile of the test's own; Accept is the card's own button; what the screen reader is
/// told is heard through AirListDataSource.post and AirToast.post, and where its focus stands is the test's
/// (AirListDataSource.isFocused). Decline beside it (accessibility I-64, 23.12.2026): its focus goes the same way as
/// the list is built without the card, and the toast's words and Undo wait for what VoiceOver says there; Undo taken
/// with VoiceOver's focus on it gives the focus to the card back. As Android's (DeclinedCardFocusTest, A-61).
/// APP-13 i7: every toast says its words once it has shown, after what VoiceOver says, wherever the focus stands.
final class AcceptedCardFocusTests: XCTestCase {
    private var kept: [AnyObject] = []
    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    private var filter: AirFilter = .all
    /// The window of the test host that was key before a test's own: key again after it.
    private var previousKeyWindow: UIWindow?
    /// The list's and the toast's own ways to a screen reader, kept while a test listens (listen()).
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var isFocusedBefore: ((UIView) -> Bool)?
    private var toastPostBefore: ((UIAccessibilityNotifications, Any?) -> Void)?

    override func setUp() {
        super.setUp()
        filter = AirFilter.current
        AirFilter.current = .all
        UIView.setAnimationsEnabled(false)
    }

    override func tearDown() {
        if let post = postBefore, let isFocused = isFocusedBefore, let toastPost = toastPostBefore {
            AirListDataSource.post = post
            AirListDataSource.isFocused = isFocused
            AirToast.post = toastPost
        }
        postBefore = nil
        isFocusedBefore = nil
        toastPostBefore = nil
        for window in windows {
            window.rootViewController = nil
            window.isHidden = true
        }
        windows = []
        previousKeyWindow?.makeKey()
        previousKeyWindow = nil
        UIView.setAnimationsEnabled(true)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        // Accept keeps the time a request came for the new contact (AirLocalStore.noteAccepted): the test's keys go.
        for letter in AcceptWorld.letters {
            AirLocalStore.shared.forget(publicKey: AcceptWorld.key(letter))
        }
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        AirFilter.current = filter
        super.tearDown()
    }

    /// VoiceOver's focus on Accept of the first card goes, once the list is built without the card, to the first
    /// element of the card in its place (in the app its title); then "Request accepted", queued after it.
    func testVoiceOversFocusOnAcceptGoesToTheNextCardThenRequestAcceptedIsSaid() throws {
        let world = try AcceptWorld()
        try world.addRequests(["A", "B", "C"])
        let (_, table, _) = try shownList(of: world)
        let reader = listen()

        let accept = try acceptButton(of: "A", in: table)
        reader.focused = accept
        accept.sendActions(for: .touchUpInside)
        XCTAssertEqual(reader.log, [], "nothing before the list is built without the card")
        settle()

        XCTAssertNil(card("A", in: table), "card A gone")
        let first = try firstElement(of: "B", in: table)
        XCTAssertEqual(reader.log, ["focus", "said queued: Request accepted"])
        XCTAssertTrue(firstMove(of: reader) === first,
                      "the first element of card B, in A's place: \(String(describing: reader.moves))")
    }

    /// The last card: in its place stands the heading of the section after the cards (Chats, where the new contact is).
    func testTheLastCardGivesItToTheHeadingThatStandsInItsPlace() throws {
        let world = try AcceptWorld()
        try world.addRequests(["A", "B", "C"])
        let (_, table, _) = try shownList(of: world)
        let reader = listen()

        let accept = try acceptButton(of: "C", in: table)
        reader.focused = accept
        accept.sendActions(for: .touchUpInside)
        settle()

        XCTAssertNil(card("C", in: table), "card C gone")
        let heading = try XCTUnwrap(table.headerView(forSection: 1), "the heading of the section after the cards")
        XCTAssertEqual(reader.log, ["focus", "said queued: Request accepted"])
        XCTAssertTrue(firstMove(of: reader) === heading,
                      "the heading after the cards: \(String(describing: reader.moves))")
    }

    /// Under the filter Requests the new contact is not listed: with nothing after the last card, the card before it
    /// takes the focus.
    func testWithNothingAfterItTheCardBeforeTakesIt() throws {
        AirFilter.current = .requests
        let world = try AcceptWorld()
        try world.addRequests(["A", "B", "C"])
        let (_, table, _) = try shownList(of: world)
        let reader = listen()

        let accept = try acceptButton(of: "C", in: table)
        reader.focused = accept
        accept.sendActions(for: .touchUpInside)
        settle()

        XCTAssertNil(card("C", in: table), "card C gone")
        let first = try firstElement(of: "B", in: table)
        XCTAssertEqual(reader.log, ["focus", "said queued: Request accepted"])
        XCTAssertTrue(firstMove(of: reader) === first, "card B's first: \(String(describing: reader.moves))")
    }

    /// Accept pressed with VoiceOver's focus elsewhere (a switch, Voice Control): the focus stays where it stood, and
    /// the toast speaks as Decline's does, once it has shown, after what VoiceOver says (APP-13 i7).
    func testAFocusThatStoodElsewhereStaysAndTheToastSpeaksAsDeclinesDoes() throws {
        let world = try AcceptWorld()
        try world.addRequests(["A", "B", "C"])
        let (_, table, _) = try shownList(of: world)
        let reader = listen()

        let elsewhere = try cardTitle(of: "C", in: table)
        reader.focused = elsewhere
        try acceptButton(of: "A", in: table).sendActions(for: .touchUpInside)
        settle()

        XCTAssertNil(card("A", in: table), "card A gone")
        XCTAssertEqual(reader.log, ["said queued: Request accepted"])
        XCTAssertTrue(reader.focused === elsewhere, "the focus stays on card C's title")
    }

    /// With no screen reader nothing moves, and the toast comes once the card is gone, its words as every toast's.
    func testWithNoScreenReaderNothingMovesAndTheToastComesOnceTheCardIsGone() throws {
        let world = try AcceptWorld()
        try world.addRequests(["A", "B"])
        let (_, table, _) = try shownList(of: world)
        let reader = listen()

        try acceptButton(of: "A", in: table).sendActions(for: .touchUpInside)
        XCTAssertEqual(reader.log, [], "nothing while the card shows")
        settle()

        XCTAssertNil(card("A", in: table), "card A gone")
        XCTAssertEqual(reader.log, ["said queued: Request accepted"])
    }

    /// Nothing is said while the list still shows the card, built again meanwhile for another request; once objcTox
    /// takes the request away, the answer comes.
    func testACardStillShownSaysNothingUntilItGoes() throws {
        let world = try AcceptWorld()
        try world.addRequests(["A", "B"])
        let (_, table, _) = try shownList(of: world)
        let reader = listen()
        // The request stays for now: Accept asks objcTox, which takes it away a moment later.
        world.friends.realm = nil

        let accept = try acceptButton(of: "A", in: table)
        reader.focused = accept
        accept.sendActions(for: .touchUpInside)
        try world.addRequests(["D"])
        settle()
        XCTAssertNotNil(card("A", in: table), "card A still there")
        XCTAssertNotNil(card("D", in: table), "card D on the list")
        XCTAssertEqual(reader.log, [], "nothing while the card shows")

        world.removeRequest("A")
        settle()
        XCTAssertNil(card("A", in: table), "card A gone")
        let first = try firstElement(of: "B", in: table)
        XCTAssertEqual(reader.log, ["focus", "said queued: Request accepted"])
        XCTAssertTrue(firstMove(of: reader) === first, "card B's first: \(String(describing: reader.moves))")
    }

    /// The answer comes once: later builds of the list move nothing and say nothing.
    func testTheAnswerComesOnceAndLaterBuildsSayNothing() throws {
        let world = try AcceptWorld()
        try world.addRequests(["A", "B"])
        let (_, table, _) = try shownList(of: world)
        let reader = listen()

        let accept = try acceptButton(of: "A", in: table)
        reader.focused = accept
        accept.sendActions(for: .touchUpInside)
        settle()
        XCTAssertEqual(reader.log, ["focus", "said queued: Request accepted"])

        // Another request comes, and the list is built again.
        try world.addRequests(["D"])
        settle()
        XCTAssertNotNil(card("D", in: table), "card D on the list")
        XCTAssertEqual(reader.log, ["focus", "said queued: Request accepted"], "nothing more")
    }

    /// A card accepted just before the list was left says nothing when the list comes back.
    func testACardAcceptedJustBeforeTheListWasLeftSaysNothingWhenItComesBack() throws {
        let world = try AcceptWorld()
        try world.addRequests(["A", "B"])
        let (list, table, holder) = try shownList(of: world)
        let reader = listen()

        let accept = try acceptButton(of: "A", in: table)
        reader.focused = accept
        accept.sendActions(for: .touchUpInside)
        // Left before the list is built again: it waits while it is off the screen.
        table.removeFromSuperview()
        settle()
        holder.view.addSubview(table)
        table.frame = holder.view.bounds
        list.willAppear()
        list.didAppear()
        settle()

        XCTAssertNil(card("A", in: table), "card A gone")
        XCTAssertEqual(reader.log, [], "nothing said when the list comes back")
    }

    // MARK: - Decline (accessibility I-64)

    /// VoiceOver's focus on Decline of the first card goes, as the list is built without the card, to the first
    /// element of the card in its place; then "Request declined" and its Undo, queued after it.
    func testVoiceOversFocusOnDeclineGoesToTheNextCardThenRequestDeclinedIsSaid() throws {
        let world = try AcceptWorld()
        try world.addRequests(["A", "B", "C"])
        let (_, table, _) = try shownList(of: world)
        let reader = listen()

        let decline = try declineButton(of: "A", in: table)
        reader.focused = decline
        decline.sendActions(for: .touchUpInside)
        toastShown()

        XCTAssertNil(card("A", in: table), "card A gone")
        let first = try firstElement(of: "B", in: table)
        XCTAssertEqual(reader.log, ["focus", "said queued: " + declinedWords])
        XCTAssertTrue(firstMove(of: reader) === first,
                      "the first element of card B, in A's place: \(String(describing: reader.moves))")
    }

    /// Under the filter Requests nothing stands after the last card: the card before it takes the focus.
    func testTheLastCardDeclinedGivesItToTheCardBefore() throws {
        AirFilter.current = .requests
        let world = try AcceptWorld()
        try world.addRequests(["A", "B", "C"])
        let (_, table, _) = try shownList(of: world)
        let reader = listen()

        let decline = try declineButton(of: "C", in: table)
        reader.focused = decline
        decline.sendActions(for: .touchUpInside)
        toastShown()

        XCTAssertNil(card("C", in: table), "card C gone")
        let first = try firstElement(of: "B", in: table)
        XCTAssertEqual(reader.log, ["focus", "said queued: " + declinedWords])
        XCTAssertTrue(firstMove(of: reader) === first, "card B's first: \(String(describing: reader.moves))")
    }

    /// Decline pressed with VoiceOver's focus elsewhere (a switch, Voice Control): the focus stays where it stood, and
    /// the toast speaks once it has shown, after what VoiceOver says, as every toast (APP-13 i7).
    func testAFocusThatStoodElsewhereStaysAsACardIsDeclined() throws {
        let world = try AcceptWorld()
        try world.addRequests(["A", "B", "C"])
        let (_, table, _) = try shownList(of: world)
        let reader = listen()

        let elsewhere = try cardTitle(of: "C", in: table)
        reader.focused = elsewhere
        try declineButton(of: "A", in: table).sendActions(for: .touchUpInside)
        toastShown()

        XCTAssertNil(card("A", in: table), "card A gone")
        XCTAssertEqual(reader.log, ["said queued: " + declinedWords])
        XCTAssertTrue(reader.focused === elsewhere, "the focus stays on card C's title")
    }

    /// Undo taken with VoiceOver's focus on it brings the card back with the focus, on what VoiceOver comes to first
    /// in the card: the focus went with the toast.
    func testUndoTakenWithVoiceOversFocusBringsTheCardBackWithIt() throws {
        let world = try AcceptWorld()
        try world.addRequests(["A", "B", "C"])
        let (_, table, holder) = try shownList(of: world)
        let reader = listen()
        let decline = try declineButton(of: "A", in: table)
        reader.focused = decline
        decline.sendActions(for: .touchUpInside)
        toastShown()
        XCTAssertNil(card("A", in: table), "card A gone")

        let undo = try undoButton(in: holder.view)
        reader.focused = undo
        undo.sendActions(for: .touchUpInside)

        let first = try firstElement(of: "A", in: table)
        XCTAssertEqual(reader.log, ["focus", "said queued: " + declinedWords, "focus"])
        XCTAssertTrue(reader.moves.last.flatMap { $0 } === first,
                      "card A's first, the card back: \(String(describing: reader.moves))")
    }

    /// Undo taken with the focus elsewhere (a finger, Voice Control): the card comes back, and nothing moves.
    func testUndoTakenWithTheFocusElsewhereMovesNothing() throws {
        let world = try AcceptWorld()
        try world.addRequests(["A", "B", "C"])
        let (_, table, holder) = try shownList(of: world)
        let reader = listen()
        let decline = try declineButton(of: "A", in: table)
        reader.focused = decline
        decline.sendActions(for: .touchUpInside)
        toastShown()

        let undo = try undoButton(in: holder.view)
        let elsewhere = try cardTitle(of: "C", in: table)
        reader.focused = elsewhere
        undo.sendActions(for: .touchUpInside)

        XCTAssertNotNil(card("A", in: table), "card A back")
        XCTAssertEqual(reader.log, ["focus", "said queued: " + declinedWords], "nothing more")
        XCTAssertTrue(reader.focused === elsewhere, "the focus stays on card C's title")
    }

    /// What a screen reader comes to in the list, in its order: each section's heading where it has one (not the
    /// pinned rows, not the cards), then its rows.
    func testTheStopsOfTheListAreEachHeadingThenItsRows() {
        let card = AirItem.request(AirRequest(id: "r", publicKey: AcceptWorld.key("A"), message: "", timeText: "",
                                              date: 0))
        let hit = AirItem.message(AirMessageHit(id: "m", chatId: "c", title: "", snippet: "", timeText: ""))
        let snapshot = AirSnapshot(sections: [AirSnapshot.Section(kind: .requests, items: [card, card]),
                                              AirSnapshot.Section(kind: .messages, items: [hit])],
                                   counts: AirCounts(), emptyState: nil)
        XCTAssertEqual(snapshot.stops, [.row(IndexPath(row: 0, section: 0)), .row(IndexPath(row: 1, section: 0)),
                                        .heading(section: 1), .row(IndexPath(row: 0, section: 1))])
        XCTAssertEqual(AirSnapshot.empty.stops, [])
    }

    /// The first element of a view is what a screen reader comes to first in it: the view itself when it is one and
    /// says something; else, past what is hidden, hides its elements or says nothing, the first in it, in the order
    /// of its elements where it gives one, an element that is no view among them.
    func testTheFirstElementOfAViewIsWhatAScreenReaderComesToFirstInIt() {
        let row = UIView()
        let hidden = element("Hidden")
        hidden.isHidden = true
        let covered = UIView()
        covered.accessibilityElementsHidden = true
        covered.addSubview(element("Covered"))
        let group = UIView()
        let title = element("Title")
        group.addSubview(title)
        [hidden, element(""), covered, group, element("Later")].forEach { row.addSubview($0) }
        XCTAssertTrue(AirListDataSource.firstElement(in: row) === title)

        let whole = element("Whole")
        whole.addSubview(element("Inside"))
        XCTAssertTrue(AirListDataSource.firstElement(in: whole) === whole, "read as one")

        let ordered = UIView()
        let first = element("First")
        let second = element("Second")
        [first, second].forEach { ordered.addSubview($0) }
        ordered.accessibilityElements = [second, first]
        XCTAssertTrue(AirListDataSource.firstElement(in: ordered) === second, "the order it gives")
        let made = UIAccessibilityElement(accessibilityContainer: ordered)
        made.isAccessibilityElement = true
        made.accessibilityLabel = "Made"
        let mute = UIAccessibilityElement(accessibilityContainer: ordered)
        mute.isAccessibilityElement = true
        ordered.accessibilityElements = [mute, made, first]
        XCTAssertTrue(AirListDataSource.firstElement(in: ordered) === made, "an element that is no view")

        XCTAssertNil(AirListDataSource.firstElement(in: UIView()), "nothing read")
        XCTAssertNil(AirListDataSource.firstElement(in: element("")), "an element that says nothing")
    }

    // MARK: - Helpers

    /// A screen reader the list and its toast tell where its focus goes and what they say, standing nowhere yet.
    private func listen() -> AcceptReader {
        if postBefore == nil {
            postBefore = AirListDataSource.post
            isFocusedBefore = AirListDataSource.isFocused
            toastPostBefore = AirToast.post
        }
        let reader = AcceptReader()
        AirListDataSource.post = { notification, argument in
            reader.hear(notification, argument)
        }
        AirListDataSource.isFocused = { view in
            return view === reader.focused
        }
        AirToast.post = { notification, argument in
            reader.hear(notification, argument)
        }
        kept.append(reader)
        return reader
    }

    /// The app's list over `world`, on a screen of its own in a key window, shown as the list's screen shows it.
    private func shownList(of world: AcceptWorld) throws -> (AirListDataSource, UITableView, UIViewController) {
        directories.append(world.directory)
        let table = UITableView()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: table,
                                     submanagerChats: world.chats, submanagerGroups: world.groups,
                                     submanagerObjects: world.objects, submanagerFriends: world.friends)
        // The list holds its submanagers weakly: the test keeps them.
        kept += [world, list, table]
        let holder = UIViewController()
        let window = try keyWindow(root: holder)
        windows.append(window)
        holder.view.addSubview(table)
        table.frame = holder.view.bounds
        list.willAppear()
        list.didAppear()
        settle()
        return (list, table, holder)
    }

    /// A window of the test's own, key and visible as the app's is, and laid out.
    private func keyWindow(root: UIViewController) throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = root
        if previousKeyWindow == nil {
            previousKeyWindow = scene.windows.first { $0.isKeyWindow && $0 !== window }
        }
        window.makeKeyAndVisible()
        window.layoutIfNeeded()
        return window
    }

    /// The turns of the main loop that build the list again and lay it out, longer than the list gathers the builds
    /// of a contact who comes (AirListDataSource.presenceRebuildInterval): an Accept then builds it once, the request
    /// and the contact together, and a build that is to come came. KHANDAQ (APP-13 i7): and the toast that came with
    /// it has shown (KQMotion.state) and said its words.
    private func settle() {
        let built = AirListDataSource.presenceRebuildInterval + 0.3
        RunLoop.main.run(until: Date(timeIntervalSinceNow: built + KQMotion.state))
    }

    /// KHANDAQ (APP-13 i7): the turns of the main loop in which a toast shown a moment before shows, its fade in
    /// (KQMotion.state), and says its words.
    private func toastShown() {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: KQMotion.state + 0.3))
    }

    /// The card of `letter` on the list, by what they wrote; nil once it is gone.
    private func card(_ letter: String, in table: UITableView) -> AirRequestCell? {
        table.layoutIfNeeded()
        return table.visibleCells.compactMap { $0 as? AirRequestCell }
            .first { label(in: $0, saying: "Hello from " + letter) != nil }
    }

    private func acceptButton(of letter: String, in table: UITableView) throws -> UIControl {
        let card = try XCTUnwrap(self.card(letter, in: table), "card \(letter)")
        return try XCTUnwrap(view(in: card, identifier: "air.request.accept") as? UIControl, "Accept of card \(letter)")
    }

    private func declineButton(of letter: String, in table: UITableView) throws -> UIControl {
        let card = try XCTUnwrap(self.card(letter, in: table), "card \(letter)")
        return try XCTUnwrap(view(in: card, identifier: "air.request.decline") as? UIControl,
                             "Decline of card \(letter)")
    }

    /// Undo of the toast that shows over the list.
    private func undoButton(in host: UIView) throws -> UIControl {
        return try XCTUnwrap(view(in: host, identifier: "air.toast.action") as? UIControl, "Undo of the toast")
    }

    /// What the toast of a declined request says: its words, then its action, as AirToast joins them.
    private var declinedWords: String {
        return [String(localized: "air_request_declined"), String(localized: "air_undo")]
            .joined(separator: SpokenJoin.current.sentences)
    }

    /// The title of the card of `letter`: a view in the card where a screen reader's focus may stand.
    private func cardTitle(of letter: String, in table: UITableView) throws -> UILabel {
        let card = try XCTUnwrap(self.card(letter, in: table), "card \(letter)")
        return try XCTUnwrap(label(in: card, saying: String(localized: "air_request_tag")),
                             "the title of card \(letter)")
    }

    /// What a screen reader comes to first in the card of `letter`, as the list finds it
    /// (AirListDataSource.firstElement, tested on its own): something in the card, not the card, which is read piece
    /// by piece; in the app its title.
    private func firstElement(of letter: String, in table: UITableView) throws -> NSObject {
        let card = try XCTUnwrap(self.card(letter, in: table), "card \(letter)")
        let first = try XCTUnwrap(AirListDataSource.firstElement(in: card), "nothing read in card \(letter)")
        XCTAssertTrue((first as? UIView)?.isDescendant(of: card) == true && first !== card,
                      "in card \(letter), not the card: \(first)")
        return first
    }

    /// A view a screen reader reads as one, saying `label`.
    private func element(_ label: String) -> UIView {
        let view = UIView()
        view.isAccessibilityElement = true
        view.accessibilityLabel = label
        return view
    }

    private func firstMove(of reader: AcceptReader) -> NSObject? {
        return reader.moves.first.flatMap { $0 }
    }

    private func label(in view: UIView, saying words: String) -> UILabel? {
        if let label = view as? UILabel, label.text == words {
            return label
        }
        for inside in view.subviews {
            if let found = label(in: inside, saying: words) {
                return found
            }
        }
        return nil
    }

    private func view(in root: UIView, identifier: String) -> UIView? {
        if root.accessibilityIdentifier == identifier {
            return root
        }
        for inside in root.subviews {
            if let found = view(in: inside, identifier: identifier) {
                return found
            }
        }
        return nil
    }
}
