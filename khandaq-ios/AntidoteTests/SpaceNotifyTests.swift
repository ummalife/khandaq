// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import UserNotifications
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I10; docs/DESIGN-spaces.md 9.2, 9.4, 9.6, 10): the notifications, calls, push previews and shares of
 the second space. Every folder and key is one of the test's own; nothing is posted to the phone, and the app's
 notification categories a test registers are put back as they were.
 */
final class SpaceNotifyTests: XCTestCase {
    private final class MemoryKeychain: ShareInboxKeychain {
        var data: Data?
        func read() -> Data? { return data }
        func write(_ key: Data) -> Bool {
            data = key
            return true
        }
    }

    /// A notification center of the test's own: the delivered notifications it lists, the removals asked of it, and
    /// the notifications posted to it (SpaceWakeTests).
    fileprivate final class CenterOfTheTest: DeliveredCenter, PostingCenter {
        var delivered: [(identifier: String, userInfo: [AnyHashable: Any])] = []
        var removed: [[String]] = []
        var posted: [UNNotificationRequest] = []
        func listDelivered(_ done: @escaping ([(identifier: String, userInfo: [AnyHashable: Any])]) -> Void) {
            done(delivered)
        }
        func removeDeliveredNotifications(withIdentifiers identifiers: [String]) {
            removed.append(identifiers)
        }
        func post(_ request: UNNotificationRequest) {
            posted.append(request)
        }
    }

    private var folder: URL!
    private var spacesBefore = LockSession.spacesOn

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("space-notify-\(UUID().uuidString)",
                                                                                isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
    }

    private func categories(_ center: UNUserNotificationCenter) -> Set<UNNotificationCategory> {
        var out: Set<UNNotificationCategory> = []
        let done = expectation(description: "categories")
        center.getNotificationCategories { categories in
            out = categories
            done.fulfill()
        }
        wait(for: [done], timeout: 10)
        return out
    }

    private func hiddenPreview(_ center: UNUserNotificationCenter) -> String? {
        return categories(center).first { $0.identifier == SpaceNotifications.categoryIdentifier }?
            .hiddenPreviewsBodyPlaceholder
    }

    private func waitUntil(_ condition: () -> Bool) -> Bool {
        for _ in 0..<10 {
            if condition() {
                return true
            }
            RunLoop.main.run(until: Date().addingTimeInterval(0.5))
        }
        return condition()
    }

    override func tearDown() {
        OpenSpace.current?.close()
        LockSession.spacesOn = spacesBefore
        try? FileManager.default.removeItem(at: folder)
        try? FileManager.default.removeItem(at: ShareInboxSeal.plainFolder())
        super.tearDown()
    }

    // MARK: - Notifications

    /// A session's start keeps the second space's category, the hidden preview of its notifications ("New message" on
    /// the lock screen): the registration of the builds before iOS 10 replaced every category with none (the pass by
    /// hand found the category gone once the second space's session had started).
    func testASessionStartKeepsTheSecondSpacesCategory() throws {
        let center = UNUserNotificationCenter.current()
        let before = categories(center)
        defer {
            center.setNotificationCategories(before)
        }
        let placeholder = String(localized: "push_preview_new_message")
        SpaceNotifications.registerCategory(center: center)
        XCTAssertTrue(waitUntil { self.hiddenPreview(center) == placeholder }, "the category was not registered")

        NotificationCoordinator.askForNotifications(UIApplication.shared)
        RunLoop.main.run(until: Date().addingTimeInterval(3))
        XCTAssertEqual(hiddenPreview(center), placeholder, "the session's start took the category away")
    }

