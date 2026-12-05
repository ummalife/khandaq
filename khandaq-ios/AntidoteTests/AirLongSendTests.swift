// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a send to a group with a file of more than 500 MB asks
/// first, with the time it takes, and can go to a person instead, as Android's GroupLongSend and the desktop have it.
final class AirLongSendTests: XCTestCase {
    private let megabyte: Int64 = 1_000_000
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        window?.rootViewController?.dismiss(animated: false)
        window?.isHidden = true
        window = nil
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        kept = []
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    func testThePlanOfASendToAGroup() {
        let cap = LargeFileRules.capBytes
        var plan = LargeFileRules.longSendPlan(sizes: [600 * megabyte], groupCapBytes: cap)
        XCTAssertEqual(plan, LargeFileRules.LongSendPlan(files: 1, bytes: 600 * megabyte, largestBytes: 600 * megabyte,
                                                         fitsPersonal: true))
        XCTAssertTrue(plan.asks)
        // Many files of 500 MB ask nothing: the largest decides.
        plan = LargeFileRules.longSendPlan(sizes: [500 * megabyte, 500 * megabyte, 500 * megabyte], groupCapBytes: cap)
        XCTAssertEqual(plan.bytes, 1500 * megabyte)
        XCTAssertFalse(plan.asks)
        // One over the group's cap, or of no size, is refused by the send itself: it neither asks nor counts.
        plan = LargeFileRules.longSendPlan(sizes: [cap + 1, 0, 10 * megabyte], groupCapBytes: cap)
        XCTAssertEqual(plan.files, 1)
        XCTAssertEqual(plan.bytes, 10 * megabyte)
        XCTAssertFalse(plan.asks)
        // A file a personal chat does not take.
        plan = LargeFileRules.longSendPlan(sizes: [600 * megabyte], groupCapBytes: cap, personCapBytes: 550 * megabyte)
        XCTAssertFalse(plan.fitsPersonal)
        // While v2 sending is off a group takes 200 MiB, so nothing asks yet.
        XCTAssertFalse(LargeFileRules.groupV2Send)
        XCTAssertEqual(LargeFileRules.groupSendCapBytes(), LargeFileRules.v1GroupCapBytes)
        XCTAssertEqual(LargeFileRules.groupSendCapBytes(v2Send: true), cap)
        XCTAssertFalse(LargeFileRules.longSendPlan(sizes: [600 * megabyte],
                                                   groupCapBytes: LargeFileRules.groupSendCapBytes()).asks)
    }

    func testTheQuestionSaysTheFileAndTheTimeItTakes() {
        let plan = LargeFileRules.longSendPlan(sizes: [600 * megabyte], groupCapBytes: LargeFileRules.capBytes)
        let seconds = LargeFileRules.longSendSeconds(size: 600 * megabyte, members: 3, relayed: false)
        XCTAssertEqual(seconds, 3434)
        var question = AirLongSend.question(plan: plan, single: ("lecture.mp4", 600 * megabyte), members: 3, relayed: false)
        XCTAssertEqual(question.title, "Send to the group?")
        XCTAssertEqual(question.message, NameDisplay.isolate("lecture.mp4") + " (" + AirByteSize.text(600 * megabyte) + ")\n"
                       + "About 57 min to send to the group.")
        XCTAssertTrue(question.offersPersonal)
        // Two files together, named by none; past a day.
        let large = LargeFileRules.longSendPlan(sizes: [2000 * megabyte, 1500 * megabyte], groupCapBytes: LargeFileRules.capBytes)
        question = AirLongSend.question(plan: large, single: nil, members: 40, relayed: false)
        XCTAssertEqual(question.message, "More than a day to send to the group.")
        // A file a personal chat does not take: no such choice, and why.
        let narrow = LargeFileRules.longSendPlan(sizes: [600 * megabyte], groupCapBytes: LargeFileRules.capBytes,
                                                 personCapBytes: 550 * megabyte)
        question = AirLongSend.question(plan: narrow, single: nil, members: 1, relayed: true)
        XCTAssertFalse(question.offersPersonal)
        XCTAssertEqual(question.message.components(separatedBy: "\n").last, "A personal chat takes files up to 2 GB.")
        // In another language.
        AppLanguage.set("ru")
        XCTAssertEqual(AirLongSend.question(plan: plan, single: nil, members: 3, relayed: false).message,
                       "Отправка в группу займёт около 57 мин.")
    }

    func testTheSheetOffersAPersonalChatOnlyWhenItTakesTheFiles() {
        let plan = LargeFileRules.longSendPlan(sizes: [600 * megabyte], groupCapBytes: LargeFileRules.capBytes)
        let question = AirLongSend.question(plan: plan, single: nil, members: 2, relayed: false)
        var sheet = AirLongSend.sheet(question, source: nil, send: {}, personal: {})
        XCTAssertEqual(sheet.title, "Send to the group?")
        XCTAssertEqual(sheet.actions.map { $0.title ?? "" }, ["Send", "Send in a personal chat", "Cancel"])
        XCTAssertEqual(sheet.actions.last?.style, .cancel)
        let narrow = AirLongSend.Question(title: question.title, message: question.message, offersPersonal: false)
        sheet = AirLongSend.sheet(narrow, source: nil, send: {}, personal: {})
        XCTAssertEqual(sheet.actions.map { $0.title ?? "" }, ["Send", "Cancel"])
    }

