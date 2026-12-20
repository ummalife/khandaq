// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
@testable import Antidote

/// KHANDAQ (28.11.2026, groups-2811 SPEC item 1): a message of ours edited in the field, as in other messengers (it was
/// a one-line alert): the bar over the field says "Editing" with the words as they were, the field holds them on their
/// lines, and the arrow saves. The reply the message is stays out of the field: its header is kept as it is.
final class ChatEditingBarSnapshotTest: SnapshotBaseTest {
    private let reply = "[KQ|42|A1B2C3D4|1795867200000|Amina]\nWhere do we meet?\n[KQ/end]\nOn my way,\nat the gate in five minutes"
    /// The window of the composers while they are shown.
    private var shown: UIWindow?
    /// What the buttons of the bars of Select call: nothing is pressed.
    private let selectTarget = SelectBarTarget()
    /// The direction the views coming into a window were given before the test (TestViewDirection), put back after it.
    private var directionBefore: [UISemanticContentAttribute] = []

    override func setUp() {
        super.setUp()
        directionBefore = [TestViewDirection.views, TestViewDirection.tables, TestViewDirection.collections]
        direction(.forceLeftToRight)
    }

    override func tearDown() {
        shown?.isHidden = true
        shown = nil
        if directionBefore.count == 3 {
            TestViewDirection.views = directionBefore[0]
            TestViewDirection.tables = directionBefore[1]
            TestViewDirection.collections = directionBefore[2]
        }
        super.tearDown()
    }

    /// Not a throwing test: its name names the reference images, and a throwing one ends in "AndReturnError:".
    func testTheFieldHoldsTheWordsUnderTheEditingBar() {
        for rightToLeft in [false, true] {
            do {
                let (container, kept) = try composer(rightToLeft: rightToLeft)
                FBSnapshotVerifyView(container, identifier: rightToLeft ? "right-to-left" : "normal")
                withExtendedLifetime(kept) {}
            }
            catch {
                XCTFail("no composer to edit in: \(error)")
            }
        }
    }

    /// KHANDAQ (redesign v2, C03, the kit's .compose; mockups chat-light, chat-dark): the composer of a conversation,
    /// empty with the microphone and with words and send: the paperclip outside the field, the field on field-fill at
    /// the composer's radius, the round plate of the action colour; light, dark and right to left.
    func testTheComposerOfAConversation() {
        FBSnapshotVerifyView(composers(style: .light, rightToLeft: false), identifier: "light")
        FBSnapshotVerifyView(composers(style: .dark, rightToLeft: false), identifier: "dark")
        FBSnapshotVerifyView(composers(style: .light, rightToLeft: true), identifier: "right-to-left")
    }

