// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (docs/PARITY-settings.md, Differences that stay; 26.12.2026): the rows of Settings that only a debug build
 shows, Debug Mode and Always show date on Messages of Debugging and Longer Background Mode of Network, are read only
 where the build reads them (UserDefaultsManager.readsDeveloperRows). A release takes each at its default, whatever
 value is kept, and the kept value stays for the debug builds, as on Android. Each test gives the flag and the kept
 values back after it, whatever it did, so that no other class runs as a release.
 */
final class DeveloperRowsTests: XCTestCase {
    private static let debugModeKey = "user-info/debug-mode"
    private static let alwaysShowDateKey = "user-info/dateonmessage-mode"
    private static let longerBackgroundKey = "user-info/longerbg-mode"
    private static let keys = [debugModeKey, alwaysShowDateKey, longerBackgroundKey]

    private var flagAtStart: Bool?

    override func setUp() {
        super.setUp()
        let flag = UserDefaultsManager.readsDeveloperRows
        let kept = DeveloperRowsTests.keys.map { UserDefaults.standard.object(forKey: $0) }
        addTeardownBlock {
            UserDefaultsManager.readsDeveloperRows = flag
            for (key, value) in zip(DeveloperRowsTests.keys, kept) {
                if let value = value {
                    UserDefaults.standard.set(value, forKey: key)
                } else {
                    UserDefaults.standard.removeObject(forKey: key)
                }
            }
        }
        flagAtStart = flag
        XCTAssertFalse(SpaceDefaults.inSecondSpace, "a second space is open: its store would keep two of the rows")
    }

    func testTheBuildOfTheTestsReadsTheRows() {
        XCTAssertEqual(flagAtStart, true, "the build of the tests, a debug one, does not read the rows only it shows")
    }

    func testADebugBuildReadsWhatIsKept() {
        UserDefaultsManager.readsDeveloperRows = true
        keep(debugMode: true, alwaysShowDate: false, longerBackground: true)
        let defaults = UserDefaultsManager()
        XCTAssertTrue(defaults.DebugMode, "a debug build did not read Debug Mode as kept")
        XCTAssertFalse(defaults.DateonmessageMode, "a debug build did not read Always show date on Messages as kept")
        XCTAssertTrue(defaults.LongerbgMode, "a debug build did not read Longer Background Mode as kept")
    }

    func testAReleaseReadsLongerBackgroundModeOffWhateverIsKept() {
        UserDefaultsManager.readsDeveloperRows = false
        keep(debugMode: false, alwaysShowDate: true, longerBackground: true)
        XCTAssertFalse(UserDefaultsManager().LongerbgMode, "a release read Longer Background Mode as kept")
        assertKeptForADebugBuild(DeveloperRowsTests.longerBackgroundKey, true, { $0.LongerbgMode })
    }

    func testAReleaseReadsAlwaysShowDateOnMessagesOnWhateverIsKept() {
        UserDefaultsManager.readsDeveloperRows = false
        keep(debugMode: false, alwaysShowDate: false, longerBackground: false)
        XCTAssertTrue(UserDefaultsManager().DateonmessageMode, "a release read Always show date on Messages as kept")
        assertKeptForADebugBuild(DeveloperRowsTests.alwaysShowDateKey, false, { $0.DateonmessageMode })
    }

    func testAReleaseReadsDebugModeOffWhateverIsKept() {
        UserDefaultsManager.readsDeveloperRows = false
        keep(debugMode: true, alwaysShowDate: true, longerBackground: false)
        XCTAssertFalse(UserDefaultsManager().DebugMode, "a release read Debug Mode as kept")
        assertKeptForADebugBuild(DeveloperRowsTests.debugModeKey, true, { $0.DebugMode })
    }

    /// The values an older version kept, where the rows are kept.
    private func keep(debugMode: Bool, alwaysShowDate: Bool, longerBackground: Bool) {
        UserDefaults.standard.set(debugMode, forKey: DeveloperRowsTests.debugModeKey)
        UserDefaults.standard.set(alwaysShowDate, forKey: DeveloperRowsTests.alwaysShowDateKey)
        UserDefaults.standard.set(longerBackground, forKey: DeveloperRowsTests.longerBackgroundKey)
    }

    /// The value a release did not read is still kept, and a debug build reads it again.
    private func assertKeptForADebugBuild(_ key: String, _ value: Bool, _ read: (UserDefaultsManager) -> Bool,
                                          file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(UserDefaults.standard.object(forKey: key) as? Bool, value, "the kept value of \(key) is gone",
                       file: file, line: line)
        UserDefaultsManager.readsDeveloperRows = true
        XCTAssertEqual(read(UserDefaultsManager()), value, "a debug build does not read \(key) as kept again",
                       file: file, line: line)
    }
}
