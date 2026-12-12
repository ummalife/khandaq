// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 4): the items of the attach menu of a phone, in their order: Gallery,
/// Camera where the device has a camera the app can use, File, Location; the same in a chat with a person, in a group
/// and in Saved Messages, a group with its limit over them. No Audio: File takes an audio file as it takes any file.
/// Pure, so the tests read the cases of tools/message-menu against it.
enum ChatAttachMenu {
    enum Item: String {
        case gallery
        case camera
        case file
        case location
    }

    static func items(camera: Bool, location: Bool) -> [Item] {
        var items: [Item] = [.gallery]
        if camera {
            items.append(.camera)
        }
        items.append(.file)
        if location {
            items.append(.location)
        }
        return items
    }

    /// The line of the group's limit over the items (DESIGN.md, "A group takes files up to").
    static func showsGroupLimit(inGroup: Bool) -> Bool {
        return inGroup
    }

    /// Whether the device has a camera the app can use.
    static var deviceHasCamera: Bool {
        return UIImagePickerController.isSourceTypeAvailable(.camera)
    }
}

/// KHANDAQ design (Figma): the chat "+" opens a small rounded popup anchored above it
/// (Галерея / Камера / Аудио / Геолокация), instead of a native bottom action sheet.
// KHANDAQ (02.12.2026, inbox #104): a menu over the conversation, which stays in front under it.
// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 4): in a group too, with the group's limit over the items (`note`); it was
// the system's sheet there.
final class AttachmentMenuController: UIViewController, AirPartCover {
    struct Item {
        let title: String
        let systemImage: String
        /// KHANDAQ (accessibility): the row's stable accessibility identifier (air.attach.*), so UI
        /// tests find a row in every language.
        let identifier: String
        let action: () -> Void
    }

    private let theme: Theme
    private let items: [Item]
    /// A line over the items that is no item: the limit of a group's files.
    private let note: String?

    private let card = UIView()

    /// The rows of `kinds`, in their words, each calling `perform` with its kind.
    static func items(for kinds: [ChatAttachMenu.Item], perform: @escaping (ChatAttachMenu.Item) -> Void) -> [Item] {
        return kinds.map { kind in
            switch kind {
                case .gallery:
                    return Item(title: String(localized: "attach_gallery"), systemImage: "photo.on.rectangle",
                                identifier: "air.attach.gallery") { perform(.gallery) }
                case .camera:
                    return Item(title: String(localized: "photo_from_camera"), systemImage: "camera",
                                identifier: "air.attach.camera") { perform(.camera) }
                case .file:
                    return Item(title: String(localized: "attach_file"), systemImage: "doc",
                                identifier: "air.attach.file") { perform(.file) }
                case .location:
                    return Item(title: String(localized: "attach_location"), systemImage: "location",
                                identifier: "air.attach.location") { perform(.location) }
            }
        }
    }

