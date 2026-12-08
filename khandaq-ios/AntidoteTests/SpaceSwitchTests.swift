// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18, I9; docs/DESIGN-spaces.md 3.3, 5.4, 7.2, 13.3, F11): the second space made, changed, deleted and
 replaced in the vault and its folder, and the switch to it at the lock. Every vault, folder and lock is one of the
 test's own, with a software binding; the device keys the test could touch are put back as they were.
 */
final class SpaceSwitchTests: XCTestCase {
    private final class MemoryCopy: LockCopyStore {
        var data: Data?
        func read() -> Data? { return data }
        func write(_ data: Data) { self.data = data }
        func delete() { data = nil }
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

    /// What the lock asks of the session that holds it.
    private final class Spy: PinAuthorizationCoordinatorDelegate {
        var opened: (slot: LockVault.Slot, secret: Data)?
        var closed = 0
        var onOpen: (() -> Void)?

        func pinAuthorizationCoordinatorDidLogout(_ coordinator: PinAuthorizationCoordinator) {
        }

        func pinAuthorizationCoordinatorEraseEverything(_ coordinator: PinAuthorizationCoordinator) {
        }

        func pinAuthorizationCoordinator(_ coordinator: PinAuthorizationCoordinator, openSecond slot: LockVault.Slot,
                                         secret: Data) {
            opened = (slot, secret)
            onOpen?()
        }

        func pinAuthorizationCoordinatorCloseSecond(_ coordinator: PinAuthorizationCoordinator) {
            closed += 1
        }
    }

    private let mainPin = "246813"
    private let secondPin = "135792"
    private var folder: URL!
    private var folders: SpaceFolders!
    private var binding: TestBinding!
    private var clock: TestClock!
    private var copy: MemoryCopy!
    private var spacesBefore = LockSession.spacesOn
    private var targetBefore: Any?
    private var lastBefore: Any?

    override func setUpWithError() throws {
        try super.setUpWithError()
        folder = FileManager.default.temporaryDirectory.appendingPathComponent("space-switch-\(UUID().uuidString)",
                                                                                isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        folders = SpaceFolders(support: folder.appendingPathComponent("support", isDirectory: true),
                               temporary: folder.appendingPathComponent("tmp", isDirectory: true))
        binding = TestBinding()
        clock = TestClock()
        copy = MemoryCopy()
        spacesBefore = LockSession.spacesOn
        LockSession.spacesOn = true
        targetBefore = UserDefaults.standard.object(forKey: SpaceBiometrics.targetKey)
        lastBefore = UserDefaults.standard.object(forKey: "user-info/last-active-profile")
    }

    override func tearDown() {
        OpenSpace.current?.close()
        LockSession.spacesOn = spacesBefore
        restore(SpaceBiometrics.targetKey, targetBefore)
        restore("user-info/last-active-profile", lastBefore)
        try? FileManager.default.removeItem(at: folder)
        super.tearDown()
    }

    private func session() -> LockSession {
        let state = LockStateStore(recordURL: folder.appendingPathComponent("support/lock/state"), copy: copy,
                                   signer: LockTriesTests.signer(4), eraseOn: false)
        return LockSession(vaultURL: folder.appendingPathComponent("support/lock/vault.bin"), state: state,
                           primitives: SodiumLockPrimitives(), binding: binding, clock: clock,
                           oldPin: LockNoOldPin(), vaultOn: true, passes: 1, memoryKiB: 64)
    }

    private func vaultBytes() throws -> Data {
        return try Data(contentsOf: folder.appendingPathComponent("support/lock/vault.bin"))
    }

    private func slotBytes(_ vault: Data, kind: UInt8, index: Int) -> Data {
        let at = LockVault.slotOffset(kind, index: index)
        return Data(vault[at..<(at + LockVault.slotSize)])
    }

    // MARK: - The vault

    /// The second space's PIN opens its own slot (kind second, level 2, its id and its SK), the main PIN the main slot,
    /// and each recovery key its own space.
    func testASecondSpaceHasItsOwnSlotsAndTheMainSpaceKeepsItsOwn() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make(mainPin, format: LockVault.formatSix))
        let mainKey = try XCTUnwrap(lock.newRecoveryKey(main))
        let made = try XCTUnwrap(lock.makeSecond(secondPin))
        XCTAssertEqual(made.slot.index, 1)
        XCTAssertEqual(made.slot.kind, LockVault.kindSecond)
        XCTAssertEqual(made.slot.level, 2, "the second space is always level 2")
        XCTAssertEqual(made.slot.spaceId.count, 16)
        XCTAssertNotEqual(made.slot.spaceId, Data(count: 16))
        XCTAssertNotEqual(made.slot.sk, main.sk)

