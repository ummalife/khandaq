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

    // MARK: - Push

    /// The extension finds the space by its M: a preview sealed under the second space's M opens only with its items,
    /// by its level, without the names the extension keeps, and marked as the second space's.
    func testTheExtensionFindsTheSpaceByItsM() throws {
        let mainKey = Data(repeating: 0x11, count: 32)
        let secondKey = Data(repeating: 0x22, count: 32)
        let sender = String(repeating: "AB", count: 32)
        let allowed = try XCTUnwrap(PushPreviewCrypto.data(fromHex: sender))
        let sealed = try seal(["v": 1, "k": "text", "b": "the station at 5:45", "ts": Int(Date().timeIntervalSince1970)],
                              masterKey: secondKey, sender: sender)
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
    private static func source(_ path: String) throws -> String {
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

    /// A preview as a contact's client seals it for this device (PushPreviewTests' seal, with another M).
    private func seal(_ fields: [String: Any], masterKey: Data, sender: String) throws -> String {
        let key = try XCTUnwrap(PushPreviewCrypto.contactKey(masterKey: masterKey, publicKeyHex: sender))
        let plaintext = try JSONSerialization.data(withJSONObject: fields, options: [.sortedKeys])
        let box = try ChaChaPoly.seal(plaintext, using: key, authenticating: PushPreviewCrypto.associatedData)
        var out = Data([PushPreviewCrypto.sealVersion])
        out.append(box.combined)
        return out.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }
}
