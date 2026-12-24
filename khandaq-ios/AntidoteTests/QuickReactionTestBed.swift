// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
import UIKit.UIGestureRecognizerSubclass
@testable import Antidote

/**
 KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 8): the rules of the double-tap reaction, as the tests reach them: by
 the name of the app's class in the runtime, KQQuickReaction, so that the tests build on the code of before it, where
 they fail.
 */
struct QuickReactionRules {
    /// Where the setting is kept, with the profile open (section 4.4).
    static let key = "user-info/double-tap-reaction"
    /// The name of the double tap of a log, and that of a tap that waits for it.
    static let doubleTapName = "kq.quickReaction"
    static let waitsName = "kq.quickReaction.waits"
    static let thumbsUp = "\u{1F44D}"

    private let rules: AnyClass

    init(file: StaticString = #file, line: UInt = #line) throws {
        rules = try XCTUnwrap(NSClassFromString("KQQuickReaction"), "the app has no rules of the double-tap reaction",
                              file: file, line: line)
    }

    /// What a double tap puts for what the setting keeps, nil for Off (section 4.2).
    func value(kept: String?, hidingLivingBeings: Bool) throws -> String? {
        typealias Value = @convention(c) (AnyClass, Selector, NSString?, Bool) -> NSString?
        let (value, selector) = try method("valueWithKept:hidingLivingBeings:", as: Value.self)
        return value(rules, selector, kept.map { $0 as NSString }, hidingLivingBeings).map { $0 as String }
    }

    /// The choices of the setting, in their order (section 4.3).
    func choices(hidingLivingBeings: Bool) throws -> [String] {
        typealias Choices = @convention(c) (AnyClass, Selector, Bool) -> NSArray
        let (choices, selector) = try method("choicesWithHidingLivingBeings:", as: Choices.self)
        return choices(rules, selector, hidingLivingBeings).compactMap { $0 as? String }
    }

    /// Whether `message` takes a reaction where it stands (section 2.2): `place` 0 a chat with a person, 1 Saved
    /// Messages, 2 a group, 3 the private chat with a member.
    func takes(_ message: OCTMessageAbstract, place: Int, groupMayReact: Bool, choosing: Bool) throws -> Bool {
        typealias Takes = @convention(c) (AnyClass, Selector, AnyObject?, Int, Bool, Bool) -> Bool
        let (takes, selector) = try method("takes:in:groupMayReact:choosing:", as: Takes.self)
        return takes(rules, selector, message, place, groupMayReact, choosing)
    }

    /// Whether a double tap on the part named `part` reacts, on a line that takes one or not (section 2.3).
    func reacts(onPart part: String, active: Bool) throws -> Bool {
        typealias Part = @convention(c) (AnyClass, Selector, NSString, Bool) -> Bool
        let (reacts, selector) = try method("reactsOnPart:active:", as: Part.self)
        return reacts(rules, selector, part as NSString, active)
    }

    /// Whether a tap on the part named `part` waits for the window of a double tap (section 2.4).
    func waits(onPart part: String, active: Bool) throws -> Bool {
        typealias Part = @convention(c) (AnyClass, Selector, NSString, Bool) -> Bool
        let (waits, selector) = try method("waitsOnPart:active:", as: Part.self)
        return waits(rules, selector, part as NSString, active)
    }

    /// The name of the action of a screen reader (section 2.6).
    func actionName(emoji: String, ours: String?) throws -> String {
        typealias Name = @convention(c) (AnyClass, Selector, NSString, NSString?) -> NSString
        let (name, selector) = try method("actionNameWithEmoji:ours:", as: Name.self)
        return name(rules, selector, emoji as NSString, ours.map { $0 as NSString }) as String
    }

    /// What a double tap puts now, nil for Off.
    func now() throws -> String? {
        typealias Now = @convention(c) (AnyClass, Selector) -> NSString?
        let (now, selector) = try method("now", as: Now.self)
        return now(rules, selector).map { $0 as String }
    }