    /// A notification of the second space carries the tag of its opening and its category, and no title; it opens only
    /// in that space, as the main space's open only in the main space; its close finds every tagged one.
    func testANotificationOpensOnlyInItsOwnSpaceAndGoesWithIt() throws {
        let folders = SpaceFolders(support: folder.appendingPathComponent("support"),
                                   temporary: folder.appendingPathComponent("tmp"))
        let content = SpaceNotifications.content(body: "Amina: hello", userInfo: ["chat": "c1"], soundName: nil, tag: "t1")
        XCTAssertEqual(content.categoryIdentifier, SpaceNotifications.categoryIdentifier)
        XCTAssertEqual(content.userInfo[SpaceNotifications.tagKey] as? String, "t1")
        XCTAssertEqual(content.userInfo["chat"] as? String, "c1")
        XCTAssertEqual(content.title, "")

        XCTAssertTrue(SpaceNotifications.belongsToLive(["chat": "c1"], open: nil), "the main space's own")
        XCTAssertFalse(SpaceNotifications.belongsToLive(content.userInfo, open: nil), "a second space's in the main")
        let open = try XCTUnwrap(OpenSpace.open(id: Data(repeating: 2, count: 16), sk: Data(repeating: 6, count: 32),
                                                folders: folders))
        XCTAssertFalse(SpaceNotifications.belongsToLive(["chat": "c1"], open: open), "the main's in the second space")
        XCTAssertTrue(SpaceNotifications.belongsToLive([SpaceNotifications.tagKey: open.tag], open: open))
        XCTAssertTrue(SpaceNotifications.belongsToLive([SpaceNotifications.tagKey: SpaceNotifications.pushTag], open: open))
        XCTAssertFalse(SpaceNotifications.belongsToLive([SpaceNotifications.tagKey: "an opening before"], open: open))
        XCTAssertNotEqual(open.tag, SpaceFolders.hex(open.id), "the tag names the space")

        let delivered: [(identifier: String, userInfo: [AnyHashable: Any])] = [
            ("main", ["chat": "c1"]), ("second", content.userInfo), ("push", [SpaceNotifications.tagKey: "push"])]
        XCTAssertEqual(SpaceNotifications.taggedIdentifiers(delivered), ["second", "push"])
    }

    /// SEC-05 (I5; DESIGN-spaces.md 5.7, 9.2): the second space's close and a start after the app ended with it open
    /// remove its delivered notifications, the tagged ones only, and ask for no removal when none is tagged; the app's
    /// center lists them by identifier and userInfo. The center here is the test's own, as the simulator delivers
    /// nothing to an app with no permission and the test gives none; the close and the start are read from the source.
    func testTheSecondSpacesNotificationsGoAtItsCloseAndAtTheNextStart() throws {
        let center = CenterOfTheTest()
        center.delivered = [("main", ["chat": "c1"]), ("second", [SpaceNotifications.tagKey: "t1", "chat": "c2"]),
                            ("push", [SpaceNotifications.tagKey: SpaceNotifications.pushTag])]
        SpaceNotifications.removeDelivered(center: center)
        XCTAssertEqual(center.removed, [["second", "push"]], "not the second space's notifications alone")
        center.delivered = [("main", ["chat": "c1"])]
        center.removed = []
        SpaceNotifications.removeDelivered(center: center)
        XCTAssertEqual(center.removed, [], "a removal asked with nothing of the second space delivered")

        // The close seals the space first (sealSecondSpace), which the screen of a newer database also does before the
        // main space starts again (docs/KEEP-HISTORY.md, D1).
        let close = try Self.declaration("func closeSecondSpace(deleted: Bool) {", in: "Antidote/AppCoordinator.swift")
        XCTAssertTrue(close.contains(Self.bare("sealSecondSpace(deleted: deleted) startMainSpaceAgain()")),
                      "the close seals the space, then starts the main space")
        let seal = try Self.declaration("func sealSecondSpace(deleted: Bool) {", in: "Antidote/AppCoordinator.swift")
        XCTAssertTrue(seal.contains(Self.bare("SpaceNotifications.removeDelivered()")), "the close leaves them")
        let start = try Self.declaration("private func finishApplicationLaunch(", in: "Antidote/AppDelegate.swift")
        XCTAssertTrue(start.contains(Self.bare("if LockSession.spacesOn { SpaceFolders.app.cleanAtStart()"
                                                   + " SpaceNotifications.removeDelivered()")),
                      "a start with the switch on leaves those of an app that ended with the second space open")
        let list = try Self.declaration("extension UNUserNotificationCenter: DeliveredCenter {",
                                        in: "Antidote/SpaceNotify.swift")
        XCTAssertTrue(list.contains(Self.bare("getDeliveredNotifications { delivered in done(delivered.map {"
                                                  + " ($0.request.identifier, $0.request.content.userInfo) }) }")),
                      "the app's center lists them otherwise")
    }