    func testFilesGoToAPersonOnlyWhenTheyAreAFriendNotBlocked() throws {
        let words = "\u{2068}Amina\u{2069} is blocked on this device: the files were not sent."
        XCTAssertEqual(AirLongSend.personalRefusal(friend: nil, name: "Amina", isBlocked: { _ in false }), words)
        let friend = try appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.publicKey = String(repeating: "AB", count: 32)
        XCTAssertEqual(AirLongSend.personalRefusal(friend: friend, name: "Amina", isBlocked: { _ in true }), words)
        XCTAssertNil(AirLongSend.personalRefusal(friend: friend, name: "Amina", isBlocked: { _ in false }))
    }

    func testAPickerOfOneChatMovesItsMark() {
        func chat(_ id: String, refusal: String = "") -> ForwardTargets.Chat {
            return ForwardTargets.Chat(id: id, kind: .person, title: id, pinned: false, pinIndex: -1, latestMs: 0,
                                       refusal: refusal, gone: .none)
        }
        var choice = ForwardPicker.Choice(chats: [chat("a"), chat("b"), chat("c", refusal: "Read only")], privateOf: nil,
                                          oneChat: true)
        XCTAssertEqual(choice.tap(chat("a")), .marked)
        XCTAssertEqual(choice.tap(chat("b")), .marked)
        XCTAssertEqual(choice.marked.map { $0.id }, ["b"])
        XCTAssertEqual(choice.tap(chat("c", refusal: "Read only")), .dimmed)
        XCTAssertEqual(choice.marked.map { $0.id }, ["b"])
        XCTAssertEqual(choice.tap(chat("b")), .unmarked)
        XCTAssertTrue(choice.marked.isEmpty)
        // A picker of many keeps every mark.
        var many = ForwardPicker.Choice(chats: [chat("a"), chat("b")], privateOf: nil)
        _ = many.tap(chat("a"))
        _ = many.tap(chat("b"))
        XCTAssertEqual(many.marked.map { $0.id }, ["a", "b"])
    }

    /// A file picked with File in a group: with the cap of a group while v2 sending is off nothing asks; with the one cap,
    /// one of 600 MB asks with its name, size and time, and one of 500 MB does not.
    func testAFilePickedInAGroupAsksOnlyOverWhatTheGroupTakes() throws {
        let (screen, presenter) = try groupComposer()
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("long-send-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        directories.append(folder)
        let large = try sparse(folder.appendingPathComponent("lecture.mp4"), bytes: 600 * megabyte)
        let half = try sparse(folder.appendingPathComponent("notes.zip"), bytes: 500 * megabyte)
        var asked: [AirLongSend.Question] = []
        screen.longSendAsked = { asked.append($0) }
        let picker = UIDocumentPickerViewController(documentTypes: ["public.item"], in: .import)

        screen.documentPicker(picker, didPickDocumentsAt: [large])
        XCTAssertEqual((presenter.presentedViewController as? UIAlertController)?.title, "lecture.mp4", "the question of the file")
        dismissShown(presenter)

        screen.groupSendCapBytes = LargeFileRules.capBytes
        screen.documentPicker(picker, didPickDocumentsAt: [half])
        XCTAssertEqual((presenter.presentedViewController as? UIAlertController)?.title, "notes.zip")
        dismissShown(presenter)

        var once = false
        let came = expectation(description: "the question comes once the pace is read")
        screen.longSendAsked = { question in
            asked.append(question)
            if !once {
                once = true
                came.fulfill()
            }
        }
        screen.documentPicker(picker, didPickDocumentsAt: [large])
        wait(for: [came], timeout: 5)
        screen.longSendAsked = nil
        XCTAssertEqual(asked.count, 1)
        XCTAssertEqual(asked.first?.message.components(separatedBy: "\n").first,
                       NameDisplay.isolate("lecture.mp4") + " (" + AirByteSize.text(600 * megabyte) + ")")
        let sheet = presenter.presentedViewController as? UIAlertController
        XCTAssertEqual(sheet?.title, "Send to the group?")
        XCTAssertEqual(sheet?.actions.map { $0.title ?? "" } ?? [], ["Send", "Send in a personal chat", "Cancel"])
        dismissShown(presenter)
    }

    // MARK: - Helpers

    /// Takes away what `presenter` shows, once it is on screen, and waits until it is gone.
    private func dismissShown(_ presenter: UIViewController) {
        let deadline = Date().addingTimeInterval(3)
        while presenter.presentedViewController?.isBeingPresented == true && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        presenter.dismiss(animated: false)
        while presenter.presentedViewController != nil && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
    }

    private func sparse(_ url: URL, bytes: Int64) throws -> URL {
        XCTAssertTrue(FileManager.default.createFile(atPath: url.path, contents: nil))
        let handle = try FileHandle(forWritingTo: url)
        try handle.truncate(atOffset: UInt64(bytes))
        try handle.close()
        return url
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    /// The composer of a group in a window of its own, as AirVoiceHoldTests builds it.
    private func groupComposer() throws -> (ChatGroupInputViewManager, UIViewController) {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("long-send-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        directories.append(directory)
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 4
        realmManager.add(chat)
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let input = ChatInputView(theme: try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8)))
        let groups = OCTSubmanagerGroupsMock()
        groups.groupFilePaceMembers = 3
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let presenter = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = presenter
        window.isHidden = false
        self.window = window
        presenter.view.addSubview(input)
        input.frame = CGRect(x: 0, y: 780, width: 390, height: 64)
        let screen = ChatGroupInputViewManager(inputView: input,
                                               chat: chat,
                                               submanagerGroups: groups,
                                               submanagerObjects: objects,
                                               presentingViewController: presenter)
        kept += [realmManager, input, groups, objects, presenter, screen]
        return (screen, presenter)
    }
}
