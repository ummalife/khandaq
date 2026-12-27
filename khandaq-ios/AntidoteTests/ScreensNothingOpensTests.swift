// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/**
 KHANDAQ (G-32, docs/PARITY-settings.md I-142, I-143 and I-144; 26.12.2026): what nothing in the app opened is gone.
 The status screen of the original app (a status is chosen on My profile since task 19C), its old screen of the
 downloads of attachments (Settings > Network holds that choice) and the tabs of the iPad's list (people, groups,
 favorites, with the tab it kept): no source, no line of the project, no word only they showed and no stored key is
 left of them. These tests read the sources, as a build cannot tell what is gone from what is never called.
 */
final class ScreensNothingOpensTests: XCTestCase {
    func testTheOldStatusAndDownloadScreensAreGoneWithTheirLinesOfTheProject() throws {
        let project = try Self.source("Antidote.xcodeproj/project.pbxproj")
        for name in ["ChangeUserStatusController", "ChangeAutodownloadImagesController"] {
            XCTAssertFalse(Self.exists("Antidote/\(name).swift"), "\(name).swift is still there")
            XCTAssertFalse(project.contains(name), "the project still names \(name)")
        }
        XCTAssertFalse(try Self.source("Antidote/ProfileTabCoordinator.swift").contains("ChangeUserStatusController"),
                       "ProfileTabCoordinator still hears the old status screen")
        for path in ["Antidote/ProfileTabCoordinator.swift", "Antidote/ActiveSessionCoordinator.swift"] {
            XCTAssertFalse(try Self.source(path).contains("profileTabCoordinatorDelegateDidChangeUserStatus"),
                           "\(path) still passes on a status chosen on the old screen")
        }
    }

    func testNoLanguageKeepsTheTitleOfTheStatusScreenAndTheWordsOfTheDownloadsStay() throws {
        let tables = try Self.stringTables()
        XCTAssertGreaterThan(tables.count, 40, "the string tables were not found")
        for (language, text) in tables {
            XCTAssertFalse(text.contains("\"status_title\""), "\(language) still has status_title")
        }
        let english = try XCTUnwrap(tables["en"], "there is no English table")
        for key in ["settings_autodownload_images", "settings_never", "settings_using_wifi", "settings_always"] {
            XCTAssertTrue(english.contains("\"\(key)\""), "Settings > Network lost \(key)")
        }
    }

    func testTheIpadsListHasNoTabsAndNoTabIsStored() throws {
        let defaults = try Self.source("Antidote/UserDefaultsManager.swift")
        for word in ["ChatListFilterTab", "ChatListFilterUnreadCounts", "chatListFilterTab",
                     "user-info/chat-list-filter-tab"] {
            XCTAssertFalse(defaults.contains(word), "UserDefaultsManager still has \(word)")
        }
        let list = try Self.source("Antidote/ChatListTableManager.swift")
        for word in ["filterTab", "setFilterTab", "unreadCountsForFilterTabs", "chatMatchesFilter"] {
            XCTAssertFalse(list.contains(word), "ChatListTableManager still has \(word)")
        }
    }

    private static func root() -> URL {
        return URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
    }

    private static func exists(_ path: String) -> Bool {
        return FileManager.default.fileExists(atPath: root().appendingPathComponent(path).path)
    }

    private static func source(_ path: String) throws -> String {
        return try String(contentsOf: root().appendingPathComponent(path), encoding: .utf8)
    }

    /// Each language's Localizable.strings, by the name of its folder without ".lproj".
    private static func stringTables() throws -> [String: String] {
        let folder = root().appendingPathComponent("Antidote")
        var tables: [String: String] = [:]
        for name in try FileManager.default.contentsOfDirectory(atPath: folder.path) where name.hasSuffix(".lproj") {
            let path = "Antidote/\(name)/Localizable.strings"
            guard exists(path) else {
                continue
            }
            tables[String(name.dropLast(".lproj".count))] = try source(path)
        }
        return tables
    }
}
