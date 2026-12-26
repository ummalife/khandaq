// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a text of ours to a group leaves the app in one hand-over
 (GroupWholeSend): its messages of section 2, each in the parts 7.2 cuts, and the time it was written, by which objcTox
 dates message m t + 16m ms and its part k k ms after. The time is the device's, but never before the floor the text
 before it left in the same group: 16 ms past each of its messages, so that what was written later never comes before
 it. The floor is the group's, by its chat id in any case. A part refused after the first says that the text was taken
 and then where it was refused. A location goes to a group the same way, and so do a shared text and a caption of the
 field whose file was refused for its size; one whose file the group refused on the spot goes nowhere. The alert of a
 file refused stands over the window of the app: each test takes down what it left there.
 */
final class GroupWholeSendTests: XCTestCase {
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    /// What stood over the window of the app when the test began.
    private var shownBefore: UIViewController?

    override func setUp() {
        super.setUp()
        shownBefore = Self.topOfTheApp()
    }

    override func tearDown() {
        takeDownWhatTheTestLeftOverTheApp()
        shownBefore = nil
        GroupWholeSend.clock = GroupWholeSend.deviceClock
        kept = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    /// 4999 characters of words: one hand-over of two messages, the first in three parts, written now.
    func testATextGoesToTheGroupInOneHandOverOfItsMessagesAndTheirParts() throws {
        let t = Self.someTime()
        GroupWholeSend.clock = { t }
        let groups = WholeRecorder()
        let chat = try Self.group()
        let text = String(repeating: "word ", count: 999) + "word"
        var said: [String] = []

        GroupWholeSend.send(text, to: chat, with: groups, taken: {
            said.append("taken")
        }, refused: { part, _ in
            said.append("refused \(part)")
        })

        let units = text as NSString
        let expected = AirTextLimit.groupMessages(of: text, headUnits: 0, room: AirGroupComposeLimit.bytes).map {
            $0.parts.map { units.substring(with: NSRange(location: $0.lowerBound, length: $0.count)) }
        }
        XCTAssertEqual(expected.map { $0.count }, [3, 1])
        XCTAssertEqual(groups.texts.map { $0.messages }, [expected], "the text did not go in one hand-over")
        XCTAssertEqual(groups.texts.map { $0.writtenMs }, [t])
        XCTAssertEqual(groups.sentTexts, [], "a part went as a text of its own")
        XCTAssertEqual(said, ["taken"])
    }

    /// The floor: a text is dated 16 ms past each message of the one before it in the group, and by the clock once the
    /// clock is past that; a clock that went back meanwhile dates nothing before the floor.
    func testATextIsNeverDatedBeforeTheMessagesOfTheTextBeforeIt() throws {
        let t = Self.someTime()
        var now = t
        GroupWholeSend.clock = { now }
        let chat = try Self.group()

        XCTAssertEqual(GroupWholeSend.dated(chat, messages: 1), t)
        XCTAssertEqual(GroupWholeSend.dated(chat, messages: 2), t + 16)
        XCTAssertEqual(GroupWholeSend.dated(chat, messages: 1), t + 48)
        now = t + 1_000
        XCTAssertEqual(GroupWholeSend.dated(chat, messages: 3), t + 1_000)
        now = t
        XCTAssertEqual(GroupWholeSend.dated(chat, messages: 1), t + 1_048, "a clock that went back dated a text back")
    }

    /// The floor is the group's, by its chat id whatever its case; a group with no chat id yet has one of its own.
    func testTheFloorIsTheGroupsByItsChatIdInAnyCase() throws {
        let t = Self.someTime()
        GroupWholeSend.clock = { t }
        let id = Self.chatId()
        let upper = try Self.group(chatId: id.uppercased())
        let lower = try Self.group(chatId: id.lowercased())
        let other = try Self.group()
        let first = try Self.group(chatId: nil)
        let second = try Self.group(chatId: nil)

        XCTAssertEqual(GroupWholeSend.dated(upper, messages: 1), t)
        XCTAssertEqual(GroupWholeSend.dated(lower, messages: 1), t + 16, "the case of the chat id made another floor")
        XCTAssertEqual(GroupWholeSend.dated(other, messages: 1), t, "another group took the floor of this one")
        XCTAssertEqual(GroupWholeSend.dated(first, messages: 1), t)
        XCTAssertEqual(GroupWholeSend.dated(second, messages: 1), t, "two groups with no chat id shared a floor")
        XCTAssertEqual(GroupWholeSend.dated(first, messages: 1), t + 16)
    }

    /// KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): while a Send with a caption goes to the group, a file of ours
    /// there leaves the floor 1 ms past the last row its caption would have under it, 16 ms at the least, by the
    /// largest caption of the Sends under way; another group keeps its own floor, and once the Sends ended a file
    /// leaves 16 ms.
    func testAFileOfASendKeepsTheRoomOfItsCaptionAfterItUntilTheSendEnds() throws {
        let t = Self.someTime()
        GroupWholeSend.clock = { t }
        let chat = try Self.group()
        let other = try Self.group()

        XCTAssertNil(GroupWholeSend.filesWithCaption(rows: 0, in: chat), "a caption of no rows opened a room")
        let small = try XCTUnwrap(GroupWholeSend.filesWithCaption(rows: 3, in: chat))
        XCTAssertEqual(GroupWholeSend.datedFile(chat), t)
        XCTAssertEqual(GroupWholeSend.dated(chat, messages: 1), t + 16, "a caption of 3 rows left less than a message")
        let large = try XCTUnwrap(GroupWholeSend.filesWithCaption(rows: 20, in: chat))
        XCTAssertEqual(GroupWholeSend.datedFile(chat), t + 32)
        XCTAssertEqual(GroupWholeSend.datedFile(other), t)
        XCTAssertEqual(GroupWholeSend.dated(other, messages: 1), t + 16, "another group took the room of this one")
        XCTAssertEqual(GroupWholeSend.dated(chat, messages: 1), t + 53, "a text stood among the 20 rows of the caption")

        GroupWholeSend.endRoom(large)
        XCTAssertEqual(GroupWholeSend.datedFile(chat), t + 69)
        XCTAssertEqual(GroupWholeSend.dated(chat, messages: 1), t + 85, "the room of the Send that ended stayed")
        GroupWholeSend.endRoom(small)
        GroupWholeSend.endRoom(small)
        XCTAssertEqual(GroupWholeSend.datedFile(chat), t + 101)
        XCTAssertEqual(GroupWholeSend.dated(chat, messages: 1), t + 117)
    }

    /// objcTox refused part 2, counted over the parts of the whole text: the parts before it went, so the text was
    /// taken, and then refused there. A refusal of the first part says no more than that.
    func testARefusedPartSaysWhetherTheTextWasTakenBeforeIt() throws {
        let groups = WholeRecorder()
        let chat = try Self.group()
        let text = String(repeating: "word ", count: 599) + "word"
        var said: [String] = []

        groups.refusing = 2
        GroupWholeSend.send(text, to: chat, with: groups, taken: {
            said.append("taken")
        }, refused: { part, error in
            said.append("refused \(part) \((error as NSError?)?.code ?? -1)")
        })
        groups.refusing = 0
        GroupWholeSend.send(text, to: chat, with: groups, taken: {
            said.append("taken")
        }, refused: { part, _ in
            said.append("refused \(part)")
        })

        XCTAssertEqual(groups.texts.count, 2)
        XCTAssertEqual(said, ["taken", "refused 2 \(OCTToxErrorGroupSendMessage.permissions.rawValue)", "refused 0"])
    }

    /// A location is a text of ours like any other: one hand-over, dated after the text before it in the group.
    func testALocationGoesAsATextOfOursDatedAfterTheTextBeforeIt() throws {
        let t = Self.someTime()
        GroupWholeSend.clock = { t }
        let groups = WholeRecorder()
        let chat = try Self.group()
        let manager = try inputManager(of: chat, over: groups)
        let payload = LocationMessage.payload(latitude: 41.0082, longitude: 28.9784)

        GroupWholeSend.send("Here I am", to: chat, with: groups)
        manager.sendLocationMessage(payload)

        XCTAssertEqual(groups.texts.map { $0.messages }, [[["Here I am"]], [[payload]]])
        XCTAssertEqual(groups.texts.map { $0.writtenMs }, [t, t + 16])
        XCTAssertEqual(groups.sentTexts, [], "the location went past the hand-over of a text")
    }

    /// A caption of the field whose photo the core refused on the spot for its size, the file's own cause, is a text of
    /// ours with no file: it goes whole, in one hand-over of its messages, and not as the caption of a file (7.1). The
    /// one alert of the file says it is too large.
    func testACaptionOfTheFieldWhosePhotoWasRefusedGoesInOneHandOver() throws {
        let t = Self.someTime()
        GroupWholeSend.clock = { t }
        let groups = WholeRecorder()
        groups.refusesFiles = true
        groups.fileRefusal = NSError(domain: "OCTNgcGroupFileTransferErrorDomain", code: 1, userInfo: nil)
        let chat = try Self.group()
        let manager = try inputManager(of: chat, over: groups)
        let caption = String(repeating: "word ", count: 299) + "word"

        manager.sendConfirmedPreviewItems([.image(Self.photo(), fileName: nil)], caption: caption)
        let deadline = Date().addingTimeInterval(10)
        while groups.texts.isEmpty, groups.sentTexts.isEmpty, Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }

        let units = caption as NSString
        let expected = AirTextLimit.groupMessages(of: caption, headUnits: 0, room: AirGroupComposeLimit.bytes).map {
            $0.parts.map { units.substring(with: NSRange(location: $0.lowerBound, length: $0.count)) }
        }
        XCTAssertEqual(expected.map { $0.count }, [2])
        XCTAssertEqual(groups.filesHanded, 1, "the photo was not handed to the core")
        XCTAssertEqual(groups.texts.map { $0.messages }, [expected], "the caption did not go whole")
        XCTAssertEqual(groups.texts.map { $0.writtenMs }, [t])
        XCTAssertEqual(groups.sentTexts, [], "the caption went as the caption of a file")
        let shown = shownOverTheApp()
        XCTAssertEqual(shown.count, 1, "not one alert of the photo the core refused")
        let alert = try XCTUnwrap(shown.first as? UIAlertController, "no alert of the photo the core refused")
        XCTAssertEqual(alert.title, String(localized: "group_file_too_large"), "the alert does not say why")
    }

