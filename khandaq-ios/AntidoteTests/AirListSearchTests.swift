// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 48): the search of the list of chats for messages. Each letter of the command line read the whole history
 on the main thread: every message whose text or file name holds the query, sorted by date. Now the chats it names
 narrow the list at once; the messages it finds are looked for once its typing rests (ChatSearchStepper.typingRest), off
 the main thread, in a Realm of the look's own, and a newer query cancels the look before. Until then the list keeps the
 messages of the query before; a query that looks for nothing empties them at once.

 The tests' own profile in a folder of its own, objcTox's classes as the app has them (GroupTestBed.appClass), and the
 list over it on a screen of its own in a key window, as the app shows it. The list tells where each look begins to read
 the messages (searchBegins).
 */
final class AirListSearchTests: XCTestCase {
    private var folder: URL?
    private var realmManager: OCTRealmManager?
    /// What the list reads, kept by the test: the list holds its submanagers weakly, as the app's manager keeps its
    /// own.
    private var kept: [AnyObject] = []
    private var list: AirListDataSource?
    private var window: UIWindow?
    /// The window of the test host that was key before the test's own: key again after it.
    private var previousKeyWindow: UIWindow?
    private var filter: AirFilter = .all
    private var friend: OCTFriend?
    private var chat: OCTChat?
    /// The looks that began to read the messages, in order.
    private let begun = Begun()

    /// The looks that began to read: their query and whether they read on the main thread. Written off it. A look of a
    /// query held waits where it begins, off the main thread, until the test lets it go, at most 5 s; one on the main
    /// thread does not wait, as the main thread is what lets it go.
    private final class Begun {
        private let lock = NSLock()
        private var entries: [(query: String, onMainThread: Bool)] = []
        private var holds: [String: DispatchSemaphore] = [:]

        func hold(_ query: String) -> DispatchSemaphore {
            let held = DispatchSemaphore(value: 0)
            lock.lock()
            holds[query] = held
            lock.unlock()
            return held
        }

        func note(_ query: String, onMainThread: Bool) {
            lock.lock()
            entries.append((query, onMainThread))
            let held = holds.removeValue(forKey: query)
            lock.unlock()
            if !Thread.isMainThread {
                _ = held?.wait(timeout: .now() + 5)
            }
        }

        var all: [(query: String, onMainThread: Bool)] {
            lock.lock()
            defer {
                lock.unlock()
            }
            return entries
        }
    }

    override func setUp() {
        super.setUp()
        filter = AirFilter.current
        AirFilter.current = .all
        UIView.setAnimationsEnabled(false)
    }

    override func tearDown() {
        GlobalChatSearch.cancelSearch()
        list?.searchBegins = nil
        list = nil
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        previousKeyWindow?.makeKey()
        previousKeyWindow = nil
        UIView.setAnimationsEnabled(true)
        // A look under way ends, and lets its Realm go, before the profile goes.
        GlobalChatSearch.queue.sync {}
        settle(0.3)
        kept = []
        chat = nil
        friend = nil
        realmManager = nil
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        AirFilter.current = filter
        super.tearDown()
    }

    // MARK: When the messages are looked for

    /// S1: three letters, each within the rest of the one before: one look, for the query they make, once the typing
    /// rests.
    func testThreeLettersWithinTheRestAreOneLookForTheLast() throws {
        let ids = try makeList(texts: ["alpine lake", "alpine meadow"])
        let list = try XCTUnwrap(self.list)
        for query in ["a", "al", "alp"] {
            list.setQuery(query)
            settle(0.08)
        }
        XCTAssertTrue(begun.all.isEmpty, "a look began before the typing rested")
        try waitForLooks(1)
        XCTAssertEqual(begun.all.map { $0.query }, ["alp"], "one look, for the query the letters make")
        XCTAssertEqual(Set(shownHits().map { $0.id }), Set(ids))
    }