    /// SEC-05 (I5; DESIGN-spaces.md 9.3): the icon's badge counts the main space only: the app sets it in one place,
    /// and there only with no second space open. Read from the source, as the simulator sets no badge for an app with
    /// no permission.
    func testTheIconsBadgeStaysTheMainSpaces() throws {
        let badges = try Self.declaration("func updateBadges() {", in: "Antidote/NotificationCoordinator.swift")
        let guarded = "if badgeNumber != appIconBadgeNumber && OpenSpace.current == nil {"
            + " appIconBadgeNumber = badgeNumber UIApplication.shared.applicationIconBadgeNumber = badgeNumber }"
        XCTAssertTrue(badges.contains(Self.bare(guarded)), "the badge is set while the second space is open")
        let sets = try GroupPhotoScreensTests.appCode().values.map { file -> Int in
            let writes = file.replacingOccurrences(of: "applicationIconBadgeNumber==", with: "")
            return writes.components(separatedBy: "applicationIconBadgeNumber=").count - 1
                + file.components(separatedBy: "setBadgeCount(").count - 1
        }
        XCTAssertEqual(sets.reduce(0, +), 1, "the badge is set in another place too")
    }

    // MARK: - Calls

    /// A call of the second space: no ring at Off, the name at No text and Normal, "Incoming call" at No sender name;
    /// CallKit keeps its calls out of Recents.
    func testACallOfTheSecondSpaceShowsWhatItsLevelAllows() {
        XCTAssertNil(SpaceCalls.callerShown(name: "Amina", level: .off))
        XCTAssertEqual(SpaceCalls.callerShown(name: "Amina", level: .noText), "Amina")
        XCTAssertEqual(SpaceCalls.callerShown(name: "Amina", level: .noSender), String(localized: "air_call_incoming"))
        XCTAssertEqual(SpaceCalls.callerShown(name: "Amina", level: .normal), "Amina")
        XCTAssertFalse(ProviderDelegate.providerConfiguration(inRecents: false).includesCallsInRecents)
        XCTAssertTrue(ProviderDelegate.providerConfiguration(inRecents: true).includesCallsInRecents)
        XCTAssertTrue(ProviderDelegate.providerConfiguration.includesCallsInRecents, "the main space's calls as before")
    }

    /// SEC-05 (DESIGN-spaces.md 9.4): the main space rings at every level; at No sender name, and at Off, which never
    /// shows more, CallKit says "Incoming call", and so does the call screen while the app's lock is up; past the lock
    /// it names the caller as usual. The second space keeps its rules: no ring at Off, and at No sender name "Incoming
    /// call" on CallKit and on the call screen, lock or not.
    func testWhereACallKeepsWhoCallsToItself() {
        XCTAssertEqual(SpaceCalls.kept(level: .noSender, secondSpace: false), .overLock)
        XCTAssertEqual(SpaceCalls.kept(level: .off, secondSpace: false), .overLock,
                       "Off shows no more than No sender name")
        XCTAssertEqual(SpaceCalls.kept(level: .noText, secondSpace: false), .nowhere)
        XCTAssertEqual(SpaceCalls.kept(level: .normal, secondSpace: false), .nowhere)
        XCTAssertNil(SpaceCalls.kept(level: .off, secondSpace: true))
        XCTAssertEqual(SpaceCalls.kept(level: .noSender, secondSpace: true), .everywhere)
        XCTAssertEqual(SpaceCalls.kept(level: .noText, secondSpace: true), .nowhere)
        XCTAssertEqual(SpaceCalls.kept(level: .normal, secondSpace: true), .nowhere)

        XCTAssertTrue(CallerKept.nowhere.callKitNames)
        XCTAssertFalse(CallerKept.overLock.callKitNames)
        XCTAssertFalse(CallerKept.everywhere.callKitNames)
        for lockUp in [false, true] {
            XCTAssertTrue(CallerKept.nowhere.screenNames(lockUp: lockUp))
            XCTAssertFalse(CallerKept.everywhere.screenNames(lockUp: lockUp))
        }
        XCTAssertFalse(CallerKept.overLock.screenNames(lockUp: true))
        XCTAssertTrue(CallerKept.overLock.screenNames(lockUp: false), "past the lock as usual")
    }

    /// SEC-05: CallKit is given the caller as the call keeps them; the call screen is given the person and shows
    /// them as the call keeps them now: as it rings, once answered, and again as the app's lock comes or goes.
    func testCallKitAndTheCallScreenShowWhatTheCallKeeps() throws {
        let coordinator = Self.bare(try Self.source("Antidote/CallCoordinator.swift"))
        for line in ["guard let kept = SpaceCalls.kept(level: UserDefaultsManager().notificationLevel,"
                         + " secondSpace: OpenSpace.current != nil) else {",
                     "let nickname = kept.callKitNames ? name : String(localized: \"air_call_incoming\")",
                     "AppDelegate.shared.displayIncomingCall(uuid: callKitUUID, callerKey: callerKey,"
                         + " callerName: nickname,",
                     "let controller = CallIncomingController(theme: theme, callerName: name)",
                     "controller.person = AirCallPerson(name: name, friend: call.caller)",
                     "startActiveCallWithCall(call, controller: controller, kept: kept)",
                     "activeCall!.kept = kept",
                     "showCaller(on: controller, of: activeCall!)",
                     "showCaller(on: activeController!, of: activeCall)",
                     "let named = activeCall.kept.screenNames(lockUp: PinAuthorizationCoordinator.isLockScreenShown)",
                     ": AirCallPerson(name: \"\", friend: nil)",
                     "name: .khandaqLockCoverDidChange, object: nil)"] {
            XCTAssertTrue(coordinator.contains(Self.bare(line)), line)
        }
    }

