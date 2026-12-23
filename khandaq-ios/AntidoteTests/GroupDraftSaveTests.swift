// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 48): the draft of a group is written once its field rests (ChatTypingPause, 4 s after the last change),
 as the group leaves the screen and as the app goes to the background, as a chat with a person writes it. The group's
 field wrote its draft at every character: a write transaction of the profile each, on the main thread, and every
 write of an encrypted profile keeps more of its file decrypted in the app's memory. A send empties the draft, and the
 pause of the words typed before it writes nothing after it; a group gone while the pause waits is not written.

 The screens are the app's, on objcTox's own submanager of objects over a profile of the test's own (GroupTestBed), and
 RealmWrites counts the write transactions.
 */
final class GroupDraftSaveTests: XCTestCase {
    private var beds: [GroupTestBed] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    private var writes: RealmWrites?

    override func setUp() {
        super.setUp()
        writes = RealmWrites()
    }

    override func tearDown() {
        writes?.remove()
        writes = nil
        // The screen leaves its window first, as it does in the app when it is closed.
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    // MARK: - The group's screen

    /// 500 characters typed into the group's field as the keyboard gives them, through the field's delegate and the
    /// screen's own handling of each change: nothing is written while they come, and the draft once the field rests,
    /// two write transactions at most in all (a write at each character made 500).
    func testFiveHundredCharactersWriteTheDraftOnceTheFieldRests() throws {
        let writes = try XCTUnwrap(self.writes, "the writes of the profile cannot be counted")
        let (bed, screen, _) = try openGroup()
        let words = fiveHundredCharacters()
        writes.count = 0

        type(words, into: screen.chatInputView)
        let whileTyping = writes.count
        settle(ChatTypingPause.seconds + 0.6)
        let rested = writes.count
        print("T48 ios group draft: characters=500 writes_while_typing=\(whileTyping) writes_once_rested=\(rested)")

        XCTAssertEqual(whileTyping, 0, "the characters typed wrote the profile as they came")
        XCTAssertLessThanOrEqual(rested, 2, "500 characters made \(rested) write transactions")
        XCTAssertEqual(bed.chat.enteredText, words, "the draft is not what the field holds")
    }

    /// The draft typed less than the pause ago is written as the group leaves the screen (another chat opened over it,
    /// the way back), and the pause writes nothing after it.
    func testTheDraftIsWrittenAsTheGroupLeavesTheScreen() throws {
        let writes = try XCTUnwrap(self.writes, "the writes of the profile cannot be counted")
        let (bed, screen, _) = try openGroup()
        writes.count = 0

        type("See you after Asr", into: screen.chatInputView)
        XCTAssertEqual(writes.count, 0, "the characters typed wrote the profile as they came")
        screen.viewWillDisappear(false)
        XCTAssertEqual(bed.chat.enteredText, "See you after Asr",
                       "the draft was not written as the group left the screen")
        let left = writes.count
        settle(ChatTypingPause.seconds + 0.6)
        XCTAssertEqual(writes.count, left, "the pause wrote the draft again after the group left the screen")
        XCTAssertEqual(bed.chat.enteredText, "See you after Asr")
    }

    /// The draft typed less than the pause ago is written as the app goes to the background, where it may be ended,
    /// and the pause writes nothing after it.
    func testTheDraftIsWrittenAsTheAppGoesToTheBackground() throws {
        let writes = try XCTUnwrap(self.writes, "the writes of the profile cannot be counted")
        let (bed, screen, _) = try openGroup()
        writes.count = 0

        type("Milk and dates", into: screen.chatInputView)
        XCTAssertEqual(writes.count, 0, "the characters typed wrote the profile as they came")
        goToTheBackground()
        XCTAssertEqual(bed.chat.enteredText, "Milk and dates",
                       "the draft was not written as the app went to the background")
        let written = writes.count
        settle(ChatTypingPause.seconds + 0.6)
        XCTAssertEqual(writes.count, written, "the pause wrote the draft again after the app went to the background")
        comeBack()
    }

    /// A send empties the draft at once, and the pause of the words typed before it writes nothing after it: no write
    /// comes later, and the words do not come back as the draft.
    func testASendEmptiesTheDraftAndThePauseWritesNothingAfterIt() throws {
        let writes = try XCTUnwrap(self.writes, "the writes of the profile cannot be counted")
        let (bed, screen, groups) = try openGroup()
        writes.count = 0

        type("Hello to the group", into: screen.chatInputView)
        XCTAssertEqual(writes.count, 0, "the characters typed wrote the profile as they came")
        let field: ChatInputView = screen.chatInputView
        field.delegate?.chatInputViewSendButtonPressed(field)
        waitOnTheState("the text was not sent") { field.text.isEmpty }
        // What the screen writes as its own message comes into its log (the mark of what was read) settles first.
        settle(1)
        XCTAssertEqual(groups.sentTexts.count, 1, "the text did not go as one message")
        XCTAssertTrue(groups.sentTexts.last?.hasSuffix("Hello to the group") == true,
                      "the words sent were not the field's")
        XCTAssertNil(bed.chat.enteredText, "the send left the words as the draft")
        let sent = writes.count
        settle(ChatTypingPause.seconds + 0.6)
        XCTAssertEqual(writes.count, sent, "the pause of the words typed before the send wrote after it")
        XCTAssertNil(bed.chat.enteredText, "the words sent came back as the draft")
    }

    /// The group left or deleted while the pause waits: its draft is not written and nothing breaks.
    func testAGroupGoneWhileThePauseWaitsIsNotWritten() throws {
        let writes = try XCTUnwrap(self.writes, "the writes of the profile cannot be counted")
        let bed = try makeBed()
        let objects = try self.objects(of: bed)
        let groups = OCTSubmanagerGroupsMock()
        let input = ChatInputView(theme: ThemeAppearance.resolvedTheme())
        input.useAirStyle()
        let presenter = UIViewController()
        let manager = ChatGroupInputViewManager(inputView: input,
                                                chat: bed.chat,
                                                submanagerGroups: groups,
                                                submanagerObjects: objects,
                                                presentingViewController: presenter)
        kept += [groups, input, presenter, manager]

        type("Bye", into: input)
        bed.realmManager.delete(bed.chat)
        XCTAssertTrue(bed.chat.isInvalidated, "the group was not deleted")
        let deleted = writes.count
        settle(ChatTypingPause.seconds + 0.6)
        XCTAssertEqual(writes.count, deleted, "the pause wrote the draft of a group that was gone")
    }

    // MARK: - A chat with a person

    /// The chat with a person waits for the same pause: nothing is written while the characters come, the draft as the
    /// app goes to the background, and once the field rests.
    func testTheChatWithAPersonWritesItsDraftOnceTheFieldRests() throws {
        let writes = try XCTUnwrap(self.writes, "the writes of the profile cannot be counted")
        let bed = try makeBed()
        let objects = try self.objects(of: bed)
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "1A5A", count: 16)
        friend.capabilities2 = ""
        bed.realmManager.add(friend)
        let chat = try XCTUnwrap(bed.realmManager.getOrCreateChat(with: friend))
        let theme = ThemeAppearance.resolvedTheme()
        let input = ChatInputView(theme: theme)
        input.useAirStyle()
        let chats = OCTSubmanagerChatsMock(realm: bed.realmManager.realm)
        let files = OCTSubmanagerFilesMock()
        let presenter = UIViewController()
        let manager = ChatInputViewManager(inputView: input,
                                           theme: theme,
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerFiles: files,
                                           submanagerObjects: objects,
                                           presentingViewController: presenter)
        kept += [chats, files, input, presenter, manager]
        writes.count = 0

        type("See you at six", into: input)
        XCTAssertEqual(writes.count, 0, "the characters typed wrote the profile as they came")
        goToTheBackground()
        XCTAssertEqual(chat.enteredText, "See you at six",
                       "the draft was not written as the app went to the background")
        XCTAssertEqual(writes.count, 1)
        comeBack()

        let back = writes.count
        type(", in sha Allah", into: input)
        XCTAssertEqual(writes.count, back, "the characters typed wrote the profile as they came")
        settle(ChatTypingPause.seconds + 0.6)
        XCTAssertEqual(chat.enteredText, "See you at six, in sha Allah",
                       "the draft was not written once the field rested")
        XCTAssertEqual(writes.count, back + 1)
    }