        let second = try XCTUnwrap(lock.attempt(secondPin).opened)
        XCTAssertEqual(second.index, 1)
        XCTAssertEqual(second.spaceId, made.slot.spaceId)
        XCTAssertEqual(second.sk, made.slot.sk)
        let again = try XCTUnwrap(lock.attempt(mainPin).opened)
        XCTAssertEqual(again.index, 0)
        XCTAssertEqual(again.sk, main.sk)
        XCTAssertEqual(lock.recover(LockVault.recoveryText(made.recoveryKey))?.index, 1)
        XCTAssertEqual(lock.recover(LockVault.recoveryText(mainKey))?.index, 0)
    }

    /// A weak PIN and the main space's PIN are refused for the second space, with the same words (7.2).
    func testThePinOfTheSecondSpaceIsRefusedWhenWeakOrTheMainOne() throws {
        let lock = session()
        _ = try XCTUnwrap(lock.make(mainPin, format: LockVault.formatSix))
        XCTAssertEqual(lock.secondRefusal("123456"), "weak")
        XCTAssertEqual(lock.secondRefusal("12345"), "weak")
        XCTAssertEqual(lock.secondRefusal(mainPin), "opens_other")
        XCTAssertNil(lock.secondRefusal(secondPin))
        XCTAssertNil(lock.makeSecond(mainPin))
        XCTAssertNil(lock.makeSecond("111111"))
        XCTAssertEqual(lock.attempt(mainPin).opened?.index, 0, "a refused second PIN took the main one")
    }

