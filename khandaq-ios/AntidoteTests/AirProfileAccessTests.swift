// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 Sign-in, first launch and moving a profile in (redesign stage 4, E19 and E20): the folder a new profile
 gets, why a profile did not open, what a profile file holds before it is moved in, the rule for a new
 password, and the key of a profile made without a password. The keychain is touched only through items
 these tests make and remove themselves; the stored password of the profile in use is never written.
 */
class AirProfileAccessTests: XCTestCase {
    private let password = "пароль1234"
    private var folders = [URL]()

    override func tearDown() {
        for folder in folders {
            ProfileDeviceKey.remove(profilePath: folder.path)
            try? FileManager.default.removeItem(at: folder)
        }
        folders = []
        super.tearDown()
    }

    // MARK: The folder of a new profile

    func testAFolderNameKeepsThePersonsNameWhenItIsSafe() {
        XCTAssertEqual(ProfileFolderName.make(from: "Самир Валиев", existing: [], fallback: "Profile"), "Самир Валиев")
        XCTAssertEqual(ProfileFolderName.make(from: "سمير", existing: [], fallback: "Profile"), "سمير")
    }

    func testAFolderNameDropsWhatAPathGivesMeaningTo() {
        XCTAssertEqual(ProfileFolderName.clean("a/b:c\\d"), "a b c d")
        XCTAssertEqual(ProfileFolderName.clean("..hidden"), "hidden")
        XCTAssertEqual(ProfileFolderName.clean("  two\n lines\t"), "two lines")
        XCTAssertEqual(ProfileFolderName.clean(String(repeating: "x", count: 200)).count, ProfileFolderName.maxLength)
    }

    func testAFolderNameFallsBackWhenNothingIsLeft() {
        XCTAssertEqual(ProfileFolderName.make(from: "/ : /", existing: [], fallback: "Профиль"), "Профиль")
        XCTAssertEqual(ProfileFolderName.make(from: "...", existing: [], fallback: ""), "Profile")
    }

    func testAFolderNameIsUniqueWhateverTheCase() {
        XCTAssertEqual(ProfileFolderName.make(from: "Samir", existing: ["samir"], fallback: "Profile"), "Samir 2")
        XCTAssertEqual(ProfileFolderName.make(from: "Samir", existing: ["Samir", "SAMIR 2"], fallback: "Profile"), "Samir 3")
    }

    // MARK: Why a profile did not open

    func testAWrongPasswordIsToldApartFromADamagedFile() throws {
        let sealed = try OCTToxEncryptSave.encryptData(makeSave(name: "Samir").data, withPassphrase: password)

        XCTAssertEqual(failure(.passphraseFailed), .wrongPassword)
        // The history key did not open: the save says whether the password was wrong or the key is damaged.
        XCTAssertEqual(failure(.databaseKeyDecryptFailed, saveData: sealed, password: "другой1234"), .wrongPassword)
        if case .damaged = failure(.databaseKeyDecryptFailed, saveData: sealed, password: password) {
        }
        else {
            XCTFail("a history key that does not open with the password that opens the save is damaged")
        }
        XCTAssertEqual(failure(.databaseKeyDecryptFailed, saveData: nil, password: password), .wrongPassword)
    }

    func testASaveThatDoesNotOpenIsAWrongPasswordOnlyWithoutHistory() {
        XCTAssertEqual(failure(.toxFileDecryptFailed, historyExisted: false), .wrongPassword)
        if case .damaged = failure(.toxFileDecryptFailed, historyExisted: true) {
        }
        else {
            XCTFail("a save that does not open with the password that opens the history is damaged")
        }
    }

    func testNoAccessAndDamageCarryTheirCodeForDetails() {
        let noAccess = failure(.databaseKeyCannotReadKey)
        XCTAssertEqual(noAccess, .noAccess(details: "\(kOCTManagerErrorDomain) \(OCTManagerInitError.databaseKeyCannotReadKey.rawValue)"))
        XCTAssertEqual(noAccess.text, String(localized: "air_signin_no_access"))
        XCTAssertNotNil(noAccess.details)

        let damaged = failure(.createToxBadFormat)
        XCTAssertEqual(damaged.text, String(localized: "air_signin_damaged"))
        XCTAssertNil(ProfileOpenFailure.wrongPassword.details)
    }

