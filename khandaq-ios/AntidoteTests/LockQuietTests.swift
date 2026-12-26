// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (docs/DESIGN-spaces.md 7.1): what the app shows or says while a lock is up stays under it. A toast or an alert
 that comes by itself shows in the app's own window, never in a lock's, even when the lock's window is the key window;
 a toast tells a screen reader nothing while a lock is up, and its words once the last lock goes, if it still shows, and
 so do the in-app band once it came down, the note under a field, the band of no network once it is open, "Request
 accepted" of New contact and what a screen says by itself through the lock's gate (APP-13, SpokenGate);
 the app's window and the in-app band's are hidden from a screen reader while a lock is up, and the lock's window is
 modal. A restart of the network takes a lock's window with its session, and a lock that was up comes up again in the
 next session. The app leaving the screen between two sessions, which no session's lock sees, is owed to the next
 session, which asks for the PIN as its interval says; a PIN answered before the session answers a leaving before it.
 A profile opened at the sign-in by its key on this phone owes its session a lock, which asks whatever the interval.

 Every vault and lock is one of the test's own, with a software binding, and so is every session, torn down and
 started as the app does at a restart of the network; what a toast tells a screen reader is heard through
 AirToast.post, what the band tells it through NotificationWindow.post, and what the others tell it through their own
 post. A PIN is typed as a hardware keyboard types it at a lock, through the app. The app leaves the screen as iOS tells
 it (UIApplicationWillResignActive); the clock of a session started after it is the test's.
 */
final class LockQuietTests: XCTestCase {
    private final class MemoryCopy: LockCopyStore {
        var data: Data?
        func read() -> Data? { return data }
        func write(_ data: Data) { self.data = data }
        func delete() { data = nil }
    }

    /// The clock of a band of no network of the test's own: its work runs as the test moves the time on.
    private final class NoticeClock: AirNoticeScheduling {
        private var now: TimeInterval = 0
        private var pending: [(at: TimeInterval, id: Int, work: () -> Void)] = []
        private var lastId = 0

        func schedule(after delay: TimeInterval, _ work: @escaping () -> Void) -> AirNoticeTimer {
            lastId += 1
            let id = lastId
            pending.append((at: now + delay, id: id, work: work))
            return AirNoticeTimer { [weak self] in
                self?.pending.removeAll { $0.id == id }
            }
        }

        func advance(_ seconds: TimeInterval) {
            let end = now + seconds
            while let next = pending.filter({ $0.at <= end + 1e-9 }).min(by: { ($0.at, $0.id) < ($1.at, $1.id) }) {
                pending.removeAll { $0.id == next.id }
                now = next.at
                next.work()
            }
            now = end
        }
    }

    private final class TestClock: LockSessionClock {
        var boot = "boot-1"
        var monotonic: Int64 = 1000
        var wall: Int64 = 1_800_000_000
    }

    private final class TestBinding: LockSessionBinding {
        var key: P256.KeyAgreement.PrivateKey?

        var binder: LockVaultBinder {
            return LockEnclaveBinding(agree: { [self] point in
                guard let key = key else {
                    return nil
                }
                return (try? key.sharedSecretFromKeyAgreement(with: point)).map { $0.withUnsafeBytes { Data($0) } }
            })
        }

        func ensureKey() -> Bool {
            if key == nil {
                key = P256.KeyAgreement.PrivateKey()
            }
            return true
        }

        func deleteKey() {
            key = nil
        }
    }

    /// A vault of the test's own (makeVault): its folder, the database of a profile beside it, and the lock of the
    /// phone on it.
    private struct Vault {
        let root: URL
        let objects: OCTSubmanagerObjectsMock
        let session: () -> LockSession
        /// The main space's slot, made with mainPin or the password.
        let main: LockVault.Slot
    }

    /// What a session asks of AppCoordinator: here, the switches of spaces its lock asked for.
    private final class Spaces: RunningCoordinatorDelegate {
        var opened: (slot: LockVault.Slot, secret: Data)?
        var closed = 0

        func runningCoordinatorDidLogout(_ coordinator: RunningCoordinator, importToxProfileFromURL: URL?) {
        }

        func runningCoordinatorDeleteProfile(_ coordinator: RunningCoordinator) {
        }

        func runningCoordinatorRecreateCoordinatorsStack(_ coordinator: RunningCoordinator,
                                                         options: CoordinatorOptions) {
        }

        func runningCoordinatorEraseEverything(_ coordinator: RunningCoordinator) {
        }

        func runningCoordinator(_ coordinator: RunningCoordinator, openSecond slot: LockVault.Slot, secret: Data) {
            opened = (slot, secret)
        }

        func runningCoordinatorCloseSecond(_ coordinator: RunningCoordinator, deleted: Bool) {
            closed += 1
        }
    }

