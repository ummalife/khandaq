// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 9): the rules of the gallery of a chat on iOS (ChatGallery) against the
/// vectors both phones read, tools/chat-gallery/chat_gallery_vectors.json: the tab of a file, what is shown, the order
/// under the days, where an item stands and what a tap does. iOS leaves nothing out ("pending" names no part of it).
final class ChatGalleryVectorTests: XCTestCase {
    private func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/chat-gallery/chat_gallery_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private func cases(_ name: String) throws -> [[String: Any]] {
        let all = try XCTUnwrap(try vectors()[name] as? [[String: Any]], name)
        XCTAssertFalse(all.isEmpty, name)
        return all
    }

    private func int64(_ value: Any?) -> Int64? {
        return (value as? NSNumber)?.int64Value
    }

    func testTheVectorsAreVersionOneWithNothingPendingOnIOS() throws {
        let all = try vectors()
        XCTAssertEqual((all["version"] as? NSNumber)?.intValue, 1)
        XCTAssertEqual(all["tabs"] as? [String], ChatGallery.Tab.allCases.map { $0.rawValue })
        let pending = try XCTUnwrap(all["pending"] as? [String: Any])
        XCTAssertNil(pending["ios"], "iOS leaves a part of the vectors out")
    }

    /// Section 3: a circle by its tag, a voice note by its name, a photo or a video by its letters, else a file.
    func testTheTabOfAFile() throws {
        for vector in try cases("tab") {
            let name = vector["name"] as? String ?? "?"
            let expect = try XCTUnwrap(vector["expect"] as? [String: String], name)
            let found = ChatGallery.tab(name: vector["file"] as? String, size: int64(vector["size"]) ?? 0,
                                        fileIdHex: vector["fileId"] as? String, decodesAVIF: true)
            XCTAssertEqual(found.tab.rawValue, expect["tab"], name)
            XCTAssertEqual(found.kind.rawValue, expect["kind"], name)
        }
    }

    /// Section 2: not past an end, not a hidden member's, not the tray's; the next end still to come.
    func testWhatIsShown() throws {
        for vector in try cases("shown") {
            let name = vector["name"] as? String ?? "?"
            let rows = try XCTUnwrap(vector["rows"] as? [[String: Any]], name).map { row in
                ChatGallery.Row(id: int64(row["id"]) ?? -1, endMs: int64(row["endMs"]),
                                hiddenMember: row["hiddenMember"] as? Bool ?? false, tray: row["tray"] as? Bool ?? false)
            }
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any], name)
            let found = ChatGallery.shown(rows, nowMs: try XCTUnwrap(int64(vector["nowMs"]), name))
            XCTAssertEqual(found.ids, (expect["shown"] as? [NSNumber])?.map { $0.int64Value }, name)
            XCTAssertEqual(found.nextEndMs, int64(expect["nextEndMs"]), name)
        }
    }

    /// Section 4: newest first under the log's day marks on the zone's clock, an album together in its order.
    func testTheOrderAndTheDays() throws {
        for vector in try cases("order") {
            let name = vector["name"] as? String ?? "?"
            let zone = try XCTUnwrap((vector["zone"] as? NSNumber)?.intValue, name)
            var calendar = Calendar(identifier: .gregorian)
            calendar.timeZone = try XCTUnwrap(TimeZone(secondsFromGMT: zone * 60), name)
            let items = try XCTUnwrap(vector["items"] as? [[String: Any]], name).map { item -> ChatGallery.Item<Int64> in
                let album = item["album"] as? [String: Any]
                return ChatGallery.Item(id: int64(item["id"]) ?? -1, timeMs: int64(item["timeMs"]) ?? 0,
                                        albumKey: album?["key"] as? String,
                                        albumIndex: (album?["index"] as? NSNumber)?.intValue ?? 0)
            }
            let found = ChatGallery.sections(items, nowMs: try XCTUnwrap(int64(vector["nowMs"]), name), calendar: calendar)
            let expect = try XCTUnwrap((vector["expect"] as? [String: Any])?["sections"] as? [[String: Any]], name)
            XCTAssertEqual(found.count, expect.count, name)
            for (section, wanted) in zip(found, expect) {
                let day = String(format: "%04d-%02d-%02d", section.day.year ?? 0, section.day.month ?? 0, section.day.day ?? 0)
                XCTAssertEqual(day, wanted["day"] as? String, name)
                XCTAssertEqual(section.mark.rawValue, wanted["mark"] as? String, "\(name): \(day)")
                XCTAssertEqual(section.items, (wanted["items"] as? [NSNumber])?.map { $0.int64Value }, "\(name): \(day)")
            }
        }
    }

    /// Sections 5 and 6: ours here once its copy is made; theirs by where its bytes are; the tap by the kind.
    func testWhereAnItemStandsAndWhatATapDoes() throws {
        for vector in try cases("state") {
            let name = vector["name"] as? String ?? "?"
            let kind = try XCTUnwrap(ChatGallery.Kind(rawValue: vector["kind"] as? String ?? ""), name)
            let transfer = try XCTUnwrap(ChatGallery.Transfer(rawValue: vector["transfer"] as? String ?? ""), name)
            let found = ChatGallery.state(kind: kind, ours: vector["ours"] as? Bool ?? false, transfer: transfer,
                                          unshown: vector["unshown"] as? Bool ?? false)
            let expect = try XCTUnwrap(vector["expect"] as? [String: Any], name)
            XCTAssertEqual(found.state.rawValue, expect["state"] as? String, name)
            XCTAssertEqual(found.mark?.rawValue, expect["mark"] as? String, name)
            XCTAssertEqual(found.tap.rawValue, expect["tap"] as? String, name)
            // Version 2 of section 6, item 5: what the tap does in place on an item that is not here (null: here).
            XCTAssertTrue(expect.keys.contains("inPlace"), name)
            XCTAssertEqual(ChatGallery.inPlace(found.state)?.rawValue, expect["inPlace"] as? String, name)
        }
    }
}
