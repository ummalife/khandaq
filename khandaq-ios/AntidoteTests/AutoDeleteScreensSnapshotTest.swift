// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (MSG-34, the owner's task 31; docs/AUTO-DELETE.md sections 5, 9 and 10): auto-delete on the screens of the
/// redesign v2, in the light, in the dark and in an Arabic session:
/// - a person's profile: the row Auto-delete messages on the card of Notifications and Wallpaper, and under the card the
///   note of our change that waits for the person (section 11 rule 3);
/// - the choices of a chat with a person, with the notes of a person whose app keeps the messages, and Other period
///   opened from them while the chat holds a period no list has, chosen at its top (section 9 rule 2);
/// - Auto-delete my messages in a group's settings (section 9.1);
/// - Settings > Privacy: the default and Apply to chats after Who sees that I'm online, and the choices the default
///   opens, with their notes (section 10);
/// - the small timer at the photo of a chat's header (section 9 rule 3);
/// - "Deletes in 6 days" under the line of delivery in the menu of our message (section 9 rule 4);
/// - the service lines of a chat with a person and of our own timer in a group, and the rows of the chat list whose last
///   entry is a service line (sections 5.1 rule 8 and 5.2 rule 3).
///
/// Where a screen reads a timer, a default or a line from the auto-delete book (OCTAutoDeleteBook), they are the book's
/// in a profile of the test's own; the other screens are given the words the app makes of them (AutoDeleteWords,
/// AutoDeleteNotes). Not throwing tests: the name of a throwing test ends in "AndReturnError:", and its pictures would be
/// named so (a colon no checkout on Windows takes).
final class AutoDeleteScreensSnapshotTest: CellSnapshotTest {
    /// A row of the log of a conversation: a message of ours or of the person, a member's in a group, a service line.
    private enum LogRow {
        case said(String, outgoing: Bool)
        case member(String, author: String, key: String)
        case line(AirSystemLine)
    }

    /// Read receipts and Show that I'm typing, held as a new profile has them (on), whatever the simulator keeps.
    private static let privacyKeys = ["user-info/send-read-receipts", "user-info/send-typing-indicator"]
    /// When the menu of the message opens: the time left is counted from it.
    private static let now = Date(timeIntervalSince1970: 1_797_156_000)
    /// A window the size of the phone the pictures are of.
    private static let phone = CGSize(width: 390, height: 844)
    private static let aminaKey = String(repeating: "1A5A", count: 16)
    private static let yusufKey = String(repeating: "2B6B", count: 16)
    private static let bilalKey = String(repeating: "3C7C", count: 16)
    private static let ourKey = String(repeating: "5E", count: 32)
    private static let groupKey = String(repeating: "7F3A91C0", count: 8)

    private var windows: [UIWindow] = []
    private var directories: [URL] = []
    /// The profiles of the tests and what the screens hold weakly, until the test ends.
    private var kept: [AnyObject] = []
    private var popup: ChatReactionPopup?
    private var directionBefore: [UISemanticContentAttribute] = []
    private var languageBefore: Any?
    private var privacyBefore: [Any?] = []
    private var networkBefore: AirNetworkState?
    private var settingBefore = OnlineSeenBy.everyone
    private var restoredBefore: TimeInterval = 0

    override func setUp() {
        super.setUp()
        // The theme of the system and the regular list, as before a profile opens (AirGroupScreensSnapshotTest).
        ThemeAppearance.closeProfile()
        directionBefore = [TestViewDirection.views, TestViewDirection.tables, TestViewDirection.collections,
                           TestViewDirection.bars]
        languageBefore = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        privacyBefore = AutoDeleteScreensSnapshotTest.privacyKeys.map { UserDefaults.standard.object(forKey: $0) }
        for key in AutoDeleteScreensSnapshotTest.privacyKeys {
            UserDefaults.standard.removeObject(forKey: key)
        }
        // The line under a name and who is online follow our own node: the same in every run.
        networkBefore = AirSelfNetwork.state
        AirSelfNetwork.update(.direct)
        settingBefore = OnlineSeenNow.setting
        restoredBefore = OnlineSeenNow.restoredAt
        OnlineSeenNow.update(setting: .everyone, restoredAt: 0)
    }

    override func tearDown() {
        popup?.dismiss(animated: false)
        popup = nil
        // The screens go before the profiles they read.
        for window in windows {
            window.isHidden = true
            window.rootViewController = nil
        }
        windows = []
        kept = []
        for directory in directories {
            try? FileManager.default.removeItem(at: directory)
        }
        directories = []
        restoreDirections()
        UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
        for (key, value) in zip(AutoDeleteScreensSnapshotTest.privacyKeys, privacyBefore) {
            UserDefaults.standard.set(value, forKey: key)
        }
        if let network = networkBefore {
            AirSelfNetwork.update(network)
        }
        OnlineSeenNow.update(setting: settingBefore, restoredAt: restoredBefore)
        super.tearDown()
    }