    func testAnErrorFromElsewhereStillHasWordsAndACode() {
        let error = NSError(domain: "org.example.Other", code: 7, userInfo: nil)
        let result = ProfileOpenFailure.from(error, saveData: nil, password: password, historyExisted: false)
        guard case .other(let title, _, let details) = result else {
            return XCTFail("an unknown error is not a wrong password")
        }
        XCTAssertFalse(title.isEmpty)
        XCTAssertEqual(details, "org.example.Other 7")
    }

    // MARK: A database this version does not open (docs/KEEP-HISTORY.md)

    func testADatabaseANewerVersionWroteIsToldInItsOwnWords() {
        let newer = failure(.databaseNewerThanApp)
        let details = "\(kOCTManagerErrorDomain) \(OCTManagerInitError.databaseNewerThanApp.rawValue)"
        XCTAssertEqual(newer, .newerThanApp(details: details))
        XCTAssertEqual(newer.text, String(localized: "keep_newer_body"))
        XCTAssertNotEqual(newer.text, "keep_newer_body", "the words are not in the app")
        XCTAssertNotNil(newer.details)
        XCTAssertNotEqual(newer, .wrongPassword)
    }

    func testADatabaseThatCannotBeReachedNowAsksToTryAgain() {
        let unavailable = failure(.databaseUnavailable)
        guard case .other(let title, let message, let details) = unavailable else {
            return XCTFail("a database that cannot be reached now is \(unavailable)")
        }
        XCTAssertEqual(title, String(localized: "air_signin_failed_title"))
        XCTAssertEqual(message, String(localized: "error_try_again_message"))
        XCTAssertEqual(details, "\(kOCTManagerErrorDomain) \(OCTManagerInitError.databaseUnavailable.rawValue)")
        XCTAssertEqual(OCTManagerInitError.databaseUnavailable.strings().message,
                       String(localized: "error_try_again_message"))
        XCTAssertEqual(OCTManagerInitError.databaseNewerThanApp.strings().message, String(localized: "keep_newer_body"))
    }

    /// A history key goes with no history beside it only: while a copy of the history lies beside the database, kept
    /// aside or taken back, the key that opens it stays.
    func testTheKeyOfAHistoryStaysWhileACopyOfItIsBesideIt() throws {
        let folder = try makeFolder()
        let configuration = try XCTUnwrap(OCTManagerConfiguration.configurationWithBaseDirectory(folder.path))
        let storage = configuration.fileStorage
        let copy = storage.pathForDatabase + ".kept-20270101T102030Z"
        try Data([1, 2, 3]).write(to: URL(fileURLWithPath: storage.pathForDatabaseEncryptionKey))
        try Data([4, 5, 6]).write(to: URL(fileURLWithPath: copy))

        ProfileOpening.removeKeyWithoutHistory(configuration)
        XCTAssertTrue(FileManager.default.fileExists(atPath: storage.pathForDatabaseEncryptionKey),
                      "the key of a history kept aside went")

        try FileManager.default.removeItem(atPath: copy)
        ProfileOpening.removeKeyWithoutHistory(configuration)
        XCTAssertFalse(FileManager.default.fileExists(atPath: storage.pathForDatabaseEncryptionKey),
                       "a key with no history at all stayed")
    }

