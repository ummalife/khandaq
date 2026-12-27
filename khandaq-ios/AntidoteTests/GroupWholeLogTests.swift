// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): a whole of a group is one message in the log of the group, where
/// its first part stands, with the words of the whole: the query of the log (ChatGroupController.makeMessagesResults)
/// leaves its later parts out, with the rows of a member hidden here and those past their end alike; the bubble of its
/// first part shows the words of the whole, and so does the caption under a photo when the whole came right after it;
/// the preview of a long press in the list of chats shows it as the conversation does. An edit that unbinds the whole
/// shows its parts again. The rows are those of a profile of the test's own (GroupWholeBed).
final class GroupWholeLogTests: XCTestCase {
    private var beds: [GroupWholeBed] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?

    override func tearDown() {
        // The screen leaves its window before what it holds weakly goes, then the profiles.
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    /// Yusuf's text, a whole of three parts of Amina's, then Yusuf's text again.
    private func world() throws -> (bed: GroupWholeBed, before: OCTMessageAbstract, parts: [OCTMessageAbstract],
                                    after: OCTMessageAbstract) {
        let bed = try GroupWholeBed()
        beds.append(bed)
        let before = try bed.text("Lessons at nine", at: 0, by: GroupWholeBed.yusuf, peer: 8)
        let parts = try bed.whole(["Peace be ", "upon you ", "all"], words: "Peace be upon you all", at: 1)
        let after = try bed.text("See you there", at: 9, by: GroupWholeBed.yusuf, peer: 8)
        return (bed, before, parts, after)
    }

    /// The ids of the log of the group as its screen reads it, the newest first.
    private func log(of bed: GroupWholeBed, hiding keys: [String] = []) -> [String] {
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        kept.append(objects)
        let log = ChatGroupController.makeMessagesResults(for: bed.chat, submanagerObjects: objects,
                                                          showSystemMessages: true, hiddenKeys: keys)
        return (0..<log.count).map { log[$0].uniqueIdentifier ?? "" }
    }

    func testTheLogShowsAWholeOnceAtItsFirstPart() throws {
        let (bed, before, parts, after) = try world()
        XCTAssertEqual(log(of: bed), bed.ids(of: [after, parts[0], before]),
                       "the later parts of a whole stand in the log")
    }

    /// 7.6 rule 5: an edit of a part unbinds the whole in its write, and the log shows the parts again.
    func testAnEditThatUnbindsAWholeShowsItsPartsAgain() throws {
        let (bed, before, parts, after) = try world()
        XCTAssertEqual(log(of: bed), bed.ids(of: [after, parts[0], before]))

        bed.realmManager.unbindGroupWhole(of: parts[2]) { message in
            message.messageText?.text = "everyone"
        }
        XCTAssertEqual(parts.map { $0.groupWholeIndex }, [0, 0, 0])
        XCTAssertEqual(log(of: bed), bed.ids(of: [after, parts[2], parts[1], parts[0], before]),
                       "the parts of a whole unbound do not stand in the log again")
    }

    /// The rows of a member hidden here leave the log with the later parts of a whole, and so do those past their end:
    /// a whole of a member hidden stands nowhere.
    func testTheLogLeavesOutHiddenMembersAndRowsPastTheirEndWithTheParts() throws {
        let (bed, before, parts, after) = try world()
        XCTAssertEqual(log(of: bed, hiding: [GroupWholeBed.yusuf]), bed.ids(of: [parts[0]]))
        XCTAssertEqual(log(of: bed, hiding: [GroupWholeBed.amina.uppercased()]), bed.ids(of: [after, before]),
                       "a whole of a member hidden here shows")

        bed.realm.beginWriteTransaction()
        after.autoDeleteExpires = Int64((Date().timeIntervalSince1970 - 60) * 1000)
        try bed.realm.commitWriteTransaction()
        XCTAssertEqual(log(of: bed), bed.ids(of: [parts[0], before]))
    }

    /// The group's screen shows the whole as one bubble, at its first part, with the words of the whole.
    func testTheBubbleOfTheFirstPartShowsTheWordsOfTheWhole() throws {
        let (bed, before, parts, after) = try world()
        let screen = try open(bed)
        XCTAssertEqual(try rows(of: screen), bed.ids(of: [before, parts[0], after]),
                       "the screen does not show the whole as one message")
        XCTAssertTrue(words(of: parts[0], in: screen).contains { $0.contains("Peace be upon you all") },
                      "the bubble of the first part does not show the words of the whole")
    }

    /// A whole of Amina's right after her photo: its first part is the caption under the photo, which says all the
    /// words of the whole; no part has a row of its own.
    func testTheCaptionThatIsAWholeSaysAllItsWords() throws {
        let bed = try GroupWholeBed()
        beds.append(bed)
        let before = try bed.text("Lessons at nine", at: 0, by: GroupWholeBed.yusuf, peer: 8)
        let photo = try bed.photo(at: 10)
        let parts = try bed.whole(["Peace be ", "upon you ", "all"], words: "Peace be upon you all", at: 11)
        let screen = try open(bed)

        let table = try XCTUnwrap(screen.tableView)
        let displayed = (0..<table.numberOfRows(inSection: 0)).map { screen.messageEntry(atDisplayIndex: $0).message }
        let standing = displayed.indices.filter { !screen.isMergedCaptionEntry(atRow: $0) }.map { displayed[$0] }
        XCTAssertEqual(bed.ids(of: standing.sorted { $0.dateInterval < $1.dateInterval }), bed.ids(of: [before, photo]),
                       "the photo and its caption are not one message")
        let photoRow = try XCTUnwrap(displayed.firstIndex { $0.uniqueIdentifier == photo.uniqueIdentifier })
        XCTAssertEqual(screen.captionMessage(forFileAtRow: photoRow)?.uniqueIdentifier, parts[0].uniqueIdentifier,
                       "the first part is not the caption of the photo")
        XCTAssertTrue(words(of: photo, in: screen).contains { $0.contains("Peace be upon you all") },
                      "the caption does not say all the words of the whole")
    }

    /// The preview of a long press in the list of chats shows the whole once, with its words, as the conversation.
    func testThePreviewOfALongPressShowsTheWholeOnceWithItsWords() throws {
        let (bed, _, _, _) = try world()
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        kept += [groups, objects]
        let preview = ChatListContent.previewController(for: bed.chat, theme: ThemeAppearance.resolvedTheme(),
                                                        submanagerChats: nil, submanagerGroups: groups,
                                                        submanagerObjects: objects)
        let entries = try XCTUnwrap(Mirror(reflecting: preview).children.first { $0.label == "entries" }?.value
                                        as? [ChatPreviewEntry], "the preview keeps no entries")
        XCTAssertEqual(entries.map { $0.text }, ["Lessons at nine", "Peace be upon you all", "See you there"])
    }

    // MARK: - The screen

    /// The group's screen over the profile of `bed`, in a window of the app's scene, laid out.
    private func open(_ bed: GroupWholeBed) throws -> ChatGroupController {
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = bed.realm
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: bed.realm)
        let user = OCTSubmanagerUserMock()
        let delegate = WholeScreenDelegate()
        kept += [groups, objects, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: bed.chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: objects,
                                         submanagerFriends: friends,
                                         submanagerChats: chats,
                                         submanagerUser: user,
                                         delegate: delegate)
        // In the app's scene: a window of no scene never shows, and its screens never appear.
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        // The list is heard from after the screen is laid out, under load later than 0.6 s (AirConversationModelTests).
        settle(for: 0.6)
        let bound = Date().addingTimeInterval(15)
        while screen.logApplications == 0, Date() < bound {
            settle(for: 0.002)
        }
        XCTAssertGreaterThan(screen.logApplications, 0, "the list was never heard")
        settle(for: 0.3)
        return screen
    }