    /// S4: a query reads nothing at once; its look reads the messages off the main thread.
    func testTheLookReadsTheMessagesOffTheMainThreadAndNotAtTheQuery() throws {
        let ids = try makeList(texts: ["evening walk"])
        let list = try XCTUnwrap(self.list)
        list.setQuery("evening")
        XCTAssertTrue(begun.all.isEmpty, "the query read the messages at once")
        XCTAssertTrue(shownHits().isEmpty)
        try waitForLooks(1)
        XCTAssertEqual(begun.all.map { $0.onMainThread }, [false], "the look read the messages on the main thread")
        XCTAssertEqual(shownHits().map { $0.id }, ids)
    }

    // MARK: What a look shows

    /// S2: what a look read for a query replaced since, before its rows were back on the main thread, is not shown;
    /// the look of the new query shows its own.
    func testWhatALookFoundForAQueryReplacedSinceIsNotShown() throws {
        let ids = try makeList(texts: ["alpha one", "beta one"])
        let list = try XCTUnwrap(self.list)
        let held = begun.hold("alpha")
        list.setQuery("alpha")
        try waitForLooks(1, settling: 0, held: true)
        // Let go, the look of "alpha" reads off the main thread while the main thread waits for it: what it found comes
        // back to the main thread after the new query.
        held.signal()
        GlobalChatSearch.queue.sync {}
        list.setQuery("beta")
        settle(0.1)
        XCTAssertFalse(shownHits().contains(where: { $0.id == ids[0] }),
                       "the rows of a query replaced since were shown")
        try waitForLooks(2)
        XCTAssertEqual(begun.all.map { $0.query }, ["alpha", "beta"])
        XCTAssertEqual(shownHits().map { $0.id }, [ids[1]])
    }

    /// S3: a query that looks for nothing empties the messages at once: the next query shows none of them before its
    /// own look; and the look of a query it replaced before its rest never begins.
    func testAQueryThatLooksForNothingEmptiesTheMessagesAtOnce() throws {
        let ids = try makeList(texts: ["lantern"])
        let list = try XCTUnwrap(self.list)
        list.setQuery("lantern")
        try waitForLooks(1)
        XCTAssertEqual(shownHits().map { $0.id }, ids)
        list.setQuery("  ")
        XCTAssertTrue(shownHits().isEmpty, "the messages stayed for a query that looks for nothing")

        list.setQuery("lantern")
        XCTAssertTrue(shownHits().isEmpty, "the messages of the query before one that looks for nothing came back")
        settle(0.05)
        list.setQuery("")
        settle(ChatSearchStepper.typingRest + 0.4)
        XCTAssertEqual(begun.all.count, 1, "a look began for a query left before its rest")
    }

    /// S6: while the next query waits for its look, the list keeps the messages of the query before; then the look
    /// shows those of the next.
    func testTheMessagesOfTheQueryBeforeStayWhileTheNextIsLookedFor() throws {
        let ids = try makeList(texts: ["river stones", "river bank"])
        let list = try XCTUnwrap(self.list)
        list.setQuery("river")
        try waitForLooks(1)
        XCTAssertEqual(Set(shownHits().map { $0.id }), Set(ids))
        list.setQuery("river bank")
        XCTAssertEqual(Set(shownHits().map { $0.id }), Set(ids), "the messages of the query before went at once")
        try waitForLooks(2)
        XCTAssertEqual(shownHits().map { $0.id }, [ids[1]])
    }

    /// S5: the list finds what the search of the chats finds on the main thread (GlobalChatSearch.run): the newest
    /// first, from the 80 newest messages the query matches; not a reply whose quote alone holds the words (#63), nor a
    /// message past its end (task 31).
    func testTheListFindsWhatTheSearchOfTheChatsFinds() throws {
        let base: TimeInterval = 1_800_000_000
        let texts = (1...85).map { (words: "salam \($0)", date: base + TimeInterval($0)) }
        var quote = MessageReplyHelper.ReplyMeta()
        quote.senderName = "Amina"
        quote.previewText = "salam 85"
        let reply = (words: MessageReplyHelper.encode(quote, bodyText: "ok"), date: base + 90)
        let ids = try makeList(texts: texts.map { $0.words } + [reply.words, "salam, past its end"],
                               dates: texts.map { $0.date } + [reply.date, base + 95],
                               endedLast: true)
        let list = try XCTUnwrap(self.list)
        list.setQuery("salam")
        try waitForLooks(1)
        let shown = shownHits()
        // The 80 newest it matches are the reply and the texts 85 down to 7; the reply is left out.
        let expected = Array(ids[6..<85].reversed())
        XCTAssertEqual(shown.map { $0.id }, expected)
        XCTAssertEqual(shown.first?.snippet, "salam 85")
        let objects = try XCTUnwrap(kept.compactMap { $0 as? OCTSubmanagerObjectsMock }.first)
        let groups = try XCTUnwrap(kept.compactMap { $0 as? OCTSubmanagerGroupsMock }.first)
        let found = GlobalChatSearch.run(query: "salam", submanagerObjects: objects, submanagerGroups: groups).messages
        XCTAssertEqual(shown.map { $0.id }, found.map { $0.messageId })
        XCTAssertEqual(shown.map { $0.snippet }, found.map { $0.snippet })
    }