    /// The tries of taking a copy of the history back stop before the app forgets the profile it signs in to
    /// (LaunchRecovery): a copy whose taking back ended the app at every start is left at the third start, with two
    /// failed starts before it, and every start after that ends.
    func testTakingHistoryBackStopsTryingBeforeTheAppForgetsTheProfile() throws {
        let folder = try makeFolder()
        let copy = folder.appendingPathComponent("database.kept-20270101T102030Z").path
        XCTAssertLessThan(kOCTKeepHistoryMaxUnfinishedAttempts, LaunchRecovery.maxConsecutiveFailedLaunches)

        var failedStarts = 0
        var lastStartEnded = true
        var left = 0
        for start in 1 ... 6 {
            // LaunchRecovery.prepareForLaunch: a start before that did not end is one more failed start.
            if !lastStartEnded {
                failedStarts += 1
            }
            XCTAssertLessThan(failedStarts, LaunchRecovery.maxConsecutiveFailedLaunches,
                              "start \(start): the profile is forgotten")
            if OCTKeepHistory.beginAttempt(forCopyAtPath: copy, build: "143060") {
                // The taking back ends the app, its try not ended.
                lastStartEnded = false
            }
            else {
                // The copy is left; the start ends (LaunchRecovery.markLaunchCompleted).
                left += 1
                lastStartEnded = true
                failedStarts = 0
            }
        }
        XCTAssertEqual(left, 4)
        XCTAssertTrue(OCTKeepHistory.beginAttempt(forCopyAtPath: copy, build: "143061"), "the next build does not try")
        OCTKeepHistory.endAttempt(forCopyAtPath: copy)
    }

    /// The screen of a profile a newer version wrote: what happened and what to do, the version of this app, Update on
    /// the ink button, and Close. As it shows, the start is marked as ended, as the sign-in page marks it.
    func testTheScreenOfANewerDatabaseSaysSoOffersTheUpdateAndEndsTheStart() throws {
        let defaults = UserDefaults.standard
        let inProgressKey = "org.khandaq.messenger.launch-in-progress"
        let failCountKey = "org.khandaq.messenger.launch-fail-count"
        let before = (defaults.object(forKey: inProgressKey), defaults.object(forKey: failCountKey))
        defer {
            defaults.set(before.0, forKey: inProgressKey)
            defaults.set(before.1, forKey: failCountKey)
        }
        defaults.set(true, forKey: inProgressKey)
        defaults.set(1, forKey: failCountKey)

        let screen = AirKeepNewerController(shortVersion: "1.4.46")
        var updates = 0
        var closes = 0
        screen.onUpdate = { failed in
            updates += 1
            failed("TestFlight")
        }
        screen.onClose = {
            closes += 1
        }
        screen.loadViewIfNeeded()
        screen.viewDidAppear(false)
        XCTAssertFalse(defaults.bool(forKey: inProgressKey), "the start is not marked as ended")
        XCTAssertEqual(defaults.integer(forKey: failCountKey), 0)

        let words = labels(in: screen.view)
        XCTAssertTrue(words.contains(String(localized: "update_title_required")), "\(words)")
        XCTAssertTrue(words.contains(String(localized: "keep_newer_body")), "\(words)")
        XCTAssertTrue(words.contains { $0.contains("1.4.46") }, "\(words)")

        screen.updateButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(updates, 1)
        XCTAssertEqual(screen.note.text, String(localized: "update_store_failed", "TestFlight"))
        XCTAssertFalse(screen.note.isHidden)
        screen.closeButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(closes, 1)
    }

    /// What the chat list says once of the history of the profile: kept aside, or back in the chats; nothing else.
    func testTheChatListSaysWhatBecameOfTheHistoryInItsOwnWords() {
        XCTAssertEqual(KeepNotice.text(for: kOCTKeepHistoryNoticeKept), String(localized: "keep_kept_notice"))
        XCTAssertEqual(KeepNotice.text(for: kOCTKeepHistoryNoticeRestored), String(localized: "keep_restored_notice"))
        XCTAssertNotEqual(KeepNotice.text(for: kOCTKeepHistoryNoticeKept), "keep_kept_notice",
                          "the words are not in the app")
        XCTAssertNil(KeepNotice.text(for: nil))
        XCTAssertNil(KeepNotice.text(for: "other"))
    }

