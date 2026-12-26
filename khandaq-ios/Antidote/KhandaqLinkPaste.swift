// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit
import UniformTypeIdentifiers

/// KHANDAQ (links, task 11): "Have an invitation link?" on first launch (docs/LINKS.md §9.2). An app
/// cannot learn the link that brought it from the App Store without fingerprinting, so the invitation page copies the
/// link on the install tap and the person pastes it here.
///
/// The clipboard is read only on a tap: iOS 16 and later through the system's Paste control, which hands over the
/// text without the "allow paste" prompt; iOS 15 through a plain button that reads it in its action. Nothing reads it
/// when the page opens. The text goes through find(_:); a link found goes to `onLink`, its canonical form.
///
/// KHANDAQ (redesign v2, C01 `start`): `collapsed`, as the kit's first page has it: "Have an invitation link?" is a
/// link in the middle; its tap brings the paste and the line under it, the system's tap on Paste still reads the text.
final class AirInvitePasteView: UIView {
    /// The link found, canonical: the router keeps it until the profile is open.
    var onLink: ((String) -> Void)?

    static var pasteControlAvailable: Bool {
        if #available(iOS 16.0, *) {
            return true
        }
        return false
    }

    let note = AirFieldNote(hint: String(localized: "air_first_invite_note"))
    private(set) var control: UIView!
    /// The link that brings the paste, while it is collapsed; nil when the paste stands open.
    private(set) var openLink: AirQuietButton?
    private var controlPlace: UIView!
    private let readPasteboard: () -> String?

    /// `usesPasteControl` false gives the button of iOS 15; `readPasteboard` is what that button reads.
    init(usesPasteControl: Bool = AirInvitePasteView.pasteControlAvailable,
         collapsed: Bool = false,
         readPasteboard: @escaping () -> String? = { AppPasteboard.current.string }) {
        self.readPasteboard = readPasteboard
        super.init(frame: .zero)
        accessibilityIdentifier = "air.first.invite"
        let head: UIView
        if collapsed {
            let link = AirQuietButton(title: String(localized: "air_first_invite_title"))
            link.accessibilityIdentifier = "air.first.invite.open"
            link.addTarget(self, action: #selector(openTapped), for: .touchUpInside)
            openLink = link
            head = AirKit.centred(link)
        }
        else {
            let title = AirKit.label(.label, color: KQColor.ink, lines: 0)
            title.text = String(localized: "air_first_invite_title")
            title.accessibilityTraits = UIAccessibilityTraitHeader
            head = title
        }
        control = usesPasteControl ? makePasteControl() : makePasteButton()
        control.accessibilityIdentifier = "air.first.invite.paste"
        control.snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        note.accessibilityIdentifier = "air.first.invite.note"
        controlPlace = collapsed ? AirKit.centred(control) : AirKit.leading(control)
        controlPlace.isHidden = collapsed
        note.isHidden = collapsed
        let stack = AirKit.column([head, controlPlace, note], spacing: KQSpace.x8)
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
    }

    /// The link's tap: the paste and its line come under it, and VoiceOver goes to the paste.
    @objc func openTapped() {
        guard controlPlace.isHidden else {
            return
        }
        controlPlace.isHidden = false
        note.isHidden = false
        UIAccessibilityPostNotification(UIAccessibilityLayoutChangedNotification, control)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// iOS 15: the tap is the person's consent, and the text is read here and only here.
    @objc func pasteButtonTapped() {
        handle(readPasteboard())
    }

    /// iOS 16 and later: what the system's Paste control hands over after the tap.
    override func paste(itemProviders: [NSItemProvider]) {
        guard let provider = itemProviders.first(where: { $0.canLoadObject(ofClass: String.self) }) else {
            if let provider = itemProviders.first(where: { $0.canLoadObject(ofClass: URL.self) }) {
                _ = provider.loadObject(ofClass: URL.self) { [weak self] url, _ in
                    DispatchQueue.main.async {
                        self?.handle(url?.absoluteString)
                    }
                }
            }
            else {
                handle(nil)
            }
            return
        }
        _ = provider.loadObject(ofClass: String.self) { [weak self] text, _ in
            DispatchQueue.main.async {
                self?.handle(text)
            }
        }
    }

    /// The pasted text: the first of our links in it goes on, and the line says again what to paste; nothing to paste
    /// (no text, or spaces only) says it again too, with no error and nothing kept; otherwise what is wrong, under the
    /// button. KHANDAQ (CNT-01, 26.12.2026): the line says its words at each paste, as Android's does.
    func handle(_ text: String?) {
        guard let text = text, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            note.sayHint()
            return
        }
        switch KhandaqLink.find(text) {
            case .link(let target):
                note.sayHint()
                onLink?(target.canonical)
            case .refused(let refusal, let damage):
                // The codes only: the pasted text is written nowhere.
                log("Khandaq link: pasted text refused: \(refusal.rawValue) \(damage?.rawValue ?? "")")
                let message = refusal.message ?? .notKhandaq
                note.showError(message.text, details: false)
        }
    }

    private func makePasteButton() -> UIView {
        let button = AirButton(style: .normal, title: String(localized: "air_first_invite_paste"))
        button.addTarget(self, action: #selector(pasteButtonTapped), for: .touchUpInside)
        return button
    }

    private func makePasteControl() -> UIView {
        guard #available(iOS 16.0, *) else {
            return makePasteButton()
        }
        pasteConfiguration = UIPasteConfiguration(acceptableTypeIdentifiers: [UTType.plainText.identifier, UTType.url.identifier])
        let configuration = UIPasteControl.Configuration()
        configuration.displayMode = .iconAndLabel
        configuration.cornerStyle = .fixed
        configuration.cornerRadius = KQRadius.control
        configuration.baseForegroundColor = KQColor.ink
        configuration.baseBackgroundColor = KQColor.sunken
        let paste = UIPasteControl(configuration: configuration)
        paste.target = self
        return paste
    }
}