    /// The same in Arabic: the words of the app's Arabic only (not AppLanguage.set, whose appearance outlives a test).
    func testTheComposerOfAConversationInArabic() {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj")
            return
        }
        Bundle.setLanguageBundle(arabic)
        FBSnapshotVerifyView(composers(style: .light, rightToLeft: true), identifier: "arabic")
    }

    /// KHANDAQ (redesign v2, C03; mockups reply, edit and editPending): the plates over the field: a reply (the name
    /// alone, VoiceOver hears "In reply to"), an edit, and an edit of a message still in transit with Cancel sending
    /// under it; light, dark and right to left.
    func testThePlatesOverTheField() {
        FBSnapshotVerifyView(plates(style: .light, rightToLeft: false), identifier: "light")
        FBSnapshotVerifyView(plates(style: .dark, rightToLeft: false), identifier: "dark")
        FBSnapshotVerifyView(plates(style: .light, rightToLeft: true), identifier: "right-to-left")
    }

    /// The same in Arabic: the words of the app's Arabic only.
    func testThePlatesOverTheFieldInArabic() {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj")
            return
        }
        Bundle.setLanguageBundle(arabic)
        FBSnapshotVerifyView(plates(style: .light, rightToLeft: true), identifier: "arabic")
    }

    /// KHANDAQ (redesign v2, C03 Select, client only: no mockup): the bar of the messages picked in a person's chat in the
    /// field's place, as the conversation lays it over the composer: Forward and Delete with the glyphs of the message
    /// menu, Delete in danger, the count of the picked between them, on the surface with a hairline over it; two picked,
    /// then many; light, dark and right to left.
    func testTheSelectBar() {
        FBSnapshotVerifyView(selectBars(style: .light, rightToLeft: false), identifier: "light")
        FBSnapshotVerifyView(selectBars(style: .dark, rightToLeft: false), identifier: "dark")
        FBSnapshotVerifyView(selectBars(style: .light, rightToLeft: true), identifier: "right-to-left")
    }

    /// The same in Arabic: its words and its digits.
    func testTheSelectBarInArabic() {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj")
            return
        }
        let savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        defer {
            UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        }
        UserDefaults.standard.set("ar", forKey: AppLanguage.storageKey)
        Bundle.setLanguageBundle(arabic)
        FBSnapshotVerifyView(selectBars(style: .light, rightToLeft: true), identifier: "arabic")
    }

    /// KHANDAQ (redesign v2, C06-group Select, client only: no mockup): a group's bar, a person's with Copy after
    /// Forward and the count still in the middle of the bar; light, dark and right to left.
    func testTheSelectBarOfAGroup() {
        FBSnapshotVerifyView(selectBars(style: .light, rightToLeft: false, group: true), identifier: "light")
        FBSnapshotVerifyView(selectBars(style: .dark, rightToLeft: false, group: true), identifier: "dark")
        FBSnapshotVerifyView(selectBars(style: .light, rightToLeft: true, group: true), identifier: "right-to-left")
    }

    /// The same in Arabic: its words and its digits.
    func testTheSelectBarOfAGroupInArabic() {
        guard let arabic = Bundle.main.path(forResource: "ar", ofType: "lproj").flatMap(Bundle.init(path:)) else {
            XCTFail("the app has no ar.lproj")
            return
        }
        let savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        defer {
            UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        }
        UserDefaults.standard.set("ar", forKey: AppLanguage.storageKey)
        Bundle.setLanguageBundle(arabic)
        FBSnapshotVerifyView(selectBars(style: .light, rightToLeft: true, group: true), identifier: "arabic")
    }

    /// Each mode of the plate: what it names, what VoiceOver hears, Cancel sending only for an edit in transit, which
    /// follows the tray (setEditInTransit) and calls back; the plate of a reply ignores the tray.
    func testThePlateSaysWhatTheFieldDoes() {
        let plate = ChatReplyPreviewView()
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Amina"
        meta.previewText = "Where do we meet?"
        plate.show(meta: meta, theme: theme)
        let title = plate.subviews.first { $0.accessibilityIdentifier == "air.chat.quote.title" } as? UILabel
        XCTAssertEqual(title?.text, NameDisplay.isolate("Amina"), "the plate names who it answers")
        XCTAssertEqual(title?.accessibilityLabel, ChatReplyPreviewView.title(for: meta), "VoiceOver hears the words of before")
        XCTAssertFalse(plate.showsTransit)
        plate.setEditInTransit(true)
        XCTAssertFalse(plate.showsTransit, "a reply's plate took the tray's mode")

        plate.showEditing(excerpt: "On my way", theme: theme)
        XCTAssertEqual(title?.text, String(localized: "chat_edit_bar_title"))
        XCTAssertFalse(plate.showsTransit)
        plate.setEditInTransit(true)
        XCTAssertTrue(plate.showsTransit)
        XCTAssertEqual(title?.text, String(localized: "air_filter_transit"))
        XCTAssertFalse(plate.cancelSendingButton.isHidden)
        XCTAssertEqual(plate.cancelSendingButton.accessibilityLabel, String(localized: "air_tray_cancel"))
        var cancelled = 0
        plate.onCancelSending = {
            cancelled += 1
        }
        plate.cancelSendingButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(cancelled, 1)
        plate.setEditInTransit(false)
        XCTAssertEqual(title?.text, String(localized: "chat_edit_bar_title"), "the message left: an edit again")
        XCTAssertTrue(plate.cancelSendingButton.isHidden)

        plate.showEditing(excerpt: "On my way", theme: theme, inTransit: true)
        XCTAssertTrue(plate.showsTransit)
        plate.hidePreview()
        XCTAssertFalse(plate.showsTransit)
        XCTAssertTrue(plate.isHidden)
    }

    /// KHANDAQ (redesign v2, C03 queue; mockups queue-light, queue-dark): the tray of messages in transit, folded and
    /// open, the pencil on the text that can be edited; light, dark and right to left.
    func testTheTrayOfMessagesInTransit() {
        FBSnapshotVerifyView(trays(style: .light, rightToLeft: false), identifier: "light")
        FBSnapshotVerifyView(trays(style: .dark, rightToLeft: false), identifier: "dark")
        FBSnapshotVerifyView(trays(style: .light, rightToLeft: true), identifier: "right-to-left")
    }

    /// The tray folded, then open, in a window of a phone's width, on the log's ground.
    private func trays(style: UIUserInterfaceStyle, rightToLeft: Bool) -> UIView {
        let width: CGFloat = 390
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 600))
        window.overrideUserInterfaceStyle = style
        let container = UIView(frame: window.bounds)
        container.backgroundColor = KQColor.bg
        window.addSubview(container)
        window.isHidden = false
        shown = window
        var first = AirQueueItem(id: "q1", text: "Amina, is the list still on? I want to stop by the shop after work",
                                 time: "12:30", status: .transit)
        first.editable = true
        var second = AirQueueItem(id: "q2", text: "And remind me how much water to take", time: "12:31", status: .transit)
        second.editable = true
        var above: NSLayoutYAxisAnchor = container.topAnchor
        for open in [false, true] {
            let tray = AirTrayView()
            tray.translatesAutoresizingMaskIntoConstraints = false
            container.addSubview(tray)
            NSLayoutConstraint.activate([
                tray.leadingAnchor.constraint(equalTo: container.leadingAnchor),
                tray.trailingAnchor.constraint(equalTo: container.trailingAnchor),
                tray.topAnchor.constraint(equalTo: above, constant: KQSpace.x8),
            ])
            above = tray.bottomAnchor
            tray.configure(items: [first, second], collapsed: "2 in transit", expanded: "In transit: 2",
                           detail: "They go when Amina is online")
            tray.setExpanded(open, animated: false)
            if rightToLeft {
                tray.forceRightToLeft()
            }
        }
        container.layoutIfNeeded()
        container.frame.size.height = (container.subviews.last?.frame.maxY ?? 0) + KQSpace.x8
        container.layoutIfNeeded()
        return container
    }

    /// Two bars of Select one under the other in a window of a phone's width, each over a composer as the conversation
    /// lays it (edge to edge with the field), on the log's ground: two messages picked, then 128. The bars stand in the
    /// view of a screen, as in a conversation, whose margins keep their buttons off the edges.
    private func selectBars(style: UIUserInterfaceStyle, rightToLeft: Bool, group: Bool = false) -> UIView {
        // Each view comes into the window turned the way of the picture, as the app's appearance proxy turns it while
        // the app's language runs against the phone's. With no direction given, as in a run where no test before had
        // picked a language, Delete and Forward stood 8 points from the edges right to left instead of 19 (window
        // ihr1, 20.12.2026).
        direction(rightToLeft ? .forceRightToLeft : .forceLeftToRight)
        let width: CGFloat = 390
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 400))
        window.overrideUserInterfaceStyle = style
        let screen = UIViewController()
        window.rootViewController = screen
        let container: UIView = screen.view
        container.frame = window.bounds
        container.backgroundColor = KQColor.bg
        window.isHidden = false
        shown = window
        var above: NSLayoutYAxisAnchor = container.topAnchor
        for count in [2, 128] {
            let input = ChatInputView(theme: theme)
            input.useAirStyle()
            input.translatesAutoresizingMaskIntoConstraints = false
            container.addSubview(input)
            let bar = ChatSelectBar(target: selectTarget, forward: #selector(SelectBarTarget.forward),
                                    delete: #selector(SelectBarTarget.delete),
                                    copy: group ? #selector(SelectBarTarget.copyPicked) : nil,
                                    identifiers: group ? "group.select" : "chat.select")
            bar.translatesAutoresizingMaskIntoConstraints = false
            container.addSubview(bar)
            NSLayoutConstraint.activate([
                input.leadingAnchor.constraint(equalTo: container.leadingAnchor),
                input.trailingAnchor.constraint(equalTo: container.trailingAnchor),
                input.topAnchor.constraint(equalTo: above, constant: KQSpace.x8),
                bar.leadingAnchor.constraint(equalTo: input.leadingAnchor),
                bar.trailingAnchor.constraint(equalTo: input.trailingAnchor),
                bar.topAnchor.constraint(equalTo: input.topAnchor),
                bar.bottomAnchor.constraint(equalTo: input.bottomAnchor),
            ])
            above = input.bottomAnchor
            bar.setCount(count)
            if rightToLeft {
                input.forceRightToLeft()
                bar.forceRightToLeft()
            }
        }
        container.layoutIfNeeded()
        container.frame.size.height = (container.subviews.last?.frame.maxY ?? 0) + KQSpace.x8
        container.layoutIfNeeded()
        return container
    }

    /// The three plates one under the other in a window of a phone's width, each over its composer's ground.
    private func plates(style: UIUserInterfaceStyle, rightToLeft: Bool) -> UIView {
        let width: CGFloat = 390
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 600))
        window.overrideUserInterfaceStyle = style
        let container = UIView(frame: window.bounds)
        container.backgroundColor = KQColor.bg
        window.addSubview(container)
        window.isHidden = false
        shown = window
        var meta = MessageReplyHelper.ReplyMeta()
        meta.senderName = "Amina Safina"
        meta.previewText = "I will send the packing list tonight"
        var above: NSLayoutYAxisAnchor = container.topAnchor
        for mode in 0..<3 {
            let plate = ChatReplyPreviewView()
            plate.translatesAutoresizingMaskIntoConstraints = false
            container.addSubview(plate)
            NSLayoutConstraint.activate([
                plate.leadingAnchor.constraint(equalTo: container.leadingAnchor),
                plate.trailingAnchor.constraint(equalTo: container.trailingAnchor),
                plate.topAnchor.constraint(equalTo: above, constant: KQSpace.x8),
            ])
            above = plate.bottomAnchor
            switch mode {
                case 0:
                    plate.show(meta: meta, theme: theme)
                case 1:
                    plate.showEditing(excerpt: "On my way, at the gate in five minutes", theme: theme)
                default:
                    plate.showEditing(excerpt: "And remind me how much water to take", theme: theme, inTransit: true)
            }
            if rightToLeft {
                plate.forceRightToLeft()
            }
        }
        container.layoutIfNeeded()
        container.frame.size.height = (container.subviews.last?.frame.maxY ?? 0) + KQSpace.x8
        container.layoutIfNeeded()
        return container
    }

    /// Two composers one under the other in a window of a phone's width: empty, then with words.
    private func composers(style: UIUserInterfaceStyle, rightToLeft: Bool) -> UIView {
        let width: CGFloat = 390
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: width, height: 400))
        window.overrideUserInterfaceStyle = style
        let container = UIView(frame: window.bounds)
        container.backgroundColor = KQColor.bg
        window.addSubview(container)
        window.isHidden = false
        shown = window
        var above: NSLayoutYAxisAnchor = container.topAnchor
        for words in ["", "See you at the gate"] {
            let input = ChatInputView(theme: theme)
            input.useAirStyle()
            input.voiceButtonEnabled = true
            input.translatesAutoresizingMaskIntoConstraints = false
            container.addSubview(input)
            NSLayoutConstraint.activate([
                input.leadingAnchor.constraint(equalTo: container.leadingAnchor),
                input.trailingAnchor.constraint(equalTo: container.trailingAnchor),
                input.topAnchor.constraint(equalTo: above, constant: KQSpace.x8),
            ])
            above = input.bottomAnchor
            if rightToLeft {
                input.forceRightToLeft()
            }
            container.layoutIfNeeded()
            input.text = words
        }
        container.layoutIfNeeded()
        container.frame.size.height = (container.subviews.last?.frame.maxY ?? 0) + KQSpace.x8
        container.layoutIfNeeded()
        return container
    }

    /// The composer of a conversation with the bar over it, editing `reply`. The row turns before its setup, as an
    /// Arabic phone has it. Out of a window, so the field shows no caret.
    private func composer(rightToLeft: Bool) throws -> (UIView, [AnyObject]) {
        let width: CGFloat = 390
        let container = UIView(frame: CGRect(x: 0, y: 0, width: width, height: 300))
        container.backgroundColor = KQColor.surface
        let input = ChatInputView(theme: theme)
        input.useAirStyle()
        input.translatesAutoresizingMaskIntoConstraints = false
        container.addSubview(input)
        NSLayoutConstraint.activate([
            input.leadingAnchor.constraint(equalTo: container.leadingAnchor),
            input.trailingAnchor.constraint(equalTo: container.trailingAnchor),
            input.bottomAnchor.constraint(equalTo: container.bottomAnchor),
        ])
        let replyController = ChatReplyController()
        replyController.install(in: container, above: input, theme: theme)
        replyController.previewView.topAnchor.constraint(equalTo: container.topAnchor).isActive = true

        let message = try ownText(reply)
        let editor = ChatMessageEditor(inputView: input, replyController: replyController, theme: theme,
                                       message: { _ in message }, rules: .direct, save: { _, _ in })
        if rightToLeft {
            container.forceRightToLeft()
        }
        container.layoutIfNeeded()
        editor.begin(message, parts: MessageReplyHelper.editableParts(reply), isSaved: false)
        // The field measures its lines at its width, which it has once laid out.
        container.layoutIfNeeded()
        input.text = input.text

        let size = container.systemLayoutSizeFitting(CGSize(width: width, height: UILayoutFittingCompressedSize.height),
                                                     withHorizontalFittingPriority: .required,
                                                     verticalFittingPriority: .fittingSizeLevel)
        container.frame = CGRect(x: 0, y: 0, width: width, height: ceil(size.height))
        container.setNeedsLayout()
        container.layoutIfNeeded()
        return (container, [replyController, editor, message])
    }

    /// A text of ours as objcTox keeps one, made from the app's class (OwnCaptionOrderTests).
    private func ownText(_ text: String) throws -> OCTMessageAbstract {
        let messageText = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        messageText.text = text
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.messageText = messageText
        return message
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    /// The direction the views are given as they come into a window, as in AttachSheetSnapshotTest.
    private func direction(_ attribute: UISemanticContentAttribute) {
        TestViewDirection.views = attribute
        TestViewDirection.tables = attribute
        TestViewDirection.collections = attribute
    }
}

/// The target of the buttons of a bar of Select drawn alone (ChatEditingBarSnapshotTest): nothing presses them.
private final class SelectBarTarget: NSObject {
    @objc func forward() {
    }

    @objc func delete() {
    }

    @objc func copyPicked() {
    }
}