    /// The chat list takes the notice of the profile as it appears, once, and shows it in the app, never as a
    /// notification of the system.
    func testTheChatListTakesTheNoticeAsItAppears() throws {
        let app = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("Antidote")
        let list = try String(contentsOf: app.appendingPathComponent("ChatListController.swift"), encoding: .utf8)
        let appeared = try XCTUnwrap(list.range(of: "override func viewDidAppear("))
        let next = try XCTUnwrap(list.range(of: "override func viewWillDisappear(",
                                            range: appeared.upperBound..<list.endIndex))
        XCTAssertTrue(list[appeared.upperBound..<next.lowerBound].contains("KeepNotice.show("))
        let notice = try String(contentsOf: app.appendingPathComponent("AirUpdateWindow.swift"), encoding: .utf8)
        XCTAssertTrue(notice.contains("takeKeepNotice()"))
        XCTAssertFalse(notice.contains("UNUserNotificationCenter"))
    }

    // MARK: A profile file before it is moved in

    func testAPlainSaveShowsItsNameAndId() throws {
        let save = try makeSave(name: "Amina")
        XCTAssertFalse(ProfileFileReader.isEncrypted(save.data))
        XCTAssertEqual(ProfileFileReader.read(save.data, password: nil), .preview(ProfileFilePreview(name: "Amina", address: save.address)))
    }

    func testAnEncryptedSaveOpensOnlyWithItsPassword() throws {
        let save = try makeSave(name: "Amina")
        let sealed = try OCTToxEncryptSave.encryptData(save.data, withPassphrase: password)
        XCTAssertTrue(ProfileFileReader.isEncrypted(sealed))
        XCTAssertEqual(ProfileFileReader.read(sealed, password: password), .preview(ProfileFilePreview(name: "Amina", address: save.address)))
        XCTAssertEqual(ProfileFileReader.read(sealed, password: "другой1234"), .failure(.wrongPassword))
        XCTAssertEqual(ProfileFileReader.read(sealed, password: nil), .failure(.wrongPassword))
    }

    func testAFileThatIsNotAProfileIsDamagedNotAWrongPassword() throws {
        let sealed = try OCTToxEncryptSave.encryptData(makeSave(name: "Amina").data, withPassphrase: password)
        if case .failure(.damaged) = ProfileFileReader.read(Data(sealed.prefix(40)), password: password) {
        }
        else {
            XCTFail("a cut encrypted file is damaged")
        }
        if case .failure(.damaged) = ProfileFileReader.read(Data(repeating: 7, count: 300), password: nil) {
        }
        else {
            XCTFail("bytes that are no save are damaged")
        }
    }

    // MARK: A new password

    func testANewPasswordWaitsWithItsReason() {
        XCTAssertEqual(AirNewPassword.reason("", repeated: ""), String(localized: "air_first_password_empty"))
        XCTAssertEqual(AirNewPassword.reason("abc1", repeated: "abc1"), String(localized: "air_first_password_short"))
        XCTAssertEqual(AirNewPassword.reason("abcdefgh", repeated: "abcdefgh"), String(localized: "air_first_password_weak"))
        XCTAssertEqual(AirNewPassword.reason("12345678", repeated: "12345678"), String(localized: "air_first_password_weak"))
        XCTAssertEqual(AirNewPassword.reason(password, repeated: ""), String(localized: "air_first_password_repeat_first"))
        XCTAssertEqual(AirNewPassword.reason(password, repeated: "пароль1235"), String(localized: "air_first_password_mismatch"))
        XCTAssertNil(AirNewPassword.reason(password, repeated: password))
    }

    // MARK: A profile without a password

    func testTheKeyOfAProfileWithoutAPasswordLivesInTheKeychainAndGoesWithIt() throws {
        let folder = try makeFolder()
        XCTAssertFalse(ProfileDeviceKey.hasKey(profilePath: folder.path))
        XCTAssertNil(ProfileDeviceKey.key(profilePath: folder.path))

        guard let key = ProfileDeviceKey.create(profilePath: folder.path) else {
            return XCTFail("the keychain of the simulator refused the key")
        }
        XCTAssertEqual(key.count, ProfileDeviceKey.keyByteCount * 2)
        XCTAssertTrue(ProfileDeviceKey.hasKey(profilePath: folder.path))
        XCTAssertEqual(ProfileDeviceKey.key(profilePath: folder.path), key)
        // The folder names the key; the key itself is never in it.
        let marker = try Data(contentsOf: ProfileDeviceKey.markerURL(profilePath: folder.path))
        XCTAssertFalse(String(decoding: marker, as: UTF8.self).contains(key))

        guard let identifier = ProfileDeviceKey.identifier(profilePath: folder.path) else {
            return XCTFail("no identifier in the marker")
        }
        ProfileDeviceKey.remove(profilePath: folder.path)
        XCTAssertFalse(ProfileDeviceKey.hasKey(profilePath: folder.path))
        XCTAssertNil(KeychainManager().deviceKey(forIdentifier: identifier))
    }