    /// Keeps a pick of the setting, as its choice does.
    func keep(_ picked: String) throws {
        typealias Keep = @convention(c) (AnyClass, Selector, NSString) -> Void
        let (keep, selector) = try method("keep:", as: Keep.self)
        keep(rules, selector, picked as NSString)
    }

    /// A word of the rules by its name: key, thumbsUp, off, every.
    func word(_ name: String) throws -> String {
        typealias Word = @convention(c) (AnyClass, Selector) -> NSString
        let (word, selector) = try method(name, as: Word.self)
        return word(rules, selector) as String
    }

    /// The window of a double tap, in seconds.
    func window() throws -> TimeInterval {
        typealias Seconds = @convention(c) (AnyClass, Selector) -> Double
        let (window, selector) = try method("window", as: Seconds.self)
        return window(rules, selector)
    }

    /// The most a reaction packet carries of an emoji, in bytes of UTF-8.
    func maxEmojiBytes() throws -> Int {
        typealias Count = @convention(c) (AnyClass, Selector) -> Int
        let (count, selector) = try method("maxEmojiBytes", as: Count.self)
        return count(rules, selector)
    }

    private func method<T>(_ name: String, as kind: T.Type) throws -> (T, Selector) {
        let selector = NSSelectorFromString(name)
        let found = try XCTUnwrap(class_getClassMethod(rules, selector), "KQQuickReaction has no \(name)")
        return (unsafeBitCast(method_getImplementation(found), to: kind), selector)
    }
}

/// What a double tap that changed ours is seen by (section 3), by the name of the app's class, KQQuickReactionFeedback.
struct QuickReactionMotion {
    private let feedback: AnyClass

    init(file: StaticString = #file, line: UInt = #line) throws {
        feedback = try XCTUnwrap(NSClassFromString("KQQuickReactionFeedback"),
                                 "the app has no feedback of the double-tap reaction", file: file, line: line)
    }

    func arrival(reduced: Bool) throws -> CAAnimation {
        typealias Arrival = @convention(c) (AnyClass, Selector, Bool) -> CAAnimation
        let (arrival, selector) = try method("arrivalReduced:", as: Arrival.self)
        return arrival(feedback, selector, reduced)
    }

    func departure() throws -> CAAnimation {
        typealias Departure = @convention(c) (AnyClass, Selector) -> CAAnimation
        let (departure, selector) = try method("departure", as: Departure.self)
        return departure(feedback, selector)
    }

    /// The key of the motion on the layer of a chip.
    func key() throws -> String {
        typealias Word = @convention(c) (AnyClass, Selector) -> NSString
        let (key, selector) = try method("motionKey", as: Word.self)
        return key(feedback, selector) as String
    }

    func arrivalScale() throws -> CGFloat {
        typealias Scale = @convention(c) (AnyClass, Selector) -> CGFloat
        let (scale, selector) = try method("arrivalScale", as: Scale.self)
        return scale(feedback, selector)
    }

    private func method<T>(_ name: String, as kind: T.Type) throws -> (T, Selector) {
        let selector = NSSelectorFromString(name)
        let found = try XCTUnwrap(class_getClassMethod(feedback, selector), "KQQuickReactionFeedback has no \(name)")
        return (unsafeBitCast(method_getImplementation(found), to: kind), selector)
    }
}

/// A finger at a point of a view, at a moment of the system's uptime: the touch a recognizer is given, or that the
/// delegate of one is asked about.
final class QuickFinger: UITouch {
    private let place: UIView
    private var point: CGPoint
    var moment: TimeInterval

    init(_ point: CGPoint, on place: UIView) {
        self.place = place
        self.point = point
        moment = ProcessInfo.processInfo.systemUptime
        super.init()
    }

    /// The finger, now, at `point` of its view.
    func move(to point: CGPoint) {
        self.point = point
        moment = ProcessInfo.processInfo.systemUptime
    }