    /// The ids of the rows of the screen's table, the oldest first.
    private func rows(of screen: ChatGroupController) throws -> [String] {
        let table = try XCTUnwrap(screen.tableView)
        return (0..<table.numberOfRows(inSection: 0))
            .map { screen.messageEntry(atDisplayIndex: $0).message }
            .sorted { $0.dateInterval < $1.dateInterval }
            .map { $0.uniqueIdentifier ?? "" }
    }

    /// The words of the labels the row of `message` is drawn with; none, and one failure, when the screen has no row of
    /// it (a failure of its own, not a throw inside the assertion that reads the words, which may count twice).
    private func words(of message: OCTMessageAbstract, in screen: ChatGroupController,
                       file: StaticString = #filePath, line: UInt = #line) -> [String] {
        guard let table = screen.tableView,
              let row = (0..<table.numberOfRows(inSection: 0)).first(where: {
                  screen.messageEntry(atDisplayIndex: $0).message.uniqueIdentifier == message.uniqueIdentifier
              }) else {
            XCTFail("the screen has no row of the message", file: file, line: line)
            return []
        }
        let cell = screen.tableView(table, cellForRowAt: IndexPath(row: row, section: 0))
        func words(_ view: UIView) -> [String] {
            let own = [(view as? UILabel)?.text, (view as? UITextView)?.text].compactMap { $0 }
            return own + view.subviews.flatMap(words)
        }
        return words(cell)
    }

    private func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}

private final class WholeScreenDelegate: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
