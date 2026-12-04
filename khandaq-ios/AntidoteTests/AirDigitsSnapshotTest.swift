// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
@testable import Antidote

/// KHANDAQ (UX-1, CNT-10; design/DESIGN.md, Digits): the numbers of the log and of the list in an
/// Arabic session, as an Arabic phone shows them: from the right, in Arabic-Indic digits, each in the light ("light")
/// and in the dark ("dark"). The words come from the app as the screens write them, so a number that stays in 0 to 9
/// shows here.
class AirDigitsSnapshotTest: CellSnapshotTest {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    /// 18:05 on 2 November 2026, nine days before `now`.
    private var evening: Date {
        return Calendar.current.date(from: DateComponents(year: 2026, month: 11, day: 2, hour: 18, minute: 5))!
    }

    private var now: Date {
        return evening.addingTimeInterval(9 * 86400)
    }

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        // After the base pinned English: the words, the digits and the direction of an Arabic session.
        AppLanguage.set("ar")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    /// Our entry under the mark of its day, with its time and the mark of seen.
    func testAnEntryOfTheLog() {
        let model = AirEntryTextCellModel()
        model.message = "نلتقي عند البوابة"
        model.timeText = DateFormatter(type: .time).string(from: evening)
        model.status = .seen
        model.isOutgoing = true
        model.dateSeparator = AirDayMark.text(for: evening, now: now, locale: AppLanguage.locale)
        verifyPair {
            let cell = AirEntryTextCell()
            cell.forceRightToLeft()
            cell.setupWithTheme(theme, model: model)
            return cell
        }
    }

    /// A call of 2 minutes 17 seconds, with its time.
    func testACallOfTheLog() {
        let model = ChatOutgoingCallCellModel()
        model.timeText = DateFormatter(type: .time).string(from: evening)
        model.callDuration = 137
        model.answered = true
        verifyPair {
            let cell = ChatOutgoingCallCell()
            cell.forceRightToLeft()
            cell.setupWithTheme(theme, model: model)
            return cell
        }
    }

    /// A group with 6 online, 2 messages in transit and 12 unread, and the time of its last message.
    func testARowOfTheList() {
        let row = AirEntry(id: "g1", kind: .group, title: "دروس الجمعة", reach: .group(online: 6), preview: "نلتقي عند البوابة",
                           previewStyle: .message, lastDelivery: .transit, timeText: DateFormatter(type: .time).string(from: evening),
                           activity: 1, transitCount: 2, unreadCount: 12, isFavorite: false, avatarData: nil, tone: 2)
        verifyPair {
            let cell = AirRowCell(style: .default, reuseIdentifier: nil)
            cell.forceRightToLeft()
            cell.configure(with: row, photo: nil)
            return cell
        }
    }

    /// The row, made and filled by `make` from the right, on the ground of the log in the light and in the dark.
    private func verifyPair(_ make: () -> UITableViewCell, file: StaticString = #filePath, line: UInt = #line) {
        verifyOnTheLog(make(), style: .light, identifier: "light", file: file, line: line)
        verifyOnTheLog(make(), style: .dark, identifier: "dark", file: file, line: line)
    }
}
