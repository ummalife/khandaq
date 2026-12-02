// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (owner, 01.12.2026, bubbles): a conversation with one person decides whose each row is in one place
/// (ChatPrivateController.rowSide): theirs stand at the start edge, ours at the end edge, and a run is of one side.
final class AirRowSideTests: XCTestCase {
    private var screen: ChatPrivateController?
    private var kept: [AnyObject] = []
    private var directories: [URL] = []

    override func tearDown() {
        screen = nil
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.05))
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    /// Ours, two of theirs a minute apart, ours again: every row of a conversation stands on the side of its author.
    func testTheirsStandAtTheStartAndOursAtTheEnd() throws {
        let rows = try shownRows()
        XCTAssertEqual(rows.map { $0.words }, ["Salam", "Wa alaykum salam", "How are you?", "Fine"])
        for row in rows {
            XCTAssertEqual(row.bubble.side, row.ours ? .own : .other, row.words)
        }
    }

    /// The two of theirs are one run; ours on either side of them are runs of their own, though all four came within
    /// five minutes.
    func testOursAndTheirsAreRunsOfTheirOwn() throws {
        let place = Dictionary(uniqueKeysWithValues: try shownRows().map { ($0.words, $0.bubble.runPlace) })
        XCTAssertEqual(place["Salam"], AirBubbleRunPlace.alone)
        XCTAssertEqual(place["Wa alaykum salam"], AirBubbleRunPlace(joinsAbove: false, joinsBelow: true))
        XCTAssertEqual(place["How are you?"], AirBubbleRunPlace(joinsAbove: true, joinsBelow: false))
        XCTAssertEqual(place["Fine"], AirBubbleRunPlace.alone)
    }

    /// KHANDAQ (02.12.2026, inbox #113): every row of Saved Messages is ours, but one kept under a line that names
    /// somebody else stands as theirs (ForwardHeaders.rowSide): at the start edge, in their fill, in a run of its own. A
    /// forward of ours, under the line an older version wrote with its word for us, and a note stand at the end edge,
    /// one run.
    func testARowOfSavedMessagesStandsOnTheSideOfWhomItsLineNames() throws {
        let theirs = "\u{21AA} Forwarded from Amina\nWa alaykum salam"
        let ours = "\u{21AA} You\nSee you after Asr"
        let note = "Buy dates"
        let rows = try shownRows(of: [(theirs, true), (ours, true), (note, true)], savedMessages: true)

        XCTAssertEqual(rows.map { $0.words }, [theirs, ours, note])
        XCTAssertEqual(rows.map { $0.bubble.side }, [.other, .own, .own])
        XCTAssertEqual(rows.map { $0.bubble.runPlace },
                       [.alone, AirBubbleRunPlace(joinsAbove: false, joinsBelow: true),
                        AirBubbleRunPlace(joinsAbove: true, joinsBelow: false)])
    }

    /// In a conversation with Amina whoever sent a row decides its side, whatever its line names: our forward of Bilal
    /// stands at the end edge, hers under an older client's word for her at the start edge.
    func testOutsideSavedMessagesTheSenderDecidesTheSide() throws {
        let rows = try shownRows(of: [("\u{21AA} Forwarded from Bilal\nSalam", true),
                                      ("\u{21AA} You\nSee you after Asr", false)],
                                 savedMessages: false)

        XCTAssertEqual(rows.map { $0.bubble.side }, [.own, .other])
    }

    // MARK: - Helpers

    /// The rows of a conversation with Amina, oldest first: their words, whether they are ours, and their bubble.
    private func shownRows() throws -> [(words: String, ours: Bool, bubble: BubbleView)] {
        return try shownRows(of: [("Salam", true), ("Wa alaykum salam", false), ("How are you?", false), ("Fine", true)],
                             savedMessages: false)
    }

    /// The rows of `texts` a minute apart, in a conversation with Amina or in Saved Messages, oldest first.
    private func shownRows(of texts: [(words: String, ours: Bool)],
                           savedMessages: Bool) throws -> [(words: String, ours: Bool, bubble: BubbleView)] {
        let screen = try conversation(texts, savedMessages: savedMessages)
        let table = try XCTUnwrap(firstView(UITableView.self, in: screen.view), "the conversation has no log")
        let source = try XCTUnwrap(table.dataSource)
        var rows: [(words: String, ours: Bool, bubble: BubbleView)] = []
        for row in 0..<table.numberOfRows(inSection: 0) {
            let cell = try XCTUnwrap(source.tableView(table, cellForRowAt: IndexPath(row: row, section: 0)) as? ChatMovableDateCell)
            let message = screen.messageEntry(atDisplayIndex: row).message
            rows.append((message.messageText?.text ?? "", message.isOutgoing(), try XCTUnwrap(cell.bubble, "row \(row) has no bubble")))
        }
        // The log is the table turned over: its first row is the newest.
        return rows.reversed()
    }

    /// A conversation with Amina in a profile of the test's own, `texts` a minute apart, read past the last of them, on
    /// a screen loaded and laid out; Saved Messages when `savedMessages`.
    private func conversation(_ texts: [(words: String, ours: Bool)], savedMessages: Bool) throws -> ChatPrivateController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("row-side-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        kept.append(realmManager)
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "2B6B", count: 16)
        friend.capabilities2 = ""
        realmManager.add(friend)
        // Saved Messages as objcTox makes it: flagged, with nobody in it.
        let chat = try XCTUnwrap(savedMessages ? realmManager.getOrCreateSavedMessagesChat()
                                               : realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        let start: TimeInterval = 1_800_000_000
        realm.beginWriteTransaction()
        for (index, text) in texts.enumerated() {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.senderUniqueIdentifier = text.ours ? nil : friend.uniqueIdentifier
            message.dateInterval = start + 60 * TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            let messageText = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            messageText.text = text.words
            // Ours went and was delivered: a text of ours that was not waits in the tray, not in the log.
            messageText.isDelivered = text.ours
            message.messageText = messageText
            realm.add(message)
        }
        // Read past the last one: no unread band stands between them.
        chat.lastReadDateInterval = start + 60 * TimeInterval(texts.count)
        try realm.commitWriteTransaction()

        let user = OCTSubmanagerUserMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let delegate = QuietRowSideConversation()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        self.screen = screen
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        return screen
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

private final class QuietRowSideConversation: ChatPrivateControllerDelegate {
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