    private let mainPin = "246813"
    private let secondPin = "135792"
    private let password = "lock password 7"
    private var folder: URL!
    /// What toasts told a screen reader, in order.
    private var heard: [String] = []
    private var postBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    /// How many times a PIN screen appeared (its title said as it appeared).
    private var appeared = 0
    private var pinPostBefore: ((UIAccessibilityNotifications, Any?) -> Void)?
    private var freeBytesBefore: (() -> Int64?)?
    private var windows: [UIWindow] = []
    private var previousKey: UIWindow?
    private var alerts: [UIViewController] = []
    private var held: [AnyObject] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("lock-quiet-\(UUID().uuidString)",
                                                                                isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        heard = []
        postBefore = AirToast.post
        AirToast.post = { [weak self] notification, argument in
            if notification == UIAccessibilityAnnouncementNotification {
                self?.heard.append((argument as? String) ?? String(describing: argument))
            }
        }
        appeared = 0
        pinPostBefore = EnterPinController.post
        EnterPinController.post = { [weak self] notification, _ in
            if notification == UIAccessibilityScreenChangedNotification {
                self?.appeared += 1
            }
        }
        freeBytesBefore = AirFileLimits.freeBytes
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        previousKey = scene.windows.first { $0.isKeyWindow }
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown, "a lock of another test is still up")
        // The app leaving the screen in another test, with no session of this one, owes this one nothing.
        PinAuthorizationCoordinator.owedLock = nil
        PinAuthorizationCoordinator.watching = nil
        let app = try XCTUnwrap(AppDelegate.shared.window, "the app has no window")
        XCTAssertFalse(app.accessibilityElementsHidden, "the app is hidden from a screen reader with no lock up")
        dismissToasts()
    }

    override func tearDown() {
        for alert in alerts where alert.presentingViewController != nil {
            alert.dismiss(animated: false)
        }
        alerts = []
        dismissToasts()
        for window in windows {
            window.rootViewController?.dismiss(animated: false)
            window.isHidden = true
            window.rootViewController = nil
        }
        windows = []
        previousKey?.makeKey()
        previousKey = nil
        if let post = postBefore {
            AirToast.post = post
        }
        if let post = pinPostBefore {
            EnterPinController.post = post
        }
        if let freeBytes = freeBytesBefore {
            AirFileLimits.freeBytes = freeBytes
        }
        PinAuthorizationCoordinator.owedLock = nil
        PinAuthorizationCoordinator.watching = nil
        held = []
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    // MARK: - What the app shows by itself

    /// The lock's window made the key window, though no field of the lock makes it so (below): whichever window is
    /// key, what the app shows by itself still goes to its own window, under the lock, and says nothing there: the
    /// toast of a file without room, of a forward refused later, of a copy to Saved Messages refused for want of room,
    /// and the alert of a restored profile.
    func testWhatTheAppShowsByItselfStaysInItsOwnWindowWhenALockIsTheKeyWindow() throws {
        let app = try XCTUnwrap(AppDelegate.shared.window, "the app has no window")
        let lock = try makeLock("shows", format: LockVault.formatSix)
        let lockPin = try show(lock)
        lock.window.makeKey()
        waitUntil("the lock's window is the key window") { lock.window.isKeyWindow }

        AirFileLimits.sayOverTheScreen("Not enough space: clip.mov")
        waitUntil("the toast of a file without room") {
            self.toast(in: app) != nil || self.toast(in: lock.window) != nil
        }
        XCTAssertNil(toast(in: lock.window), "the name of a file showed over the lock")
        XCTAssertEqual(toast(in: app).map { labels(in: $0) }, ["Not enough space: clip.mov"])

        dismissToasts()
        MessageForwarder.toldLate(title: "Amina", reason: "offline")
        waitUntil("the toast of a forward refused later") {
            self.toast(in: app) != nil || self.toast(in: lock.window) != nil
        }
        XCTAssertNil(toast(in: lock.window), "the name of a chat showed over the lock")
        let notSent = String(localized: "air_forward_not_sent", NameDisplay.isolate("Amina"), "offline")
        XCTAssertEqual(toast(in: app).flatMap { labels(in: $0).first }, notSent)

        dismissToasts()
        AirFileLimits.freeBytes = { 0 }
        MessageForwarder.keepInSaved([SavedMessagesQueue.Step.file(.data(Data(count: 64)), named: "note.bin",
                                                                   write: { _ in })])
        XCTAssertNil(toast(in: lock.window), "a copy to Saved Messages showed over the lock")
        let noRoom = AirFileLimits.noRoomText(name: "note.bin", sizeBytes: 64, freeBytes: 0)
        XCTAssertNotNil(noRoom)
        XCTAssertEqual(toast(in: app).flatMap { labels(in: $0).first }, noRoom)

        let before = topPresented(over: app)
        ProfileBackupRestore.announce(ProfileBackupRestore.Outcome())
        waitUntil("the alert of a restored profile") {
            lockPin.presentedViewController != nil || self.topPresented(over: app) !== before
        }
        if let over = lockPin.presentedViewController {
            alerts.append(over)
        }
        XCTAssertNil(lockPin.presentedViewController, "an alert of the app showed over the lock")
        let alert = try XCTUnwrap(topPresented(over: app) as? UIAlertController, "no alert in the app's window")
        alerts.append(alert)
        XCTAssertEqual(alert.message, String(localized: "air_restore_done"))

        XCTAssertEqual(heard, [], "a screen reader was told under the lock what the app showed")
    }

    // MARK: - A toast under a lock

    /// A toast says its words once it has shown, after what VoiceOver says (APP-13 i7); under a lock it says nothing,
    /// and once the lock goes it says them once if it still shows. One that went under the lock says nothing.
    func testAToastUnderALockSaysItsWordsOnceTheLockGoes() throws {
        let app = try XCTUnwrap(AppDelegate.shared.window, "the app has no window")
        AirToast.show("Copied", in: app)
        XCTAssertEqual(heard, [], "a toast with no lock up spoke as it began to come")
        waitUntil("the toast with no lock up said its words") { !self.heard.isEmpty }
        RunLoop.main.run(until: Date(timeIntervalSinceNow: 0.3))
        // Words that wait for what VoiceOver says are an attributed string, which `heard` writes as it describes one.
        let queued: Any? = TheirVideosAskedFor.queued("Copied")
        XCTAssertEqual(heard, [String(describing: queued)],
                       "a toast with no lock up did not say its words once, queued")
        dismissToasts()
        heard = []

        let lock = try makeLock("toast", format: LockVault.formatSix)
        try show(lock)
        AirToast.show("Saving to Saved Messages", in: app).dismiss(animated: false)
        AirToast.show("Not sent to Amina: offline", actionTitle: "OK", seconds: 60, in: app, action: {})
        XCTAssertEqual(heard, [], "a toast spoke under the lock")

        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(heard, ["Not sent to Amina: offline. OK"], "the toast left under the lock was not said once")

        try show(lock)
        XCTAssertTrue(PinAuthorizationCoordinator.isLockScreenShown)
        try type(mainPin)
        waitUntil("the lock opened again") { lock.window.isHidden }
        XCTAssertEqual(heard, ["Not sent to Amina: offline. OK"], "the toast said its words again")
    }

    /// KHANDAQ (APP-13 i7): a toast shown with no lock up that a lock comes over before it has shown says nothing under
    /// the lock, and its words once the lock goes, as one shown under it does.
    func testAToastALockCameOverOnItsWaySaysItsWordsOnceTheLockGoes() throws {
        let app = try XCTUnwrap(AppDelegate.shared.window, "the app has no window")
        let lock = try makeLock("toast-on-its-way", format: LockVault.formatSix)
        AirToast.show("Not sent to Amina: offline", actionTitle: "OK", seconds: 60, in: app, action: {})
        try show(lock)
        RunLoop.main.run(until: Date(timeIntervalSinceNow: KQMotion.state + 0.3))
        XCTAssertEqual(heard, [], "a toast spoke under the lock that came over it on its way")

        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(heard, ["Not sent to Amina: offline. OK"], "the toast was not said once the lock went")
    }

    /// A band that comes down while a lock is up says nothing under it, and its words once the last lock goes, if it
    /// still shows; one that went under the lock says nothing then (docs/SPOKEN.md section 5, APP-13). What the band
    /// tells a screen reader is heard through NotificationWindow.post.
    func testABandUnderALockSaysItsWordsOnceTheLockGoes() throws {
        var said: [String] = []
        let postBefore = NotificationWindow.post
        NotificationWindow.post = { notification, argument in
            if notification == UIAccessibilityAnnouncementNotification {
                said.append((argument as? NSAttributedString)?.string ?? (argument as? String)
                            ?? String(describing: argument))
            }
        }
        defer {
            NotificationWindow.post = postBefore
        }
        let band = NotificationWindow()
        windows.append(band)
        let lock = try makeLock("band", format: LockVault.formatSix)
        try show(lock)
        band.showBanner(title: "Amina Safina", body: "See you at the station", tile: nil, photo: nil, hint: "",
                        seconds: 60) {}
        // Its way down is over within this, under the lock.
        XCTAssertFalse(came(within: KQMotion.layout * 2) { !said.isEmpty }, "the band spoke under the lock")

        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertFalse(band.isHidden, "the band held up for the test went before the lock opened")
        XCTAssertEqual(said, ["Amina Safina, See you at the station"], "the band left under the lock was not said once")

        try show(lock)
        band.showBanner(title: "Yusuf", body: "Are you coming?", tile: nil, photo: nil, hint: "", seconds: 60) {}
        XCTAssertFalse(came(within: KQMotion.layout * 2) { said.count > 1 }, "the band spoke under the lock")
        band.dismissBanner(animated: false)
        try type(mainPin)
        waitUntil("the lock opened again") { lock.window.isHidden }
        XCTAssertFalse(came(within: KQMotion.layout) { said.count > 1 }, "a band that went under the lock spoke")
        XCTAssertEqual(said, ["Amina Safina, See you at the station"])
    }

    /// A note under a field that shows a refusal or an error while a lock is up says nothing under it, and its words
    /// once the last lock goes, if it still shows them; words it no longer shows say nothing then (docs/SPOKEN.md
    /// section 5, APP-13 i1). What a note tells a screen reader is heard through AirFieldNote.post.
    func testANoteUnderAFieldUnderALockSaysItsWordsOnceTheLockGoes() throws {
        var said: [String] = []
        let postBefore = AirFieldNote.post
        AirFieldNote.post = { notification, argument in
            if notification == UIAccessibilityAnnouncementNotification {
                said.append(LockQuietTests.words(of: argument))
            }
        }
        defer {
            AirFieldNote.post = postBefore
        }
        let screen = UIViewController()
        let note = AirFieldNote(hint: nil)
        screen.view.addSubview(note)
        note.frame = CGRect(x: 16, y: 120, width: 358, height: 60)
        shown(screen)
        let lock = try makeLock("note", format: LockVault.formatSix)
        try show(lock)
        note.showError("Couldn't save the name", details: false)
        // Its fade is over within this, under the lock.
        XCTAssertFalse(came(within: KQMotion.state * 3) { !said.isEmpty }, "the note spoke under the lock")

        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(said, ["Couldn't save the name"], "the note's words held under the lock were not said once")

        try show(lock)
        note.showRefusal("Use 8 characters or more")
        XCTAssertFalse(came(within: KQMotion.state * 3) { said.count > 1 }, "the note spoke under the lock")
        note.clear()
        try type(mainPin)
        waitUntil("the lock opened again") { lock.window.isHidden }
        XCTAssertFalse(came(within: KQMotion.state * 2) { said.count > 1 }, "words the note no longer showed were said")
        XCTAssertEqual(said, ["Couldn't save the name"])
    }

    /// The band of no network that opens while a lock is up says nothing under it, and its title once the last lock
    /// goes, if it still shows; one that went under the lock says nothing then (docs/SPOKEN.md section 5, APP-13 i2).
    /// What the band tells a screen reader is heard through AirNetworkBandView.post.
    func testTheBandOfNoNetworkUnderALockSaysItsTitleOnceTheLockGoes() throws {
        var said: [String] = []
        let postBefore = AirNetworkBandView.post
        AirNetworkBandView.post = { notification, argument in
            if notification == UIAccessibilityAnnouncementNotification {
                said.append(LockQuietTests.words(of: argument))
            }
        }
        defer {
            AirNetworkBandView.post = postBefore
        }
        let clock = NoticeClock()
        let notice = AirNetworkNotice(scheduler: clock)
        let screen = UIViewController()
        let band = AirNetworkBandView()
        screen.view.addSubview(band)
        band.frame = CGRect(x: 0, y: 100, width: 390, height: 60)
        shown(screen)
        let lock = try makeLock("network", format: LockVault.formatSix)
        try show(lock)
        notice.networkChanged(available: false)
        clock.advance(AirNetworkNotice.offlineDelay)
        band.follow(notice, animated: true)
        XCTAssertFalse(band.isHidden)
        // Its way in is over within this, under the lock.
        XCTAssertFalse(came(within: KQMotion.layout * 2) { !said.isEmpty }, "the band spoke under the lock")

        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(said, [String(localized: "air_net_band_offline")],
                       "the title held under the lock was not said once")

        notice.networkChanged(available: true)
        clock.advance(AirNetworkNotice.connectingCap)
        band.follow(notice, animated: false)
        XCTAssertTrue(band.isHidden)
        try show(lock)
        notice.networkChanged(available: false)
        clock.advance(AirNetworkNotice.offlineDelay)
        band.follow(notice, animated: true)
        XCTAssertFalse(came(within: KQMotion.layout * 2) { said.count > 1 }, "the band spoke under the lock")
        notice.networkChanged(available: true)
        clock.advance(AirNetworkNotice.connectingCap)
        band.follow(notice, animated: false)
        try type(mainPin)
        waitUntil("the lock opened again") { lock.window.isHidden }
        XCTAssertFalse(came(within: KQMotion.layout) { said.count > 1 }, "a band that went under the lock spoke")
        XCTAssertEqual(said, [String(localized: "air_net_band_offline")])
    }

    /// "Request accepted" that comes while a lock is up is not said under it, but once the last lock goes, if New
    /// contact still shows it (docs/SPOKEN.md section 5, APP-13 i2). What New contact tells a screen reader is heard
    /// through AirNewContactController.post.
    func testRequestAcceptedUnderALockIsSaidOnceTheLockGoes() throws {
        var said: [String] = []
        let postBefore = AirNewContactController.post
        AirNewContactController.post = { notification, argument in
            if notification == UIAccessibilityAnnouncementNotification {
                said.append(LockQuietTests.words(of: argument))
            }
        }
        defer {
            AirNewContactController.post = postBefore
        }
        let profile = try makeVault("contact", format: LockVault.formatSix)
        let friends = OCTSubmanagerFriendsMock()
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = profile.objects.realm
        held += [friends, groups]
        // Their key is 5A 32 times; the antispam DE AD BE EF, whose check is 60 42. Your own key is 7F 32 times.
        let theirKey = String(repeating: "5A", count: 32)
        let screen = AirNewContactController(submanagerFriends: friends, submanagerObjects: profile.objects,
                                             submanagerGroups: groups,
                                             ownAddress: String(repeating: "7F", count: 32) + "00C0FFEEFF2E",
                                             prefilled: theirKey + "DEADBEEF6042")
        shown(screen)
        // The verdict of the ID put in, said as the screen opens with no lock up (APP-13 i12), before the request.
        XCTAssertEqual(said, [String(localized: "air_nc_verdict_ok")])
        said.removeAll()
        let send = try XCTUnwrap(descendant(of: screen.view, identifier: "air.newContact.send") as? UIControl)
        send.sendActions(for: .touchUpInside)
        let title = try XCTUnwrap(descendant(of: screen.view, identifier: "air.newContact.sentTitle") as? UILabel)
        XCTAssertEqual(title.text, String(localized: "air_nc_sent_title"))

        let lock = try makeLock("accepted", format: LockVault.formatSix)
        try show(lock)
        // The app's own class, as the profile's database holds it (GroupTestBed says why).
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = theirKey
        friend.nickname = "Vector"
        friend.name = "Vector"
        friend.friendNumber = 9
        friend.connectionStatus = .UDP
        friend.isConnected = true
        let realm = profile.objects.realm
        realm.beginWriteTransaction()
        realm.add(friend)
        try realm.commitWriteTransaction()
        waitUntil("they accepted") { title.text == String(localized: "air_nc_accepted_title") }
        XCTAssertFalse(came(within: 0.3) { !said.isEmpty }, "Request accepted was said under the lock")

        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(said, [String(localized: "air_nc_accepted_title")], "Request accepted was not said once")
        try show(lock)
        try type(mainPin)
        waitUntil("the lock opened again") { lock.window.isHidden }
        XCTAssertEqual(said, [String(localized: "air_nc_accepted_title")], "Request accepted was said again")
    }

    // MARK: - What a screen says by itself (APP-13 i3)

    /// What a screen says by itself is said at once with no lock up, after what VoiceOver says when it asks so; under
    /// a lock it says nothing, and once the last lock goes its words are said once, after what VoiceOver says there,
    /// and not again at the next lock (SpokenGate, docs/DESIGN-spaces.md 7.1). Words with nothing left to say them
    /// from are said at once with no lock up, as before the gate, and not at all under one.
    func testWhatAScreenSaysByItselfUnderALockIsSaidOnceTheLockGoes() throws {
        let ear = listenToTheGate()
        let line = lineOnAScreen()
        SpokenGate.say("Saved", from: line)
        SpokenGate.say("Video downloaded", from: line, queued: true)
        SpokenGate.say("Not delivered", from: nil)
        XCTAssertEqual(ear.said, ["Saved", "Video downloaded", "Not delivered"],
                       "with no lock up the words were not said at once")
        XCTAssertEqual(ear.queued, [false, true, false])

        let lock = try makeLock("gate", format: LockVault.formatSix)
        try show(lock)
        SpokenGate.say("The messages in transit have gone", from: line)
        SpokenGate.say("Not delivered", from: nil)
        XCTAssertEqual(ear.said.count, 3, "the words were said under the lock")
        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(ear.said, ["Saved", "Video downloaded", "Not delivered", "The messages in transit have gone"],
                       "the words held under the lock were not said once it went, or words of nothing were")
        XCTAssertEqual(ear.queued, [false, true, false, true],
                       "the words held were said over what VoiceOver says there")

        try show(lock)
        try type(mainPin)
        waitUntil("the lock opened again") { lock.window.isHidden }
        XCTAssertEqual(ear.said.count, 4, "the words held were said again at the next lock")
    }

    /// Words held under a lock are said after it only if what says them still shows and they are still to the point:
    /// nothing of a line taken off the screen or hidden under the lock, nor of words whose own check says no.
    func testWordsWhoseLineWentOrThatAreNoLongerToThePointAreNotSaidAfterTheLock() throws {
        let ear = listenToTheGate()
        let line = lineOnAScreen()
        let gone = UILabel(frame: CGRect(x: 16, y: 200, width: 358, height: 40))
        let hidden = UILabel(frame: CGRect(x: 16, y: 260, width: 358, height: 40))
        line.superview?.addSubview(gone)
        line.superview?.addSubview(hidden)
        var stillPlays = true
        let lock = try makeLock("gate-gone", format: LockVault.formatSix)
        try show(lock)
        SpokenGate.say("Video downloaded", from: gone)
        SpokenGate.say("Couldn't change the photo", from: hidden)
        SpokenGate.say("Next voice message", from: line, still: { stillPlays })
        SpokenGate.say("Saved", from: line)
        gone.removeFromSuperview()
        hidden.isHidden = true
        stillPlays = false

        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(ear.said, ["Saved"], "words of a line gone, hidden or no longer to the point were said")
    }

    /// KHANDAQ (APP-13 i13): the busy words of a step's button (AirButton.setBusy) under a lock wait, and are said once
    /// after it, after what VoiceOver says there, only while the button is still busy with them: nothing of a button
    /// whose work ended under the lock.
    func testTheBusyWordsOfAButtonUnderALockAreSaidAfterItWhileItIsBusyWithThem() throws {
        let ear = listenToTheGate()
        let line = lineOnAScreen()
        let busy = AirButton(style: .ink, title: "Create profile")
        let ended = AirButton(style: .ink, title: "Restore")
        busy.frame = CGRect(x: 16, y: 200, width: 358, height: 48)
        ended.frame = CGRect(x: 16, y: 260, width: 358, height: 48)
        line.superview?.addSubview(busy)
        line.superview?.addSubview(ended)
        let lock = try makeLock("gate-busy", format: LockVault.formatSix)
        try show(lock)
        busy.setBusy("Creating the profile")
        ended.setBusy("Reading the backup")
        XCTAssertEqual(ear.said, [], "busy words were said under the lock")
        ended.setBusy(nil)

        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(ear.said, ["Creating the profile"],
                       "the busy words were not said after the lock, or those of a button no longer busy were")
        XCTAssertEqual(ear.queued, [true], "the busy words were said over what VoiceOver says there")
    }

    /// KHANDAQ (APP-13 i14): what a conversation in front tells of a message of theirs (AirChatSpeech) is not told
    /// under a lock, nor after it, as Android's under the app's PIN: a conversation under a lock is not open to tell
    /// anything, and what waits as the lock goes is not told either. Once the lock went, what comes is told.
    func testAMessageOfTheirsUnderALockIsNotToldThenNorAfterIt() throws {
        let ear = listenToTheChat()
        var waits: [() -> Void] = []
        AirChatSpeech.runAfter = { _, block in
            waits.append(block)
        }
        func runTheWaits() {
            let due = waits
            waits = []
            due.forEach { $0() }
        }
        let line = lineOnAScreen()
        let speech = AirChatSpeech { true }
        held.append(speech)
        XCTAssertTrue(speech.isOpen(line), "a conversation in front with no lock up may not tell")
        let lock = try makeLock("chat-speech", format: LockVault.formatSix)
        try show(lock)
        XCTAssertFalse(speech.isOpen(line), "a conversation under a lock may tell")
        speech.came("Amina: Salam", from: line)
        runTheWaits()
        XCTAssertEqual(ear.said, [], "a message was told under the lock")

        speech.came("Amina: are you there?", from: line)
        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        runTheWaits()
        XCTAssertEqual(ear.said, [], "what waited under the lock was told after it")
        speech.came("Amina: one more", from: line)
        runTheWaits()
        XCTAssertEqual(ear.said, ["Amina: one more"])
        XCTAssertEqual(ear.queued, [true], "it was told over what VoiceOver says")
    }

    /// Words held under a lock longer than ten minutes are not said after it; those of the last ten minutes are.
    func testWordsHeldLongerThanTenMinutesAreNotSaidAfterTheLock() throws {
        let ear = listenToTheGate()
        var clock: TimeInterval = 5000
        SpokenGate.now = { clock }
        let line = lineOnAScreen()
        let lock = try makeLock("gate-old", format: LockVault.formatSix)
        try show(lock)
        SpokenGate.say("The messages in transit have gone", from: line)
        clock += 1
        SpokenGate.say("Saved", from: line)
        clock += SpokenGate.keepFor

        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(SpokenGate.keepFor, 600)
        XCTAssertEqual(ear.said, ["Saved"], "words held more than ten minutes were said, or those of ten were not")
    }

    /// The same words wait once, in the place of their last coming; at most three wait, the newest.
    func testTheSameWordsWaitOnceAndAtMostThreeTheNewest() throws {
        let ear = listenToTheGate()
        let line = lineOnAScreen()
        let lock = try makeLock("gate-three", format: LockVault.formatSix)
        try show(lock)
        SpokenGate.say("Saved", from: line)
        SpokenGate.say("Video downloaded", from: line)
        SpokenGate.say("Saved", from: line)
        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(ear.said, ["Video downloaded", "Saved"], "the same words waited twice")

        try show(lock)
        for words in ["Saved", "Video downloaded", "Next voice message", "The messages in transit have gone"] {
            SpokenGate.say(words, from: line)
        }
        try type(mainPin)
        waitUntil("the lock opened again") { lock.window.isHidden }
        XCTAssertEqual(SpokenGate.heldMax, 3)
        XCTAssertEqual(Array(ear.said.dropFirst(2)),
                       ["Video downloaded", "Next voice message", "The messages in transit have gone"],
                       "more than three words waited, or not the newest")
    }

    /// A lock's own window says its words with the lock up: they are the lock's.
    func testALocksOwnWindowSaysItsWordsWithTheLockUp() throws {
        let ear = listenToTheGate()
        let lock = try makeLock("gate-own", format: LockVault.formatSix)
        let pin = try show(lock)
        let note = UILabel(frame: CGRect(x: 16, y: 120, width: 358, height: 40))
        pin.view.addSubview(note)
        defer {
            note.removeFromSuperview()
        }
        SpokenGate.say("Try again in 30 seconds", from: note)
        XCTAssertEqual(ear.said, ["Try again in 30 seconds"], "the lock's own window did not speak with the lock up")

        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(ear.said.count, 1, "the lock's own words were said again after it")
    }

    /// "Saved" of the profile's status: at once with no lock up; a status saved under a lock, as a lock that comes
    /// ends its editing, says it once the lock goes.
    func testSavedOfTheProfileUnderALockIsSaidOnceTheLockGoes() throws {
        let ear = listenToTheGate()
        let user = OCTSubmanagerUserMock()
        user.userAddress = OCTManagerMock.demoOwnAddress
        user.nospam = OCTManagerMock.demoOwnAntispam
        held.append(user)
        let you = ProfileMainController(theme: ThemeAppearance.resolvedTheme(), submanagerUser: user)
        you.networkState = { .direct }
        you.copyText = { _ in }
        shown(you)
        let saved = String(localized: "air_you_saved")
        // What the field hands on as its editing ends, at Done or as a lock takes the keyboard.
        let commit = try XCTUnwrap(you.statusArea.onCommit, "the status saves nothing")
        commit("At the station")
        XCTAssertEqual(ear.said, [saved], "Saved was not said at once with no lock up")

        let lock = try makeLock("gate-saved", format: LockVault.formatSix)
        try show(lock)
        commit("On my way")
        XCTAssertEqual(user.userStatusMessage(), "On my way")
        XCTAssertEqual(ear.said, [saved], "Saved was said under the lock")
        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertEqual(ear.said, [saved, saved], "Saved held under the lock was not said once it went")
        XCTAssertEqual(ear.queued, [false, true])
    }

    // MARK: - A screen reader under a lock

    /// While a lock is up a screen reader reaches nothing of the app: its window and the in-app band's are hidden from
    /// it (a band up as the lock comes, and one that comes under it), and the lock's window is modal. Once the lock
    /// goes, both are there again.
    func testAScreenReaderReachesNothingOfTheAppWhileALockIsUp() throws {
        let app = try XCTUnwrap(AppDelegate.shared.window, "the app has no window")
        let band = NotificationWindow()
        windows.append(band)
        band.showBanner(title: "Amina Safina", body: "See you at the station", tile: nil, photo: nil, hint: "") {}
        XCTAssertFalse(band.accessibilityElementsHidden)

        let lock = try makeLock("reader", format: LockVault.formatSix)
        XCTAssertTrue(lock.window.accessibilityViewIsModal, "a screen reader can leave the lock's window")
        try show(lock)
        XCTAssertTrue(app.accessibilityElementsHidden, "a screen reader reaches the app under the lock")
        XCTAssertTrue(band.accessibilityElementsHidden, "a screen reader reaches the band under the lock")

        band.showBanner(title: "Yusuf", body: "Are you coming?", tile: nil, photo: nil, hint: "") {}
        XCTAssertTrue(band.accessibilityElementsHidden, "a screen reader reaches a band that came under the lock")

        try type(mainPin)
        waitUntil("the lock opened") { lock.window.isHidden }
        XCTAssertFalse(app.accessibilityElementsHidden, "the app stayed hidden from a screen reader after the lock")
        if band.isHidden {
            // The band went by its time (NotificationWindow.bandSeconds) before the lock opened: the next one tells.
            band.showBanner(title: "Yusuf", body: "I am here", tile: nil, photo: nil, hint: "") {}
        }
        XCTAssertFalse(band.accessibilityElementsHidden, "the band stayed hidden from a screen reader after the lock")
        band.dismissBanner(animated: false)
    }

    // MARK: - A restart of the network

    /**
     A restart of the network tears the session down while its lock is up (AppCoordinator.beginToxOptionsRestart), and
     starts the next one without asking (performToxRecreateIfReady): the lock's window goes with its session, no window
     at a lock's level stays on screen, and with no other lock up the app is given back to a screen reader. The lock
     comes up in the next session, the app hidden from a screen reader under it until it opens. It is owed once: the
     restart after it opened starts the next session open.
     */
    func testARestartOfTheNetworkUnderALockTakesItsWindowAndLocksTheNextSession() throws {
        let app = try XCTUnwrap(AppDelegate.shared.window, "the app has no window")
        let vault = try makeVault("restart", format: LockVault.formatSix)
        var running: RunningCoordinator? = try startSession(on: vault)
        let lockWindow = try XCTUnwrap(running?.pinAuthorizationCoordinator.window)
        try show(XCTUnwrap(running?.pinAuthorizationCoordinator))
        XCTAssertTrue(app.accessibilityElementsHidden, "a screen reader reaches the app under the lock")

        teardownForRestart(&running)
        XCTAssertTrue(lockWindow.isHidden, "the lock's window stayed on screen after its session went")
        XCTAssertEqual(shown(atTheLevelOf: lockWindow), [], "a lock's window stayed on screen with no session")
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown)
        XCTAssertFalse(app.accessibilityElementsHidden, "the app stayed hidden from a screen reader with no lock up")

        let before = appeared
        var next: RunningCoordinator? = try startSession(on: vault)
        let nextWindow = try XCTUnwrap(next?.pinAuthorizationCoordinator.window)
        _ = try XCTUnwrap(nextWindow.rootViewController as? EnterPinController,
                          "the next session started without the lock that was up")
        XCTAssertTrue(app.accessibilityElementsHidden, "a screen reader reaches the app under the next session's lock")
        waitUntil("the next session's lock appeared") { self.appeared > before }
        try type(mainPin)
        waitUntil("the next session's lock opened") { nextWindow.isHidden }
        XCTAssertFalse(app.accessibilityElementsHidden, "the app stayed hidden from a screen reader after the lock")
        XCTAssertEqual(shown(atTheLevelOf: lockWindow), [], "a lock's window stayed on screen after the lock")

        teardownForRestart(&next)
        let after = try startSession(on: vault)
        XCTAssertTrue(after.pinAuthorizationCoordinator.window.isHidden, "the lock was owed again after it opened")
    }

    /// A restart of the network with no lock up, the lock opened by its PIN before: the next session starts open, as
    /// it did, and the app stays open to a screen reader.
    func testARestartOfTheNetworkWithNoLockUpStartsTheNextSessionOpen() throws {
        let app = try XCTUnwrap(AppDelegate.shared.window, "the app has no window")
        let vault = try makeVault("open", format: LockVault.formatSix)
        var running: RunningCoordinator? = try startSession(on: vault)
        let lockWindow = try XCTUnwrap(running?.pinAuthorizationCoordinator.window)
        try show(XCTUnwrap(running?.pinAuthorizationCoordinator))
        try type(mainPin)
        waitUntil("the lock opened") { lockWindow.isHidden }

        teardownForRestart(&running)
        let next = try startSession(on: vault)
        XCTAssertTrue(next.pinAuthorizationCoordinator.window.isHidden, "the next session started locked")
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown)
        XCTAssertFalse(app.accessibilityElementsHidden, "the app is hidden from a screen reader with no lock up")
    }

    // MARK: - Between two sessions

    /**
     The app leaves the screen after a restart of the network took the session down and before the next one started:
     the recreate waits for the app to come back (AppCoordinator.performToxRecreateIfReady), or the profile opens
     meanwhile (ToxFactory). No session's lock sees it, and the lock that went with its session neither comes back nor
     keeps the leaving from the next session, though something still holds it. Back past the lock's interval, the next
     session, started without asking, asks for the PIN; back within it, the next session starts open.
     */
    func testTheAppLeavingAtARestartOfTheNetworkIsOwedToTheNextSession() throws {
        let app = try XCTUnwrap(AppDelegate.shared.window, "the app has no window")
        let vault = try makeVault("left at a restart", format: LockVault.formatSix)
        setInterval(.Minute1, on: vault)
        var running: RunningCoordinator? = try startSession(on: vault)
        let gone = try XCTUnwrap(running?.pinAuthorizationCoordinator)
        teardownForRestart(&running)

        let left = leaveTheScreen()
        XCTAssertTrue(gone.window.isHidden, "the lock that went with its session came back as the app left")
        XCTAssertFalse(PinAuthorizationCoordinator.isLockScreenShown)
        let before = appeared
        var next: RunningCoordinator? = try startSession(on: vault, clock: clock(61, after: left))
        let nextWindow = try XCTUnwrap(next?.pinAuthorizationCoordinator.window)
        _ = try XCTUnwrap(nextWindow.rootViewController as? EnterPinController,
                          "the next session started open after the app was away past the lock's interval")
        XCTAssertTrue(app.accessibilityElementsHidden, "a screen reader reaches the app under the next session's lock")
        waitUntil("the next session's lock appeared") { self.appeared > before }
        try type(mainPin)
        waitUntil("the next session's lock opened") { nextWindow.isHidden }

        teardownForRestart(&next)
        let back = leaveTheScreen()
        let after = try startSession(on: vault, clock: clock(30, after: back))
        XCTAssertTrue(after.pinAuthorizationCoordinator.window.isHidden,
                      "the next session asked for the PIN though the app was away within the lock's interval")
        XCTAssertFalse(app.accessibilityElementsHidden, "the app is hidden from a screen reader with no lock up")
        withExtendedLifetime(gone) {}
    }

    /**
     A profile at level 2 starts at its PIN with no session (LevelTwoStartCoordinator), as when the second space closed:
     its session and lock went first (AppCoordinator.closeSecondSpace). AppCoordinator opens the profile without asking
     once the PIN opened its secret (ToxFactory). The app leaving the screen while the PIN asked is answered by the PIN,
     and the session starts open; leaving after the PIN, while the profile opens, is owed to the session, which asks for
     the PIN past the lock's interval.
     */
    func testTheAppLeavingWhileAProfileOpensAfterItsPinIsOwedToItsSession() throws {
        let vault = try makeVault("left while opening", format: LockVault.formatSix)
        setInterval(.Minute1, on: vault)
        XCTAssertTrue(vault.session().writeProfileSecret(vault.main, secret: Data("pw-of-the-profile".utf8)))
        defer {
            LockLevelTwo.drop()
        }
        var closed: RunningCoordinator? = try startSession(on: vault)
        closed?.leaveLock()
        teardownForRestart(&closed)

        let asked = try startAtLevelTwo(vault) { () -> PinLockMoment in
            let left = self.leaveTheScreen()
            XCTAssertNotNil(PinAuthorizationCoordinator.owedLock, "the app leaving with no session's lock was not kept")
            return left
        }
        var opened: RunningCoordinator? = try startSession(on: vault, clock: clock(600, after: asked))
        XCTAssertTrue(try XCTUnwrap(opened?.pinAuthorizationCoordinator.window).isHidden,
                      "the PIN answered at the start was asked again")
        opened?.leaveLock()
        teardownForRestart(&opened)
        LockLevelTwo.drop()

        try startAtLevelTwo(vault) {}
        let left = leaveTheScreen()
        let before = appeared
        let session = try startSession(on: vault, clock: clock(61, after: left))
        let window = session.pinAuthorizationCoordinator.window
        _ = try XCTUnwrap(window.rootViewController as? EnterPinController,
                          "the session started open after the app was away past the lock's interval as it opened")
        waitUntil("the session's lock appeared") { self.appeared > before }
        try type(mainPin)
        waitUntil("the session's lock opened") { window.isHidden }
    }

    /**
     The second space's PIN at the lock opens the second space (AppCoordinator.openSecondSpace): the main space's lock
     goes, then its session, and the second space's session starts without asking once its profile opened. The app
     leaving the screen meanwhile is owed to the second space's session, and the main space's lock that went does not
     come back, though something still holds it. Back past the interval, the second space's lock closes it, as it does
     in the second space, and nothing of it shows.
     */
    func testTheAppLeavingAsTheSecondSpaceOpensIsOwedToItsSession() throws {
        let spacesBefore = LockSession.spacesOn
        let targetBefore = UserDefaults.standard.object(forKey: SpaceBiometrics.targetKey)
        LockSession.spacesOn = true
        defer {
            OpenSpace.current?.close()
            LockSession.spacesOn = spacesBefore
            if let target = targetBefore {
                UserDefaults.standard.set(target, forKey: SpaceBiometrics.targetKey)
            } else {
                UserDefaults.standard.removeObject(forKey: SpaceBiometrics.targetKey)
            }
        }
        let vault = try makeVault("left at a switch", format: LockVault.formatSix)
        setInterval(.Minute1, on: vault)
        _ = try XCTUnwrap(SpaceCreation.make(secondPin, session: vault.session(), folders: spaceFolders(of: vault)),
                          "no second space")
        let spaces = Spaces()
        var running: RunningCoordinator? = try startSession(on: vault, spaces: spaces)
        let mainLock = try XCTUnwrap(running?.pinAuthorizationCoordinator)
        try show(mainLock)
        try type(secondPin)
        waitUntil("the switch asked for") { spaces.opened != nil }

        // As AppCoordinator.openSecondSpace: the main space's lock goes, then its session; the second space opens.
        running?.leaveLock()
        teardownForRestart(&running)
        let slot = try XCTUnwrap(spaces.opened?.slot)
        _ = try XCTUnwrap(OpenSpace.open(id: slot.spaceId, sk: slot.sk, folders: spaceFolders(of: vault)),
                          "the second space did not open")
        let left = leaveTheScreen()
        XCTAssertTrue(mainLock.window.isHidden, "the main space's lock that went came back as the app left")
        let second = try startSession(on: vault, clock: clock(61, after: left), spaces: spaces)
        XCTAssertEqual(spaces.closed, 1, "the second space stayed open after the app was away past its interval")
        XCTAssertFalse(second.pinAuthorizationCoordinator.window.isHidden, "the second space showed, its lock gone")
        XCTAssertFalse(second.pinAuthorizationCoordinator.window.rootViewController is EnterPinController,
                       "a lock screen over the second space")
    }

    /// The app leaving the screen while a session runs is its lock's own (lockIfNeeded): back within the interval the
    /// session opens, and a restart of the network after it owes the next session nothing.
    func testTheAppLeavingWhileASessionRunsIsItsLocksOwn() throws {
        let vault = try makeVault("left in a session", format: LockVault.formatSix)
        setInterval(.Minute1, on: vault)
        var running: RunningCoordinator? = try startSession(on: vault)
        let lock = try XCTUnwrap(running?.pinAuthorizationCoordinator)
        let left = leaveTheScreen()
        XCTAssertFalse(lock.window.isHidden, "the app switcher saw the app")
        lock.appDidBecomeActiveNotification()
        XCTAssertTrue(lock.window.isHidden, "the PIN was asked within the interval")

        teardownForRestart(&running)
        let next = try startSession(on: vault, clock: clock(600, after: left))
        XCTAssertTrue(next.pinAuthorizationCoordinator.window.isHidden,
                      "the app leaving while a session ran was owed to the next session")
    }

    /// A restart of the network while the lock asks for the PIN, and the app leaves again before the next session: the
    /// lock owed keeps its moment, and the next session asks though the app was back within the interval.
    func testALockAskingAtARestartStillAsksThoughTheAppLeavesAgain() throws {
        let vault = try makeVault("asking at a restart", format: LockVault.formatSix)
        setInterval(.Minute1, on: vault)
        var running: RunningCoordinator? = try startSession(on: vault)
        try show(XCTUnwrap(running?.pinAuthorizationCoordinator))
        teardownForRestart(&running)

        let left = leaveTheScreen()
        let before = appeared
        let next = try startSession(on: vault, clock: clock(30, after: left))
        let window = next.pinAuthorizationCoordinator.window
        _ = try XCTUnwrap(window.rootViewController as? EnterPinController,
                          "the lock that asked at the restart did not ask in the next session")
        waitUntil("the next session's lock appeared") { self.appeared > before }
        try type(mainPin)
        waitUntil("the next session's lock opened") { window.isHidden }
    }

    /**
     KHANDAQ (Password and PIN, 26.12.2026; DESIGN-spaces.md 13.1): a profile opened at the sign-in by its key on this
     phone, after Log out or at a start, owes its session a lock of long ago (LoginCoordinator.signIn), and the session
     asks for the PIN first whatever the interval, as a start of the app does; the password typed there answers the
     lock, as before. Before, the session of a profile opened by its key started open, the app going on.
     */
    func testASignInByTheKeyOnThisPhoneOwesItsSessionTheLock() throws {
        XCTAssertEqual(try stepsOnceTheSignInOpened(),
                       "ifpassword!=nil{PinAuthorizationCoordinator.answeredBeforeSession()}"
                           + "else{PinAuthorizationCoordinator.owedLock=.longAgo}",
                       "a profile opened by its key on this phone owes its session no lock")
    }

    /// A lock of long ago owed to a session is put up as the session starts, whatever the interval, and the PIN opens
    /// it; a session with no lock starts open and leaves nothing owed to the next one.
    func testALockOwedFromLongAgoAsksForThePinWhateverTheInterval() throws {
        let vault = try makeVault("owed from long ago", format: LockVault.formatSix)
        setInterval(.Hour1, on: vault)
        PinAuthorizationCoordinator.owedLock = .longAgo
        let before = appeared
        var running: RunningCoordinator? = try startSession(on: vault)
        let window = try XCTUnwrap(running?.pinAuthorizationCoordinator.window)
        _ = try XCTUnwrap(window.rootViewController as? EnterPinController,
                          "the session owed a lock of long ago started open")
        XCTAssertNil(PinAuthorizationCoordinator.owedLock, "the lock owed stayed owed")
        waitUntil("the session's lock appeared") { self.appeared > before }
        try type(mainPin)
        waitUntil("the session's lock opened") { window.isHidden }
        teardownForRestart(&running)

        try FileManager.default.removeItem(at: vault.root.appendingPathComponent("support/lock/vault.bin"))
        PinAuthorizationCoordinator.owedLock = .longAgo
        let open = try startSession(on: vault)
        XCTAssertTrue(open.pinAuthorizationCoordinator.window.isHidden, "a session with no lock asked for a PIN")
        XCTAssertNil(PinAuthorizationCoordinator.owedLock, "a session with no lock left its lock owed to the next one")
    }

    // MARK: - A field of the lock and the key window

    /**
     The field of a lock that takes a password, and the field of a recovery key under Forgot PIN at a lock of a PIN,
     then Cancel: the field takes the keyboard, and the lock's window does not become the key window, in none of the
     three (DESIGN-spaces.md 7.1); the toast of a file without room goes to the app's window and says nothing; the app
     stays hidden from a screen reader; the lock opens with its password or its PIN, and the toast left says its words
     once.
     */
    func testWhatAFieldOfTheLockDoesToTheKeyWindow() throws {
        let app = try XCTUnwrap(AppDelegate.shared.window, "the app has no window")

        let byPassword = try makeLock("password", format: LockVault.formatPassword)
        let passwordScreen = try show(byPassword)
        let field = try XCTUnwrap(descendant(of: passwordScreen.view, identifier: "air.pin.password") as? UITextField,
                                  "no field for the password")
        let passwordFocused = came(within: 5) { field.isFirstResponder }
        XCTAssertTrue(passwordFocused, "the password's field did not take the keyboard")
        XCTAssertFalse(byPassword.window.isKeyWindow, "the password's field made the lock's window the key window")
        assertTheAppStaysUnder(byPassword, app: app)
        AirToast.show("Not sent to Amina: offline", seconds: 60, in: app)
        XCTAssertEqual(heard, [], "a toast spoke under the lock")
        field.text = password
        field.sendActions(for: .editingDidEndOnExit)
        waitUntil("the lock opened with its password") { byPassword.window.isHidden }
        XCTAssertFalse(app.accessibilityElementsHidden, "the app stayed hidden from a screen reader after the lock")
        XCTAssertEqual(heard, ["Not sent to Amina: offline"], "the toast left under the lock was not said once")
        dismissToasts()
        heard = []
        previousKey?.makeKey()

        let byPin = try makeLock("forgot", format: LockVault.formatSix)
        let pinScreen = try show(byPin)
        let forgot = try XCTUnwrap(pinScreen.onForgot, "no Forgot PIN at the lock")
        forgot()
        waitUntil("the ways of Forgot PIN") { self.presentedInFull(over: pinScreen) is UIAlertController }
        let sheet = try XCTUnwrap(pinScreen.presentedViewController as? UIAlertController)
        let useKey = try XCTUnwrap(sheet.actions.first { $0.title == String(localized: "air_lock_use_recovery") },
                                   "no way by a recovery key")
        // As UIKit does for a tap: the sheet goes, then its action runs.
        sheet.dismiss(animated: false)
        waitUntil("the ways of Forgot PIN closed") { pinScreen.presentedViewController == nil }
        try tap(useKey)
        waitUntil("the field of a recovery key") {
            (self.presentedInFull(over: pinScreen) as? UIAlertController)?.textFields?.isEmpty == false
        }
        let askKey = try XCTUnwrap(pinScreen.presentedViewController as? UIAlertController)
        alerts.append(askKey)
        let keyField = try XCTUnwrap(askKey.textFields?.first)
        let forgotFocused = came(within: 5) { keyField.isFirstResponder }
        XCTAssertTrue(forgotFocused, "the recovery key's field did not take the keyboard")
        XCTAssertFalse(byPin.window.isKeyWindow, "the recovery key's field made the lock's window the key window")
        assertTheAppStaysUnder(byPin, app: app)

        // Cancel, which runs nothing of its own: the alert goes.
        askKey.dismiss(animated: false)
        waitUntil("Forgot PIN closed") { pinScreen.presentedViewController == nil }
        XCTAssertFalse(byPin.window.isKeyWindow, "Cancel of Forgot PIN made the lock's window the key window")
        assertTheAppStaysUnder(byPin, app: app)

        AirToast.show("Not sent to Yusuf: offline", seconds: 60, in: app)
        try type(mainPin)
        waitUntil("the lock opened with its PIN") { byPin.window.isHidden }
        XCTAssertFalse(app.accessibilityElementsHidden, "the app stayed hidden from a screen reader after the lock")
        XCTAssertEqual(heard, ["Not sent to Yusuf: offline"], "the toast left under the lock was not said once")
    }

    // MARK: - Helpers

    /// Under `lock`, which is up: the toast of a file without room shows in the app's window, not the lock's, and says
    /// nothing; the app is hidden from a screen reader.
    private func assertTheAppStaysUnder(_ lock: PinAuthorizationCoordinator, app: UIWindow,
                                        file: StaticString = #filePath, line: UInt = #line) {
        dismissToasts()
        heard = []
        AirFileLimits.sayOverTheScreen("Not enough space: clip.mov")
        waitUntil("the toast of a file without room") {
            self.toast(in: app) != nil || self.toast(in: lock.window) != nil
        }
        XCTAssertNil(toast(in: lock.window), "the name of a file showed over the lock", file: file, line: line)
        XCTAssertNotNil(toast(in: app), "the toast of a file without room did not show in the app's window",
                        file: file, line: line)
        XCTAssertEqual(heard, [], "a toast spoke under the lock", file: file, line: line)
        XCTAssertTrue(app.accessibilityElementsHidden, "a screen reader reaches the app under the lock",
                      file: file, line: line)
        dismissToasts()
    }

    /// `controller` in a window of the test's own in the app's scene, under a lock that is up, as the app's own
    /// screens are; its window goes at the end of the test.
    @discardableResult
    private func shown(_ controller: UIViewController) -> UIWindow {
        let window = UIWindow(frame: UIScreen.main.bounds)
        window.windowScene = AppDelegate.shared.window?.windowScene
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        windows.append(window)
        return window
    }

    /// The words of an announcement, queued or not.
    private static func words(of argument: Any?) -> String {
        return (argument as? NSAttributedString)?.string ?? (argument as? String) ?? String(describing: argument)
    }

    /// What the lock's gate tells VoiceOver: the words, and whether each waits for what VoiceOver says.
    private final class GateEar {
        var said: [String] = []
        var queued: [Bool] = []
    }

    /// Listens to the lock's gate (SpokenGate.post) for the test; its post and its clock are put back at the end.
    private func listenToTheGate() -> GateEar {
        let ear = GateEar()
        let postBefore = SpokenGate.post
        let nowBefore = SpokenGate.now
        SpokenGate.post = { notification, argument in
            guard notification == UIAccessibilityAnnouncementNotification else {
                return
            }
            let words = argument as? NSAttributedString
            ear.said.append(LockQuietTests.words(of: argument))
            ear.queued.append(words.map { $0.isEqual(to: TheirVideosAskedFor.queued($0.string)) } ?? false)
        }
        addTeardownBlock {
            SpokenGate.post = postBefore
            SpokenGate.now = nowBefore
        }
        return ear
    }

    /// Listens to what a conversation tells of a message (AirChatSpeech.post) for the test, the app taken for active;
    /// its post, its clock of the waits and its app are put back at the end.
    private func listenToTheChat() -> GateEar {
        let ear = GateEar()
        let postBefore = AirChatSpeech.post
        let runAfterBefore = AirChatSpeech.runAfter
        let appActiveBefore = AirChatSpeech.appActive
        AirChatSpeech.post = { notification, argument in
            guard notification == UIAccessibilityAnnouncementNotification else {
                return
            }
            let words = argument as? NSAttributedString
            ear.said.append(LockQuietTests.words(of: argument))
            ear.queued.append(words.map { $0.isEqual(to: TheirVideosAskedFor.queued($0.string)) } ?? false)
        }
        AirChatSpeech.appActive = { true }
        addTeardownBlock {
            AirChatSpeech.post = postBefore
            AirChatSpeech.runAfter = runAfterBefore
            AirChatSpeech.appActive = appActiveBefore
        }
        return ear
    }

    /// A line on a screen of the app's own, in a window of the test's.
    private func lineOnAScreen() -> UILabel {
        let screen = UIViewController()
        let line = UILabel(frame: CGRect(x: 16, y: 120, width: 358, height: 40))
        screen.view.addSubview(line)
        shown(screen)
        return line
    }

    /// A lock of the test's own on a vault of its own (makeVault); its window goes at the end of the test.
    private func makeLock(_ name: String, format: UInt8) throws -> PinAuthorizationCoordinator {
        let vault = try makeVault(name, format: format)
        let coordinator = PinAuthorizationCoordinator(submanagerObjects: vault.objects, lockOnStartup: false)
        prepare(coordinator, on: vault)
        held.append(coordinator)
        return coordinator
    }

    /// `lock` on `vault`, with Forgot PIN on it and no biometrics; its window goes at the end of the test.
    private func prepare(_ lock: PinAuthorizationCoordinator, on vault: Vault) {
        lock.makeSession = { _ in vault.session() }
        lock.biometricsUsable = { false }
        lock.spaceFolders = spaceFolders(of: vault)
        windows.append(lock.window)
    }

    /// The folders of the second space beside `vault`.
    private func spaceFolders(of vault: Vault) -> SpaceFolders {
        return SpaceFolders(support: vault.root.appendingPathComponent("support", isDirectory: true),
                            temporary: vault.root.appendingPathComponent("tmp", isDirectory: true))
    }

    /**
     A session of a profile of the test's own, as AppCoordinator starts one after a restart of the network
     (createRunningCoordinatorWithManager, without asking), its lock on `vault`, with the clocks of `clock` when given
     and `spaces` hearing the switches of spaces. RunningCoordinator.startWithOptions makes the session's screens, which
     the test leaves out, then starts its lock, as here. The marks of the chat list let go of its database at the end
     of the test.
     */
    private func startSession(on vault: Vault, clock: (() -> PinLockMoment)? = nil,
                              spaces: RunningCoordinatorDelegate? = nil) throws -> RunningCoordinator {
        let app = try XCTUnwrap(AppDelegate.shared.window, "the app has no window")
        let running = RunningCoordinator(theme: ThemeAppearance.resolvedTheme(), window: app,
                                         toxManager: SessionManager(objects: vault.objects),
                                         skipAuthorizationChallenge: true)
        prepare(running.pinAuthorizationCoordinator, on: vault)
        if let clock = clock {
            running.pinAuthorizationCoordinator.clock = clock
        }
        running.delegate = spaces
        addTeardownBlock {
            ChatBadgeBook.forget()
        }
        running.pinAuthorizationCoordinator.startWithOptions(nil)
        return running
    }

    /// The session goes as AppCoordinator.teardownActiveRunningCoordinator takes it down for a restart of the network:
    /// it shuts down, and the app lets go of it.
    private func teardownForRestart(_ running: inout RunningCoordinator?) {
        running?.shutdownForToxRestart()
        running = nil
    }

    /**
     The start of a profile at level 2 on `vault`, as AppCoordinator makes it (LevelTwoStartCoordinator), in a window of
     the test's own: `meanwhile` runs while its PIN asks, then mainPin opens it. What `meanwhile` gave.
     */
    @discardableResult
    private func startAtLevelTwo<T>(_ vault: Vault, meanwhile: () -> T) throws -> T {
        let window = UIWindow(frame: UIScreen.main.bounds)
        windows.append(window)
        var opened = false
        let start = LevelTwoStartCoordinator(window: window, session: vault.session()) { _ in
            opened = true
        }
        start.startWithOptions(nil)
        let controller = try XCTUnwrap(window.rootViewController as? EnterPinController, "no PIN at the start")
        let given = meanwhile()
        start.enterPinController(controller, entered: mainPin)
        waitUntil("the PIN opened the profile") { opened }
        XCTAssertNotNil(LockLevelTwo.heldPassword, "the start held no secret")
        return given
    }

    /// The app leaves the screen, as iOS tells it; the moment just after.
    private func leaveTheScreen() -> PinLockMoment {
        NotificationCenter.default.post(name: .UIApplicationWillResignActive, object: nil)
        return PinLockMoment.now()
    }

    /// A clock that says `seconds` after `moment`, by both of its clocks.
    private func clock(_ seconds: TimeInterval, after moment: PinLockMoment) -> () -> PinLockMoment {
        let later = PinLockMoment(continuous: moment.continuous + seconds, wall: moment.wall + seconds)
        return { later }
    }

    /// The lock of `vault`'s profile comes after `timeout` away.
    private func setInterval(_ timeout: ProfileSettings.LockTimeout, on vault: Vault) {
        let settings = vault.objects.getProfileSettings()
        settings.lockTimeout = timeout
        vault.objects.saveProfileSettings(settings)
    }

    /// The windows of the app's scenes at the level of `lockWindow` that show now.
    private func shown(atTheLevelOf lockWindow: UIWindow) -> [UIWindow] {
        return UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
            .flatMap { $0.windows }
            .filter { !$0.isHidden && $0.windowLevel == lockWindow.windowLevel }
    }

    /// A vault of the test's own in a folder of its own, made in `format` (mainPin or password) with a software
    /// binding, and the database of a profile beside it.
    private func makeVault(_ name: String, format: UInt8) throws -> Vault {
        let root = folder.appendingPathComponent(name, isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let realmManager = try XCTUnwrap(unsafeBitCast(realmManagerClass, to: OCTRealmManager.Type.self)
            .init(databaseFileURL: root.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        held.append(realmManager)
        held.append(objects)

        let binding = TestBinding()
        let copy = MemoryCopy()
        let clock = TestClock()
        let session = { () -> LockSession in
            let state = LockStateStore(recordURL: root.appendingPathComponent("support/lock/state"), copy: copy,
                                       signer: LockTriesTests.signer(7), eraseOn: false)
            return LockSession(vaultURL: root.appendingPathComponent("support/lock/vault.bin"), state: state,
                               primitives: SodiumLockPrimitives(), binding: binding, clock: clock,
                               oldPin: LockNoOldPin(), vaultOn: true, passes: 1, memoryKiB: 64)
        }
        let typed = format == LockVault.formatPassword ? password : mainPin
        let main = try XCTUnwrap(session().make(typed, format: format), "no vault")
        return Vault(root: root, objects: objects, session: session, main: main)
    }

    /// Lock by hand on `lock`, and its PIN screen once it appeared (its title said).
    @discardableResult
    private func show(_ lock: PinAuthorizationCoordinator, file: StaticString = #filePath,
                      line: UInt = #line) throws -> EnterPinController {
        let before = appeared
        lock.lockNow()
        let screen = try XCTUnwrap(lock.window.rootViewController as? EnterPinController, "no lock", file: file,
                                   line: line)
        waitUntil("the lock appeared") { self.appeared > before }
        return screen
    }

    /// What `controller` presents once its presentation ended; nil while none does or one is still coming.
    private func presentedInFull(over controller: UIViewController) -> UIViewController? {
        guard let presented = controller.presentedViewController, !presented.isBeingPresented,
              presented.viewIfLoaded?.window != nil else {
            return nil
        }
        return presented
    }

    /// `digits` typed on a keyboard at the lock that asks: each key the app offers for it, to the target it gives.
    private func type(_ digits: String, file: StaticString = #filePath, line: UInt = #line) throws {
        for digit in digits {
            let keys = try XCTUnwrap(AppDelegate.shared.keyCommands, "the app offers no keys for the lock",
                                     file: file, line: line)
            let key = try XCTUnwrap(keys.first { $0.input == String(digit) && $0.modifierFlags == [] },
                                    "no key for \(digit)", file: file, line: line)
            let action = try XCTUnwrap(key.action, file: file, line: line)
            let target = try XCTUnwrap(AppDelegate.shared.target(forAction: action, withSender: key),
                                       "nothing takes the key", file: file, line: line)
            XCTAssertTrue(UIApplication.shared.sendAction(action, to: target, from: key, for: nil),
                          file: file, line: line)
        }
    }

    /// The handler of `action`, run as a tap on it runs it.
    private func tap(_ action: UIAlertAction) throws {
        let block = try XCTUnwrap(action.value(forKey: "handler") as AnyObject?, "\(action.title ?? "") does nothing")
        typealias Handler = @convention(block) (UIAlertAction) -> Void
        unsafeBitCast(block, to: Handler.self)(action)
    }

    /// The toast that shows in `window`, if one does.
    private func toast(in window: UIWindow) -> AirToast? {
        return window.subviews.compactMap { $0 as? AirToast }.last
    }

    /// Every toast of the app's window and of the test's windows goes.
    private func dismissToasts() {
        let shown = (AppDelegate.shared.window.map { [$0] } ?? []) + windows
        for window in shown {
            for toast in window.subviews.compactMap({ $0 as? AirToast }) {
                toast.dismiss(animated: false)
            }
        }
    }

    /// The words of the labels in `view`, in order.
    private func labels(in view: UIView) -> [String] {
        if let label = view as? UILabel {
            return label.text.map { [$0] } ?? []
        }
        return view.subviews.flatMap { labels(in: $0) }
    }

    /// The controller presented last over the root of `window`, nil when none is.
    private func topPresented(over window: UIWindow) -> UIViewController? {
        var top = window.rootViewController?.presentedViewController
        while let next = top?.presentedViewController {
            top = next
        }
        return top
    }

    private func descendant(of view: UIView, identifier: String) -> UIView? {
        if view.accessibilityIdentifier == identifier {
            return view
        }
        for subview in view.subviews {
            if let found = descendant(of: subview, identifier: identifier) {
                return found
            }
        }
        return nil
    }

    /// What LoginCoordinator.signIn does once the profile opened and before it enters it: its code, without the
    /// comments and the spaces.
    private func stepsOnceTheSignInOpened() throws -> String {
        let app = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        let file = app.appendingPathComponent("Antidote/LoginCoordinator.swift")
        let code = try String(contentsOf: file, encoding: .utf8)
        let signIn = try XCTUnwrap(code.range(of: "func signIn(_ profile: AirSignInProfile"), "no signIn")
        let opened = try XCTUnwrap(code.range(of: "case .opened(let manager):",
                                              range: signIn.upperBound..<code.endIndex), "signIn opens no profile")
        let enter = try XCTUnwrap(code.range(of: "self?.enter(manager,", range: opened.upperBound..<code.endIndex),
                                  "signIn enters no profile")
        return code[opened.upperBound..<enter.lowerBound].split(separator: "\n")
            .filter { !$0.trimmingCharacters(in: .whitespaces).hasPrefix("//") }
            .joined()
            .filter { !$0.isWhitespace }
    }

    /// Whether `condition` came true within `timeout`: an observation, which fails nothing.
    private func came(within timeout: TimeInterval, _ condition: () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(timeout)
        while !condition() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        return condition()
    }

    private func waitUntil(_ what: String, timeout: TimeInterval = 20, _ condition: @escaping () -> Bool) {
        let done = expectation(description: what)
        var over = false
        func poll() {
            guard !over else {
                return
            }
            if condition() {
                over = true
                done.fulfill()
            } else {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.05, execute: poll)
            }
        }
        poll()
        wait(for: [done], timeout: timeout)
        over = true
    }
}

/// The manager of a session of the test's own: nothing of it runs; its objects are the database beside the vault.
private final class SessionManager: NSObject, OCTManager {
    var bootstrap: OCTSubmanagerBootstrap = OCTSubmanagerBootstrapMock()
    var calls: OCTSubmanagerCalls = OCTSubmanagerCallsMock()
    var chats: OCTSubmanagerChats = OCTSubmanagerChatsMock()
    var files: OCTSubmanagerFiles = OCTSubmanagerFilesMock()
    var friends: OCTSubmanagerFriends = OCTSubmanagerFriendsMock()
    var groups: OCTSubmanagerGroups = OCTSubmanagerGroupsMock()
    var objects: OCTSubmanagerObjects
    var user: OCTSubmanagerUser = OCTSubmanagerUserMock()

    init(objects: OCTSubmanagerObjects) {
        self.objects = objects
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

    func setIdleIteration(allowed: Bool) {}
    func holdToxcorePace() {}
}
