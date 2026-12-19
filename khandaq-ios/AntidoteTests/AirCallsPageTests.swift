// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (redesign v2, C07 `calls`; on Android AirCallsPageTest): the page of the Calls tab. Its rows are the calls
/// with people the conversations keep, newest first, with the person the chat list shows; a row says the call as the
/// kit does and opens the conversation; a day is a card under its mark; no call says "No calls yet".
final class AirCallsPageTests: XCTestCase {
    private let start: TimeInterval = 1_800_000_000
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var savedLanguage: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        AppLanguage.set("en")
    }

    override func tearDown() {
        kept.removeAll()
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories.removeAll()
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    private func person(_ key: String, _ name: String) -> AirContactPerson {
        return AirContactPerson(publicKey: key, name: name, reach: .away(secondsAgo: 600), avatarData: nil, tone: 2)
    }

    private func entry(_ id: String, key: String, at date: TimeInterval, outcome: AirCallsHistoryRows.Outcome,
                       outgoing: Bool = false, duration: TimeInterval = 0) -> AirCallsHistoryRows.Entry {
        return AirCallsHistoryRows.Entry(id: id, chatId: "chat-" + key, personKey: key, date: Date(timeIntervalSince1970: date),
                                         outgoing: outgoing, outcome: outcome, duration: duration)
    }

    /// The calls with the people the profile holds, newest first; a call with a person it does not hold is left out.
    func testTheRowsAreTheCallsWithThePeopleNewestFirst() {
        let people = AirCallsPageReading.people([person("AA11", "Amina"), person("bb22", "Yusuf")])
        let entries = [entry("1", key: "aa11", at: start, outcome: .missed),
                       entry("2", key: "BB22", at: start + 60, outcome: .answered, duration: 252),
                       entry("3", key: "CC33", at: start + 120, outcome: .noAnswer, outgoing: true)]
        let rows = AirCallsPageReading.rows(entries, people: people)
        XCTAssertEqual(rows.map { $0.entry.id }, ["2", "1"])
        XCTAssertEqual(rows.map { $0.person.name }, ["Yusuf", "Amina"])
    }

    /// A row as the kit draws it: a missed call in the danger colour with its own glyph and no length; an answered one in
    /// the second ink with its length apart; VoiceOver hears the name, the words, the length and the time.
    func testARowSaysTheCallAsTheKitDoes() {
        let missed = AirCallRow(row: AirCallsPageRow(entry: entry("1", key: "AA11", at: start, outcome: .missed),
                                                     person: person("AA11", "Amina")),
                                photo: nil, time: "12:41")
        XCTAssertEqual(missed.nameLabel.text, "Amina")
        XCTAssertEqual(missed.wordsLabel.text, String(localized: "air_call_missed"))
        XCTAssertEqual(missed.wordsLabel.textColor, KQColor.danger)
        XCTAssertTrue(missed.lengthLabel.isHidden)
        XCTAssertEqual(missed.timeLabel.text, "12:41")
        XCTAssertEqual(missed.accessibilityLabel,
                       NameDisplay.spokenName("Amina") + ", " + String(localized: "air_call_missed") + ", 12:41")
        XCTAssertTrue(missed.accessibilityTraits & UIAccessibilityTraitButton != 0)

        let answered = AirCallRow(row: AirCallsPageRow(entry: entry("2", key: "BB22", at: start, outcome: .answered,
                                                                    outgoing: true, duration: 252),
                                                       person: person("BB22", "Yusuf")),
                                  photo: nil, time: "18:30")
        XCTAssertEqual(answered.wordsLabel.text, String(localized: "air_call_outgoing"))
        XCTAssertEqual(answered.wordsLabel.textColor, KQColor.ink2)
        XCTAssertFalse(answered.lengthLabel.isHidden)
        XCTAssertEqual(answered.lengthLabel.text, ForwardHeaders.dot + "4:12", "the length after the app's separator")
        let heard = [NameDisplay.spokenName("Yusuf"), String(localized: "air_call_outgoing"), "4:12", "18:30"]
        XCTAssertEqual(answered.accessibilityLabel, heard.joined(separator: ", "), "VoiceOver hears the length alone")
        XCTAssertEqual(AirCallRow.glyphName(.missed), "phone-missed")
        XCTAssertEqual(AirCallRow.glyphName(.incoming), "phone-incoming")
        XCTAssertEqual(AirCallRow.glyphName(.outgoing), "phone-outgoing")
        for name in ["phone-missed", "phone-incoming", "phone-outgoing"] {
            XCTAssertNotNil(AirIcon.image(name), name)
        }
    }

    /// KHANDAQ (19.12.2026, the RTL audit): in Arabic the line of an answered call reads, from the right, the words, the
    /// dot and the length: the label of the length runs right to left (AirCallsHistoryRows.lengthShown). With
    /// KQ_RTL_SHOTS set the row is drawn into that folder as it is and as it was, its length without the mark.
    func testARowInArabicReadsTheWordsTheDotAndTheLengthFromTheRight() throws {
        AppLanguage.set("ar")
        let row = AirCallRow(row: AirCallsPageRow(entry: entry("2", key: "BB22", at: start, outcome: .answered,
                                                               duration: 725),
                                                  person: person("BB22", "يوسف")),
                             photo: nil, time: "١٨:٣٠")
        XCTAssertEqual(row.lengthLabel.text, "\u{200F}" + ForwardHeaders.dot + "١٢:٠٥")
        guard let folder = ProcessInfo.processInfo.environment["KQ_RTL_SHOTS"], !folder.isEmpty else {
            return
        }
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 120))
        window.semanticContentAttribute = .forceRightToLeft
        AppLanguage.applyDirection(to: window, language: "ar")
        for (name, length) in [("after", row.lengthLabel.text ?? ""), ("before", ForwardHeaders.dot + "١٢:٠٥")] {
            let shown = AirCallRow(row: AirCallsPageRow(entry: entry("2", key: "BB22", at: start, outcome: .answered,
                                                                     duration: 725),
                                                        person: person("BB22", "يوسف")),
                                   photo: nil, time: "١٨:٣٠")
            shown.lengthLabel.text = length
            window.subviews.forEach { $0.removeFromSuperview() }
            window.addSubview(shown)
            findAll(UIView.self, in: shown).forEach { $0.semanticContentAttribute = .forceRightToLeft }
            shown.semanticContentAttribute = .forceRightToLeft
            shown.frame = CGRect(x: 0, y: 0, width: 390, height: 120)
            shown.backgroundColor = .white
            shown.setNeedsLayout()
            shown.layoutIfNeeded()
            let image = UIGraphicsImageRenderer(bounds: shown.bounds).image { _ in
                shown.drawHierarchy(in: shown.bounds, afterScreenUpdates: true)
            }
            let data = try XCTUnwrap(UIImagePNGRepresentation(image))
            try data.write(to: URL(fileURLWithPath: folder).appendingPathComponent("calls-row-ar-\(name).png"))
        }
    }

    /// The page reads the calls of a profile: the ones with a person, by day, each day a card under its mark; a group's
    /// call and one in Saved Messages are not there; a tap opens the person's conversation; with none it says so.
    func testThePageShowsTheCallsByDayAndOpensTheChat() throws {
        let (objects, realm, amina, chat) = try profile()
        let empty = AirCallsPage(objects: objects)
        empty.loadViewIfNeeded()
        XCTAssertTrue(empty.shown.isEmpty)
        XCTAssertEqual((findAll(UILabel.self, in: empty.view).first { $0.accessibilityIdentifier == "air.calls.empty" })?.text,
                       String(localized: "air_calls_empty"))

        realm.beginWriteTransaction()
        let now = Date().timeIntervalSince1970
        realm.add(try call(in: chat, from: amina, at: now - 60, answered: false))
        realm.add(try call(in: chat, from: nil, at: now - 26 * 3600, answered: true, duration: 252))
        let group = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        group.isGroup = true
        realm.add(group)
        realm.add(try call(in: group, from: nil, at: now - 30, answered: true, duration: 10))
        try realm.commitWriteTransaction()

        let page = AirCallsPage(objects: objects)
        var opened: [String] = []
        page.onOpenChat = { opened.append($0) }
        page.loadViewIfNeeded()
        XCTAssertEqual(page.shown.count, 2, "the calls with Amina, not the group's")
        XCTAssertEqual(page.shown.first?.entry.outcome, .missed, "the newest first")
        let rows = findAll(AirCallRow.self, in: page.view)
        XCTAssertEqual(rows.count, 2)
        let days = findAll(UIView.self, in: page.view).filter { $0.accessibilityIdentifier == "air.calls.day" }
        XCTAssertEqual(days.count, 2, "today and an earlier day are two cards")
        rows.first?.sendActions(for: .touchUpInside)
        XCTAssertEqual(opened, [amina.publicKey])
        XCTAssertEqual(page.title, String(localized: "air_settings_calls"))
    }

    /// KHANDAQ (as Android's 145651cb5): the bar's "+" is New call, said by VoiceOver, and a tap asks for it; its words
    /// are in the four languages of the truth.
    func testTheBarsPlusIsNewCall() throws {
        let page = AirCallsPage(objects: nil)
        var asked = 0
        page.onNewCall = { asked += 1 }
        page.loadViewIfNeeded()
        let plus = try XCTUnwrap(page.navigationItem.rightBarButtonItem)
        XCTAssertEqual(plus.accessibilityIdentifier, "air.calls.new")
        XCTAssertEqual(plus.accessibilityLabel, String(localized: "air_call_new"))
        XCTAssertEqual(plus.title, String(localized: "air_call_new"))
        let target = try XCTUnwrap(plus.target as? NSObject)
        target.perform(try XCTUnwrap(plus.action))
        XCTAssertEqual(asked, 1)
        let words = ["en": "New call", "ru": "\u{041D}\u{043E}\u{0432}\u{044B}\u{0439} \u{0437}\u{0432}\u{043E}\u{043D}\u{043E}\u{043A}"]
        for (language, text) in words {
            AppLanguage.set(language)
            XCTAssertEqual(String(localized: "air_call_new"), text, language)
        }
        AppLanguage.set("en")
    }

    /// New call opens the conversation, which places an audio call as its own call button does, once, as it comes on
    /// the screen; on the screen already, at once.
    func testNewCallPlacesTheCallOnceTheConversationIsShown() throws {
        let (objects, realm, amina, chat) = try profile()
        // Online, so the call goes without the question for someone offline (requestCall reads isConnected).
        realm.beginWriteTransaction()
        amina.connectionStatus = .UDP
        amina.isConnected = true
        try realm.commitWriteTransaction()
        let spy = CallSpy()
        let user = OCTSubmanagerUserMock()
        user.publicKey = String(repeating: "C0DE", count: 16)
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        kept += [spy, user, chats, files]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(), chat: chat, submanagerChats: chats,
                                           submanagerObjects: objects, submanagerFiles: files, submanagerUser: user,
                                           delegate: spy)
        kept.append(screen)
        screen.loadViewIfNeeded()
        screen.startAudioCallWhenShown()
        XCTAssertEqual(spy.calls, [], "the call went before the conversation was shown")
        screen.viewDidAppear(false)
        XCTAssertEqual(spy.calls, [false], "the conversation did not place the audio call as it came")
        screen.viewDidAppear(false)
        XCTAssertEqual(spy.calls, [false], "the call went again")
        screen.startAudioCallWhenShown()
        XCTAssertEqual(spy.calls, [false, false], "on the screen the call goes at once")
    }

    // MARK: - The profile

    private func profile() throws -> (OCTSubmanagerObjects, RLMRealm, OCTFriend, OCTChat) {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("calls-page-\(UUID().uuidString)",
                                                                                      isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let managerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(managerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                           encryptionKey: nil))
        kept.append(realmManager)
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = String(repeating: "B2", count: 28) + "BBBB0002"
        friend.capabilities2 = ""
        realmManager.add(friend)
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept.append(objects)
        return (objects, realmManager.realm, friend, chat)
    }

    private func call(in chat: OCTChat, from person: OCTFriend?, at date: TimeInterval, answered: Bool,
                      duration: TimeInterval = 0) throws -> OCTMessageAbstract {
        let call = try GroupTestBed.appClass("OCTMessageCall", as: OCTMessageCall.Type.self).init()
        call.callEvent = answered ? .answered : .unanswered
        call.callDuration = duration
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        message.senderUniqueIdentifier = person?.uniqueIdentifier
        message.messageCall = call
        return message
    }

    private func findAll<T: UIView>(_ type: T.Type, in view: UIView) -> [T] {
        var found: [T] = []
        if let one = view as? T {
            found.append(one)
        }
        for child in view.subviews {
            found += findAll(type, in: child)
        }
        return found
    }
}

/// The conversation's delegate, which remembers the calls it was asked for (video or not).
private final class CallSpy: ChatPrivateControllerDelegate {
    var calls: [Bool] = []
    func chatPrivateControllerWillAppear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerWillDisappear(_ controller: ChatPrivateController) {}
    func chatPrivateControllerCallToChat(_ controller: ChatPrivateController, enableVideo: Bool) {
        calls.append(enableVideo)
    }
    func chatPrivateControllerShowQuickLookController(_ controller: ChatPrivateController,
                                                      dataSource: QuickLookPreviewControllerDataSource,
                                                      selectedIndex: Int) {}
    func chatPrivateControllerShowFriendProfile(_ controller: ChatPrivateController, forFriend friend: OCTFriend) {}
    func chatPrivateControllerShowAttachments(_ controller: ChatPrivateController, forChat chat: OCTChat) {}
    func chatPrivateControllerRemoveContact(_ controller: ChatPrivateController, friend: OCTFriend) {}
}