    /// Each space changes its own PIN and recovery key and keeps the other's; the main space's level too.
    func testEachSpaceChangesItsOwnPinAndKeyAndKeepsTheOthers() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make(mainPin, format: LockVault.formatSix))
        let mainKey = try XCTUnwrap(lock.newRecoveryKey(main))
        let made = try XCTUnwrap(lock.makeSecond(secondPin))

        XCTAssertTrue(lock.changePin(main, to: "975318"))
        XCTAssertEqual(lock.attempt(secondPin).opened?.sk, made.slot.sk, "the main's change lost the second space")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(made.recoveryKey))?.index, 1)
        let changed = try XCTUnwrap(lock.attempt("975318").opened)
        XCTAssertTrue(lock.setLevel(changed, typed: "975318", level: 2))
        XCTAssertEqual(lock.attempt(secondPin).opened?.index, 1, "the main's level lost the second space")
        let mainKeyAfter = try XCTUnwrap(lock.newRecoveryKey(changed))
        XCTAssertEqual(lock.recover(LockVault.recoveryText(made.recoveryKey))?.index, 1,
                       "the main's new key lost the second's")

        XCTAssertEqual(lock.changeRefusal("975318", slotIndex: 1), "opens_other")
        XCTAssertTrue(lock.changePin(made.slot, to: "864209"))
        XCTAssertNil(lock.attempt(secondPin).opened, "the second space's PIN before still opens")
        XCTAssertEqual(lock.attempt("864209").opened?.sk, made.slot.sk)
        XCTAssertEqual(lock.attempt("975318").opened?.index, 0, "the second's change lost the main space")
        let newKey = try XCTUnwrap(lock.newRecoveryKey(made.slot))
        XCTAssertNil(lock.recover(LockVault.recoveryText(made.recoveryKey)), "the second's key before still opens")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(newKey))?.index, 1)
        XCTAssertNil(lock.recover(LockVault.recoveryText(mainKey)), "the main's key before was replaced")
        XCTAssertEqual(lock.recover(LockVault.recoveryText(mainKeyAfter))?.index, 0,
                       "the second's changes lost the main's recovery key")
    }

    /// The main space's rewrites keep the other space's slots byte for byte with spaces on, whatever they hold; with
    /// spaces off they draw them anew, as before.
    func testTheMainSpaceKeepsTheOtherSlotsWithSpacesAndDrawsThemWithout() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make(mainPin, format: LockVault.formatSix))
        let before = try vaultBytes()
        XCTAssertTrue(lock.changePin(main, to: "975318"))
        let kept = try vaultBytes()
        XCTAssertEqual(slotBytes(kept, kind: LockVault.unlock, index: 1), slotBytes(before, kind: LockVault.unlock, index: 1))
        XCTAssertEqual(slotBytes(kept, kind: LockVault.recovery, index: 1),
                       slotBytes(before, kind: LockVault.recovery, index: 1))
        XCTAssertNotEqual(slotBytes(kept, kind: LockVault.unlock, index: 0), slotBytes(before, kind: LockVault.unlock, index: 0))

        LockSession.spacesOn = false
        let changed = try XCTUnwrap(lock.attempt("975318").opened)
        XCTAssertTrue(lock.changePin(changed, to: "864209"))
        let drawn = try vaultBytes()
        XCTAssertNotEqual(slotBytes(drawn, kind: LockVault.unlock, index: 1), slotBytes(kept, kind: LockVault.unlock, index: 1))
        XCTAssertNil(lock.makeSecond(secondPin), "no second space with the switch off")
    }

    /// Delete this space: its slots open nothing; the main space's PIN and key still do. Replacing it: the space before
    /// opens nothing, the new one does.
    func testDeletingOrReplacingTheSecondSpaceLeavesTheMainSpace() throws {
        let lock = session()
        let main = try XCTUnwrap(lock.make(mainPin, format: LockVault.formatSix))
        let mainKey = try XCTUnwrap(lock.newRecoveryKey(main))
        let first = try XCTUnwrap(lock.makeSecond(secondPin))
        let second = try XCTUnwrap(lock.makeSecond("753951"))
        XCTAssertNil(lock.attempt(secondPin).opened, "the space replaced still opens")
        XCTAssertNil(lock.recover(LockVault.recoveryText(first.recoveryKey)))
        XCTAssertEqual(lock.attempt("753951").opened?.spaceId, second.slot.spaceId)

        XCTAssertTrue(lock.removeSecond())
        XCTAssertNil(lock.attempt("753951").opened)
        XCTAssertNil(lock.recover(LockVault.recoveryText(second.recoveryKey)))
        XCTAssertEqual(lock.attempt(mainPin).opened?.sk, main.sk)
        XCTAssertEqual(lock.recover(LockVault.recoveryText(mainKey))?.index, 0)
    }

    // MARK: - Making it

    /// Create: its slots, its own folder (the folders before gone, F11), its key.bin under its SK and its settings at
    /// Off; biometrics that opened the space before open nothing; a refused PIN makes nothing.
    func testCreationMakesItsFolderKeyAndSettingsAndErasesTheSpaceBefore() throws {
        let lock = session()
        _ = try XCTUnwrap(lock.make(mainPin, format: LockVault.formatSix))
        let old = try XCTUnwrap(folders.make(Data(repeating: 7, count: 16)))
        try Data("chats of the space before".utf8).write(to: old.appendingPathComponent("save.tox"))
        SpaceBiometrics.targetIsSecond = true

        XCTAssertNil(SpaceCreation.make(mainPin, session: lock, folders: folders), "the main PIN made a space")
        XCTAssertTrue(FileManager.default.fileExists(atPath: old.path), "a refused PIN erased something")

        let key = try XCTUnwrap(SpaceCreation.make(secondPin, session: lock, folders: folders))
        let slot = try XCTUnwrap(lock.attempt(secondPin).opened)
        XCTAssertEqual(lock.recover(LockVault.recoveryText(key))?.spaceId, slot.spaceId)
        XCTAssertFalse(FileManager.default.fileExists(atPath: old.path), "the space before is still there")
        XCTAssertEqual(folders.ids(), [slot.spaceId])
        XCTAssertFalse(SpaceBiometrics.targetIsSecond)

        let keyBin = try Data(contentsOf: folders.folder(slot.spaceId).appendingPathComponent("key.bin"))
        XCTAssertEqual(keyBin.prefix(8), Data("KHQSKEY1".utf8))
        let secret = try XCTUnwrap(lock.secondSecret(slot, folders: folders))
        XCTAssertEqual(secret.count, 64)
        XCTAssertTrue(String(data: secret, encoding: .utf8)?.allSatisfy { $0.isHexDigit } == true)
        XCTAssertNil(keyBin.range(of: secret), "the secret is in key.bin in the clear")
        let main = try XCTUnwrap(lock.attempt(mainPin).opened)
        XCTAssertNil(lock.secondSecret(main, folders: folders), "the main slot opens the second's key.bin")

        let settings = try XCTUnwrap(SpaceSettingsStore(folder: folders.folder(slot.spaceId), spaceId: slot.spaceId,
                                                        key: SpaceKeys.settings(slot.sk)))
        XCTAssertEqual(settings.object(forKey: SpaceCreation.notificationLevelKey) as? Int, NotifyLevel.off.rawValue)
    }

    // MARK: - Inside it

    /// The second space never names the main space's profile and never changes which it is.
    func testTheSecondSpaceNeverNamesOrChangesTheMainProfile() throws {
        let before = UserDefaults.standard.string(forKey: "user-info/last-active-profile")
        _ = try XCTUnwrap(OpenSpace.open(id: Data(repeating: 3, count: 16), sk: Data(repeating: 9, count: 32),
                                         folders: folders))
        XCTAssertNil(UserDefaultsManager().lastActiveProfile)
        UserDefaultsManager().lastActiveProfile = "second-space-name"
        XCTAssertEqual(UserDefaults.standard.string(forKey: "user-info/last-active-profile"), before)
        OpenSpace.current?.close()
        XCTAssertEqual(UserDefaultsManager().lastActiveProfile, before)
    }

    // MARK: - The lock

    /// The second space's PIN at the main space's lock: the switch is asked for with its slot and its secret, and the
    /// cover stays over the app; the main PIN opens the lock as before.
    func testTheSecondPinAtTheLockAsksForTheSwitchUnderTheCover() throws {
        let lock = session()
        _ = try XCTUnwrap(lock.make(mainPin, format: LockVault.formatSix))
        _ = try XCTUnwrap(SpaceCreation.make(secondPin, session: lock, folders: folders))
        let coordinator = try makeCoordinator()
        let spy = Spy()
        coordinator.delegate = spy
        defer {
            coordinator.window.isHidden = true
            coordinator.window.rootViewController = nil
        }
        coordinator.lockNow()
        let controller = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        let switched = expectation(description: "the switch")
        spy.onOpen = { switched.fulfill() }
        coordinator.enterPinController(controller, entered: secondPin)
        wait(for: [switched], timeout: 10)
        XCTAssertEqual(spy.opened?.slot.index, 1)
        XCTAssertEqual(spy.opened?.secret, lock.secondSecret(try XCTUnwrap(spy.opened?.slot), folders: folders))
        XCTAssertFalse(coordinator.window.isHidden, "the lock let the main space show")
        XCTAssertFalse(coordinator.window.rootViewController is EnterPinController)

        coordinator.lockNow()
        let again = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        coordinator.enterPinController(again, entered: mainPin)
        let opened = expectation(description: "the main space")
        DispatchQueue.main.asyncAfter(deadline: .now() + 3) { opened.fulfill() }
        wait(for: [opened], timeout: 10)
        XCTAssertTrue(coordinator.window.isHidden, "the main PIN did not open the lock")
        XCTAssertEqual(spy.closed, 0)
    }

    /// The cover of a switch goes with the space that asked for it: that space torn down, its lock leaves no window on
    /// screen (the pass by hand found every screen after a switch covered by "Loading", one more window per switch).
    func testTheCoverOfASwitchGoesWithItsSpace() throws {
        let lock = session()
        _ = try XCTUnwrap(lock.make(mainPin, format: LockVault.formatSix))
        _ = try XCTUnwrap(SpaceCreation.make(secondPin, session: lock, folders: folders))
        let coordinator = try makeCoordinator()
        let spy = Spy()
        coordinator.delegate = spy
        defer {
            coordinator.window.isHidden = true
            coordinator.window.rootViewController = nil
        }
        coordinator.lockNow()
        let controller = try XCTUnwrap(coordinator.window.rootViewController as? EnterPinController)
        let switched = expectation(description: "the switch")
        spy.onOpen = { switched.fulfill() }
        coordinator.enterPinController(controller, entered: secondPin)
        wait(for: [switched], timeout: 10)
        XCTAssertFalse(coordinator.window.isHidden, "no cover during the switch")

        coordinator.leave()
        XCTAssertTrue(coordinator.window.isHidden, "the cover stayed over the next space")
        XCTAssertNil(coordinator.window.rootViewController)
    }

    /// In the second space a lock closes it: Lock by hand asks for it at once, and nothing of the PIN screen shows.
    func testTheSecondSpacesLockClosesIt() throws {
        let lock = session()
        _ = try XCTUnwrap(lock.make(mainPin, format: LockVault.formatSix))
        _ = try XCTUnwrap(OpenSpace.open(id: Data(repeating: 4, count: 16), sk: Data(repeating: 5, count: 32),
                                         folders: folders))
        let coordinator = try makeCoordinator()
        let spy = Spy()
        coordinator.delegate = spy
        defer {
            coordinator.window.isHidden = true
            coordinator.window.rootViewController = nil
        }
        coordinator.lockNow()
        XCTAssertEqual(spy.closed, 1)
        XCTAssertFalse(coordinator.window.rootViewController is EnterPinController, "a lock screen over the second space")
        XCTAssertFalse(coordinator.window.isHidden, "the cover went")
    }

    // MARK: - What only the main space offers

    /// The second space offers no Profile transfer in Settings, and on You no password, Log out or Delete profile, in
    /// the page or its menu, and takes no Tox save opened in the app as a profile; the main space keeps them all. Delete
    /// this space, on its Lock page, is the one way it goes.
    func testTheSecondSpaceOffersNoTransferPasswordLogOutOrDeleteProfile() throws {
        let all = ["settings.transfer", "air.you.security", "air.you.logout", "air.you.delete", "air.you.more.logout"]
        XCTAssertEqual(profileActions(), all, "the main space")
        XCTAssertTrue(ActiveSessionCoordinator.offersImport(isToxFile: true))

        _ = try XCTUnwrap(OpenSpace.open(id: Data(repeating: 4, count: 16), sk: Data(repeating: 5, count: 32),
                                         folders: folders))
        XCTAssertFalse(OpenSpace.offersProfileActions)
        XCTAssertEqual(profileActions(), [], "the second space")
        XCTAssertFalse(ActiveSessionCoordinator.offersImport(isToxFile: true), "a profile imported in the second space")
        XCTAssertFalse(ActiveSessionCoordinator.offersImport(isToxFile: false))
    }

    /// Which of the profile's own actions Settings and You show now, in that order.
    private func profileActions() -> [String] {
        let settings = SettingsMainController(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: nil)
        settings.loadViewIfNeeded()
        let user = OCTSubmanagerUserMock()
        user.userAddress = OCTManagerMock.demoOwnAddress
        user.nospam = OCTManagerMock.demoOwnAntispam
        let you = ProfileMainController(theme: ThemeAppearance.resolvedTheme(), submanagerUser: user)
        you.networkState = { .direct }
        you.copyText = { _ in }
        you.loadViewIfNeeded()
        let shown = Set((allViews(settings.view) + allViews(you.view)).compactMap { $0.accessibilityIdentifier }
                        + you.moreItems.map { $0.identifier })
        return ["settings.transfer", "air.you.security", "air.you.logout", "air.you.delete", "air.you.more.logout"]
            .filter { shown.contains($0) }
    }

    private func allViews(_ view: UIView) -> [UIView] {
        return view.subviews.flatMap { [$0] + allViews($0) }
    }

    // MARK: - Helpers

    private func makeCoordinator() throws -> PinAuthorizationCoordinator {
        let realmManagerClass: AnyClass = try XCTUnwrap(NSClassFromString("OCTRealmManager"))
        let realmManager = try XCTUnwrap(unsafeBitCast(realmManagerClass, to: OCTRealmManager.Type.self)
            .init(databaseFileURL: folder.appendingPathComponent("profile-\(UUID().uuidString).realm"),
                  encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        objectsHeld.append(objects)
        let coordinator = PinAuthorizationCoordinator(submanagerObjects: objects, lockOnStartup: false)
        coordinator.makeSession = { [unowned self] _ in self.session() }
        coordinator.biometricsUsable = { false }
        coordinator.spaceFolders = folders
        return coordinator
    }

    private var objectsHeld: [AnyObject] = []

    private func restore(_ key: String, _ value: Any?) {
        if let value = value {
            UserDefaults.standard.set(value, forKey: key)
        } else {
            UserDefaults.standard.removeObject(forKey: key)
        }
    }
}