    // MARK: - A chat with a person

    /// The person's profile: Auto-delete messages at 1 week between Notifications and Wallpaper on their card, and under
    /// the card, after the note of the notifications, that Amina gets our change when they are online.
    func testTheProfileOfAPersonWithTheRowAndItsNoteWhileOurChangeWaits() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyProfile(english: true, style: style, identifier: name(style))
        }
        inArabic {
            verifyProfile(english: false, style: .light, identifier: "arabic", rightToLeft: true)
        }
    }

    /// The choices the row opens: Off, 1 hour, 1 day, 1 week held, 1 month and Other period; under them that the timer is
    /// for both of you, that Amina's app does not support auto-delete, and that older apps keep the messages.
    func testTheChoicesOfAChatWithAPersonWhoseAppKeepsTheMessages() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyScreen(style: style, identifier: name(style)) {
                self.personChoices(name: "Amina", held: kOCTAutoDeleteWeek)
            }
        }
        inArabic {
            verifyScreen(style: .light, identifier: "arabic", rightToLeft: true) {
                self.personChoices(name: "أمينة", held: kOCTAutoDeleteWeek)
            }
        }
    }

    /// Other period, opened from the choices while the chat holds 10 days, which no list has (another app chose it): 10
    /// days chosen at the top of the longer list.
    func testOtherPeriodWithAPeriodNoListHasChosenAtItsTop() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyOtherPeriod(name: "Amina", style: style, identifier: name(style))
        }
        inArabic {
            verifyOtherPeriod(name: "أمينة", style: .light, identifier: "arabic", rightToLeft: true)
        }
    }

    /// The header of the chat: the small timer on its plate at the top end corner of the photo, the dot of the person
    /// online at the bottom end one; a screen reader says the timer after the presence.
    func testTheSmallTimerAtThePhotoOfTheHeader() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyTitle(english: true, style: style, identifier: name(style))
        }
        inArabic {
            verifyTitle(english: false, style: .light, identifier: "arabic", rightToLeft: true)
        }
    }

    /// The menu of our message with an end: "Deletes in 6 days" on a line of its own under the line of delivery.
    func testTheTimeLeftUnderTheMenuOfOurMessage() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyMenu(english: true, style: style, identifier: name(style))
        }
        inArabic {
            verifyMenu(english: false, style: .light, identifier: "arabic", rightToLeft: true)
        }
    }

    /// The service lines of a chat with a person, quiet lines between the bubbles: Amina's default where the chat began,
    /// our change, theirs, and ours turning it off.
    func testTheLinesOfAChatWithAPerson() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyLog(personLog(english: true), time: "9:41", style: style, identifier: name(style))
        }
        inArabic {
            verifyLog(personLog(english: false), time: "٩:٤١", style: .light, identifier: "arabic", rightToLeft: true)
        }
    }

    // MARK: - A group

    /// A group's settings: Auto-delete my messages at 1 day on a card of its own after Who can write, for a member who
    /// may write.
    func testOurOwnTimerInTheSettingsOfAGroup() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyScreen(style: style, identifier: name(style), height: 1000) {
                self.groupSettings(name: "Book club")
            }
        }
        inArabic {
            verifyScreen(style: .light, identifier: "arabic", rightToLeft: true, height: 1000) {
                self.groupSettings(name: "نادي الكتاب")
            }
        }
    }

    /// Our own timer in a group's log, which stands on this device alone: the default where we joined, a change and
    /// turning it off, between the members' messages.
    func testTheLinesOfOurOwnTimerInAGroup() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyLog(groupLog(english: true), group: true, time: "9:41", style: style, identifier: name(style))
        }
        inArabic {
            verifyLog(groupLog(english: false), group: true, time: "٩:٤١", style: .light, identifier: "arabic",
                      rightToLeft: true)
        }
    }

    // MARK: - Settings > Privacy

    /// Privacy: the default timer of new chats at 1 week and Apply to chats on a card of their own after Who sees that I'm
    /// online, and the note of what the default applies to.
    func testTheDefaultInPrivacyAfterWhoSeesThatImOnline() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyScreen(style: style, identifier: name(style), height: 1100) {
                self.privacy()
            }
        }
        inArabic {
            verifyScreen(style: .light, identifier: "arabic", rightToLeft: true, height: 1100) {
                self.privacy()
            }
        }
    }

    /// The choices the default opens from Privacy: 1 week held; under them what the default applies to, and that older
    /// apps keep the messages.
    func testTheChoicesOfTheDefault() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyChoicesOfTheDefault(style: style, identifier: name(style))
        }
        inArabic {
            verifyChoicesOfTheDefault(style: .light, identifier: "arabic", rightToLeft: true)
        }
    }

    // MARK: - The chat list

    /// Rows whose last entry is a service line, in the words the log shows: our default in a chat with a new contact, our
    /// change in another, our own timer in a group, and a person turning theirs off.
    func testTheRowsOfTheListWhoseLastEntryIsALine() {
        for style in [UIUserInterfaceStyle.light, .dark] {
            verifyRows(english: true, style: style, identifier: name(style))
        }
        inArabic {
            verifyRows(english: false, style: .light, identifier: "arabic", rightToLeft: true)
        }
    }

    // MARK: - What the pictures are of

    /// The choices of the timer of a chat with a person whose app does not support auto-delete, as the conversation opens
    /// them (ChatPrivateController.openAutoDeleteChoices).
    private func personChoices(name: String, held: Int64) -> AutoDeleteChoicesController {
        return AutoDeleteChoicesController(title: String(localized: "air_autodelete_title"), held: held,
                                           notes: AutoDeleteNotes.person(.unsupported, personName: name))
    }

    /// The settings of a group in a profile of the test's own, where our own timer is 1 day; we are a member.
    private func groupSettings(name: String) -> UIViewController? {
        do {
            let (realmManager, book) = try profile()
            let chat = try group(name, in: realmManager)
            XCTAssertEqual(book.setOwn(period: kOCTAutoDeleteDay, in: chat, byDefault: false), kOCTAutoDeleteLineOwnSet)
            let groups = OCTSubmanagerGroupsMock()
            // The settings hold their submanager weakly.
            kept.append(groups)
            return GroupInfoController(chat: chat, submanagerGroups: groups, autoDelete: book)
        }
        catch {
            XCTFail("the settings of the group did not open: \(error)")
            return nil
        }
    }

    /// Privacy in a profile of the test's own, whose default is 1 week, as Settings opens it.
    private func privacy() -> UIViewController? {
        do {
            let (_, book) = try profile()
            book.defaultPeriod = kOCTAutoDeleteWeek
            let screen = AirPrivacyController()
            screen.autoDeleteBook = book
            return screen
        }
        catch {
            XCTFail("Privacy did not open: \(error)")
            return nil
        }
    }

    /// Amina's chat: their default where the chat began, then our change, theirs, and ours off.
    private func personLog(english: Bool) -> [LogRow] {
        let name = english ? "Amina" : "أمينة"
        func line(_ which: String, _ period: Int64) -> LogRow {
            return .line(AutoDeleteWords.systemLine(which, period: period, personName: name,
                                                    personKey: AutoDeleteScreensSnapshotTest.aminaKey))
        }
        return [
            line(kOCTAutoDeleteLineTheirDefault, kOCTAutoDeleteWeek),
            .said(english ? "Salam! A week is my default." : "السلام عليكم! الأسبوع هو الافتراضي عندي.", outgoing: false),
            .said(english ? "A day is enough for us." : "يكفينا يوم واحد.", outgoing: true),
            line(kOCTAutoDeleteLineOurSet, kOCTAutoDeleteDay),
            .said(english ? "Fine. Six hours for the address." : "حسنًا. ست ساعات للعنوان.", outgoing: false),
            line(kOCTAutoDeleteLineTheirSet, 6 * kOCTAutoDeleteHour),
            .said(english ? "Done, I wrote it down." : "تم، كتبته.", outgoing: true),
            line(kOCTAutoDeleteLineOurOff, 0),
        ]
    }

    /// Book club: our own default where we joined, a change of ours and turning it off, among the members' messages.
    private func groupLog(english: Bool) -> [LogRow] {
        func line(_ which: String, _ period: Int64) -> LogRow {
            return .line(AutoDeleteWords.systemLine(which, period: period, personName: nil, personKey: nil))
        }
        return [
            line(kOCTAutoDeleteLineOwnDefault, kOCTAutoDeleteWeek),
            .member(english ? "Welcome to the club!" : "أهلًا بك في النادي!", author: english ? "Amina" : "أمينة",
                    key: AutoDeleteScreensSnapshotTest.aminaKey),
            .said(english ? "Thank you! A day is enough for mine." : "شكرًا! يكفي يوم لرسائلي.", outgoing: true),
            line(kOCTAutoDeleteLineOwnSet, kOCTAutoDeleteDay),
            .member(english ? "Mine stay." : "رسائلي تبقى.", author: english ? "Bilal" : "بلال",
                    key: AutoDeleteScreensSnapshotTest.bilalKey),
            line(kOCTAutoDeleteLineOwnOff, 0),
        ]
    }

    /// The rows of the list, each made from its chat in a profile of the test's own as the list makes it
    /// (ChatListContent.preview): Yusuf, a new contact, began with our default; we changed Amina's chat to 1 day; our own
    /// timer in Book club is 6 hours. Bilal turned theirs off, in the words a row of that line shows.
    private func lineRows(english: Bool) throws -> [AirEntry] {
        let (realmManager, book) = try profile()
        let yusufName = english ? "Yusuf Karimov" : "يوسف كريموف"
        let aminaName = english ? "Amina Safina" : "أمينة صافينا"
        let clubName = english ? "Book club" : "نادي الكتاب"
        // A contact added here begins with the default (section 10 rule 2).
        book.defaultPeriod = kOCTAutoDeleteWeek
        let (yusuf, yusufChat) = try person(yusufName, key: AutoDeleteScreensSnapshotTest.yusufKey, in: realmManager)
        book.beginWithDefault(in: yusufChat)
        let (amina, aminaChat) = try person(aminaName, key: AutoDeleteScreensSnapshotTest.aminaKey, in: realmManager)
        XCTAssertNotNil(book.change(period: kOCTAutoDeleteDay, in: aminaChat, byDefault: false))
        let club = try group(clubName, in: realmManager)
        XCTAssertEqual(book.setOwn(period: 6 * kOCTAutoDeleteHour, in: club, byDefault: false), kOCTAutoDeleteLineOwnSet)

        let yusufLine = ChatListContent.preview(in: yusufChat, friend: yusuf).text
        let aminaLine = ChatListContent.preview(in: aminaChat, friend: amina).text
        let clubLine = ChatListContent.preview(in: club, friend: nil).text
        func words(_ which: String, _ period: Int64) -> String {
            return AutoDeleteWords.systemLine(which, period: period, personName: nil, personKey: nil).text
        }
        XCTAssertEqual(yusufLine, words(kOCTAutoDeleteLineOurDefault, kOCTAutoDeleteWeek))
        XCTAssertEqual(aminaLine, words(kOCTAutoDeleteLineOurSet, kOCTAutoDeleteDay))
        XCTAssertEqual(clubLine, words(kOCTAutoDeleteLineOwnSet, 6 * kOCTAutoDeleteHour))
        let bilalLine = AutoDeleteWords.systemLine(kOCTAutoDeleteLineTheirOff, period: 0,
                                                   personName: english ? "Bilal" : "بلال",
                                                   personKey: AutoDeleteScreensSnapshotTest.bilalKey).text
        return [
            entry("p1", .direct, yusufName, .direct, preview: yusufLine, time: english ? "12:41" : "١٢:٤١", tone: 0),
            entry("p2", .direct, aminaName, .relay, preview: aminaLine, time: english ? "12:31" : "١٢:٣١", tone: 1),
            entry("g1", .group, clubName, .group(online: 4), preview: clubLine, time: english ? "12:22" : "١٢:٢٢",
                  tone: 2),
            entry("p3", .direct, english ? "Bilal Haddad" : "بلال حداد", .away(secondsAgo: 3_600), preview: bilalLine,
                  time: english ? "8:30" : "٨:٣٠", tone: 3),
        ]
    }

    private func entry(_ id: String, _ kind: AirEntry.Kind, _ title: String, _ reach: AirReach, preview: String,
                       time: String, tone: Int) -> AirEntry {
        return AirEntry(id: id, kind: kind, title: title, reach: reach, preview: preview, previewStyle: .message,
                        lastDelivery: nil, timeText: time, activity: 1, transitCount: 0, unreadCount: 0, isFavorite: false,
                        avatarData: nil, tone: tone)
    }

    // MARK: - A profile of the test's own

    /// A profile made from the app's classes (HeaderScreens.profile), and its auto-delete book.
    private func profile() throws -> (OCTRealmManager, OCTAutoDeleteBook) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("auto-delete-screens-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let book = try GroupTestBed.appClass("OCTAutoDeleteBook", as: OCTAutoDeleteBook.Type.self)
            .init(realmManager: realmManager)
        kept += [realmManager, book]
        return (realmManager, book)
    }

    /// A contact and the chat with them.
    private func person(_ name: String, key: String, in realmManager: OCTRealmManager) throws -> (OCTFriend, OCTChat) {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = name
        friend.publicKey = key
        friend.capabilities2 = ""
        realmManager.add(friend)
        return (friend, try XCTUnwrap(realmManager.getOrCreateChat(with: friend)))
    }

    /// An invite-only group, Who can write: all members, no password, a limit of 50 (AirGroupScreensSnapshotTest).
    private func group(_ name: String, in realmManager: OCTRealmManager) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = "auto-delete-screens-group"
        chat.isGroup = true
        chat.groupNumber = 9
        chat.groupChatIdHex = AutoDeleteScreensSnapshotTest.groupKey
        chat.groupName = name
        chat.groupPassword = ""
        chat.groupPeerLimit = 50
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.private.rawValue)
        realmManager.add(chat)
        return chat
    }

    // MARK: - Pictures

    /// Amina's profile as the conversation fills it (ChatPrivateController's content of the dossier): the chat's timer at
    /// 1 week, our change waiting for them; in a window of a phone's size.
    private func verifyProfile(english: Bool, style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                               file: StaticString = #filePath, line: UInt = #line) {
        let name = english ? "Amina Safina" : "أمينة صافينا"
        let shortName = english ? "Amina" : "أمينة"
        let initials = AirInitials.from(name)
        var content = AirDossierContent(name: name, statusMessage: "", tile: .person(initials: initials, tone: 1),
                                        photo: nil, initials: initials, link: .direct,
                                        linkText: String(localized: "air_dossier_link_direct"),
                                        notifications: String(localized: "air_dossier_push_on_format",
                                                              NameDisplay.isolate(shortName)),
                                        notifyValue: String(localized: "chat_notify_value_on"),
                                        verification: String(localized: "air_dossier_not_verified"),
                                        isVerified: false, key: AutoDeleteScreensSnapshotTest.aminaKey)
        content.wallpaper = String(localized: "settings_wallpaper_same_as_all")
        content.autoDelete = AutoDeleteWords.name(kOCTAutoDeleteWeek)
        content.autoDeleteNote = AutoDeleteNotes.pending(.waiting, personName: shortName)
        let window = UIWindow(frame: CGRect(origin: .zero, size: AutoDeleteScreensSnapshotTest.phone))
        window.overrideUserInterfaceStyle = style
        window.isHidden = false
        windows.append(window)
        let profile = AirDossierView(frame: window.bounds)
        window.addSubview(profile)
        profile.configure(content)
        if rightToLeft {
            profile.forceRightToLeft()
        }
        settle(profile)
        XCTAssertNotNil(views(under: profile).first { $0.accessibilityIdentifier == "air.chat.dossier.autodelete.note" },
                        "no note under the card", file: file, line: line)
        FBSnapshotVerifyView(profile, identifier: identifier, file: file, line: line)
    }

    /// The first page of the choices while the chat holds 10 days, and Other period opened from it.
    private func verifyOtherPeriod(name: String, style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                                   file: StaticString = #filePath, line: UInt = #line) {
        let held = 10 * kOCTAutoDeleteDay
        let page = verifyOpened(style: style, identifier: identifier, rightToLeft: rightToLeft, file: file, line: line,
                                from: { self.personChoices(name: name, held: held) },
                                tap: { screen in
                                    let first = screen as? AutoDeleteChoicesController
                                    XCTAssertEqual(first?.otherRow?.isSelected, true,
                                                   "Other period is not chosen for a period no list has", file: file,
                                                   line: line)
                                    return first?.otherRow
                                }) as? AutoDeleteChoicesController
        XCTAssertEqual(page?.periods.first, held, file: file, line: line)
        XCTAssertEqual(page?.rows.first?.isSelected, true, file: file, line: line)
        XCTAssertEqual(page?.rows.filter { $0.isSelected }.count, 1, file: file, line: line)
        XCTAssertEqual(page?.offersOther, false, file: file, line: line)
    }

    /// Privacy, and the choices its row of the default opens.
    private func verifyChoicesOfTheDefault(style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                                           file: StaticString = #filePath, line: UInt = #line) {
        let page = verifyOpened(style: style, identifier: identifier, rightToLeft: rightToLeft, file: file, line: line,
                                from: { self.privacy() },
                                tap: { screen in
                                    self.views(under: screen.view)
                                        .first { $0.accessibilityIdentifier == "air.settings.privacy.autodelete" } as? UIControl
                                }) as? AutoDeleteChoicesController
        XCTAssertEqual(page?.held, kOCTAutoDeleteWeek, file: file, line: line)
        XCTAssertEqual(page?.offersOther, true, file: file, line: line)
    }

    /// The header's title of Amina's chat, online, with the chat's timer at 1 week, on the ground of the bar.
    private func verifyTitle(english: Bool, style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                             file: StaticString = #filePath, line: UInt = #line) {
        let name = english ? "Amina Safina" : "أمينة صافينا"
        let title = ChatPrivateTitleView()
        title.configure(name: name, style: .person(initials: AirInitials.from(name), tone: 1), photo: nil)
        title.presence = AirPresenceLine.text(reach: .direct, isTyping: false)
        title.presenceIsLive = true
        title.setAutoDelete(period: kOCTAutoDeleteWeek)
        // The presence and the timer with the comma of the language (docs/SPOKEN.md).
        let comma = english ? ", " : "\u{060C} "
        XCTAssertEqual(title.accessibilityValue, title.presence + comma + AutoDeleteWords.spoken(kOCTAutoDeleteWeek),
                       file: file, line: line)

        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 200))
        window.overrideUserInterfaceStyle = style
        window.isHidden = false
        windows.append(window)
        let ground = UIView(frame: CGRect(x: 0, y: 0, width: 280, height: 64))
        ground.backgroundColor = KQColor.surface
        window.addSubview(ground)
        title.translatesAutoresizingMaskIntoConstraints = false
        ground.addSubview(title)
        NSLayoutConstraint.activate([
            title.leadingAnchor.constraint(equalTo: ground.leadingAnchor, constant: KQSpace.x12),
            title.centerYAnchor.constraint(equalTo: ground.centerYAnchor),
        ])
        if rightToLeft {
            ground.forceRightToLeft()
        }
        settle(ground)
        FBSnapshotVerifyView(ground, identifier: identifier, file: file, line: line)
    }

    /// Our message in a chat with a person, its menu opened as ChatPrivateController opens it: the reaction bar, the
    /// message lifted, and the card with the line of delivery and the time left under it.
    private func verifyMenu(english: Bool, style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                            file: StaticString = #filePath, line: UInt = #line) {
        do {
            let window = UIWindow(frame: CGRect(origin: .zero, size: AutoDeleteScreensSnapshotTest.phone))
            window.overrideUserInterfaceStyle = style
            window.isHidden = false
            windows.append(window)
            let host = UIView(frame: window.bounds)
            host.backgroundColor = KQColor.bg
            window.addSubview(host)
            if rightToLeft {
                host.forceRightToLeft()
            }

            let text = english ? "See you at the gate at 19:30." : "نلتقي عند البوابة الساعة ١٩:٣٠."
            let model = AirEntryTextCellModel()
            model.message = text
            model.timeText = english ? "15:30" : "١٥:٣٠"
            model.isOutgoing = true
            model.status = .seen
            let cell = AirEntryTextCell()
            cell.setupWithTheme(try logTheme(style), model: model)
            host.addSubview(cell)
            if rightToLeft {
                cell.forceRightToLeft()
            }
            layoutAsTheLogDoes(cell, width: host.bounds.width)
            cell.frame.origin.y = 260

            // The rows of the menu of our own text in a chat with a person (ChatContextMenuSnapshotTest.openMenu).
            var facts = ChatMessageMenuFacts()
            facts.canEdit = true
            facts.copied = .text(text)
            facts.link = facts.copied.link(pressed: nil)
            facts.canTranslate = true
            let actions = ChatMessageMenu.actions(for: ChatMessageMenu.items(for: facts)) { _ in }
            let footer = ChatMessageMenuFooter(status: .seen,
                                               text: String(localized: "chat_menu_today_at", english ? "15:32" : "١٥:٣٢"))
            let nowMs = Int64(AutoDeleteScreensSnapshotTest.now.timeIntervalSince1970 * 1000)
            let deletesIn = AutoDeleteWords.remaining(expiresMs: nowMs + 601_200_000, now: AutoDeleteScreensSnapshotTest.now)
            if english {
                XCTAssertEqual(deletesIn, "Deletes in 6 days", file: file, line: line)
            }

            let rectInCell = cell.menuTargetRect()
            let rect = cell.convert(rectInCell, to: host)
            let lifted = ChatReactionPopup.messageSnapshot(of: cell, rect: rectInCell, maxHeight: host.bounds.height)
            let popup = ChatReactionPopup()
            cell.willShowMenu()
            popup.presentMenu(in: host, aroundRect: rect, currentEmoji: nil, dark: style == .dark, actions: actions,
                              bubbleSnapshot: lifted, keepingAbove: host.bounds.maxY - 56, footer: footer,
                              deletesIn: deletesIn, onPick: { _ in })
            self.popup = popup
            if rightToLeft {
                host.forceRightToLeft()
            }
            settle(host)
            let card = try XCTUnwrap(views(under: host).first { $0.accessibilityIdentifier == "chat.menu.card" }, "no card")
            let timeLeft = try XCTUnwrap(views(under: card).first { $0.accessibilityIdentifier == "chat.menu.autodelete" },
                                         "no time left on the card")
            XCTAssertEqual(timeLeft.accessibilityLabel, deletesIn, file: file, line: line)
            FBSnapshotVerifyView(host, identifier: identifier, file: file, line: line)
        }
        catch {
            XCTFail("the menu did not open: \(error)", file: file, line: line)
        }
    }

    /// `rows` as the log of a conversation stacks them at the width of a phone, the newest at the bottom; the lines of a
    /// group stand closer to one another, as there.
    private func verifyLog(_ rows: [LogRow], group: Bool = false, time: String, style: UIUserInterfaceStyle,
                           identifier: String, rightToLeft: Bool = false, file: StaticString = #filePath, line: UInt = #line) {
        do {
            let width: CGFloat = 390
            let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 1200))
            window.overrideUserInterfaceStyle = style
            let ground = UIView()
            ground.backgroundColor = KQColor.bg
            window.addSubview(ground)
            window.isHidden = false
            windows.append(window)
            let rowTheme = try logTheme(style)
            var top: CGFloat = 0
            for (index, row) in rows.enumerated() {
                let cell = make(row, theme: rowTheme, group: group, time: time,
                                above: index > 0 ? rows[index - 1] : nil,
                                below: index + 1 < rows.count ? rows[index + 1] : nil)
                ground.addSubview(cell)
                if rightToLeft {
                    cell.forceRightToLeft()
                }
                layoutAsTheLogDoes(cell, width: width)
                cell.frame.origin.y = top
                top += cell.frame.height
            }
            ground.frame = CGRect(x: 0, y: 0, width: width, height: top)
            ground.layoutIfNeeded()
            display(ground)
            FBSnapshotVerifyView(ground, identifier: identifier, file: file, line: line)
        }
        catch {
            XCTFail("the log was not drawn: \(error)", file: file, line: line)
        }
    }

    private func make(_ row: LogRow, theme: Theme, group: Bool, time: String, above: LogRow?, below: LogRow?)
        -> UITableViewCell {
        switch row {
            case .said(let text, outgoing: let outgoing):
                let model = AirEntryTextCellModel()
                model.message = text
                model.timeText = time
                model.isOutgoing = outgoing
                model.status = outgoing ? .seen : .none
                let cell = AirEntryTextCell()
                cell.setupWithTheme(theme, model: model)
                return cell
            case .member(let text, author: let author, key: let key):
                let model = AirEntryTextCellModel()
                model.message = text
                model.timeText = time
                model.status = .none
                let tone = AirTone.index(for: key)
                model.authorText = author
                model.authorColor = AirTone.color(at: tone)
                model.authorTile = AirAuthorTile(style: .person(initials: AirInitials.from(author), tone: tone), shows: true,
                                                 onTap: nil)
                let cell = AirEntryTextCell()
                cell.setupWithTheme(theme, model: model)
                return cell
            case .line(let line):
                // A chat with a person draws each line on its own (ChatPrivateController); a group's lines in a row stand
                // closer (ChatGroupController.systemLineCell).
                let cell = AirSystemLineCell(style: .default, reuseIdentifier: nil)
                let insets = group ? AirSystemLineMetrics.insets(systemAbove: isLine(above), systemBelow: isLine(below))
                                   : AirSystemLineMetrics.insets(systemAbove: false, systemBelow: false)
                cell.show(line, selfKey: group ? AutoDeleteScreensSnapshotTest.ourKey : nil, insets: insets,
                          onOpen: group ? { _, _, _ in } : nil)
                return cell
        }
    }

    private func isLine(_ row: LogRow?) -> Bool {
        if case .line? = row {
            return true
        }
        return false
    }

    /// The rows of the list one under the other on the ground of the list, at the width of a phone.
    private func verifyRows(english: Bool, style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                            file: StaticString = #filePath, line: UInt = #line) {
        let entries: [AirEntry]
        do {
            entries = try lineRows(english: english)
        }
        catch {
            XCTFail("the chats were not made: \(error)", file: file, line: line)
            return
        }
        let width: CGFloat = 390
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 900))
        window.overrideUserInterfaceStyle = style
        let ground = UIView()
        ground.backgroundColor = KQColor.surface
        window.addSubview(ground)
        window.isHidden = false
        windows.append(window)
        var top: CGFloat = 0
        for entry in entries {
            let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
            ground.addSubview(cell)
            cell.configure(with: entry, photo: nil)
            if rightToLeft {
                cell.forceRightToLeft()
            }
            layoutAsTheLogDoes(cell, width: width)
            cell.frame.origin.y = top
            top += cell.frame.height
        }
        ground.frame = CGRect(x: 0, y: 0, width: width, height: top)
        ground.layoutIfNeeded()
        FBSnapshotVerifyView(ground, identifier: identifier, file: file, line: line)
    }

    /// The screen `make` makes, pushed in the app's navigation as the app pushes it, in a window of a phone's width in the
    /// app's scene, `height` high for the whole screen to show. What Blocked and Hidden in groups count is this
    /// simulator's own: the picture holds them at none.
    private func verifyScreen(style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool = false,
                              height: CGFloat = AutoDeleteScreensSnapshotTest.phone.height, file: StaticString = #filePath,
                              line: UInt = #line, _ make: () -> UIViewController?) {
        guard let screen = make() else {
            return
        }
        let navigation = pushed(screen, style: style)
        do {
            try show(navigation, style: style, height: height)
        }
        catch {
            XCTFail("the screen did not show: \(error)", file: file, line: line)
            return
        }
        holdCountsAtNone(under: screen.view)
        if rightToLeft {
            navigation.view.forceRightToLeft()
        }
        settle(navigation.view)
        FBSnapshotVerifyView(navigation.view, identifier: identifier, file: file, line: line)
    }

    /// The page a tap on `control` of the screen `make` makes opens, pushed as the app pushes it, once it stands on top;
    /// nil when none opened.
    private func verifyOpened(style: UIUserInterfaceStyle, identifier: String, rightToLeft: Bool, file: StaticString,
                              line: UInt, from make: () -> UIViewController?,
                              tap control: (UIViewController) -> UIControl?) -> UIViewController? {
        guard let screen = make() else {
            return nil
        }
        let navigation = pushed(screen, style: style)
        do {
            try show(navigation, style: style)
        }
        catch {
            XCTFail("the screen did not show: \(error)", file: file, line: line)
            return nil
        }
        guard let target = control(screen) else {
            XCTFail("nothing to tap on \(type(of: screen))", file: file, line: line)
            return nil
        }
        target.sendActions(for: .touchUpInside)
        let deadline = Date().addingTimeInterval(5)
        while (navigation.topViewController === screen || navigation.transitionCoordinator != nil) && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        guard let page = navigation.topViewController, page !== screen, navigation.transitionCoordinator == nil else {
            XCTFail("the tap opened no page", file: file, line: line)
            return nil
        }
        if rightToLeft {
            navigation.view.forceRightToLeft()
        }
        settle(navigation.view)
        FBSnapshotVerifyView(navigation.view, identifier: identifier, file: file, line: line)
        return page
    }

    // MARK: - Helpers

    /// `body` in an Arabic session: the app's Arabic words and digits, every view from the right as it comes into a
    /// window; English and the directions of before again after it (OnlineSeenSnapshotTest).
    private func inArabic(_ body: () -> Void) {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)),
              let english = Bundle.main.path(forResource: "en", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj or en.lproj")
            return
        }
        UserDefaults.standard.set("ar", forKey: AppLanguage.storageKey)
        Bundle.setLanguageBundle(arabic)
        TestViewDirection.views = .forceRightToLeft
        TestViewDirection.tables = .forceRightToLeft
        TestViewDirection.collections = .forceRightToLeft
        TestViewDirection.bars = .forceRightToLeft
        defer {
            restoreDirections()
            UserDefaults.standard.set(languageBefore, forKey: AppLanguage.storageKey)
            Bundle.setLanguageBundle(english)
        }
        body()
    }

    private func restoreDirections() {
        guard directionBefore.count == 4 else {
            return
        }
        TestViewDirection.views = directionBefore[0]
        TestViewDirection.tables = directionBefore[1]
        TestViewDirection.collections = directionBefore[2]
        TestViewDirection.bars = directionBefore[3]
    }

    private func name(_ style: UIUserInterfaceStyle) -> String {
        return style == .dark ? "dark" : "light"
    }

    /// The theme the app loads in the light or in the dark (ThemeAppearance.loadTheme), for the bubbles of a log.
    private func logTheme(_ style: UIUserInterfaceStyle) throws -> Theme {
        let path = try XCTUnwrap(Bundle.main.path(forResource: style == .dark ? "dark-theme" : "default-theme",
                                                  ofType: "yaml"))
        return try Theme(yamlString: try String(contentsOfFile: path, encoding: .utf8))
    }

    /// The window scene of the app, which a push needs to run to its end. The app connects it once it has launched, and a
    /// busy machine can start the tests before that (ChatContextMenuSnapshotTest).
    private func appScene() throws -> UIWindowScene {
        let deadline = Date().addingTimeInterval(30)
        while !UIApplication.shared.connectedScenes.contains(where: { $0 is UIWindowScene }), Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.1))
        }
        return try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                             "the app has no window scene")
    }

    /// `controller` in a window of a phone's width of its own in the app's scene: a window of no scene never shows, its
    /// screens never appear (HeaderBarItemsTests), and a push from them never ends.
    private func show(_ controller: UIViewController, style: UIUserInterfaceStyle,
                      height: CGFloat = AutoDeleteScreensSnapshotTest.phone.height) throws {
        let window = UIWindow(windowScene: try appScene())
        window.frame = CGRect(x: 0, y: 0, width: AutoDeleteScreensSnapshotTest.phone.width, height: height)
        window.overrideUserInterfaceStyle = style
        window.rootViewController = controller
        window.isHidden = false
        windows.append(window)
        // The screen appears on the next turns of the loop: a group's settings are built as they appear.
        RunLoop.current.run(until: Date().addingTimeInterval(0.3))
        settle(controller.view)
    }

    /// `screen` pushed over a screen of its own in the app's navigation, its bar in the theme of `style`.
    private func pushed(_ screen: UIViewController, style: UIUserInterfaceStyle) -> UINavigationController {
        let navigation = KhandaqNavigationController(rootViewController: UIViewController())
        if let theme = try? logTheme(style) {
            ThemeChrome.apply(to: navigation, theme: theme)
        }
        navigation.pushViewController(screen, animated: false)
        return navigation
    }

    /// Blocked and Hidden in groups of Privacy at none, whatever this simulator keeps.
    private func holdCountsAtNone(under view: UIView) {
        let counted = ["air.settings.privacy.blocked", "air.settings.privacy.hidden"]
        for row in views(under: view).compactMap({ $0 as? AirSettingRow })
            where counted.contains(row.accessibilityIdentifier ?? "") {
            row.setValue(String(localized: "air_blocked_none"))
        }
    }

    /// A label that wraps settles on the second pass, as it does in the app on the next frame.
    private func settle(_ view: UIView) {
        view.setNeedsLayout()
        view.layoutIfNeeded()
        view.layoutIfNeeded()
    }

    /// Draws what waits to be drawn, as the screen would before it shows (AirSystemLineCellSnapshotTest).
    private func display(_ view: UIView) {
        view.layer.displayIfNeeded()
        view.subviews.forEach(display)
    }

    private func views(under view: UIView) -> [UIView] {
        return view.subviews.flatMap { [$0] + views(under: $0) }
    }
}