    func testEveryProfileGetsItsOwnKey() throws {
        let first = try makeFolder()
        let second = try makeFolder()
        guard let one = ProfileDeviceKey.create(profilePath: first.path),
              let two = ProfileDeviceKey.create(profilePath: second.path) else {
            return XCTFail("the keychain of the simulator refused the key")
        }
        XCTAssertNotEqual(one, two)
        XCTAssertNotEqual(ProfileDeviceKey.identifier(profilePath: first.path), ProfileDeviceKey.identifier(profilePath: second.path))
    }

    func testAProfileSealedWithItsKeyOpensWithItAndNotWithAnother() throws {
        let folder = try makeFolder()
        guard let key = ProfileDeviceKey.create(profilePath: folder.path) else {
            return XCTFail("the keychain of the simulator refused the key")
        }
        let save = try makeSave(name: "Samir")
        let sealed = try OCTToxEncryptSave.encryptData(save.data, withPassphrase: key)
        XCTAssertEqual(ProfileFileReader.read(sealed, password: key), .preview(ProfileFilePreview(name: "Samir", address: save.address)))
        XCTAssertEqual(ProfileFileReader.read(sealed, password: password), .failure(.wrongPassword))
    }

    // MARK: A profile without a password whose key is gone (stage 5)

    func testAKeyGoneFromTheKeychainIsMissingNotLocked() throws {
        let folder = try makeFolder()
        XCTAssertNil(ProfileDeviceKey.lookup(profilePath: folder.path), "a profile with a password has no key to look up")

        guard let key = ProfileDeviceKey.create(profilePath: folder.path),
              let identifier = ProfileDeviceKey.identifier(profilePath: folder.path) else {
            return XCTFail("the keychain of the simulator refused the key")
        }
        XCTAssertEqual(ProfileDeviceKey.lookup(profilePath: folder.path), .found(key))

        // What a new iPhone restored from a backup, or a reset keychain, leaves: the folder still names
        // the key, the keychain has none.
        XCTAssertTrue(KeychainManager().setDeviceKey(nil, forIdentifier: identifier))
        XCTAssertTrue(ProfileDeviceKey.hasKey(profilePath: folder.path))
        XCTAssertEqual(ProfileDeviceKey.lookup(profilePath: folder.path), .missing)
        XCTAssertNil(ProfileDeviceKey.key(profilePath: folder.path))
        // Asking again changes nothing: it is not a keychain that opens later.
        XCTAssertEqual(ProfileDeviceKey.lookup(profilePath: folder.path), .missing)

        ProfileDeviceKey.remove(profilePath: folder.path)
        XCTAssertNil(ProfileDeviceKey.lookup(profilePath: folder.path))
    }

    func testAFolderNamingAKeyThisKeychainNeverHadIsMissing() throws {
        let folder = try makeFolder()
        // A folder moved in from another iPhone: its marker names an item made there.
        let identifier = UUID().uuidString
        try Data(identifier.utf8).write(to: ProfileDeviceKey.markerURL(profilePath: folder.path), options: .atomic)
        XCTAssertEqual(KeychainManager().lookUpDeviceKey(forIdentifier: identifier), .missing)
        XCTAssertEqual(ProfileDeviceKey.lookup(profilePath: folder.path), .missing)
    }

    func testAnEmptyItemOpensNothingAndCountsAsMissing() throws {
        let identifier = UUID().uuidString
        defer {
            KeychainManager().setDeviceKey(nil, forIdentifier: identifier)
        }
        XCTAssertTrue(KeychainManager().setDeviceKey("", forIdentifier: identifier))
        XCTAssertEqual(KeychainManager().lookUpDeviceKey(forIdentifier: identifier), .missing)
    }

