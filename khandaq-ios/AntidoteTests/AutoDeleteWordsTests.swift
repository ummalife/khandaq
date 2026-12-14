// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 31, docs/AUTO-DELETE.md sections 1, 5, 9 and 10): what the person sees of auto-delete on iOS: a period's
/// name in the plural forms and digits of the app's language, the time left under the menu of a message, the service
/// lines with the person's name isolated, the choices of a timer (Off, 1 hour, 1 day, 1 week, 1 month, Other period) and
/// their notes, the small timer of the header and what a screen reader says of it, and the picker of Apply to chats.
final class AutoDeleteWordsTests: XCTestCase {
    private var savedLanguage: Any?
    private let theirKey = String(repeating: "B", count: 64)

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        AppLanguage.set("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        super.tearDown()
    }

    // MARK: - Words (sections 1 and 9)

    func testAPeriodIsNamedByItsLargestUnit() {
        XCTAssertEqual(AutoDeleteWords.name(0), "Off")
        XCTAssertEqual(AutoDeleteWords.name(kOCTAutoDeleteHour), "1 hour")
        XCTAssertEqual(AutoDeleteWords.name(6 * kOCTAutoDeleteHour), "6 hours")
        XCTAssertEqual(AutoDeleteWords.name(36 * kOCTAutoDeleteHour), "36 hours")
        XCTAssertEqual(AutoDeleteWords.name(2 * kOCTAutoDeleteDay), "2 days")
        XCTAssertEqual(AutoDeleteWords.name(kOCTAutoDeleteWeek), "1 week")
        XCTAssertEqual(AutoDeleteWords.name(4 * kOCTAutoDeleteWeek), "4 weeks")
        XCTAssertEqual(AutoDeleteWords.name(2 * kOCTAutoDeleteMonth), "2 months")
        XCTAssertEqual(AutoDeleteWords.name(kOCTAutoDeleteYear), "1 year")
        XCTAssertEqual(AutoDeleteWords.name(90 * kOCTAutoDeleteMinute), "90 minutes")
    }

    func testThePluralFormsAndDigitsOfTheLanguage() {
        AppLanguage.set("ru")
        XCTAssertEqual(AutoDeleteWords.name(2 * kOCTAutoDeleteDay), "2 дня")
        XCTAssertEqual(AutoDeleteWords.name(5 * kOCTAutoDeleteDay), "5 дней")
        XCTAssertEqual(AutoDeleteWords.name(kOCTAutoDeleteWeek), "1 неделя")
        XCTAssertEqual(AutoDeleteWords.name(0), "Выкл.")
        AppLanguage.set("ar")
        XCTAssertEqual(AutoDeleteWords.name(6 * kOCTAutoDeleteHour), "\u{0666} ساعات")
        XCTAssertEqual(AutoDeleteWords.name(kOCTAutoDeleteHour), "ساعة واحدة")
    }

    func testTheTimeLeftUnderTheMenu() throws {
        let now = Date(timeIntervalSince1970: 1_797_156_000)
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        XCTAssertEqual(AutoDeleteWords.remaining(expiresMs: nowMs + 601_200_000, now: now), "Deletes in 6 days")
        XCTAssertEqual(AutoDeleteWords.remaining(expiresMs: nowMs + 86_399_000, now: now), "Deletes in 23 hours")
        XCTAssertEqual(AutoDeleteWords.remaining(expiresMs: nowMs + 1_000, now: now), "Deletes in 1 minute")

        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        XCTAssertNil(AutoDeleteWords.menuLine(of: message, now: now), "a message without an end has no line")
        message.autoDeleteExpires = nowMs + 3_600_000
        XCTAssertEqual(AutoDeleteWords.menuLine(of: message, now: now), "Deletes in 1 hour")
        message.autoDeleteExpires = nowMs
        XCTAssertNil(AutoDeleteWords.menuLine(of: message, now: now), "past its end it is shown nowhere")
    }

    func testTheHeadersTimerIsSpoken() {
        XCTAssertEqual(AutoDeleteWords.spoken(kOCTAutoDeleteWeek), "Auto-delete: 1 week")
        let title = ChatPrivateTitleView()
        title.configure(name: "Amina", style: .person(initials: "A", tone: 0), photo: nil)
        XCTAssertNil(title.accessibilityValue)
        title.setAutoDelete(period: kOCTAutoDeleteWeek)
        XCTAssertEqual(title.accessibilityValue, "Auto-delete: 1 week")
        XCTAssertEqual(title.autoDeletePeriod, kOCTAutoDeleteWeek)
        let mark = title.subviews.first { $0.accessibilityIdentifier == "air.chat.title.autodelete" }
        XCTAssertEqual(mark?.isHidden, false, "the small timer shows while the timer is on")
        title.setAutoDelete(period: 0)
        XCTAssertNil(title.accessibilityValue)
        XCTAssertEqual(mark?.isHidden, true)
    }