    /// The finger's moment, now.
    func stamp() {
        moment = ProcessInfo.processInfo.systemUptime
    }

    override var view: UIView? {
        return place
    }

    override var window: UIWindow? {
        return place.window
    }

    override var timestamp: TimeInterval {
        return moment
    }

    override var tapCount: Int {
        return 1
    }

    override func location(in view: UIView?) -> CGPoint {
        return place.convert(point, to: view)
    }

    override func previousLocation(in view: UIView?) -> CGPoint {
        return location(in: view)
    }
}

/// A recognized tap at a point of a view, as the double tap of a log hands itself on to its target.
final class QuickTapAt: UITapGestureRecognizer {
    private let point: CGPoint
    private let base: UIView

    init(_ point: CGPoint, in base: UIView) {
        self.point = point
        self.base = base
        super.init(target: nil, action: nil)
    }

    override func location(in view: UIView?) -> CGPoint {
        return base.convert(point, to: view)
    }
}

/// A long press that has begun at a point of a log, as its recognizer hands it on to the screen.
final class QuickPress: UILongPressGestureRecognizer {
    private let point: CGPoint
    private let base: UIView

    init(_ point: CGPoint, in base: UIView) {
        self.point = point
        self.base = base
        super.init(target: nil, action: nil)
    }

    override var state: UIGestureRecognizer.State {
        get {
            return .began
        }
        set {}
    }

    override func location(in view: UIView?) -> CGPoint {
        return base.convert(point, to: view)
    }
}

/// The event of a finger, as UIKit hands one to a control for the actions of a touch.
final class QuickTouchesEvent: UIEvent {
    override var type: UIEvent.EventType {
        return .touches
    }
}

/// Keeps where each recognizer that fired it was, in the recognizer's view.
final class QuickTapTarget: NSObject {
    private(set) var points: [CGPoint] = []

    @objc func fired(_ recognizer: UIGestureRecognizer) {
        points.append(recognizer.location(in: recognizer.view))
    }
}

/// Counts the actions a control sends it.
final class QuickCounter: NSObject {
    private(set) var hits = 0

    @objc func hit() {
        hits += 1
    }
}

/// Stands in for OCTTox in the toggle of a reaction: Amina is friend 5, and each packet that goes is kept.
final class QuickToxStandIn: NSObject {
    private let friendKey: String
    private(set) var packets: [Data] = []

    init(friendKey: String) {
        self.friendKey = friendKey
        super.init()
    }

    @objc(friendNumberWithPublicKey:error:)
    func friendNumber(withPublicKey publicKey: String, error: NSErrorPointer) -> OCTToxFriendNumber {
        return publicKey == friendKey ? 5 : OCTToxFriendNumber.max
    }

    @objc(sendLosslessPacketWithFriendNumber:bytes:error:)
    func sendLosslessPacket(withFriendNumber friendNumber: OCTToxFriendNumber, bytes: Data, error: NSErrorPointer) -> Bool {
        packets.append(bytes)
        return friendNumber == 5
    }
}

/// What OCTSubmanagerChatsImpl asks of OCTManager while it toggles a reaction.
final class QuickManagerStandIn: NSObject {
    let tox: QuickToxStandIn
    private let realmManager: OCTRealmManager
    private let center = NotificationCenter()

    init(tox: QuickToxStandIn, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return center
    }
}

/// The chats of a screen: each reaction a screen toggles goes through objcTox's own toggle (the one a pick in the bar
/// of the menu calls), and is kept with the id of its message.
final class QuickForwardingChats: OCTSubmanagerChatsMock {
    private let real: OCTSubmanagerChats
    private(set) var toggled: [(messageId: String, emoji: String)] = []

    init(realm: RLMRealm, real: OCTSubmanagerChats) {
        self.real = real
        super.init(realm: realm)
    }