    /// A caption of the field whose photo the group refused on the spot (we may not send there) goes nowhere: as a text
    /// it would meet the same refusal and say it a second time. The one alert of the file says why.
    func testACaptionOfTheFieldWhosePhotoTheGroupRefusedGoesNowhereAsAText() throws {
        let groups = WholeRecorder()
        groups.refusesFiles = true
        groups.fileRefusal = NSError(domain: "OCTSubmanagerGroupsErrorDomain", code: 1, userInfo: nil)
        let chat = try Self.group()
        let manager = try inputManager(of: chat, over: groups)

        manager.sendConfirmedPreviewItems([.image(Self.photo(), fileName: nil)], caption: "Our trip")
        let deadline = Date().addingTimeInterval(10)
        while groups.filesHanded == 0, Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        RunLoop.current.run(until: Date().addingTimeInterval(0.5))

        XCTAssertEqual(groups.filesHanded, 1, "the photo was not handed to the core")
        XCTAssertEqual(groups.texts.count, 0, "the caption went as a text the group refuses")
        XCTAssertEqual(groups.sentTexts, [], "the caption went as the caption of a file")
        let shown = shownOverTheApp()
        XCTAssertEqual(shown.count, 1, "not one alert of the photo the group refused")
        let alert = try XCTUnwrap(shown.first as? UIAlertController, "no alert of the photo the group refused")
        XCTAssertEqual(alert.title, String(localized: "error_failed_send_file"))
        XCTAssertEqual(alert.message, String(localized: "group_send_observer_role"), "the alert does not say why")
    }

