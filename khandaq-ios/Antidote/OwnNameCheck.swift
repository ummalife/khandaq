// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/**
 KHANDAQ (names, docs/NAMES.md §3): an own name goes through validate_own_name on every path that sets it: the profile's
 name, your name in a group, the alias you give a contact. The screens say what is wrong under the field a moment after
 typing stops and keep Save off while the name breaks a rule; objcTox refuses such a name too (`install`), so no path
 that skips a screen sends one. Nothing rewrites what was typed but the trim of its edges when it is kept.
 */
final class OwnNameCheck {
    /// How long typing pauses before the words of a broken rule show.
    static let pause: TimeInterval = 0.4

    let kind: KhandaqNames.Kind
    /// The words of the first rule the text breaks, nil when it breaks none; on the main queue, after the pause.
    var onWords: ((String?) -> Void)?
    private var pending: DispatchWorkItem?

    init(kind: KhandaqNames.Kind = .display) {
        self.kind = kind
    }

    deinit {
        pending?.cancel()
    }

    static func verdict(_ text: String, kind: KhandaqNames.Kind = .display) -> KhandaqNames.Verdict {
        return KhandaqNames.validateOwnName(text, kind: kind)
    }

    /// The words under the field for `verdict`, in the app's language; nil for a valid name.
    static func words(of verdict: KhandaqNames.Verdict) -> String? {
        return verdict.message(language: NameDisplay.language)
    }

    /// The text changed: its verdict at once (Save follows it), its words after the pause.
    @discardableResult
    func textChanged(_ text: String) -> KhandaqNames.Verdict {
        let verdict = OwnNameCheck.verdict(text, kind: kind)
        pending?.cancel()
        let words = OwnNameCheck.words(of: verdict)
        let work = DispatchWorkItem { [weak self] in
            self?.onWords?(words)
        }
        pending = work
        DispatchQueue.main.asyncAfter(deadline: .now() + OwnNameCheck.pause, execute: work)
        return verdict
    }

    /// The words of the text now, without the pause: once Save is tapped, or a screen opens on a name.
    func settle(_ text: String) -> KhandaqNames.Verdict {
        pending?.cancel()
        pending = nil
        let verdict = OwnNameCheck.verdict(text, kind: kind)
        onWords?(OwnNameCheck.words(of: verdict))
        return verdict
    }

    /// objcTox refuses an own name or an alias that breaks a rule (docs/NAMES.md §3.3: the core as well as the screens),
    /// and keeps the normalized one. Installed once at launch.
    static func install() {
        OCTSetOwnNameValidator { name in
            return KhandaqNames.validateOwnName(name, kind: .display).normalized
        }
    }

    /// KHANDAQ (names, docs/NAMES.md §3.4): the Tox name a profile without one takes from its folder's name: cleaned as a
    /// name from somebody else is, and only when that leaves a valid name; nil otherwise.
    static func implicitName(fromProfile profile: String?) -> String? {
        guard let profile = profile, !profile.isEmpty else {
            return nil
        }
        let clean = KhandaqNames.sanitizeIncomingName(profile)
        guard !clean.isEmpty else {
            return nil
        }
        return KhandaqNames.validateOwnName(clean).normalized
    }
}

/**
 KHANDAQ (names, docs/NAMES.md §3.5): an own name kept from before the rules that breaks one: the profile's name, or your
 name in a group. It is never changed silently: the list of chats shows a banner with "Fix" on every start until the
 name passes (it can be closed for the session), and Fix opens the name, cleaned as others see it, with the words of the
 old name's broken rule under it. Nothing is kept until Save.
 */
enum OwnNameLegacy {
    enum Name: Equatable {
        case profile(raw: String)
        case group(chatId: String, raw: String)

        var raw: String {
            switch self {
                case .profile(let raw), .group(_, let raw):
                    return raw
            }
        }
    }

    /// Closed for this session.
    static var closedForSession = false

    /// The first own name that breaks a rule: the profile's, then yours in each group; nil when none does. An empty
    /// profile name is not one: the profile takes one from its folder (OwnNameCheck.implicitName).
    static func firstBroken(profileName: String?, groupNames: [(chatId: String, name: String?)]) -> Name? {
        if let raw = profileName, !raw.isEmpty, !KhandaqNames.validateOwnName(raw).isValid {
            return .profile(raw: raw)
        }
        for group in groupNames {
            guard let raw = group.name, !raw.isEmpty, !KhandaqNames.validateOwnName(raw).isValid else {
                continue
            }
            return .group(chatId: group.chatId, raw: raw)
        }
        return nil
    }

    /// firstBroken of the open profile: its Tox name and your name in each group it is in.
    static func firstBroken(user: OCTSubmanagerUser?, objects: OCTSubmanagerObjects?, groups: OCTSubmanagerGroups?) -> Name? {
        var groupNames: [(chatId: String, name: String?)] = []
        if let objects = objects, let groups = groups {
            let chats = objects.chats(predicate: NSPredicate(format: "isGroup == YES"))
            for index in 0..<chats.count {
                let chat = chats[index]
                guard !chat.isInvalidated, let chatId = chat.groupChatIdHex, !chatId.isEmpty else {
                    continue
                }
                groupNames.append((chatId: chatId, name: try? groups.groupSelfPeerName(for: chat)))
            }
        }
        return firstBroken(profileName: user?.userName(), groupNames: groupNames)
    }

    /// The text the editor of `name` opens with: what updated clients show of it (sanitize_incoming_name).
    static func suggestion(for name: Name) -> String {
        return KhandaqNames.sanitizeIncomingName(name.raw)
    }
}

