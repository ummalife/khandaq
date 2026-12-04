// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the notice for old members is hidden only where its file's
/// BEGIN of v2 came, as Android and the desktop hide it.
final class LargeFileNoticesTests: XCTestCase {
    private let notice = "\u{2068}course.mp4\u{2069} (1.2 GB): update Khandaq to get this file."

    func testANoticeIsHiddenOnlyWhereItsFileCame() {
        let book = LargeFileNotices()
        let hash = OCTLargeFileRules.noticeHash(text: notice)
        let key = LargeFileNotices.key(group: "AB12", sender: "CD34", noticeHash: hash)
        XCTAssertEqual(key, "ab12|cd34|" + hash.map { String(format: "%02x", $0) }.joined())

        // Words of anybody else show at once.
        XCTAssertEqual(book.textCame(key, text: "Salam", atMs: 1000), .show)
        XCTAssertFalse(LargeFileNotices.looksLikeNotice("Update Khandaq"))
        XCTAssertFalse(LargeFileNotices.looksLikeNotice("\u{2068}x\u{2069} hello"))
        XCTAssertTrue(LargeFileNotices.looksLikeNotice(notice))

        // Its BEGIN not here yet: held; it comes within 10 s: hidden then.
        XCTAssertEqual(book.textCame(key, text: notice, atMs: 1000), .hold)
        book.beginCame(key, atMs: 5000)
        XCTAssertEqual(book.release(key, textAtMs: 1000), .hide)
        // A BEGIN before the text: hidden at once.
        XCTAssertEqual(book.textCame(key, text: notice, atMs: 6000), .hide)

        // Another file's notice whose BEGIN never comes: shown 10 s after it came.
        let other = LargeFileNotices.key(group: "AB12", sender: "CD34", noticeHash: Data(repeating: 7, count: 8))
        XCTAssertEqual(book.textCame(other, text: notice, atMs: 1000), .hold)
        XCTAssertEqual(book.release(other, textAtMs: 1000), .show)
        // Its BEGIN later than 10 s after the text: the text showed.
        book.beginCame(other, atMs: 11_001)
        XCTAssertEqual(book.release(other, textAtMs: 1000), .show)
    }

    func testANoticeHistoryBringsIsHiddenWhenItsBeginCameAlsoInARunBefore() {
        var kept: Set<String> = []
        let book = LargeFileNotices()
        book.store = { kept.insert($0) }
        let key = LargeFileNotices.key(group: "g", sender: "s", noticeHash: Data(repeating: 1, count: 8))
        XCTAssertEqual(book.syncedTextCame(key, text: notice), .show)
        book.beginCame(key, atMs: 1)
        XCTAssertEqual(kept, [key])
        XCTAssertEqual(book.syncedTextCame(key, text: notice), .hide)
        XCTAssertEqual(book.syncedTextCame(key, text: "Salam"), .show)

        // After a restart the book is empty; the store remembers.
        let next = LargeFileNotices()
        next.storedHas = { kept.contains($0) }
        XCTAssertEqual(next.syncedTextCame(key, text: notice), .hide)
        XCTAssertEqual(next.textCame(key, text: notice, atMs: 50_000), .hide)
    }

    func testTheBookKeepsTheNewestBeginsOfARun() {
        let book = LargeFileNotices()
        for index in 0...LargeFileNotices.remembered {
            book.beginCame("k\(index)", atMs: Int64(index))
        }
        XCTAssertEqual(book.syncedTextCame("k0", text: notice), .show)
        XCTAssertEqual(book.syncedTextCame("k\(LargeFileNotices.remembered)", text: notice), .hide)
    }
}