    /// A text shared to a group from another app is a text of ours with no file: it goes whole, in one hand-over of
    /// its messages, dated as any text, never in parts of its own (7.1).
    func testASharedTextGoesToTheGroupInOneHandOver() throws {
        let t = Self.someTime()
        GroupWholeSend.clock = { t }
        let groups = WholeRecorder()
        let chat = try Self.group()
        let text = String(repeating: "word ", count: 999) + "word"

        ActiveSessionCoordinator.sendSharedText(text, toGroup: chat, groups: groups)

        let units = text as NSString
        let expected = AirTextLimit.groupMessages(of: text, headUnits: 0, room: AirGroupComposeLimit.bytes).map {
            $0.parts.map { units.substring(with: NSRange(location: $0.lowerBound, length: $0.count)) }
        }
        XCTAssertEqual(expected.map { $0.count }, [3, 1])
        XCTAssertEqual(groups.texts.map { $0.messages }, [expected], "the shared text did not go in one hand-over")
        XCTAssertEqual(groups.texts.map { $0.writtenMs }, [t])
        XCTAssertEqual(groups.sentTexts, [], "a part of the shared text went as a text of its own")
    }

    // MARK: - Helpers

    /// What stands over the window of the app, the last controller shown there.
    private static func topOfTheApp() -> UIViewController? {
        var top = UIApplication.shared.delegate?.window??.rootViewController
        while let shown = top?.presentedViewController {
            top = shown
        }
        return top
    }

    /// What the app brought over the window of the app since the test began, the first first, once the first is up
    /// and the main loop ran half a second more: the alert of a file refused comes on the main queue after it.
    private func shownOverTheApp() -> [UIViewController] {
        func shown() -> [UIViewController] {
            var controllers: [UIViewController] = []
            var next = shownBefore?.presentedViewController
            while let controller = next {
                controllers.append(controller)
                next = controller.presentedViewController
            }
            return controllers
        }
        runMainLoop(seconds: 10) { shown().first.map { !$0.isBeingPresented } ?? false }
        runMainLoop(seconds: 0.5) { false }
        return shown()
    }