    // MARK: - Service lines (sections 5.1 rule 8 and 5.2 rule 3)

    func testTheServiceLinesInTheAppsWords() {
        XCTAssertEqual(line(kOCTAutoDeleteLineOurSet, kOCTAutoDeleteWeek).text, "You set messages to auto-delete after 1 week.")
        XCTAssertEqual(line(kOCTAutoDeleteLineOurOff, 0).text, "You turned off auto-delete.")
        XCTAssertEqual(line(kOCTAutoDeleteLineOurDefault, kOCTAutoDeleteDay).text,
                       "Your default timer applies here: new messages are deleted 1 day after they are sent.")
        XCTAssertEqual(line(kOCTAutoDeleteLineOwnSet, 6 * kOCTAutoDeleteHour).text,
                       "Your messages in this group are deleted 6 hours after they are sent.")

        // The person's name stands in an isolate of its own, where the template puts it.
        let theirs = line(kOCTAutoDeleteLineTheirSet, kOCTAutoDeleteHour)
        XCTAssertEqual(theirs.text, "\u{2068}Amina\u{2069} set messages to auto-delete after 1 hour.")
        XCTAssertEqual(theirs.names.map { $0.key }, [theirKey])
        XCTAssertEqual(line(kOCTAutoDeleteLineTheirOff, 0).text, "\u{2068}Amina\u{2069} turned off auto-delete.")

        AppLanguage.set("ru")
        XCTAssertEqual(line(kOCTAutoDeleteLineTheirSet, 2 * kOCTAutoDeleteDay).text,
                       "\u{2068}Amina\u{2069} включил(а) автоудаление сообщений: 2 дня.")
    }

    func testARowOfATimerIsDrawnFromItsPayload() throws {
        let text = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "You set messages to auto-delete after 1 week."
        text.groupSystemPayload = "{\"autoDelete\":\"ourSet\",\"period\":3600}"
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.groupSystemMessage = true
        message.messageText = text
        XCTAssertEqual(AirSystemLine.of(message).text, "You set messages to auto-delete after 1 hour.",
                       "drawn from the payload in the app's words, not from the English it was stored with")
        AppLanguage.set("zh")
        XCTAssertEqual(AirSystemLine.of(message).text, "你将消息设置为 1 小时后自动删除。")
    }

    // MARK: - The choices (section 9 rule 2)

    func testTheFirstPageOfTheChoices() {
        let page = AutoDeleteChoicesController(title: "Auto-delete messages", held: kOCTAutoDeleteWeek,
                                               notes: AutoDeleteNotes.person(.waiting, personName: "Amina"))
        page.loadViewIfNeeded()
        XCTAssertEqual(page.periods, [0, kOCTAutoDeleteHour, kOCTAutoDeleteDay, kOCTAutoDeleteWeek, kOCTAutoDeleteMonth])
        XCTAssertEqual(page.rows.map { $0.accessibilityLabel ?? "" }, ["Off", "1 hour", "1 day", "1 week", "1 month"])
        XCTAssertEqual(page.rows.map { $0.isSelected }, [false, false, false, true, false])
        XCTAssertEqual(page.otherRow?.accessibilityLabel, "Other period")
        XCTAssertEqual(page.otherRow?.isSelected, false)
        XCTAssertEqual(AutoDeleteNotes.person(.waiting, personName: "Amina"), [
            "Applies to new messages in this chat, for both of you. Messages sent before stay.",
            "\u{2068}Amina\u{2069} gets this when they are online.",
            "Older versions of Khandaq and other Tox apps keep the messages.",
        ])
        XCTAssertEqual(AutoDeleteNotes.pending(.unsupported, personName: "Amina"),
                       "\u{2068}Amina\u{2069}'s app does not support auto-delete: messages stay on their device.")
        XCTAssertNil(AutoDeleteNotes.pending(.confirmed, personName: "Amina"))

        // A period only Other period has is held there.
        let other = AutoDeleteChoicesController(title: "", held: 6 * kOCTAutoDeleteHour, notes: [])
        other.loadViewIfNeeded()
        XCTAssertEqual(other.rows.filter { $0.isSelected }.count, 0)
        XCTAssertEqual(other.otherRow?.isSelected, true)
    }

    func testOtherPeriodListsAPeriodNoListHasFirst() {
        let other = OCTAutoDelete.other.map { $0.int64Value }
        XCTAssertEqual(AutoDeleteChoicesController.otherPeriods(held: kOCTAutoDeleteWeek), other)
        XCTAssertEqual(AutoDeleteChoicesController.otherPeriods(held: 90 * kOCTAutoDeleteMinute),
                       [90 * kOCTAutoDeleteMinute] + other, "one a later version chose stands chosen under its name")
        XCTAssertEqual(AutoDeleteWords.name(other.first ?? 0), "2 hours")
        XCTAssertEqual(AutoDeleteWords.name(other.last ?? 0), "1 year")
    }

