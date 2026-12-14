// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (04.12.2026): the 2 second poll of the live video of a group screen reads its managers, which the screen holds
/// weakly. It ran on once the screen left its window without viewWillDisappear (the root replaced under it at a logout
/// or a switch of profile), and a tick after the managers went unwrapped one that was gone. Each test reads the timer
/// and never lets a tick run without the managers.
final class GroupVideoPollTests: XCTestCase {
    private var directories: [URL] = []
    private var window: UIWindow?
    private var screen: ChatGroupController?
    private var kept: [AnyObject] = []

    override func tearDown() {
        // Whatever the code under test does, no tick runs after the managers below go.
        if let screen = screen {
            Self.pollTimer(of: screen)?.invalidate()
        }
        window?.rootViewController?.dismiss(animated: false)
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        screen = nil
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    /// The view leaves its window without viewWillDisappear: the next tick stops the poll.
    func testThePollStopsOnceTheViewLeftItsWindow() throws {
        let screen = try openGroup()
        let timer = try XCTUnwrap(Self.pollTimer(of: screen), "the screen polls while it is shown")
        XCTAssertTrue(timer.isValid)

        try XCTUnwrap(window?.rootViewController?.view).removeFromSuperview()
        XCTAssertNil(screen.view.window)
        settle(for: 2.6)
        XCTAssertFalse(timer.isValid, "a tick out of the window stops the poll")
    }

    /// The root is replaced: the screen polls no more, by viewWillDisappear or by its next tick.
    func testThePollStopsWhenTheRootIsReplaced() throws {
        let screen = try openGroup()
        let timer = try XCTUnwrap(Self.pollTimer(of: screen))
        window?.rootViewController = UIViewController()
        settle(for: 2.6)
        XCTAssertFalse(timer.isValid)
    }

    /// The screen is let go: its poll goes with it.
    func testThePollStopsWhenTheScreenIsReleased() throws {
        var timer: ForegroundTimer?
        try autoreleasepool {
            let screen = try openGroup()
            timer = Self.pollTimer(of: screen)
            window?.rootViewController = nil
            self.screen = nil
        }
        settle(for: 2.6)
        XCTAssertNotNil(timer)
        XCTAssertFalse(timer?.isValid ?? true)
    }

    /// The managers went (a logout): a tick reads none of them and stops the poll.
    func testATickWithoutItsManagersStopsThePoll() throws {
        let screen = try openGroup()
        let groups: OCTSubmanagerGroups? = screen.submanagerGroups
        let timer = try XCTUnwrap(Self.pollTimer(of: screen))

        screen.submanagerGroups = nil
        XCTAssertFalse(screen.incomingVideoPollMayRun)
        screen.pollIncomingVideo()
        XCTAssertFalse(timer.isValid)
        screen.submanagerGroups = groups
    }

    /// KHANDAQ (04.12.2026): the managers went (a logout): the next thing the screen hears reads none of them, and it
    /// stops listening for good. Here it hears the band of the network, whose answer reads no manager, so the code before
    /// this trapped on nothing either; the managers come back before anything else is heard.
    func testTheScreenStopsListeningOnceItsManagersAreGone() throws {
        let screen = try openGroup()
        let groups: OCTSubmanagerGroups? = screen.submanagerGroups
        XCTAssertFalse(screen.groupAirObservers.isEmpty, "the screen listens while it stands")

        screen.submanagerGroups = nil
        NotificationCenter.default.post(name: AirNetworkNotice.didChange, object: nil)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.1))
        let left = screen.groupAirObservers
        screen.submanagerGroups = groups
        XCTAssertTrue(left.isEmpty, "the screen stops listening once its managers are gone")
    }

    /// KHANDAQ (04.12.2026, iOS batch 6): a manager went (a logout) while a viewer stood over the screen; the viewer taken
    /// down shows the screen again. It reads none of its managers then, stops listening and leaves its bar as it was. Here
    /// only the chats manager goes, which the screen before this did not read as it appeared: it went on reading the
    /// others and listening, where with the groups manager gone it trapped in updateGroupInfoBarButton.
    func testAScreenShownAgainWithoutItsManagersDoesNothing() throws {
        let screen = try openGroup()
        let chats: OCTSubmanagerChats? = screen.submanagerChats
        let audio = try XCTUnwrap(screen.groupAudioItem, "the screen has its bar")
        audio.tintColor = .magenta
        XCTAssertFalse(screen.groupAirObservers.isEmpty, "the screen listens while it stands")

        screen.submanagerChats = nil
        screen.viewWillAppear(false)
        screen.viewDidAppear(false)
        screen.updateGroupInfoBarButton()
        let left = screen.groupAirObservers
        let tint = audio.tintColor
        screen.submanagerChats = chats
        XCTAssertTrue(left.isEmpty, "a screen shown again without its managers still listens")
        XCTAssertEqual(tint, .magenta, "a screen without its managers drew its bar again from them")
    }

    /// KHANDAQ (04.12.2026, iOS batch 6): the same screen leaving without its managers reads none of them (the mark of
    /// what was read, the live audio and video, the draft) and stops listening.
    func testAScreenLeavingWithoutItsManagersStopsListening() throws {
        let screen = try openGroup()
        let chats: OCTSubmanagerChats? = screen.submanagerChats

        screen.submanagerChats = nil
        screen.viewWillDisappear(false)
        let left = screen.groupAirObservers
        screen.submanagerChats = chats
        XCTAssertTrue(left.isEmpty, "a screen leaving without its managers still listens")
    }

    // MARK: - Helpers

    /// The timer of the poll, read without an accessor of its own.
    /// KHANDAQ (task 10, power P3): the poll is a ForegroundTimer, which also rests while the app is in the background.
    private static func pollTimer(of screen: ChatGroupController) -> ForegroundTimer? {
        for child in Mirror(reflecting: screen).children where child.label == "incomingVideoPollTimer" {
            if case Optional<Any>.some(let value) = child.value {
                return value as? ForegroundTimer
            }
        }
        return nil
    }

    private func openGroup() throws -> ChatGroupController {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("video-poll-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 14
        chat.groupName = "Study circle"
        chat.groupPeerCount = 2
        realmManager.add(chat)

        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = VideoPollDelegate()
        kept += [realmManager, groups, objects, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: chat,
                                         submanagerGroups: groups,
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
        settle(for: 0.3)
        return screen
    }

    private func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }
}

private final class VideoPollDelegate: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}