    override func toggleReaction(onMessage message: OCTMessageAbstract!, emoji: String!) {
        toggled.append((message?.uniqueIdentifier ?? "", emoji ?? ""))
        real.toggleReaction(onMessage: message, emoji: emoji)
    }
}

private final class QuickConversationDelegate: ChatPrivateControllerDelegate {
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

private final class QuickGroupDelegate: ChatGroupControllerDelegate {
    func chatGroupControllerWillAppear(_ controller: ChatGroupController) {}
    func chatGroupControllerWillDisappear(_ controller: ChatGroupController) {}
    func chatGroupControllerDidRequestGroupInfo(_ controller: ChatGroupController) {}
    func chatGroupController(_ controller: ChatGroupController, didRequestOpenFriend friend: OCTFriend) {}
}

/**
 The screens of the double-tap reaction: a chat with Amina, Saved Messages and a group, each in a window of the app's
 scene, from a profile of the test's own made from the app's classes (this bundle has copies of its own, which do not
 mix with them). The setting starts as a profile that never chose, in English; both come back after the test.
 */
class QuickReactionScreenCase: XCTestCase {
    static let aminaKey = String(repeating: "5A1E", count: 16)
    let lastRead = Date().timeIntervalSince1970
    var directories: [URL] = []
    var kept: [AnyObject] = []
    var window: UIWindow?
    private var keptSetting: Any?
    private var keptLanguage: Any?
    private var keptAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        keptSetting = SpaceDefaults.object(forKey: QuickReactionRules.key)
        SpaceDefaults.removeObject(forKey: QuickReactionRules.key)
        keptLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        keptAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        // The screen leaves its window first, as it does in the app (GroupScreenTesting.closeGroupScreen).
        window?.rootViewController = nil
        window?.isHidden = true
        window = nil
        settle(for: 0.05)
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        SpaceDefaults.set(keptSetting, forKey: QuickReactionRules.key)
        UserDefaults.standard.set(keptLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(keptAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - The profile

    /// A profile with Amina in it, online: a reaction to her message while she is away would wake her through the push
    /// service.
    func profile() throws -> (OCTRealmManager, OCTFriend) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("quick-reaction-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        kept.append(realmManager)
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "Amina"
        friend.publicKey = QuickReactionScreenCase.aminaKey
        friend.capabilities2 = ""
        friend.isConnected = true
        friend.connectionStatus = .UDP
        realmManager.add(friend)
        return (realmManager, friend)
    }

    /// The chat with Amina, read up to `lastRead`.
    func chatWithAmina(_ friend: OCTFriend, _ realmManager: OCTRealmManager) throws -> OCTChat {
        let chat = try XCTUnwrap(realmManager.getOrCreateChat(with: friend))
        try readAll(chat, realmManager)
        return chat
    }

    /// Saved Messages, read up to `lastRead`.
    func savedMessages(_ realmManager: OCTRealmManager) throws -> OCTChat {
        let chat = try XCTUnwrap(realmManager.getOrCreateSavedMessagesChat())
        try readAll(chat, realmManager)
        return chat
    }

    /// A call of Amina's, `second` seconds before `lastRead`.
    @discardableResult
    func storeCall(before second: TimeInterval, in chat: OCTChat, _ realmManager: OCTRealmManager,
                   theirs friend: OCTFriend) throws -> OCTMessageAbstract {
        let call = try GroupTestBed.appClass("OCTMessageCall", as: OCTMessageCall.Type.self).init()
        call.callDuration = 42
        call.callEvent = .answered
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.senderUniqueIdentifier = friend.uniqueIdentifier
        message.dateInterval = lastRead - second
        message.sortTimestamp = lastRead - second
        message.messageCall = call
        realmManager.add(message)
        return message
    }

    /// A photo of Amina's, `second` seconds before `lastRead`, with the id of its file.
    @discardableResult
    func storePhoto(before second: TimeInterval, in chat: OCTChat, _ realmManager: OCTRealmManager,
                    theirs friend: OCTFriend, id: String) throws -> OCTMessageAbstract {
        let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = "photo.jpg"
        file.internalFilePath = "Documents/quick-reaction-tests/photo.jpg"
        file.fileType = .ready
        file.fileIdHex = id
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.senderUniqueIdentifier = friend.uniqueIdentifier
        message.dateInterval = lastRead - second
        message.sortTimestamp = lastRead - second
        message.messageFile = file
        realmManager.add(message)
        return message
    }

    /// A group read up to `lastRead`, with Amina as peer 7.
    func groupChat(in realmManager: OCTRealmManager) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 12
        chat.groupName = "Book club"
        chat.groupPeerCount = 2
        chat.lastReadDateInterval = lastRead
        realmManager.add(chat)
        return chat
    }

    /// The chat read up to `lastRead`.
    func readAll(_ chat: OCTChat, _ realmManager: OCTRealmManager) throws {
        try write(realmManager) {
            chat.lastReadDateInterval = self.lastRead
        }
    }

    /// A text `second` seconds before `lastRead`: of a chat with a person or of Saved Messages ours, or Amina's with
    /// `theirs`, `id` its msgV3 id; of a group ours with `peer` 0, or the peer's, `messageId` its id in the group (0
    /// while it waits).
    @discardableResult
    func storeText(_ words: String, before second: TimeInterval, in chat: OCTChat, _ realmManager: OCTRealmManager,
                   theirs friend: OCTFriend? = nil, id: String? = nil, peer: Int32 = 0, messageId: OCTToxMessageId = 0,
                   reactions: String? = nil) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = true
        text.msgv3HashHex = id
        text.messageId = messageId
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.senderUniqueIdentifier = friend?.uniqueIdentifier
        message.groupSenderPeerId = peer
        message.dateInterval = lastRead - second
        message.sortTimestamp = lastRead - second
        message.messageText = text
        message.reactionsJSON = reactions
        realmManager.add(message)
        return message
    }