    init(theme: Theme, items: [Item], note: String? = nil, sourceView: UIView) {
        self.theme = theme
        self.items = items
        self.note = note

        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .overFullScreen
        modalTransitionStyle = .crossDissolve
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()

        view.backgroundColor = .clear
        // KHANDAQ (accessibility): the menu is modal for VoiceOver too. It is presented over full screen,
        // so the chat stays in the view hierarchy under the dim; this keeps VoiceOver inside the menu.
        view.accessibilityViewIsModal = true

        // Full-screen dim button BELOW the card handles outside-taps; the card (added after) is on top
        // and receives row taps — no gesture-vs-control conflicts.
        let dimButton = UIButton(type: .custom)
        dimButton.backgroundColor = UIColor.black.withAlphaComponent(0.12)
        dimButton.addTarget(self, action: #selector(backgroundTapped), for: .touchUpInside)
        // KHANDAQ (accessibility): this full-screen button has no name, and VoiceOver could focus it.
        // For VoiceOver the menu closes with the escape gesture instead (accessibilityPerformEscape).
        dimButton.isAccessibilityElement = false
        view.addSubview(dimButton)
        dimButton.snp.makeConstraints { $0.edges.equalTo(view) }

        // Same surface as an incoming bubble so it reads as a chat overlay in both themes.
        card.backgroundColor = theme.colorForType(.ChatIncomingBubble)
        card.layer.cornerRadius = 16.0
        card.layer.masksToBounds = true
        card.layer.shadowColor = UIColor.black.cgColor
        card.layer.shadowOpacity = 0.18
        card.layer.shadowRadius = 14.0
        card.layer.shadowOffset = CGSize(width: 0, height: 4)
        card.layer.masksToBounds = false
        view.addSubview(card)

        let stack = UIStackView()
        stack.axis = .vertical
        stack.alignment = .fill
        card.addSubview(stack)
        stack.snp.makeConstraints { $0.edges.equalTo(card) }

        if let note = note {
            stack.addArrangedSubview(makeNote(note))
            let separator = UIView()
            separator.backgroundColor = KQColor.line
            stack.addArrangedSubview(separator)
            separator.snp.makeConstraints { $0.height.equalTo(0.5) }
        }

        for (index, item) in items.enumerated() {
            let row = makeRow(item, index: index)
            stack.addArrangedSubview(row)

            if index < items.count - 1 {
                let separator = UIView()
                separator.backgroundColor = theme.colorForType(.SeparatorsAndBorders).withAlphaComponent(0.5)
                stack.addArrangedSubview(separator)
                separator.snp.makeConstraints { $0.height.equalTo(0.5) }
            }
        }

        card.snp.makeConstraints {
            $0.width.equalTo(232.0)
            // Anchored above the input bar at the bottom-left, opening upward (over the "+").
            $0.leading.equalTo(view).offset(12.0)
            $0.bottom.equalTo(view.safeAreaLayoutGuide.snp.bottom).offset(-56.0)
        }
    }

    /// The line over the items, in the meta ink: read by VoiceOver, never chosen.
    private func makeNote(_ text: String) -> UIView {
        let holder = UIView()
        holder.accessibilityIdentifier = "air.attach.note"
        let label = UILabel()
        label.text = text
        label.font = KQFont.font(.caption)
        label.textColor = KQColor.ink2
        label.numberOfLines = 0
        label.accessibilityTraits = UIAccessibilityTraitStaticText
        holder.addSubview(label)
        label.snp.makeConstraints {
            $0.leading.equalTo(holder).offset(18.0)
            $0.trailing.equalTo(holder).offset(-16.0)
            $0.top.equalTo(holder).offset(KQSpace.x12)
            $0.bottom.equalTo(holder).offset(-KQSpace.x12)
        }
        return holder
    }

    private func makeRow(_ item: Item, index: Int) -> UIButton {
        let row = UIButton(type: .system)
        row.tag = index
        // KHANDAQ design (Figma): attachment-menu glyphs are neutral dark, not accent green.
        row.tintColor = theme.colorForType(.NormalText)
        row.contentHorizontalAlignment = .left
        // 52 pt, taller once its words grow with the person's text size.
        row.snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(52.0)
            $0.height.equalTo(52.0).priority(.low)
        }
        // KHANDAQ (accessibility): the row is a button without a title (its words are a label inside),
        // so it had no accessibility label of its own. The row is one button element named by its item;
        // the icon and the label inside are not read on their own.
        row.isAccessibilityElement = true
        row.accessibilityTraits = UIAccessibilityTraitButton
        row.accessibilityLabel = item.title
        row.accessibilityIdentifier = item.identifier

        let iconView = UIImageView()
        iconView.isUserInteractionEnabled = false
        iconView.isAccessibilityElement = false
        iconView.contentMode = .scaleAspectFit
        iconView.tintColor = theme.colorForType(.NormalText)
        if #available(iOS 13.0, *) {
            let config = UIImage.SymbolConfiguration(pointSize: 20.0, weight: .regular)
            iconView.image = UIImage(systemName: item.systemImage, withConfiguration: config)
        }
        row.addSubview(iconView)

        let label = UILabel()
        label.isUserInteractionEnabled = false
        label.isAccessibilityElement = false
        label.text = item.title
        label.font = KQFont.font(.body)
        label.textColor = theme.colorForType(.NormalText)
        row.addSubview(label)

        iconView.snp.makeConstraints {
            $0.leading.equalTo(row).offset(18.0)
            $0.centerY.equalTo(row)
            $0.width.equalTo(24.0)
        }
        label.snp.makeConstraints {
            $0.leading.equalTo(iconView.snp.trailing).offset(14.0)
            $0.trailing.equalTo(row).offset(-16.0)
            $0.centerY.equalTo(row)
            $0.top.greaterThanOrEqualTo(row).offset(KQSpace.x8)
        }

        row.addTarget(self, action: #selector(rowTapped(_:)), for: .touchUpInside)
        return row
    }

    @objc private func rowTapped(_ sender: UIButton) {
        let item = items[sender.tag]
        dismiss(animated: true) {
            // Small hop so the presenting controller is fully settled before the action presents its
            // own picker/sheet.
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) {
                item.action()
            }
        }
    }

    @objc private func backgroundTapped() {
        dismiss(animated: true, completion: nil)
    }

    /// KHANDAQ (accessibility): VoiceOver's escape gesture (a two-finger Z) closes the menu, as a tap
    /// beside it does.
    override func accessibilityPerformEscape() -> Bool {
        dismiss(animated: true, completion: nil)
        return true
    }
}