/// KHANDAQ (names, docs/NAMES.md §3.5): the banner over the list of chats: "Your name contains characters that are not
/// allowed", with Fix and a close button. KHANDAQ (redesign v2, C02; on Android d973a2321): in the look of the kit's
/// band (.netstrip): the sunken ground with the hairline under it, the pencil glyph in the second ink 10 before the
/// words, the words in the caption size in the second ink 10 under the top and over the bottom, Fix a link in the
/// action colour; its cross and what it does stay.
final class OwnNameBannerView: UIView {
    var onFix: (() -> Void)?
    var onClose: (() -> Void)?

    private let label = AirKit.label(.caption, color: KQColor.ink2, lines: 0)
    private let pencil = UIImageView(image: AirIcon.image("pencil"))
    private let rule = UIView()
    private let fixButton = AirQuietButton(title: String(localized: "own_name_fix"))
    private let closeButton = UIButton(type: .system)

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.sunken
        accessibilityIdentifier = "air.own.name.banner"
        label.text = String(localized: "own_name_not_allowed")
        fixButton.accessibilityIdentifier = "air.own.name.fix"
        fixButton.addTarget(self, action: #selector(fixTapped), for: .touchUpInside)
        closeButton.accessibilityIdentifier = "air.own.name.close"
        closeButton.accessibilityLabel = String(localized: "own_name_banner_close")
        closeButton.setTitle("\u{2715}", for: .normal)
        closeButton.tintColor = KQColor.ink2
        closeButton.addTarget(self, action: #selector(closeTapped), for: .touchUpInside)

        pencil.tintColor = KQColor.ink2
        pencil.contentMode = .scaleAspectFit
        pencil.isAccessibilityElement = false
        rule.backgroundColor = KQColor.line

        let words = AirKit.column([label, AirKit.leading(fixButton)], spacing: KQSpace.x4)
        addSubview(pencil)
        addSubview(words)
        addSubview(closeButton)
        addSubview(rule)
        pencil.snp.makeConstraints {
            $0.leading.equalToSuperview().inset(KQSpace.x16)
            // Level with the first line of the words.
            $0.centerY.equalTo(words.snp.top).offset(ceil(KQFont.lineHeight(.caption)) / 2)
            $0.size.equalTo(KQSize.icon)
        }
        words.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x10)
            $0.leading.equalTo(pencil.snp.trailing).offset(KQSpace.x10)
            $0.trailing.equalTo(closeButton.snp.leading).offset(-KQSpace.x8)
        }
        rule.snp.makeConstraints {
            $0.leading.trailing.bottom.equalToSuperview()
            $0.height.equalTo(KQStroke.hairline)
        }
        closeButton.snp.makeConstraints {
            $0.top.equalToSuperview().inset(KQSpace.x8)
            $0.trailing.equalToSuperview().inset(KQSpace.x8)
            $0.size.equalTo(KQSize.targetIos)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    @objc private func fixTapped() {
        onFix?()
    }

    @objc private func closeTapped() {
        onClose?()
    }
}

/// KHANDAQ (names, docs/NAMES.md §3.5): the editor Fix opens: the name cleaned as others see it, the words of the old
/// name's broken rule under it until the text changes, Save off while the name breaks a rule.
final class AirOwnNameFixController: AirScrollController {
    /// Keeps the valid name; throws when objcTox or toxcore refuses it.
    var save: ((String) throws -> Void)?
    var onSaved: (() -> Void)?

    private let oldName: String
    private let field = AirLineField(placeholder: String(localized: "air_first_name_placeholder"), secret: false)
    private let note = AirFieldNote(hint: nil)
    private let saveButton = AirButton(style: .ink, title: String(localized: "message_edit_save"))
    private let check = OwnNameCheck()

    init(title: String, oldName: String, suggestion: String) {
        self.oldName = oldName
        super.init(nibName: nil, bundle: nil)
        self.title = title
        field.text = suggestion
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.own.name.editor"
        field.field.accessibilityIdentifier = "air.own.name.input"
        field.field.textContentType = .nickname
        field.field.autocapitalizationType = .words
        field.field.returnKeyType = .done
        field.maxBytes = Int(kOCTToxMaxNameLength)
        check.onWords = { [weak self] words in
            self?.show(words)
        }
        field.onChange = { [weak self] in
            guard let self = self else {
                return
            }
            self.saveButton.isEnabled = self.check.textChanged(self.field.text).isValid
        }
        field.onReturn = { [weak self] in
            self?.saveTapped()
        }
        addSection(nil, views: [field, note])
        saveButton.accessibilityIdentifier = "air.own.name.save"
        saveButton.addTarget(self, action: #selector(saveTapped), for: .touchUpInside)
        addSection(nil, views: [saveButton])

        // What was wrong with the old name, until the text changes; an empty suggestion says "Enter a name.".
        let old = OwnNameCheck.verdict(oldName)
        let now = OwnNameCheck.verdict(field.text)
        show(OwnNameCheck.words(of: field.text.isEmpty ? now : old) ?? OwnNameCheck.words(of: now))
        saveButton.isEnabled = now.isValid
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        _ = field.field.becomeFirstResponder()
    }

    private func show(_ words: String?) {
        field.hasError = words != nil
        if let words = words {
            note.showRefusal(words)
        }
        else {
            note.clear()
        }
    }

    @objc private func saveTapped() {
        let verdict = check.settle(field.text)
        guard let name = verdict.normalized else {
            saveButton.isEnabled = false
            field.shake()
            return
        }
        do {
            try save?(name)
            onSaved?()
        }
        catch {
            note.showError(String(localized: "own_name_not_saved"), details: false)
        }
    }
}