    func testAPickIsToldOnceAndOnlyForAnotherPeriod() {
        let navigation = UINavigationController(rootViewController: UIViewController())
        let opener = navigation.viewControllers[0]
        var told: [Int64] = []
        let page = AutoDeleteChoicesController(title: "", held: kOCTAutoDeleteDay, notes: [])
        page.onChoose = { told.append($0) }
        page.show(from: opener)
        page.loadViewIfNeeded()
        page.pick(kOCTAutoDeleteDay)
        XCTAssertEqual(told, [], "the period held changes nothing")
        page.pick(kOCTAutoDeleteHour)
        XCTAssertEqual(told, [kOCTAutoDeleteHour])
    }

    // MARK: - Apply to chats (section 10 rule 3)

    func testApplyToChatsUsesThePickerWithItsOwnVerb() {
        let chats = [ForwardTargets.Chat(id: "a", kind: .person, title: "Amina", pinned: false, pinIndex: -1, latestMs: 1,
                                         refusal: "", gone: .none)]
        let picker = ForwardPicker(title: "Apply to chats", chats: chats, tiles: [:], privateOf: nil,
                                   actionTitle: "Apply", chosen: { _, _ in })
        picker.loadViewIfNeeded()
        picker.tap(chats[0])
        let send = picker.view.viewWithIdentifier("forward.send") as? UIButton
        XCTAssertEqual(send?.title(for: .normal), "Apply")
        XCTAssertEqual(picker.view.viewWithIdentifier("forward.comment")?.isHidden, true, "nothing is written with it")
    }

    // MARK: - Helpers

    private func line(_ key: String, _ period: Int64) -> AirSystemLine {
        return AutoDeleteWords.systemLine(key, period: period, personName: "Amina", personKey: theirKey)
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        return try GroupTestBed.appClass(name, as: type)
    }

    // MARK: - A service line in the chat (found by hand, 14.12.2026)

    /// The log of a chat with a person is a table turned over, each row turned back: a service line of the timer too,
    /// which stood upside down.
    func testAServiceLineStandsTheRightWayUpInTheChat() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("autodelete-line-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer {
            try? FileManager.default.removeItem(at: directory)
        }
        let realmManager = try XCTUnwrap(try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = theirKey
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let realm: RLMRealm = realmManager.realm
        let start: TimeInterval = 1_800_000_000
        realm.beginWriteTransaction()
        for (index, line) in [(false, "Salam"), (true, "You set messages to auto-delete after 1 minute.")].enumerated() {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = chat.uniqueIdentifier
            message.dateInterval = start + 60 * TimeInterval(index)
            message.sortTimestamp = message.dateInterval
            message.groupSystemMessage = line.0
            let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = line.1
            text.isDelivered = true
            if line.0 {
                text.groupSystemPayload = "{\"autoDelete\":\"ourSet\",\"period\":60}"
            }
            message.messageText = text
            realm.add(message)
        }
        chat.lastReadDateInterval = start + 600
        try realm.commitWriteTransaction()

        let user = OCTSubmanagerUserMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let delegate = QuietAutoDeleteConversation()
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerChats: chats,
                                           submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                           delegate: delegate)
        screen.loadViewIfNeeded()
        screen.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        screen.view.layoutIfNeeded()
        let table = try XCTUnwrap(firstTable(in: screen.view), "the conversation has no log")
        XCTAssertEqual(table.transform.d, -1, "the log is turned over")
        let source = try XCTUnwrap(table.dataSource)
        var lines = 0
        for row in 0..<table.numberOfRows(inSection: 0) {
            let cell = source.tableView(table, cellForRowAt: IndexPath(row: row, section: 0))
            if cell is AirSystemLineCell {
                lines += 1
                XCTAssertEqual(cell.transform, table.transform, "the line is turned back as every row is")
            }
        }
        XCTAssertEqual(lines, 1)
        withExtendedLifetime([realmManager, chats, objects, files, user, delegate] as [AnyObject]) {}
    }

    private func firstTable(in view: UIView) -> UITableView? {
        for subview in view.subviews {
            if let match = subview as? UITableView ?? firstTable(in: subview) {
                return match
            }
        }
        return nil
    }
}

private extension UIView {
    func viewWithIdentifier(_ identifier: String) -> UIView? {
        if accessibilityIdentifier == identifier {
            return self
        }
        for view in subviews {
            if let found = view.viewWithIdentifier(identifier) {
                return found
            }
        }
        return nil
    }
}

private final class QuietAutoDeleteConversation: ChatPrivateControllerDelegate {
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {}
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}