    /// SEC-05 (I5; DESIGN-spaces.md 9.4): the person the call screen shows for a call that keeps who calls to itself,
    /// made of no name and no contact, has no photo and the tone of no one; a name gives the tone of that name.
    func testTheCallScreenOfACallThatKeepsWhoCallsShowsNoPhotoAndNoOnesTone() {
        let kept = AirCallPerson(name: "", friend: nil)
        XCTAssertNil(kept.photo, "a photo on the call screen of a call that keeps who calls")
        XCTAssertEqual(kept.tile, .person(initials: AirInitials.from(""), tone: AirTone.index(for: "")),
                       "the tone of someone on the call screen of a call that keeps who calls")
        let named = AirCallPerson(name: "Yusuf", friend: nil)
        XCTAssertEqual(named.tile, .person(initials: AirInitials.from("Yusuf"), tone: AirTone.index(for: "Yusuf")))
        XCTAssertNotEqual(AirTone.index(for: "Yusuf"), AirTone.index(for: ""), "the test's two tones are one")
    }

    // MARK: - Push

    /// The extension finds the space by its M: a preview sealed under the second space's M opens only with its items,
    /// by its level, without the names the extension keeps, and marked as the second space's.
    func testTheExtensionFindsTheSpaceByItsM() throws {
        let mainKey = Data(repeating: 0x11, count: 32)
        let secondKey = Data(repeating: 0x22, count: 32)
        let sender = String(repeating: "AB", count: 32)
        let allowed = try XCTUnwrap(PushPreviewCrypto.data(fromHex: sender))
        let sealed = try Self.seal(["v": 1, "k": "text", "b": "the station at 5:45",
                                    "ts": Int(Date().timeIntervalSince1970)], masterKey: secondKey, sender: sender)
        let userInfo: [AnyHashable: Any] = ["khq_pv": sealed, "sender_pubkey": sender]
        let names = PushNamesRecord(contacts: [PushNotifyRecord.key(of: sender): "Amina"], groups: [:])

        let mainOnly = UNMutableNotificationContent()
        XCTAssertFalse(PushPreviewPresenter.apply(to: mainOnly, userInfo: userInfo, masterKey: mainKey,
                                                  allowedSenders: allowed, level: .normal, language: "en",
                                                  names: names, hidesLivingBeings: false, second: nil),
                       "the main space's M opened the second space's preview")

        let content = UNMutableNotificationContent()
        XCTAssertTrue(PushPreviewPresenter.apply(to: content, userInfo: userInfo, masterKey: mainKey,
                                                 allowedSenders: allowed, level: .normal, language: "en", names: names,
                                                 hidesLivingBeings: false,
                                                 second: PushSpaceKeys(masterKey: secondKey, allowedSenders: allowed,
                                                                       level: .normal)))
        XCTAssertEqual(content.categoryIdentifier, PushSpaceKeys.categoryIdentifier)
        XCTAssertEqual(content.userInfo[PushSpaceKeys.tagKey] as? String, PushSpaceKeys.pushTag)
        XCTAssertFalse(content.title.contains("Amina"), "a name the extension keeps for the main space")
        XCTAssertTrue(content.body.contains("station"))

        let noText = UNMutableNotificationContent()
        XCTAssertTrue(PushPreviewPresenter.apply(to: noText, userInfo: userInfo, masterKey: mainKey,
                                                 allowedSenders: allowed, level: .normal, language: "en", names: names,
                                                 hidesLivingBeings: false,
                                                 second: PushSpaceKeys(masterKey: secondKey, allowedSenders: allowed,
                                                                       level: .noText)))
        XCTAssertFalse(noText.body.contains("station"), "the second space's level was not the one used")
    }

    // MARK: - The share inbox