    // MARK: - Helpers

    private func makeBed() throws -> GroupTestBed {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Book club")
        beds.append(bed)
        return bed
    }

    /// objcTox's submanager of objects (the app's copy of the class), over the bed's profile: it writes as the app
    /// does.
    private func objects(of bed: GroupTestBed) throws -> OCTSubmanagerObjects {
        let made = try GroupTestBed.appClass("OCTSubmanagerObjectsImpl", as: NSObject.Type.self).init()
        // The data source is weak: the bed keeps it.
        made.setValue(bed.profile, forKey: "dataSource")
        kept.append(made)
        return made as AnyObject as! OCTSubmanagerObjects
    }

    /// The group's screen in a navigation stack, as the app pushes it, in a window of the app's scene, over the
    /// submanager of objects of objcTox, once what it writes as it opens is written; its texts are kept as sent.
    private func openGroup() throws -> (GroupTestBed, ChatGroupController, SentGroupTexts) {
        let bed = try makeBed()
        let realm: RLMRealm = bed.realmManager.realm
        let objects = try self.objects(of: bed)
        let groups = SentGroupTexts()
        groups.realm = realm
        groups.keepsSentTexts = true
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuietGroupDraftScreen()
        kept += [groups, friends, chats, user, delegate]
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
        if let writes = writes {
            quiet(writes)
        }
        return (bed, screen, groups)
    }