    // MARK: The bed

    /// A profile of the test's own with a contact, its chat and `texts` in it, each dated `dates` (a second apart
    /// otherwise), the last past its end when `endedLast`; and the list over it on a screen in a key window. The ids
    /// of the texts come back, in their order.
    @discardableResult
    private func makeList(texts: [String], dates: [TimeInterval]? = nil, endedLast: Bool = false) throws -> [String] {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("list-search-\(UUID().uuidString)")
        self.folder = folder
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent("profile.realm"), encryptionKey: nil))
        self.realmManager = realmManager
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "D4", count: 28) + "DDDD0004"
        friend.capabilities2 = ""
        realmManager.add(friend)
        self.friend = friend
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        self.chat = chat

        let start = Date().timeIntervalSince1970 - 3_600
        var ids: [String] = []
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        for (index, words) in texts.enumerated() {
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.uniqueIdentifier = UUID().uuidString
            text.text = words
            text.isDelivered = true
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.uniqueIdentifier = UUID().uuidString
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = friend.uniqueIdentifier
            message.dateInterval = dates?[index] ?? start + TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            message.messageText = text
            if endedLast && index == texts.count - 1 {
                message.autoDeleteExpires = 1
            }
            realm.add(message)
            ids.append(message.uniqueIdentifier ?? "")
        }
        try realm.commitWriteTransaction()

        let chats = OCTSubmanagerChatsMock(realm: realm)
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        friends.realm = realm
        let table = UITableView()
        let list = AirListDataSource(theme: ThemeAppearance.resolvedTheme(), tableView: table,
                                     submanagerChats: chats, submanagerGroups: groups,
                                     submanagerObjects: objects, submanagerFriends: friends)
        kept += [chats, groups, objects, friends, table]
        list.searchBegins = { [begun] query, onMainThread in
            begun.note(query, onMainThread: onMainThread)
        }
        self.list = list
        let holder = UIViewController()
        let window = try keyWindow(root: holder)
        self.window = window
        holder.view.addSubview(table)
        table.frame = holder.view.bounds
        list.willAppear()
        list.didAppear()
        settle(0.3)
        return ids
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

    /// The messages the list shows, in their order.
    private func shownHits() -> [AirMessageHit] {
        guard let list = list else {
            return []
        }
        return list.snapshot.sections.filter { $0.kind == .messages }.flatMap { $0.items }.compactMap { item in
            if case .message(let hit) = item {
                return hit
            }
            return nil
        }
    }

    /// Once `count` looks began to read (within 10 s); unless the last is `held`, once they read and what they found
    /// waits for the main thread (GlobalChatSearch.queue done with them); and `settling` more for it to show.
    private func waitForLooks(_ count: Int, settling: TimeInterval = 0.4, held: Bool = false,
                              file: StaticString = #filePath, line: UInt = #line) throws {
        let started = CACurrentMediaTime()
        while begun.all.count < count && CACurrentMediaTime() - started < 10 {
            settle(0.02)
        }
        XCTAssertEqual(begun.all.count, count, "the looks that began", file: file, line: line)
        if !held {
            GlobalChatSearch.queue.sync {}
        }
        if settling > 0 {
            settle(settling)
        }
    }

    private func settle(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date(timeIntervalSinceNow: seconds))
    }
}
