// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

enum SessionAutoLogin {
    /// KHANDAQ (redesign stage 3, E17): set when the person logs out on "You", which promises that the
    /// profile stays on the device and opens again with its password. Until a login with the password
    /// clears it, every start shows the login form instead of logging straight back in. The keychain
    /// keeps the password all the same (#11 Fix B), so the logout after a PIN lockout and the logout
    /// for an import behave as before.
    static var isLoggedOutByUser: Bool {
        get {
            return UserDefaultsManager().loggedOutByUser
        }
        set {
            UserDefaultsManager().loggedOutByUser = newValue
        }
    }

    /// What a start of the app knows when it decides whether to open the last profile by itself.
    struct Launch {
        /// The process hosts the unit tests: it never opens a saved profile by itself, so a profile left on the
        /// simulator (a person's, made by hand) neither logs in to the network in the middle of a run nor replaces the
        /// state the tests set up.
        var isTestHost: Bool
        var loggedOutByUser: Bool
        /// The folder of the last active profile; nil when there is none.
        var lastProfilePath: String?

        /// This start: the test scheme passes `testHostArgument`, and XCTest sets XCTestConfigurationFilePath in the
        /// host; either makes it the test host. A normal start has neither.
        static var current: Launch {
            let process = ProcessInfo.processInfo
            return Launch(isTestHost: SessionAutoLogin.isTestHost(arguments: process.arguments,
                                                                  environment: process.environment),
                          loggedOutByUser: SessionAutoLogin.isLoggedOutByUser,
                          lastProfilePath: UserDefaultsManager().lastActiveProfile.map {
                              ProfileManager().pathForProfileWithName($0)
                          })
        }
    }

    /// The argument the scheme's test action launches the host app with (Antidote.xcscheme).
    static let testHostArgument = "KHANDAQ_TEST_HOST"

    /// The process hosts the unit tests: the scheme passes `testHostArgument`, and XCTest sets
    /// XCTestConfigurationFilePath in the host.
    static func isTestHost(arguments: [String], environment: [String: String]) -> Bool {
        return arguments.contains(testHostArgument) || environment["XCTestConfigurationFilePath"] != nil
    }

    static func canAttemptAutoLogin() -> Bool {
        return canAttemptAutoLogin(in: Launch.current)
    }

    static func canAttemptAutoLogin(in launch: Launch) -> Bool {
        guard !launch.isTestHost else {
            return false
        }

        guard !launch.loggedOutByUser else {
            return false
        }

        guard let profilePath = launch.lastProfilePath else {
            return false
        }

        guard let configuration = OCTManagerConfiguration.configurationWithBaseDirectory(profilePath) else {
            return false
        }

        let savePath = configuration.fileStorage.pathForToxSaveFile
        guard FileManager.default.fileExists(atPath: savePath) else {
            return false
        }

        if isProfileEncrypted(at: savePath) {
            if KeychainManager().toxPasswordForActiveAccount != nil || LockLevelTwo.heldPassword != nil {
                return true
            }
            // A profile made without a password opens by itself only while its key is in the keychain.
            // Without it (another iPhone, a reset keychain, before the first unlock) an attempt cannot
            // succeed, and sign-in says what is going on instead (stage 5).
            if case .found? = ProfileDeviceKey.lookup(profilePath: profilePath) {
                return true
            }
            return false
        }

        return true
    }

    /// The stored password; for a profile made without a password whose stored copy is gone (the
    /// crash-loop guard and an import clear it), the key the profile keeps in the keychain (stage 4).
    static func passwordForAutoLogin() -> String? {
        // KHANDAQ (task 18, I7): at level 2 the secret the PIN opened, held while the profile is open.
        if let held = LockLevelTwo.heldPassword {
            return held
        }
        if let password = KeychainManager().toxPasswordForActiveAccount {
            return password
        }
        guard let profileName = UserDefaultsManager().lastActiveProfile else {
            return nil
        }
        return ProfileDeviceKey.key(profilePath: ProfileManager().pathForProfileWithName(profileName))
    }

    private static func isProfileEncrypted(at savePath: String) -> Bool {
        guard let data = try? Data(contentsOf: URL(fileURLWithPath: savePath)),
              data.count >= 8 else {
            return false
        }

        return OCTToxEncryptSave.isDataEncrypted(data)
    }
}