    /// The reactions of a message as objcTox keeps them: each emoji with who chose it, ours by its marker.
    func reactionsJSON(_ reactions: [(emoji: String, actors: [String])]) throws -> String {
        let entries: [[String: Any]] = reactions.map { ["e": $0.emoji, "p": $0.actors] }
        return try XCTUnwrap(String(data: try JSONSerialization.data(withJSONObject: entries), encoding: .utf8))
    }

    func write(_ realmManager: OCTRealmManager, _ change: () -> Void) throws {
        let realm: RLMRealm = realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    /// The chats of a screen whose toggle is objcTox's, with the packets it sends.
    func forwardingChats(_ realmManager: OCTRealmManager) throws -> (QuickForwardingChats, QuickToxStandIn) {
        let tox = QuickToxStandIn(friendKey: QuickReactionScreenCase.aminaKey)
        let manager = QuickManagerStandIn(tox: tox, realmManager: realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        impl.setValue(manager, forKey: "dataSource")
        let real = try XCTUnwrap(impl as? OCTSubmanagerChats, "OCTSubmanagerChatsImpl is no chats submanager")
        let chats = QuickForwardingChats(realm: realmManager.realm, real: real)
        kept += [tox, manager, impl, chats]
        return (chats, tox)
    }

    // MARK: - The screens

    /// The screen of a chat with a person or of Saved Messages in a navigation stack, in a window of the app's scene,
    /// loaded and laid out.
    func openConversation(_ chat: OCTChat, _ realmManager: OCTRealmManager,
                          chats: OCTSubmanagerChatsMock) throws -> ChatPrivateController {
        let realm: RLMRealm = realmManager.realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let files = OCTSubmanagerFilesMock()
        let user = OCTSubmanagerUserMock()
        let delegate = QuickConversationDelegate()
        kept += [chats, objects, files, user, delegate]
        let screen = ChatPrivateController(theme: ThemeAppearance.resolvedTheme(),
                                           chat: chat,
                                           submanagerChats: chats,
                                           submanagerObjects: objects,
                                           submanagerFiles: files,
                                           submanagerUser: user,
                                           delegate: delegate)
        try show(screen)
        return screen
    }

    /// The screen of a group, as openConversation.
    func openGroup(_ chat: OCTChat, _ realmManager: OCTRealmManager,
                   groups: OCTSubmanagerGroupsMock) throws -> ChatGroupController {
        let realm: RLMRealm = realmManager.realm
        groups.realm = realm
        let objects = OCTSubmanagerObjectsMock(realm: realm)
        let friends = OCTSubmanagerFriendsMock()
        let chats = OCTSubmanagerChatsMock(realm: realm)
        let user = OCTSubmanagerUserMock()
        let delegate = QuickGroupDelegate()
        kept += [groups, objects, friends, chats, user, delegate]
        let screen = ChatGroupController(theme: ThemeAppearance.resolvedTheme(),
                                         chat: chat,
                                         submanagerGroups: groups,
                                         submanagerObjects: objects,
                                         submanagerFriends: friends,
                                         submanagerChats: chats,
                                         submanagerUser: user,
                                         delegate: delegate)
        try show(screen)
        return screen
    }

    /// `screen` in a navigation stack in a window of the app's scene: a window of no scene never shows.
    func show(_ screen: UIViewController) throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first,
                                  "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = UINavigationController(rootViewController: screen)
        window.isHidden = false
        window.layoutIfNeeded()
        self.window = window
        settle(for: 0.6)
    }

    /// The log of a screen.
    func log(of screen: UIViewController) throws -> UITableView {
        return try XCTUnwrap(QuickReactionScreenCase.first(UITableView.self, in: screen.view), "the screen has no log")
    }

    /// The cell of `message` as the log shows it, or of an album whose item 0 it is not.
    func shownCell(of message: OCTMessageAbstract, in screen: UIViewController,
                   file: StaticString = #file, line: UInt = #line) throws -> ChatMovableDateCell {
        let table = try log(of: screen)
        let row = try XCTUnwrap((0..<table.numberOfRows(inSection: 0)).first {
            entryId(atDisplayIndex: $0, of: screen) == message.uniqueIdentifier
        }, "the log has no row of the message", file: file, line: line)
        let indexPath = IndexPath(row: row, section: 0)
        if table.cellForRow(at: indexPath) == nil {
            table.scrollToRow(at: indexPath, at: .middle, animated: false)
        }
        table.layoutIfNeeded()
        return try XCTUnwrap(table.cellForRow(at: indexPath) as? ChatMovableDateCell, "the row is not on the screen",
                             file: file, line: line)
    }

    /// The point of the middle of `part` of the words of `cell`, in the log: where a finger double taps a message.
    func point(of part: String, in cell: ChatMovableDateCell, _ log: UITableView,
               file: StaticString = #file, line: UInt = #line) throws -> CGPoint {
        let bubble = try XCTUnwrap(cell.bubble, "the row has no bubble", file: file, line: line)
        let words = try XCTUnwrap(QuickReactionScreenCase.first(UITextView.self, in: bubble), "the bubble has no words",
                                  file: file, line: line)
        let range = ((words.text ?? "") as NSString).range(of: part)
        XCTAssertNotEqual(range.location, NSNotFound, "the words have no \(part)", file: file, line: line)
        let place = try XCTUnwrap(QuickReactionScreenCase.rect(ofTextAtOffset: range.location, length: range.length,
                                                               in: words),
                                  "the words do not show \(part)", file: file, line: line)
        return words.convert(CGPoint(x: place.midX, y: place.midY), to: log)
    }

    /// The point of the middle of the chip of `emoji` under the bubble of `cell`, in the log.
    func chipPoint(of emoji: String, in cell: ChatMovableDateCell, _ log: UITableView,
                   file: StaticString = #file, line: UInt = #line) throws -> CGPoint {
        let plate = try XCTUnwrap(self.plate(of: emoji, in: cell), "the row shows no chip of \(emoji)",
                                  file: file, line: line)
        return plate.convert(CGPoint(x: plate.bounds.midX, y: plate.bounds.midY), to: log)
    }

    /// The plate of the chip of `emoji` the row of `cell` shows, nil for none.
    func plate(of emoji: String, in cell: ChatMovableDateCell) -> UIView? {
        for chips in AirReactionChipsView.shown(in: cell) {
            for (chip, plate) in zip(chips.chips, chips.shownPlates) where chip.emoji == emoji {
                return plate
            }
        }
        return nil
    }

    /// The plates of every chip the row of `cell` shows.
    func plates(in cell: ChatMovableDateCell) -> [UIView] {
        return AirReactionChipsView.shown(in: cell).flatMap { $0.shownPlates }
    }

    /// Whether the double tap of `log` takes a finger that comes down at `point` of the log, on the view a finger there
    /// lands on, as UIKit asks its delegate.
    func doubleTapTakes(_ point: CGPoint, on log: UITableView, file: StaticString = #file, line: UInt = #line) throws -> Bool {
        let recognizer = try doubleTapRecognizer(of: log, file: file, line: line)
        let delegate = try XCTUnwrap(recognizer.delegate, "the double tap has no delegate", file: file, line: line)
        let window = try XCTUnwrap(log.window, "the log is in no window", file: file, line: line)
        let inWindow = log.convert(point, to: window)
        let landed = try XCTUnwrap(window.hitTest(inWindow, with: nil), "a finger there lands on nothing",
                                   file: file, line: line)
        let finger = QuickFinger(landed.convert(inWindow, from: window), on: landed)
        return delegate.gestureRecognizer?(recognizer, shouldReceive: finger) ?? true
    }

    /// The menu of a long press at `point` of the log of `screen`, as its recognizer hands it on: whether it opened, and
    /// whether it has the bar of the quick reactions. The menu is closed again.
    func menuOfALongPress(at point: CGPoint, on screen: UIViewController,
                          file: StaticString = #file, line: UInt = #line) throws -> (opened: Bool, hasBar: Bool) {
        let log = try self.log(of: screen)
        let selector = NSSelectorFromString(screen is ChatGroupController ? "longPressOnGroupTable:" : "longPressOnTableView:")
        XCTAssertTrue(screen.responds(to: selector), "the screen has no long press", file: file, line: line)
        _ = screen.perform(selector, with: QuickPress(point, in: log))
        settle(for: 0.3)
        let popup = try reactionPopup(of: screen)
        defer {
            popup.dismiss(animated: false)
            settle(for: 0.05)
        }
        return (popup.isVisible, !reactionBars(in: screen).isEmpty)
    }

    /// The menu of the messages of `screen`.
    func reactionPopup(of screen: UIViewController) throws -> ChatReactionPopup {
        if let group = screen as? ChatGroupController {
            return group.reactionPopup
        }
        return try XCTUnwrap(Mirror(reflecting: screen).children.first { $0.label == "reactionPopup" }?.value
                             as? ChatReactionPopup, "the screen has no menu")
    }

    /// The actions a screen reader offers on the entry of `cell`, in their order.
    func readerActions(of cell: ChatMovableDateCell) -> [UIAccessibilityCustomAction] {
        if let entry = cell.accessibilityElements?.first as? NSObject, let actions = entry.accessibilityCustomActions {
            return actions
        }
        return cell.accessibilityCustomActions ?? []
    }

    /// A double tap at `point` of `log`, as its double tap hands itself on to its target once it is recognized.
    func doubleTap(at point: CGPoint, on log: UITableView, file: StaticString = #file, line: UInt = #line) throws {
        let recognizer = try doubleTapRecognizer(of: log, file: file, line: line)
        let taps = try XCTUnwrap(recognizer.delegate as? NSObject, "the double tap has no delegate", file: file, line: line)
        let selector = NSSelectorFromString("doubleTapped:")
        guard taps.responds(to: selector) else {
            XCTFail("the double tap goes nowhere", file: file, line: line)
            return
        }
        _ = taps.perform(selector, with: QuickTapAt(point, in: log))
    }

    /// The double tap of a log, by its name.
    func doubleTapRecognizer(of log: UITableView, file: StaticString = #file,
                             line: UInt = #line) throws -> UIGestureRecognizer {
        return try XCTUnwrap((log.gestureRecognizers ?? []).first { $0.name == QuickReactionRules.doubleTapName },
                             "the log has no double tap", file: file, line: line)
    }

    /// Our emoji on `message` as objcTox keeps it, nil for none.
    func ours(on message: OCTMessageAbstract) -> String? {
        return QuickReactionScreenCase.reactions(of: message.reactionsJSON).first { $0.actors.contains(ChatReactionsFormat.ownActor) }?
            .emoji
    }

    /// The bars of quick reactions on the screen, but those of a menu fading out.
    func reactionBars(in screen: UIViewController) -> [ChatReactionBar] {
        return QuickReactionScreenCase.all(ChatReactionBar.self, in: screen.view).filter { $0.alpha > 0.01 }
    }

    /// Lets the main loop run for `seconds`; the wait is for the loop to have run, so only a loop that does not come
    /// back fails it (GroupScreenTesting.settle).
    func settle(for seconds: TimeInterval) {
        let settled = expectation(description: "the main loop ran")
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) {
            settled.fulfill()
        }
        wait(for: [settled], timeout: seconds + 30)
    }