    func testTheSignInRowSaysWhyAProfileDoesNotOpenHere() {
        let missing = AirSignInProfile(name: "Samir", needsPassword: false, keyMissing: true)
        XCTAssertEqual(missing.detail, String(localized: "air_signin_key_missing_short"))
        XCTAssertEqual(AirSignInProfile(name: "Samir", needsPassword: false).detail, String(localized: "air_signin_no_password_short"))
        XCTAssertNil(AirSignInProfile(name: "Samir", needsPassword: true).detail)
    }

    /// KHANDAQ (05.12.2026): VoiceOver hears the name and what the page says of the profile as sign-in comes, as
    /// TalkBack and the desktop do (design/DESIGN.md, First launch, sign-in and PIN); it heard the name alone.
    func testSignInSaysTheNameAndWhatThePageSaysOfTheProfile() {
        XCTAssertEqual(AirSignInProfile(name: "Samir", needsPassword: true).screenTitle,
                       "\u{2068}Samir\u{2069}. Enter the password first.")
        XCTAssertEqual(AirSignInProfile(name: "Samir", needsPassword: false).screenTitle,
                       "\u{2068}Samir\u{2069}. This profile opens without a password, on this device only.")
        XCTAssertEqual(AirSignInProfile(name: "Samir", needsPassword: false, keyMissing: true).screenTitle,
                       "\u{2068}Samir\u{2069}. " + String(localized: "air_signin_key_missing"))
        assertTranslated(["air_signin_screen_title"])
    }

    func testTheNameOfTheSignInPageCarriesItsWordsForVoiceOver() throws {
        for profile in [AirSignInProfile(name: "Samir", needsPassword: true),
                        AirSignInProfile(name: "Samir", needsPassword: false)] {
            let controller = AirSignInController(profiles: [profile], selected: 0)
            controller.loadViewIfNeeded()
            let name = try XCTUnwrap(controller.view.descendants.compactMap { $0 as? UITextField }
                                         .first { $0.accessibilityIdentifier == "air.signin.name" })
            XCTAssertEqual(name.text, "Samir")
            XCTAssertEqual(name.accessibilityLabel, profile.screenTitle)
            XCTAssertNotEqual(name.accessibilityTraits & UIAccessibilityTraitHeader, 0)
        }
    }

    /// KHANDAQ (05.12.2026): Log in tells VoiceOver once that the profile opens, and the name says it too, as on
    /// Android and the desktop; a profile that did not open gives the name the page's words back. VoiceOver heard
    /// nothing after Log in: it stays on the button, whose new words it does not read. KHANDAQ (APP-13 i13): the button
    /// says them (AirButton.setBusy), after what VoiceOver says, through the lock's gate, where the page said them
    /// itself, at once.
    func testLogInSaysOnceThatTheProfileOpensAndAFailureGivesTheNameItsWordsBack() throws {
        for profile in [AirSignInProfile(name: "Samir", needsPassword: true),
                        AirSignInProfile(name: "Samir", needsPassword: false)] {
            let controller = AirSignInController(profiles: [profile], selected: 0)
            var said: [String] = []
            let post = SpokenGate.post
            SpokenGate.post = { said.append(AirProfileAccessTests.heard($0, $1)) }
            defer {
                SpokenGate.post = post
            }
            controller.loadViewIfNeeded()
            let name = try XCTUnwrap(controller.view.descendants.compactMap { $0 as? UITextField }
                                         .first { $0.accessibilityIdentifier == "air.signin.name" })
            controller.setBusy(true)
            controller.setBusy(true)
            XCTAssertEqual(name.accessibilityLabel, "\u{2068}Samir\u{2069}. Opening the profile")
            XCTAssertEqual(said, ["said queued: Opening the profile"])
            controller.showFailure(.wrongPassword)
            XCTAssertEqual(name.accessibilityLabel, profile.screenTitle)
            XCTAssertEqual(name.text, "Samir")
            // The next try is said again.
            controller.setBusy(true)
            XCTAssertEqual(said, ["said queued: Opening the profile", "said queued: Opening the profile"])
        }
    }

