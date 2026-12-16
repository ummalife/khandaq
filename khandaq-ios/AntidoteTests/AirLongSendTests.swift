// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): a send to a group that takes more than 15 minutes asks
/// first, with that time (task 24, D2), and can go to a person instead, as Android's GroupLongSend and the desktop have
/// it: from File, the send preview of photos and videos, and a share.
final class AirLongSendTests: XCTestCase {
    private let megabyte: Int64 = 1_000_000
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?
    private var directories: [URL] = []
    private var kept: [AnyObject] = []
    private var window: UIWindow?
    /// The chat of the last groupComposer.
    private var sharedChat: OCTChat?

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
        sharedChat = nil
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
        XCTAssertTrue(plan.asks(members: 1, relayed: false))
        // KHANDAQ (task 24, D2): the files of a send and the members count together: three of 60 MB to 3 members ask,
        // one of them alone to 7 does not.
        plan = LargeFileRules.longSendPlan(sizes: [60 * megabyte, 60 * megabyte, 60 * megabyte], groupCapBytes: cap)
        XCTAssertEqual(plan.bytes, 180 * megabyte)
        XCTAssertTrue(plan.asks(members: 3, relayed: false))
        XCTAssertFalse(LargeFileRules.longSendPlan(sizes: [60 * megabyte], groupCapBytes: cap).asks(members: 7, relayed: false))
        // The owner's screenshot: a video of 155.1 MB, under the cap of v1, to 186 members asks with 15 h 17 min; to 3
        // it goes in under 15 minutes, to 4 it asks, and to one over a relay too.
        let video = LargeFileRules.longSendPlan(sizes: [155_100_000], groupCapBytes: LargeFileRules.v1GroupCapBytes)
        XCTAssertTrue(video.asks(members: 186, relayed: false))
        XCTAssertEqual(video.seconds(members: 186, relayed: false), 55_025)
        XCTAssertFalse(video.asks(members: 3, relayed: false))
        XCTAssertTrue(video.asks(members: 4, relayed: false))
        XCTAssertTrue(video.asks(members: 1, relayed: true))
        // One over the group's cap, or of no size, is refused by the send itself: it neither asks nor counts.
        plan = LargeFileRules.longSendPlan(sizes: [cap + 1, 0, 10 * megabyte], groupCapBytes: cap)
        XCTAssertEqual(plan.files, 1)
        XCTAssertEqual(plan.bytes, 10 * megabyte)
        XCTAssertFalse(plan.asks(members: 40, relayed: false), "10 MB to 40 members: 763 s")
        XCTAssertFalse(LargeFileRules.LongSendPlan().asks(members: 1000, relayed: true))
        // A file a personal chat does not take.
        plan = LargeFileRules.longSendPlan(sizes: [600 * megabyte], groupCapBytes: cap, personCapBytes: 550 * megabyte)
        XCTAssertFalse(plan.fitsPersonal)
        // MED-16: v2 sending is on, so a group takes the one cap and a file of 600 MB asks first; with it off (the
        // desktop until its next release) a group took 200 MiB, and a file over it was refused and asked nothing.
        XCTAssertTrue(LargeFileRules.groupV2Send)
        XCTAssertEqual(LargeFileRules.groupSendCapBytes(), cap)
        XCTAssertEqual(LargeFileRules.groupSendCapBytes(v2Send: false), LargeFileRules.v1GroupCapBytes)
        XCTAssertTrue(LargeFileRules.longSendPlan(sizes: [600 * megabyte],
                                                  groupCapBytes: LargeFileRules.groupSendCapBytes())
            .asks(members: 100, relayed: true))
        XCTAssertFalse(LargeFileRules.longSendPlan(sizes: [600 * megabyte],
                                                   groupCapBytes: LargeFileRules.groupSendCapBytes(v2Send: false))
            .asks(members: 100, relayed: true))
    }

    func testTheQuestionSaysTheFileAndTheTimeItTakes() {
        let plan = LargeFileRules.longSendPlan(sizes: [600 * megabyte], groupCapBytes: LargeFileRules.capBytes)
        let seconds = LargeFileRules.longSendSeconds(size: 600 * megabyte, members: 3, relayed: false)
        XCTAssertEqual(seconds, 3434)
        var question = AirLongSend.question(plan: plan, single: ("lecture.mp4", 600 * megabyte), members: 3, relayed: false)
        XCTAssertEqual(question.title, "Send to the group?")
        XCTAssertEqual(question.message, NameDisplay.isolate("lecture.mp4") + " (" + AirByteSize.text(600 * megabyte) + ")\n"
                       + "About 57 min to reach everyone.")
        XCTAssertTrue(question.offersPersonal)
        // Two files together, named by none; past a day.
        let large = LargeFileRules.longSendPlan(sizes: [2000 * megabyte, 1500 * megabyte], groupCapBytes: LargeFileRules.capBytes)
        question = AirLongSend.question(plan: large, single: nil, members: 40, relayed: false)
        XCTAssertEqual(question.message, "More than a day to reach everyone.")
        // A file a personal chat does not take: no such choice, and why.
        let narrow = LargeFileRules.longSendPlan(sizes: [600 * megabyte], groupCapBytes: LargeFileRules.capBytes,
                                                 personCapBytes: 550 * megabyte)
        question = AirLongSend.question(plan: narrow, single: nil, members: 1, relayed: true)
        XCTAssertFalse(question.offersPersonal)
        XCTAssertEqual(question.message.components(separatedBy: "\n").last, "A personal chat takes files up to 2 GB.")
        // In another language.
        AppLanguage.set("ru")
        XCTAssertEqual(AirLongSend.question(plan: plan, single: nil, members: 3, relayed: false).message,
                       "Доставка всем займёт около 57 мин.")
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

    /// A file picked with File in a group: the composer takes the cap of v2 sending, 2 GiB (MED-16); with the v1 cap,
    /// 200 MiB, one over it leaves on Send at once (and is refused there); one the group takes is weighed by the time
    /// it takes to its members (task 24, D2): 10 MB to 3 members leaves on Send, 300 MB to 3 asks with its name, size
    /// and time, and to one member goes on Send again.
    func testAFilePickedInAGroupAsksByTheTimeItTakes() throws {
        let (screen, presenter, groups) = try groupComposer()
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("long-send-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        directories.append(folder)
        let large = try sparse(folder.appendingPathComponent("lecture.mp4"), bytes: 600 * megabyte)
        let small = try sparse(folder.appendingPathComponent("notes.zip"), bytes: 10 * megabyte)
        let course = try sparse(folder.appendingPathComponent("course.mp4"), bytes: 300 * megabyte)
        var asked: [AirLongSend.Question] = []
        screen.longSendAsked = { asked.append($0) }
        let picker = UIDocumentPickerViewController(documentTypes: ["public.item"], in: .import)

        XCTAssertEqual(screen.groupSendCapBytes, LargeFileRules.capBytes, "v2 sending on: a group takes 2 GiB")
        screen.groupSendCapBytes = LargeFileRules.groupSendCapBytes(v2Send: false)
        screen.documentPicker(picker, didPickDocumentsAt: [large])
        XCTAssertEqual((presenter.presentedViewController as? UIAlertController)?.title, "lecture.mp4", "the question of the file")
        dismissShown(presenter)

        screen.groupSendCapBytes = LargeFileRules.capBytes
        screen.documentPicker(picker, didPickDocumentsAt: [small])
        XCTAssertEqual(shownTitle(presenter), "notes.zip", "10 MB to 3 members: under a minute")
        dismissShown(presenter)

        screen.documentPicker(picker, didPickDocumentsAt: [course])
        XCTAssertEqual(shownTitle(presenter), "Send to the group?")
        XCTAssertEqual(asked.count, 1)
        XCTAssertEqual(asked.first?.message,
                       NameDisplay.isolate("course.mp4") + " (" + AirByteSize.text(300 * megabyte) + ")\n"
                       + "About 29 min to reach everyone.")
        let sheet = presenter.presentedViewController as? UIAlertController
        XCTAssertEqual(sheet?.actions.map { $0.title ?? "" } ?? [], ["Send", "Send in a personal chat", "Cancel"])
        dismissShown(presenter)

        groups.groupFilePaceMembers = 1
        screen.documentPicker(picker, didPickDocumentsAt: [course])
        XCTAssertEqual(shownTitle(presenter), "course.mp4", "300 MB to one member: 9 min 32 s")
        dismissShown(presenter)
        screen.longSendAsked = nil
        XCTAssertEqual(asked.count, 1)
    }

    /// KHANDAQ (task 24, D2): the photos and videos of the send preview are weighed as the group gets them: a photo by
    /// the bytes the preview counted, a video by those its export is expected to give (a file AVFoundation cannot read:
    /// its own size up to the cap of what goes, 200 MiB). A photo of 1 MB to 3 members goes at once; a video of 150 MB
    /// to 4 asks with its name, and to 3 it would not.
    func testThePhotosAndVideosOfThePreviewAskByTheTimeTheyTake() throws {
        let (screen, presenter, groups) = try groupComposer()
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("long-send-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        directories.append(folder)
        var asked: [AirLongSend.Question] = []
        screen.longSendAsked = { asked.append($0) }
        // The photo goes, and a send plays message_out: no sound of the Mac in a test.
        let sounds = UserDefaultsManager()
        let soundsWere = sounds.chatSoundsEnabled
        sounds.chatSoundsEnabled = false
        defer {
            sounds.chatSoundsEnabled = soundsWere
        }

        let photo = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8)).image { context in
            UIColor.gray.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
        }
        screen.sendOrAskPreviewItems([.image(photo, fileName: "photo.jpg")], countedPhotos: [1 * megabyte], caption: "",
                                     asAlbum: false)
        let sent = Date().addingTimeInterval(5)
        while groups.sentFilePaths.isEmpty && Date() < sent {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTAssertEqual(groups.sentFilePaths.count, 1, "the photo went without a question")
        XCTAssertTrue(asked.isEmpty)

        let video = try sparse(folder.appendingPathComponent("clip.mov"), bytes: 150 * megabyte)
        XCTAssertEqual(VideoSendPreprocessor.expectedBytes(ofVideoAt: video), 150 * megabyte)
        groups.groupFilePaceMembers = 4
        screen.sendOrAskPreviewItems([.video(video, fileName: "clip.mov")], countedPhotos: [nil], caption: "Lesson",
                                     asAlbum: false)
        XCTAssertEqual(shownTitle(presenter), "Send to the group?")
        XCTAssertEqual(asked.count, 1)
        XCTAssertEqual(asked.first?.message,
                       NameDisplay.isolate("clip.mov") + " (" + AirByteSize.text(150 * megabyte) + ")\n"
                       + "About 19 min to reach everyone.")
        XCTAssertTrue(asked.first?.offersPersonal ?? false)
        dismissShown(presenter)
        screen.longSendAsked = nil
        XCTAssertEqual(groups.sentFilePaths.count, 1, "nothing more went while the question was up")
        XCTAssertFalse(LargeFileRules.longSendPlan(sizes: [150 * megabyte], groupCapBytes: LargeFileRules.v1GroupCapBytes)
            .asks(members: 3, relayed: false))
    }

    /// KHANDAQ (task 24, D2): the files of a share to a group leave its inbox for a folder of their own, then go at
    /// once, or after the question when they take more than 15 minutes; Cancel removes them.
    func testTheFilesOfAShareToAGroupAskByTheTimeTheyTake() throws {
        let (_, presenter, groups) = try groupComposer()
        let chat = try XCTUnwrap(sharedChat)
        let inbox = FileManager.default.temporaryDirectory.appendingPathComponent("long-send-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: inbox, withIntermediateDirectories: true)
        directories.append(inbox)
        let small = try sparse(inbox.appendingPathComponent("notes.zip"), bytes: 10 * megabyte)
        var went: [[String]] = []
        let gone = expectation(description: "a small file goes after the pace is read")
        AirLongSend.sendShared([small.path], to: chat, groups: groups, root: { presenter }, send: { paths in
            went.append(paths)
            gone.fulfill()
        })
        wait(for: [gone], timeout: 5)
        XCTAssertEqual(went.first?.count, 1)
        let held = try XCTUnwrap(went.first?.first)
        XCTAssertTrue(held.hasPrefix(AirLongSend.heldRoot.path), "out of the inbox: \(held)")
        XCTAssertEqual((held as NSString).lastPathComponent, "notes.zip")
        XCTAssertFalse(FileManager.default.fileExists(atPath: small.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: held))
        AirLongSend.release([held])
        XCTAssertFalse(FileManager.default.fileExists(atPath: held))

        // Under the group's cap (200 MiB while v2 sending is off): 180 MB to 3 members, 1,030 s.
        let large = try sparse(inbox.appendingPathComponent("course.mp4"), bytes: 180 * megabyte)
        var asked: [AirLongSend.Question] = []
        AirLongSend.sendShared([large.path], to: chat, groups: groups, root: { presenter }, send: { paths in
            went.append(paths)
        }, asked: { asked.append($0) })
        XCTAssertEqual(shownTitle(presenter), "Send to the group?")
        XCTAssertEqual(asked.first?.message,
                       NameDisplay.isolate("course.mp4") + " (" + AirByteSize.text(180 * megabyte) + ")\n"
                       + "About 17 min to reach everyone.")
        let sheet = try XCTUnwrap(presenter.presentedViewController as? UIAlertController)
        XCTAssertEqual(sheet.actions.map { $0.title ?? "" }, ["Send", "Send in a personal chat", "Cancel"])
        XCTAssertEqual(went.count, 1, "nothing goes before the answer")
        let heldLarge = try XCTUnwrap(try FileManager.default.subpathsOfDirectory(atPath: AirLongSend.heldRoot.path)
            .first { $0.hasSuffix("course.mp4") })
        XCTAssertTrue(FileManager.default.fileExists(atPath: AirLongSend.heldRoot.appendingPathComponent(heldLarge).path))
        AirLongSend.release([AirLongSend.heldRoot.appendingPathComponent(heldLarge).path])
        dismissShown(presenter)
    }

    /// With TEST_RUNNER_LONGSEND_SHOTS set to a folder, pictures for the eyes (task 24, D2): in a group where the file
    /// goes to 186 members, the video of 155.1 MB of the owner's screenshot picked with File asks with its time, in
    /// English and in Russian; a file of 2 MB leaves on Send under its name, without the question.
    func testPicturesOfTheQuestionForTheEyes() throws {
        guard let folder = ProcessInfo.processInfo.environment["LONGSEND_SHOTS"].map({ URL(fileURLWithPath: $0) }) else {
            throw XCTSkip("pictures for the eyes, only with TEST_RUNNER_LONGSEND_SHOTS")
        }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let files = FileManager.default.temporaryDirectory.appendingPathComponent("long-send-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: files, withIntermediateDirectories: true)
        directories.append(files)
        let video = try sparse(files.appendingPathComponent("lecture.mp4"), bytes: 155_100_000)
        let small = try sparse(files.appendingPathComponent("notes.pdf"), bytes: 2 * megabyte)
        let clip = try sparse(files.appendingPathComponent("clip.mov"), bytes: 150 * megabyte)
        let picker = UIDocumentPickerViewController(documentTypes: ["public.item"], in: .import)
        for language in ["en", "ru"] {
            AppLanguage.set(language)
            let (screen, presenter, groups) = try groupComposer()
            groups.groupFilePaceMembers = 186
            screen.documentPicker(picker, didPickDocumentsAt: [video])
            XCTAssertNotNil(shownTitle(presenter))
            try shoot(presenter, into: folder.appendingPathComponent("ios-d2-video-186-\(language).png"))
            dismissShown(presenter)
            screen.documentPicker(picker, didPickDocumentsAt: [small])
            XCTAssertEqual(shownTitle(presenter), "notes.pdf")
            try shoot(presenter, into: folder.appendingPathComponent("ios-d2-small-186-\(language).png"))
            dismissShown(presenter)
            // A video of the send preview, weighed as its export is expected to make it.
            screen.sendOrAskPreviewItems([.video(clip, fileName: "clip.mov")], countedPhotos: [nil], caption: "",
                                         asAlbum: false)
            XCTAssertEqual(shownTitle(presenter), String(localized: "air_long_send_title"))
            try shoot(presenter, into: folder.appendingPathComponent("ios-d2-preview-video-186-\(language).png"))
            dismissShown(presenter)
            presenter.view.window?.isHidden = true
        }
    }

    // MARK: - Helpers

    /// Every window on screen of the size of `presenter`'s, drawn as its layers are, light, into `file`.
    private func shoot(_ presenter: UIViewController, into file: URL) throws {
        let window = try XCTUnwrap(presenter.view.window)
        window.overrideUserInterfaceStyle = .light
        AppLanguage.applyDirection(to: window)
        let settled = Date().addingTimeInterval(1.5)
        while Date() < settled {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        let others = UIApplication.shared.windows.filter {
            !$0.isHidden && $0 !== window && $0.frame.size == window.frame.size && $0.windowLevel >= window.windowLevel
        }
        let image = UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { context in
            window.layer.render(in: context.cgContext)
            for other in others {
                other.layer.render(in: context.cgContext)
            }
        }
        try XCTUnwrap(UIImagePNGRepresentation(image)).write(to: file)
    }

    /// The title of what `presenter` shows once something is up, waited for up to 5 s.
    private func shownTitle(_ presenter: UIViewController) -> String? {
        let deadline = Date().addingTimeInterval(5)
        while !(presenter.presentedViewController is UIAlertController) && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        return (presenter.presentedViewController as? UIAlertController)?.title
    }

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
    private func groupComposer() throws -> (ChatGroupInputViewManager, UIViewController, OCTSubmanagerGroupsMock) {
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
        sharedChat = chat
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
        return (screen, presenter, groups)
    }
}