    /// 500 characters, words of five letters and a space.
    private func fiveHundredCharacters() -> String {
        let letters: [Character] = Array("abcdefghijklmnopqrstuvwxyz")
        let space: Character = " "
        var words = ""
        for index in 0..<500 {
            words.append(index % 6 == 5 ? space : letters[index % letters.count])
        }
        return words
    }

    /// `text` typed at the end of the field, one character after another, as the keyboard gives them: each goes through
    /// the field's delegate and the screen's handling of the change; the main loop runs between some of them.
    private func type(_ text: String, into field: ChatInputView) {
        for (index, character) in text.enumerated() {
            let end = (field.text as NSString).length
            field.replaceText(in: NSRange(location: end, length: 0), with: String(character))
            if index % 25 == 24 {
                settle(0.02)
            }
        }
    }

    /// The app goes to the background, as the system tells it.
    private func goToTheBackground() {
        NotificationCenter.default.post(name: .UIApplicationWillResignActive, object: nil)
        NotificationCenter.default.post(name: .UIApplicationDidEnterBackground, object: nil)
    }

    /// The app comes back to the screen, as the system tells it.
    private func comeBack() {
        NotificationCenter.default.post(name: .UIApplicationWillEnterForeground, object: nil)
        NotificationCenter.default.post(name: .UIApplicationDidBecomeActive, object: nil)
    }

    /// Lets the main loop run until no write came for a second (what the screen writes as it opens), within 15 s.
    private func quiet(_ writes: RealmWrites) {
        var last = writes.count
        let started = CACurrentMediaTime()
        repeat {
            settle(1)
            if writes.count == last {
                return
            }
            last = writes.count
        } while CACurrentMediaTime() - started < 15
    }

    private func settle(_ seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    /// Lets the main loop run until `condition` holds; the bound is only for a state that never comes.
    private func waitOnTheState(_ what: String, within seconds: TimeInterval = 15, _ condition: () -> Bool,
                                file: StaticString = #file, line: UInt = #line) {
        let bound = Date().addingTimeInterval(seconds)
        while !condition(), Date() < bound {
            settle(0.05)
        }
        XCTAssertTrue(condition(), what, file: file, line: line)
    }
}

/// The groups of the mock profile, with the texts the screen sent through them.
private final class SentGroupTexts: OCTSubmanagerGroupsMock {
    private(set) var sentTexts: [String] = []

    override func sendMessage(to chat: OCTChat!, text: String!, type: OCTToxMessageType,
                              successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        sentTexts.append(text ?? "")
        super.sendMessage(to: chat, text: text, type: type, successBlock: successBlock, failureBlock: failureBlock)
    }
}

private final class QuietGroupDraftScreen: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