    /// A share sealed for the app's key: nothing of it in the clear in the group; the app opens it, its text and its
    /// file; another key opens nothing; without the app's key the share is written as before.
    func testAShareIsSealedForTheAppAndOpensOnlyWithItsKey() throws {
        let container = folder.appendingPathComponent("group", isDirectory: true)
        let inbox = container.appendingPathComponent("inbox", isDirectory: true)
        try FileManager.default.createDirectory(at: inbox, withIntermediateDirectories: true, attributes: nil)
        let keychain = MemoryKeychain()
        XCTAssertNil(ShareInboxSeal.publicKey(in: container), "a key before the app left one")
        XCTAssertNotNil(ShareInboxSeal.publish(in: container, keychain: keychain))
        XCTAssertNotNil(ShareInboxSeal.publicKey(in: container))

        let words = Data(("Meet at the station " + String(repeating: "x", count: 1 << 21)).utf8)
        try words.write(to: inbox.appendingPathComponent("plan.txt"))
        let payload = ShareInboxPayload(version: 1, createdAt: 1_765_000_000, items: [
            ShareInboxItem(type: .text, text: "a secret text", fileName: nil, relativePath: nil),
            ShareInboxItem(type: .file, text: nil, fileName: "plan.txt", relativePath: "inbox/plan.txt"),
        ])
        XCTAssertTrue(ShareInboxSeal.sealShare(payload, in: container))

        XCTAssertFalse(FileManager.default.fileExists(atPath: container.appendingPathComponent("share_manifest.json").path))
        let manifest = try Data(contentsOf: container.appendingPathComponent(ShareInboxSeal.sealedManifestFileName))
        XCTAssertNil(manifest.range(of: Data("a secret text".utf8)))
        let file = try Data(contentsOf: inbox.appendingPathComponent("plan.txt"))
        XCTAssertNil(file.range(of: Data("station".utf8)), "the file is in the clear in the group")
        XCTAssertTrue(ShareInboxSeal.isSealedFile(inbox.appendingPathComponent("plan.txt")))

        let opened = try XCTUnwrap(ShareInboxSeal.openShare(in: container, keychain: keychain))
        XCTAssertEqual(opened.items.first?.text, "a secret text")
        XCTAssertEqual(opened.createdAt, payload.createdAt)
        let copy = try XCTUnwrap(ShareInboxSeal.plainCopy(of: inbox.appendingPathComponent("plan.txt"), in: container,
                                                          keychain: keychain))
        XCTAssertTrue(copy.path.hasPrefix(FileManager.default.temporaryDirectory.path))
        XCTAssertEqual(try Data(contentsOf: copy), words)

        let other = MemoryKeychain()
        other.data = Curve25519.KeyAgreement.PrivateKey().rawRepresentation
        XCTAssertNil(ShareInboxSeal.openShare(in: container, keychain: other))

        ShareInboxSeal.clear(in: container)
        XCTAssertNil(ShareInboxSeal.openShare(in: container, keychain: keychain))
        XCTAssertFalse(FileManager.default.fileExists(atPath: ShareInboxSeal.plainFolder().path))

        try FileManager.default.removeItem(at: container.appendingPathComponent(ShareInboxSeal.publicKeyFileName))
        XCTAssertFalse(ShareInboxSeal.sealShare(payload, in: container), "sealed without the app's key")
    }

    // MARK: - Helpers

    /// A file of the repository's iOS app, from the folder of the tests.
    fileprivate static func source(_ path: String) throws -> String {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent(path)
        return try String(contentsOf: url, encoding: .utf8)
    }

    /// `text` without its spaces and line ends.
    private static func bare(_ text: String) -> String {
        return text.filter { !$0.isWhitespace }
    }

    /// A declaration of a file of the app, from the line that holds `first` to its closing brace at the same indent,
    /// without comments and white space, as GroupPhotoScreensTests.appCode gives the app's files.
    private static func declaration(_ first: String, in path: String) throws -> String {
        let lines = try source(path).components(separatedBy: "\n")
        let start = try XCTUnwrap(lines.firstIndex { $0.contains(first) }, "no \(first) in \(path)")
        let indent = String(lines[start].prefix { $0 == " " })
        let end = try XCTUnwrap(lines[start...].firstIndex { $0 == indent + "}" }, "no end of \(first) in \(path)")
        return GroupPhotoScreensTests.bare(lines[start...end].joined(separator: "\n"))
    }