    /// KHANDAQ (APP-13 i13, docs/SPOKEN.md section 5; Android's AirStepKit.setBusy): a busy button says its words once
    /// as they come, after what VoiceOver says, wherever VoiceOver's focus is: VoiceOver does not read the new name of
    /// a button under its focus, and the work can start from a field. The same words again say nothing, other words
    /// are said, the button's own words back say nothing, and the next busy words are said again. Creating the
    /// profile, a backup, the move of a profile and a new password said nothing; the sign-in said its words itself.
    func testABusyButtonSaysItsWordsOnceAsTheyCome() {
        var said: [String] = []
        let post = SpokenGate.post
        SpokenGate.post = { said.append(AirProfileAccessTests.heard($0, $1)) }
        defer {
            SpokenGate.post = post
        }
        let button = AirButton(style: .ink, title: "Create profile")
        button.setBusy("Creating the profile")
        button.setBusy("Creating the profile")
        XCTAssertEqual(button.accessibilityLabel, "Creating the profile")
        XCTAssertEqual(said, ["said queued: Creating the profile"])
        button.setBusy("Opening the profile")
        XCTAssertEqual(said, ["said queued: Creating the profile", "said queued: Opening the profile"])
        button.setBusy(nil)
        XCTAssertEqual(button.accessibilityLabel, "Create profile")
        XCTAssertEqual(said.count, 2, "the button's own words back were said")
        button.setBusy("Creating the profile")
        XCTAssertEqual(said.last, "said queued: Creating the profile")
        XCTAssertEqual(said.count, 3, "the next busy words were not said, or not once")
    }

    /// An announcement as a test hears it: its words, and whether they wait for what is said before them.
    private static func heard(_ notification: UIAccessibilityNotifications, _ argument: Any?) -> String {
        guard notification == UIAccessibilityAnnouncementNotification else {
            return "\(notification): \(String(describing: argument))"
        }
        if let words = argument as? NSAttributedString {
            let queued = words.isEqual(to: TheirVideosAskedFor.queued(words.string))
            return (queued ? "said queued: " : "said with other attributes: ") + words.string
        }
        return "said at once: " + ((argument as? String) ?? String(describing: argument))
    }

    /// KHANDAQ (redesign v2, C01 `password`): the profile's initials on its tile over the name, the password under its
    /// label, and the ways on as rows of the card "Profiles on this device"; a profile whose key is gone offers Delete
    /// there instead of Move a profile, which became the main action.
    func testSignInHasTheTileOverTheNameAndTheWaysOnInTheProfilesCard() throws {
        let controller = AirSignInController(profiles: [AirSignInProfile(name: "Samir Valiev", needsPassword: true),
                                                        AirSignInProfile(name: "Amina", needsPassword: false, keyMissing: true)],
                                             selected: 0)
        controller.loadViewIfNeeded()
        let views = controller.view.descendants
        let tile = try XCTUnwrap(views.first { $0.accessibilityIdentifier == "air.signin.tile" })
        XCTAssertTrue(tile.isDescendant(of: controller.header), "the tile is not in the hero")
        let name = try XCTUnwrap(views.compactMap { $0 as? UITextField }.first { $0.accessibilityIdentifier == "air.signin.name" })
        XCTAssertEqual(controller.header.arrangedSubviews.firstIndex(of: name), 1, "the name does not stand under the tile")
        let password = try XCTUnwrap(views.compactMap { $0 as? UITextField }.first { $0.accessibilityIdentifier == "air.signin.password" })
        XCTAssertTrue(password.superview?.superview?.superview is AirLabelledField, "the password has no label over it")

        let rows = ["air.signin.profile.0", "air.signin.profile.1", "air.signin.create", "air.signin.move", "air.signin.delete"]
            .map { identifier in views.first { $0.accessibilityIdentifier == identifier } }
        let card = try XCTUnwrap(rows[2]?.superview)
        for row in rows {
            XCTAssertTrue(row?.superview === card, "\(row?.accessibilityIdentifier ?? "a row") is not in the profiles card")
        }
        XCTAssertFalse(try XCTUnwrap(rows[3]).isHidden)
        XCTAssertTrue(try XCTUnwrap(rows[4]).isHidden)

        (rows[1] as? UIControl)?.sendActions(for: .touchUpInside)
        XCTAssertTrue(try XCTUnwrap(rows[3]).isHidden, "Move a profile is offered twice")
        XCTAssertFalse(try XCTUnwrap(rows[4]).isHidden, "no Delete for the profile whose key is gone")
        XCTAssertEqual(controller.mainButton.accessibilityLabel, String(localized: "air_signin_key_missing_move"))
    }

