// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 6 and 54, decision 9): the sheet of New topic and of Rename
/// topic, from below on the card of the app's questions (AirGroupPasswordSheet's), as Android's ForumTopicManage.ask:
/// the field of the name, within the 128 bytes of a title; under it the row Icon, which opens the app's list of emoji
/// for one (ForumTopicIconSheet), and No icon, shown while there is one, which takes it off; Create, or Save for a
/// rename, in the action colour, on while the field holds a title (ForumTopicManage.title); and Cancel as a link. A
/// rename opens with the title and the icon held. The verb closes the sheet and then hands over the title and the icon,
/// once; Cancel or a swipe only closes it.
final class ForumTopicManageSheet: UIViewController {
    let line = AirLineField(placeholder: String(localized: "air_forum_topic_name"), secret: false)
    let iconRow = AirSettingRow(title: String(localized: "air_forum_topic_icon"))
    let noIconRow = AirSettingRow(title: String(localized: "air_forum_topic_no_icon"), opens: false)
    let verbButton: AirButton
    let cancelButton = AirQuietButton(title: String(localized: "alert_cancel"))
    /// The icon chosen, "" for none.
    private(set) var icon: String
    let renames: Bool
    private let onDone: (_ title: String, _ icon: String) -> Void
    private let scroll = UIScrollView()
    private let stack = AirKit.column([], spacing: KQSpace.x14)
    private var done = false

    /// `title` and `icon`: what the sheet opens with, the title held and the icon held for a rename; `onDone`, the
    /// title and the icon chosen, once the verb closed the sheet.
    init(renames: Bool, title: String?, icon: String, onDone: @escaping (_ title: String, _ icon: String) -> Void) {
        self.renames = renames
        self.icon = icon
        self.onDone = onDone
        verbButton = AirButton(style: .ink, title: String(localized: renames ? "message_edit_save" : "air_create"))
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .pageSheet
        if let sheet = sheetPresentationController {
            sheet.prefersGrabberVisible = true
            sheet.preferredCornerRadius = KQRadius.sheetPhone
            if #available(iOS 16.0, *) {
                sheet.detents = [.custom { [weak self] context in
                    return min(self?.fittingHeight() ?? context.maximumDetentValue, context.maximumDetentValue)
                }]
            }
            else {
                sheet.detents = [.medium(), .large()]
            }
        }
        line.text = title ?? ""
        line.maxBytes = Int(kOCTForumTopicTitleMaxBytes)
        line.field.accessibilityIdentifier = "forum.topic.sheet.name"
        line.field.autocapitalizationType = .sentences
        line.field.returnKeyType = .done
        line.onChange = { [weak self] in
            self?.check()
        }
        line.onReturn = { [weak self] in
            guard let self = self, self.verbButton.isEnabled else {
                return
            }
            self.verbTapped()
        }
        iconRow.accessibilityIdentifier = "forum.topic.sheet.icon"
        iconRow.addTarget(self, action: #selector(iconTapped), for: .touchUpInside)
        noIconRow.accessibilityIdentifier = "forum.topic.sheet.noIcon"
        noIconRow.addTarget(self, action: #selector(noIconTapped), for: .touchUpInside)
        verbButton.accessibilityIdentifier = "forum.topic.sheet.verb"
        verbButton.addTarget(self, action: #selector(verbTapped), for: .touchUpInside)
        cancelButton.accessibilityIdentifier = "forum.topic.sheet.cancel"
        cancelButton.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        showIcon()
        check()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.bg
        view.accessibilityIdentifier = "forum.topic.sheet"

        let rows = AirKit.column([iconRow, noIconRow], spacing: 0)
        AirKit.addRowHairlines([iconRow, noIconRow])
        let plate = UIView()
        plate.backgroundColor = KQColor.bg
        plate.layer.cornerRadius = KQRadius.fieldIos
        plate.layer.cornerCurve = .continuous
        plate.clipsToBounds = true
        plate.addSubview(rows)
        rows.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }

        let card = AirKit.card()
        let inner = AirKit.column([], spacing: KQSpace.x14)
        inner.alignment = .fill
        let heading = String(localized: renames ? "air_forum_topic_rename" : "air_forum_topic_new")
        inner.addArrangedSubview(AirHeroView(top: nil, title: heading, message: nil))
        inner.addArrangedSubview(line)
        inner.addArrangedSubview(plate)
        inner.addArrangedSubview(verbButton)
        let cancelRow = UIView()
        cancelRow.addSubview(cancelButton)
        cancelButton.snp.makeConstraints {
            $0.centerX.equalToSuperview()
            $0.top.bottom.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        inner.addArrangedSubview(cancelRow)
        card.addSubview(inner)
        inner.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x16 + KQSpace.x2)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
        }
        stack.addArrangedSubview(card)

        view.addSubview(scroll)
        scroll.alwaysBounceVertical = false
        scroll.keyboardDismissMode = .none
        scroll.snp.makeConstraints {
            $0.edges.equalTo(view.safeAreaLayoutGuide)
        }
        scroll.addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x24)
            $0.bottom.equalToSuperview().offset(-KQSpace.x16)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
            $0.width.equalTo(scroll.frameLayoutGuide).offset(-2 * KQSpace.x16)
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        _ = line.field.becomeFirstResponder()
    }

    /// The height the sheet asks for: the card with its margins (a detent leaves out the bottom of the safe area).
    func fittingHeight() -> CGFloat {
        loadViewIfNeeded()
        let width = view.bounds.width > 0 ? view.bounds.width : UIScreen.main.bounds.width
        let fitting = CGSize(width: width - 2 * KQSpace.x16, height: UILayoutFittingCompressedSize.height)
        let size = stack.systemLayoutSizeFitting(fitting, withHorizontalFittingPriority: .required,
                                                 verticalFittingPriority: .fittingSizeLevel)
        return KQSpace.x24 + ceil(size.height) + KQSpace.x16
    }

    /// The icon chosen from the list (ForumTopicIconSheet takes only an icon), or none.
    func choose(icon chosen: String) {
        icon = chosen
        showIcon()
    }

    /// The row Icon shows the icon chosen; No icon stands under it while there is one.
    private func showIcon() {
        iconRow.setValue(icon.isEmpty ? nil : icon)
        noIconRow.isHidden = icon.isEmpty
    }

    /// The verb is on while the field holds a title.
    private func check() {
        verbButton.isEnabled = ForumTopicManage.title(line.text) != nil
    }

    /// The app's list of emoji, over the sheet: the emoji picked, when it is an icon, becomes the icon chosen.
    @objc func iconTapped() {
        let list = ForumTopicIconSheet { [weak self] picked in
            self?.choose(icon: picked)
        }
        present(list, animated: true)
    }

    @objc func noIconTapped() {
        choose(icon: "")
    }

    /// Create or Save: the sheet closes, then the title and the icon chosen go, once.
    @objc func verbTapped() {
        guard !done, let title = ForumTopicManage.title(line.text) else {
            return
        }
        done = true
        let chosen = icon
        let onDone = self.onDone
        guard presentingViewController != nil else {
            onDone(title, chosen)
            return
        }
        line.field.resignFirstResponder()
        dismiss(animated: true) {
            onDone(title, chosen)
        }
    }

    @objc private func cancelTapped() {
        line.field.resignFirstResponder()
        dismiss(animated: true)
    }
}

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 6, decision 9): the icon of a topic, from the app's list of emoji
/// as a reaction picks one (EmojiKeyboardView for a reaction: what the rules offer with this device's setting), from
/// below, under the word Icon with Cancel beside it. An emoji that 12.3 takes for an icon (OCTForumTopicRules.iconOk)
/// closes the list and is handed over, once; any other is passed over. Cancel or a swipe only closes it. As Android's
/// ForumTopicManage.pickIcon over AirReactionList.
final class ForumTopicIconSheet: UIViewController {
    let panel = EmojiKeyboardView(theme: ThemeAppearance.resolvedTheme(), forReaction: true)
    let cancelButton = AirQuietButton(title: String(localized: "alert_cancel"))
    private let onPick: (String) -> Void
    private var picked = false

