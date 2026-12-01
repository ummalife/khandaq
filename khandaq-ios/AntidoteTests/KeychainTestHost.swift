// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Security
import XCTest

/// The tests that use the real Keychain of the test host need the host's entitlements. On a simulator they come from
/// the build: a build signed to run locally links them into the app (Khandaq.app-Simulated.xcent), a build with
/// CODE_SIGNING_ALLOWED=NO has none, and then every Keychain call ends in errSecMissingEntitlement (-34018). Such a
/// run says nothing about the Keychain code, so the test stops at once and names the cause instead of failing on every
/// assertion that follows.
enum KeychainTestHost {
    /// The status of a lookup of an item that is never there: errSecItemNotFound when the Keychain can be used.
    static func probe() -> OSStatus {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "org.khandaq.tests.keychain-probe",
            kSecAttrAccount as String: UUID().uuidString,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        return SecItemCopyMatching(query as CFDictionary, nil)
    }

    /// The failure a probe's status stands for; nil when the Keychain can be used.
    static func problem(status: OSStatus) -> String? {
        switch status {
            case errSecItemNotFound, errSecSuccess:
                return nil
            case errSecMissingEntitlement:
                return "the test host has no Keychain entitlement (errSecMissingEntitlement, -34018): it was built with "
                    + "CODE_SIGNING_ALLOWED=NO. Build it signed to run locally (the default) to test the Keychain; "
                    + "this is not a failure of the code under test"
            default:
                return "the Keychain of the test host cannot be used, status \(status)"
        }
    }

    /// True when the test host can use its Keychain; otherwise the test fails here, once, naming the cause.
    static func isUsable(file: StaticString = #filePath, line: UInt = #line) -> Bool {
        guard let problem = problem(status: probe()) else {
            return true
        }
        XCTFail(problem, file: file, line: line)
        return false
    }
}