    /// Lets the main loop run until `condition` holds; the bound is only for a state that never comes.
    func waitFor(_ what: String, within seconds: TimeInterval = 10, file: StaticString = #file, line: UInt = #line,
                 _ condition: () -> Bool) {
        let bound = Date().addingTimeInterval(seconds)
        while !condition(), Date() < bound {
            settle(for: 0.002)
        }
        XCTAssertTrue(condition(), what, file: file, line: line)
    }

    // MARK: - Views

    private func entryId(atDisplayIndex index: Int, of screen: UIViewController) -> String? {
        if let person = screen as? ChatPrivateController {
            return person.messageEntry(atDisplayIndex: index).message.uniqueIdentifier
        }
        if let group = screen as? ChatGroupController {
            return group.messageEntry(atDisplayIndex: index).message.uniqueIdentifier
        }
        return nil
    }

    static func first<T: UIView>(_ type: T.Type, in view: UIView) -> T? {
        return (view as? T) ?? view.subviews.lazy.compactMap { first(type, in: $0) }.first
    }

    static func all<T: UIView>(_ type: T.Type, in view: UIView) -> [T] {
        return [view as? T].compactMap { $0 } + view.subviews.flatMap { all(type, in: $0) }
    }

    /// The rectangle of the characters at `offset` of the text of `words`, in its own coordinates.
    static func rect(ofTextAtOffset offset: Int, length: Int, in words: UITextView) -> CGRect? {
        guard let start = words.position(from: words.beginningOfDocument, offset: offset),
              let end = words.position(from: start, offset: length),
              let range = words.textRange(from: start, to: end) else {
            return nil
        }
        return words.selectionRects(for: range).compactMap { ($0 as? UITextSelectionRect)?.rect }
            .first { $0.width > 0 && $0.height > 0 }
    }

    /// Each emoji of reactions kept as objcTox keeps them, with who chose it.
    static func reactions(of json: String?) -> [(emoji: String, actors: [String])] {
        guard let data = json?.data(using: .utf8),
              let entries = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] else {
            return []
        }
        return entries.compactMap { entry in
            guard let emoji = entry["e"] as? String, let actors = entry["p"] as? [String] else {
                return nil
            }
            return (emoji, actors)
        }
    }
}