    /// A preview as a contact's client seals it for this device (PushPreviewTests' seal, with another M).
    fileprivate static func seal(_ fields: [String: Any], masterKey: Data, sender: String) throws -> String {
        let key = try XCTUnwrap(PushPreviewCrypto.contactKey(masterKey: masterKey, publicKeyHex: sender))
        let plaintext = try JSONSerialization.data(withJSONObject: fields, options: [.sortedKeys])
        let box = try ChaChaPoly.seal(plaintext, using: key, authenticating: PushPreviewCrypto.associatedData)
        var out = Data([PushPreviewCrypto.sealVersion])
        out.append(box.combined)
        return out.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
}

/**
 KHANDAQ (SEC-05, 30.12.2026; docs/WAKE.md 2.1 P9): what a push that comes while the app is active shows with the second
 space open, through SpaceWake.front on the vectors "placing" of that space's process (it knows both levels, and only
 its own M opens a preview there), as Android's SpaceWakeTest runs them: the main space's generic notification for a
 wake placed as the main space's, nothing for any other, as a running core is only woken; and that willPresent asks it.
 Its folders and keys are the test's own, and so are the notification center (the simulator delivers nothing to an app
 the test gave no permission) and the player whose calls and burst limit the sound goes by. The main space's push and
 the open space's M and senders are those of the app's copy of OCTPushPreview, which its code reads, put back after.
 */
final class SpaceWakeTests: XCTestCase {
    private static let sender = String(repeating: "AB", count: 32)
    /// The key of the level in a space's settings (UserDefaultsManager.notificationLevel).
    private static let levelKey = "user-info/notification-level"

    private var folder: URL!
    private var center: SpaceNotifyTests.CenterOfTheTest!
    private var sounds: AlertAudioPlayer!
    private var preview: OCTPushPreview.Type!
    private var spacesBefore = LockSession.spacesOn
    private var pushOffBefore = false
    private var registeredBefore = true
    private var secondBefore = false

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("space-wake-\(UUID().uuidString)",
                                                                                isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        center = SpaceNotifyTests.CenterOfTheTest()
        sounds = AlertAudioPlayer()
        preview = try NotifyLevelTests.appClass("OCTPushPreview", as: OCTPushPreview.Type.self)
        pushOffBefore = preview.ownPushOff
        registeredBefore = preview.ownPushRegistered
        secondBefore = preview.secondPushRegistered
        spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
    }