    /// KHANDAQ (redesign v2, C01 `transfer`, `transferPreview`): the file in its card, the password under its label and
    /// Choose another file under it; the preview has the name as its title, still read as the name of the file's
    /// profile, and the ID in the kit's ID card.
    func testMovingAProfileInShowsTheFileTheNameAndTheIdAsTheKitDoes() throws {
        let page = AirImportPasswordController(fileName: "Samir.tox")
        page.loadViewIfNeeded()
        var others = 0
        page.onOtherFile = { others += 1 }
        XCTAssertEqual(page.title, String(localized: "air_import_title"))
        let file = try XCTUnwrap(page.view.descendants.first { $0.accessibilityIdentifier == "air.import.file" })
        XCTAssertEqual(file.accessibilityLabel, "Samir.tox")
        let field = try XCTUnwrap(page.view.descendants.compactMap { $0 as? UITextField }.first { $0.accessibilityIdentifier == "air.import.password" })
        field.text = "пароль1234"
        let other = try XCTUnwrap(page.view.descendants.first { $0.accessibilityIdentifier == "air.import.password.other" } as? UIControl)
        other.sendActions(for: .touchUpInside)
        XCTAssertEqual(others, 1)
        XCTAssertEqual(field.text, "", "a password typed for the file stays behind")

        let address = String(repeating: "C0DE", count: 19)
        let preview = AirImportPreviewController(preview: ProfileFilePreview(name: "Samir", address: address),
                                                 mainTitle: String(localized: "air_import_confirm"))
        preview.loadViewIfNeeded()
        XCTAssertEqual(preview.title, String(localized: "air_import_preview_title"))
        let name = try XCTUnwrap(preview.view.descendants.compactMap { $0 as? UILabel }.first { $0.accessibilityIdentifier == "air.import.preview.name" })
        XCTAssertEqual(name.text, "Samir")
        XCTAssertEqual(name.accessibilityLabel, String(localized: "air_import_name"))
        XCTAssertEqual(name.accessibilityValue, "Samir")
        XCTAssertEqual(preview.idCard.keyLabel.text?.replacingOccurrences(of: " ", with: ""), address)
    }

    // MARK: Helpers

    private func failure(_ code: OCTManagerInitError,
                         saveData: Data? = nil,
                         password: String = "пароль1234",
                         historyExisted: Bool = false) -> ProfileOpenFailure {
        let error = NSError(domain: kOCTManagerErrorDomain, code: code.rawValue, userInfo: nil)
        return ProfileOpenFailure.from(error, saveData: saveData, password: password, historyExisted: historyExisted)
    }

    /// A real save: a new Tox identity with a name, made without the network.
    private func makeSave(name: String) throws -> (data: Data, address: String) {
        let options = OCTToxOptions()
        options.udpEnabled = false
        options.ipv6Enabled = false
        options.localDiscoveryEnabled = false
        let tox = try OCTTox(options: options, savedData: nil)
        try tox.setNickname(name)
        return (tox.save(), tox.userAddress)
    }

    /// The words of every label under `view`.
    private func labels(in view: UIView) -> [String] {
        var words: [String] = []
        if let label = view as? UILabel, let text = label.text {
            words.append(text)
        }
        for subview in view.subviews {
            words += labels(in: subview)
        }
        return words
    }

    private func makeFolder() throws -> URL {
        let folder = URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("profile-test-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        folders.append(folder)
        return folder
    }
}

private extension UIView {
    /// Every view under this one, depth first.
    var descendants: [UIView] {
        return subviews.flatMap { [$0] + $0.descendants }
    }
}