    init(onPick: @escaping (String) -> Void) {
        self.onPick = onPick
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .pageSheet
        if let sheet = sheetPresentationController {
            sheet.prefersGrabberVisible = true
            sheet.preferredCornerRadius = KQRadius.sheetPhone
            sheet.detents = [.medium(), .large()]
        }
        panel.onPick = { [weak self] emoji in
            self?.pick(emoji)
        }
        cancelButton.accessibilityIdentifier = "forum.topic.icons.cancel"
        cancelButton.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.bg
        view.accessibilityIdentifier = "forum.topic.icons"
        let heading = AirKit.heading(String(localized: "air_forum_topic_icon"))
        view.addSubview(heading)
        view.addSubview(cancelButton)
        view.addSubview(panel)
        heading.snp.makeConstraints {
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.centerY.equalTo(cancelButton)
            $0.trailing.lessThanOrEqualTo(cancelButton.snp.leading).offset(-KQSpace.x8)
        }
        cancelButton.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        panel.snp.makeConstraints {
            $0.top.equalTo(cancelButton.snp.bottom).offset(KQSpace.x8)
            $0.leading.trailing.bottom.equalTo(view.safeAreaLayoutGuide)
        }
    }

    /// An emoji of the list: taken, once, when it is an icon; the list closes, then hands it over.
    func pick(_ emoji: String) {
        guard !picked, OCTForumTopicRules.iconOk(emoji) else {
            return
        }
        picked = true
        let onPick = self.onPick
        guard presentingViewController != nil else {
            onPick(emoji)
            return
        }
        dismiss(animated: true) {
            onPick(emoji)
        }
    }

    @objc private func cancelTapped() {
        dismiss(animated: true)
    }
}