    override func tearDown() {
        OpenSpace.current?.close()
        if let preview = preview {
            preview.ownPushOff = pushOffBefore
            preview.ownPushRegistered = registeredBefore
            preview.secondPushRegistered = secondBefore
        }
        LockSession.spacesOn = spacesBefore
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    // MARK: - The vectors

    /// (a) A wake no key of this process opens, without a preview and with one sealed under another M: what the levels
    /// of both spaces place, the main space's generic notification, or nothing of the push.
    func testAWakeNoKeyOpensPostsWhatTheLevelsOfBothSpacesPlace() throws {
        let space = try openTheSecondSpace()
        let other = try SpaceNotifyTests.seal(Self.fields(), masterKey: Data(repeating: 0x11, count: 32),
                                              sender: Self.sender)
        let vectors = try WakeVectorsTests.placing().filter { !($0["second"] is NSNull) && $0["opensUnder"] is NSNull }
        XCTAssertEqual(vectors.count, 16)
        for vector in vectors {
            let says = "\(vector)"
            try levels(of: vector, in: space)
            for userInfo in [push(sealed: nil), push(sealed: other)] {
                center.posted = []
                XCTAssertEqual(front(userInfo), [], says)
                switch vector["shows"] as? String {
                    case "generic-main"?:
                        XCTAssertEqual(center.posted.map { $0.identifier }, [SpaceWake.mainIdentifier], says)
                    case "generic-second"?, "nothing"?:
                        XCTAssertEqual(center.posted.count, 0, says)
                    default:
                        XCTFail("no such place in \(says)")
                }
            }
        }
    }

    /// (b) A wake its own M opens, from a sender it allows: nothing of the push shows and nothing is posted, at every
    /// level of both spaces: its message comes over Tox, and at its Off nothing shows.
    func testAWakeItsOwnMOpensShowsNothingOfThePush() throws {
        let space = try openTheSecondSpace()
        let key = try XCTUnwrap(preview.masterKey(), "no M of the second space")
        XCTAssertNotEqual(key, PushPreviewStore.masterKey(), "the second space's M is the main space's")
        let sealed = try SpaceNotifyTests.seal(Self.fields(), masterKey: key, sender: Self.sender)
        XCTAssertNotNil(PushPreviewPresenter.open(sealed, sender: Self.sender, masterKey: key,
                                                  allowedSenders: PushPreviewCrypto.data(fromHex: Self.sender),
                                                  now: Date()), "the preview does not open under the second space's M")
        let vectors = try WakeVectorsTests.placing().filter {
            !($0["second"] is NSNull) && $0["opensUnder"] as? String == "second"
        }
        XCTAssertEqual(vectors.count, 16)
        for vector in vectors {
            try levels(of: vector, in: space)
            center.posted = []
            XCTAssertEqual(front(push(sealed: sealed)), [], "\(vector)")
            XCTAssertEqual(center.posted.count, 0, "\(vector)")
        }
    }

    // MARK: - The main space's generic notification

    /// (c) The main space's generic notification: "Khandaq", "New message", no tag, no category, no badge, under its
    /// one identifier; shown in front by its mark; left when the second space closes, and opened in the main space
    /// only. Its sound: the notification of the main space's set, none during a call, while Busy is quiet or within
    /// the burst limit.
    func testTheMainSpacesGenericNotification() throws {
        let space = try openTheSecondSpace()
        preview.ownPushOff = false
        space.settings.set(NotifyLevel.off.rawValue, forKey: Self.levelKey)
        XCTAssertEqual(front(push(sealed: nil)), [])
        let request = try XCTUnwrap(center.posted.first, "no notification of the main space")
        XCTAssertEqual(center.posted.count, 1)
        XCTAssertEqual(request.identifier, SpaceWake.mainIdentifier)
        XCTAssertNil(request.trigger)
        let content = request.content
        XCTAssertEqual(content.title, "Khandaq")
        XCTAssertEqual(content.body, String(localized: "push_preview_new_message"))
        XCTAssertNil(content.userInfo[SpaceNotifications.tagKey], "the second space's tag")
        XCTAssertEqual(content.categoryIdentifier, "", "the second space's category")
        XCTAssertNil(content.badge, "a badge")
        XCTAssertEqual(front(content.userInfo), [.banner, .list, .sound], "hidden in front")
        XCTAssertEqual(center.posted.count, 1, "the notification shown posted another")
        XCTAssertFalse(SpaceNotifications.belongsToLive(content.userInfo, open: space), "it opens in the second space")
        XCTAssertTrue(SpaceNotifications.belongsToLive(content.userInfo, open: nil),
                      "it does not open in the main space")
        center.delivered = [(request.identifier, content.userInfo)]
        SpaceNotifications.removeDelivered(center: center)
        XCTAssertEqual(center.removed, [], "the second space's close takes it away")
        XCTAssertEqual(front(push(sealed: nil)), [])
        XCTAssertEqual(center.posted.map { $0.identifier }, [SpaceWake.mainIdentifier, SpaceWake.mainIdentifier],
                       "the next wake is posted under another identifier")

        let record = PushNotifyRecord(soundSet: SoundSet.paper.rawValue, chats: [:])
        let now = Date()
        let rings = SpaceWake.mainSound(record: record, inCall: false, busyQuiet: false, lastChatSoundAt: nil, now: now)
        XCTAssertEqual(rings.sound, .notification)
        XCTAssertEqual(rings.fileName, KhandaqSound.notification.fileName(in: .paper))
        XCTAssertNil(SpaceWake.mainSound(record: record, inCall: true, busyQuiet: false, lastChatSoundAt: nil,
                                         now: now).sound, "a sound in a call")
        XCTAssertNil(SpaceWake.mainSound(record: record, inCall: false, busyQuiet: true, lastChatSoundAt: nil,
                                         now: now).sound, "a sound while Busy is quiet")
        XCTAssertNil(SpaceWake.mainSound(record: record, inCall: false, busyQuiet: false,
                                         lastChatSoundAt: now.addingTimeInterval(-1), now: now).sound,
                     "a sound within the burst limit")
        XCTAssertEqual(SpaceWake.mainSound(record: record, inCall: false, busyQuiet: false,
                                           lastChatSoundAt: now.addingTimeInterval(-2), now: now).sound, .notification)
        XCTAssertEqual(SpaceWake.mainSound(record: nil, inCall: false, busyQuiet: false, lastChatSoundAt: nil,
                                           now: now).soundSet, .drops)
    }

    // MARK: - As before

    /// (d) The switch on and no second space open: nothing of a push shows in front and nothing is posted, as before,
    /// with the main space's push on and off.
    func testWithNoSecondSpaceOpenNothingChanges() throws {
        XCTAssertNil(OpenSpace.current)
        let sealed = try SpaceNotifyTests.seal(Self.fields(), masterKey: Data(repeating: 0x11, count: 32),
                                               sender: Self.sender)
        let notifications: [[AnyHashable: Any]] = [push(sealed: nil), push(sealed: sealed), ["chat": "c1"]]
        for pushOff in [false, true] {
            preview.ownPushOff = pushOff
            for userInfo in notifications {
                XCTAssertEqual(front(userInfo), [], "\(userInfo)")
            }
        }
        XCTAssertEqual(center.posted.count, 0)
    }

    /// (e) The app's own notification in the second space, and with the switch off a push, a space left open: nothing
    /// of it shows in front and nothing is posted, as before.
    func testTheSwitchOffAndTheAppsOwnNotificationsChangeNothing() throws {
        let space = try openTheSecondSpace()
        preview.ownPushOff = false
        space.settings.set(NotifyLevel.off.rawValue, forKey: Self.levelKey)
        XCTAssertEqual(front([SpaceNotifications.tagKey: space.tag, "chat": "c2"]), [])
        LockSession.spacesOn = false
        XCTAssertEqual(front(push(sealed: nil)), [])
        XCTAssertEqual(center.posted.count, 0)
    }

    // MARK: - willPresent

    /// (f) willPresent hands the userInfo of a notification that comes while the app is active to SpaceWake.front and
    /// shows what it returns, and shows one as before otherwise. Read from the source: a test cannot make a
    /// UNNotification.
    func testWillPresentAsksSpaceWakeWhileTheAppIsActive() throws {
        let app = GroupPhotoScreensTests.bare(try SpaceNotifyTests.source("Antidote/AppDelegate.swift"))
        let start = try XCTUnwrap(app.range(of: "willPresentnotification:UNNotification,"), "no willPresent")
        let rest = app[start.upperBound...]
        let body = String(rest[..<(rest.range(of: "func")?.lowerBound ?? rest.endIndex)])
        for line in ["letuserInfo=notification.request.content.userInfo",
                     "ifUIApplication.shared.applicationState==.active{completionHandler(SpaceWake.front(userInfo))}",
                     "}elseif#available(iOS14.0,*){completionHandler([.banner,.sound,.badge])}"] {
            XCTAssertTrue(body.contains(line), line)
        }
    }

    // MARK: - Helpers

    /// SpaceWake.front with the test's center and player.
    private func front(_ userInfo: [AnyHashable: Any]) -> UNNotificationPresentationOptions {
        return SpaceWake.front(userInfo, center: center, sounds: sounds)
    }

    /// The second space opened, the test's sender on its list.
    private func openTheSecondSpace() throws -> OpenSpace {
        let folders = SpaceFolders(support: folder.appendingPathComponent("support"),
                                   temporary: folder.appendingPathComponent("tmp"))
        let space = try XCTUnwrap(OpenSpace.open(id: Data(repeating: 4, count: 16), sk: Data(repeating: 9, count: 32),
                                                 folders: folders))
        XCTAssertTrue(preview.allowSenderPublicKey(Self.sender), "the sender is not on the second space's list")
        return space
    }

    /// The main space's level, by its push, and the open second space's, as a vector names them.
    private func levels(of vector: [String: Any], in space: OpenSpace) throws {
        let main = try XCTUnwrap(try WakeVectorsTests.level(vector["main"]), "\(vector)")
        let second = try XCTUnwrap(try WakeVectorsTests.level(vector["second"]), "\(vector)")
        preview.ownPushOff = main == .off
        space.settings.set(second.rawValue, forKey: Self.levelKey)
        XCTAssertEqual(UserDefaultsManager().notificationLevel, second, "the second space's level")
    }

    /// A push as the relay sends it, once the extension has it: its aps, its sender, and its sealed preview if any.
    private func push(sealed: String?) -> [AnyHashable: Any] {
        let aps: [String: Any] = ["alert": ["title": "Khandaq", "body": "New message"], "sound": "default",
                                  "mutable-content": 1, "content-available": 1]
        var userInfo: [AnyHashable: Any] = ["aps": aps, "sender_pubkey": Self.sender]
        if let sealed = sealed {
            userInfo["khq_pv"] = sealed
        }
        return userInfo
    }

    /// The fields of a text's preview, sent now.
    private static func fields() -> [String: Any] {
        return ["v": 1, "k": "text", "b": "the station at 5:45", "ts": Int(Date().timeIntervalSince1970)]
    }
}