    /// KHANDAQ (MSG-44 I-A2): what the test left over the window of the app is taken down once it is up, and waited for
    /// until it is gone, so that the next test finds the window as this one did. The app puts an alert over the first
    /// controller over its window: the alerts of the two photos refused stood one over the other, and no alert of a
    /// test after them came up.
    private func takeDownWhatTheTestLeftOverTheApp() {
        guard let before = shownBefore, let left = before.presentedViewController else {
            return
        }
        runMainLoop {
            before.transitionCoordinator == nil && !left.isBeingPresented
                && Self.topOfTheApp()?.isBeingPresented != true
        }
        before.dismiss(animated: false, completion: nil)
        runMainLoop { before.presentedViewController == nil }
        XCTAssertNil(before.presentedViewController, "what the test left over the window of the app stayed")
    }

    /// Runs the main run loop until `done` holds, for at most `seconds`: presentations take their animated time.
    private func runMainLoop(seconds: TimeInterval = 5, until done: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !done() && Date() < deadline {
            RunLoop.main.run(until: Date().addingTimeInterval(0.02))
        }
    }

    /// A photo of 8 by 8 points, all grey.
    private static func photo() -> UIImage {
        return UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8)).image { context in
            UIColor.gray.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
        }
    }

    /// A time well ahead of now, the test's own: the floors other tests left are behind it.
    private static func someTime() -> Int64 {
        return GroupWholeSend.deviceClock() + 86_400_000 + Int64.random(in: 0 ..< 1_000_000)
    }

    private static func chatId() -> String {
        return (0 ..< 32).map { _ in String(format: "%02X", UInt8.random(in: 0 ... 255)) }.joined()
    }

    /// A group of the app's classes (this bundle has copies of its own), held by no profile.
    private static func group(chatId: String? = GroupWholeSendTests.chatId()) throws -> OCTChat {
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 5
        chat.groupName = "Book club"
        chat.groupChatIdHex = chatId
        return chat
    }

    /// The field of the group's screen over `groups`, with a profile of the test's own.
    private func inputManager(of chat: OCTChat, over groups: OCTSubmanagerGroupsMock) throws -> ChatGroupInputViewManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("whole-send-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        directories.append(directory)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(
            databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let input = ChatInputView(theme: ThemeAppearance.resolvedTheme())
        input.useAirStyle()
        let presenter = UIViewController()
        let manager = ChatGroupInputViewManager(inputView: input,
                                                chat: chat,
                                                submanagerGroups: groups,
                                                submanagerObjects: objects,
                                                presentingViewController: presenter)
        kept += [realmManager, objects, groups, input, presenter, manager]
        return manager
    }
}

/// The groups of the mock profile with what they were handed: each text, its messages and the time it was written,
/// and any text handed over by itself. `refusing`: the part objcTox refuses, counted over all of the text's parts.
/// `refusesFiles`: the core refuses each file on the spot, with `fileRefusal`; `filesHanded` counts the files handed to
/// it.
private final class WholeRecorder: OCTSubmanagerGroupsMock {
    private(set) var texts: [(messages: [[String]], writtenMs: Int64)] = []
    private(set) var sentTexts: [String] = []
    private(set) var filesHanded = 0
    var refusing: UInt?
    var refusesFiles = false
    var fileRefusal: NSError?

    override func sendText(to chat: OCTChat, messages: [[String]], writtenMs: Int64,
                           successBlock: (([OCTMessageAbstract]) -> Void)?, failureBlock: ((UInt, Error?) -> Void)?) {
        texts.append((messages: messages, writtenMs: writtenMs))
        if let refusing = refusing {
            failureBlock?(refusing, NSError(domain: kOCTToxErrorDomain,
                                            code: OCTToxErrorGroupSendMessage.permissions.rawValue, userInfo: nil))
            return
        }
        successBlock?([])
    }

    override func sendMessage(to chat: OCTChat!, text: String!, type: OCTToxMessageType,
                              successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        sentTexts.append(text ?? "")
        successBlock?(nil)
    }

    override func sendFile(atPath filePath: String!, to chat: OCTChat!, moveToUploads: Bool, replyHeader: String?,
                           msgIdHex: String?, offeredBlock: ((OCTMessageAbstract?) -> Void)?,
                           successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        filesHanded += 1
        if refusesFiles {
            failureBlock?(fileRefusal)
            return
        }
        super.sendFile(atPath: filePath, to: chat, moveToUploads: moveToUploads, replyHeader: replyHeader,
                       msgIdHex: msgIdHex, offeredBlock: offeredBlock, successBlock: successBlock,
                       failureBlock: failureBlock)
    }
}
