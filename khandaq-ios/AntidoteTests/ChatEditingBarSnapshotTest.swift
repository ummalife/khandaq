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

    override func tearDown() {
        shown?.isHidden = true
        shown = nil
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
}
