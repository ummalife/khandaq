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

/// KHANDAQ (redesign v2, C04, the kit's attachments; on Android AttachSheet): the menu of the paperclip as the kit's sheet
/// from below: on the surface with the phone's sheet radius over a scrim, its grip, "Attachments" with the close at its
/// end, a group's limit under the title, and the items of ChatAttachMenu as round plates of the tint (selected) with
/// the glyph in the action colour and the word under it, side by side (two a row at the accessibility text sizes).
/// A tap beside the sheet, the close, a drag down and VoiceOver's escape put it away; it slides up and down, and only
/// fades with Reduce Motion. KHANDAQ (02.12.2026, inbox #104): over the conversation, which stays in front under it;
/// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 4): the same in a chat with a person, a group and Saved Messages.
/// The paperclip opens it as before: AttachmentMenuController(theme:items:note:sourceView:), presented by the
/// conversation (ChatInputViewManager, ChatGroupInputViewManager).
final class AttachmentMenuController: UIViewController, AirPartCover {
    struct Item {
        let title: String
        /// The kit's glyph of the item (Images.xcassets/Air).
        let icon: String
        /// KHANDAQ (accessibility): the item's stable accessibility identifier (air.attach.*), so UI tests find it in
        /// every language.
        let identifier: String
        let action: () -> Void
    }

    private let items: [Item]
    /// A line under the title that is no item: the limit of a group's files.
    private let note: String?

    /// The sheet from below, its words and its items.
    let sheet = UIView()
    private let dim = UIButton(type: .custom)
    private let optionRows = UIStackView()
    private var optionButtons: [UIButton] = []

    /// The rows of `kinds`, in their words and the kit's glyphs, each calling `perform` with its kind.
    static func items(for kinds: [ChatAttachMenu.Item], perform: @escaping (ChatAttachMenu.Item) -> Void) -> [Item] {
        return kinds.map { kind in
            switch kind {
                case .gallery:
                    return Item(title: String(localized: "attach_gallery"), icon: "images",
                                identifier: "air.attach.gallery") { perform(.gallery) }
                case .camera:
                    return Item(title: String(localized: "photo_from_camera"), icon: "camera",
                                identifier: "air.attach.camera") { perform(.camera) }
                case .file:
                    return Item(title: String(localized: "attach_file"), icon: "file-text",
                                identifier: "air.attach.file") { perform(.file) }
                case .location:
                    return Item(title: String(localized: "attach_location"), icon: "map-pin",
                                identifier: "air.attach.location") { perform(.location) }
            }
        }
    }

    /// The items a row holds: all of them side by side, as the kit's four columns; two at the accessibility text sizes,
    /// where four words did not fit a quarter of a phone (the kit's zoomed grid).
    static func itemsPerRow(count: Int, accessibilitySizes: Bool) -> Int {
        return max(1, accessibilitySizes ? min(count, 2) : count)
    }

    /// `theme` and `sourceView` are kept for the callers; the sheet stands at the bottom whatever opened it.
    init(theme: Theme, items: [Item], note: String? = nil, sourceView: UIView) {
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
        // KHANDAQ (accessibility): the menu is modal for VoiceOver too. It is presented over full screen, so the chat
        // stays in the view hierarchy under the scrim; this keeps VoiceOver inside the menu.
        view.accessibilityViewIsModal = true

        // The scrim, a full-screen button under the sheet, puts it away at a tap beside it. KHANDAQ (accessibility): it
        // has no name and is no element; VoiceOver closes the menu with the escape gesture (accessibilityPerformEscape).
        dim.backgroundColor = KQColor.scrim
        dim.isAccessibilityElement = false
        dim.addTarget(self, action: #selector(backgroundTapped), for: .touchUpInside)
        view.addSubview(dim)
        dim.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }

        sheet.backgroundColor = KQColor.surface
        sheet.layer.cornerRadius = KQRadius.sheetPhone
        sheet.layer.cornerCurve = .continuous
        sheet.layer.maskedCorners = [.layerMinXMinYCorner, .layerMaxXMinYCorner]
        sheet.accessibilityIdentifier = "air.attach.sheet"
        view.addSubview(sheet)
        sheet.snp.makeConstraints {
            $0.bottom.equalToSuperview()
            $0.centerX.equalToSuperview()
            $0.width.equalToSuperview().priority(.high)
            $0.width.lessThanOrEqualTo(KQSize.textMeasure)
        }

        let grip = UIView()
        grip.backgroundColor = KQColor.line
        grip.layer.cornerRadius = KQSize.gripHeight / 2
        grip.isAccessibilityElement = false
        let gripHolder = UIView()
        gripHolder.addSubview(grip)
        grip.snp.makeConstraints {
            $0.top.bottom.centerX.equalToSuperview()
            $0.width.equalTo(KQSize.gripWidth)
            $0.height.equalTo(KQSize.gripHeight)
        }

        let title = AirKit.label(use: .sectionHead, color: KQColor.ink, lines: 0)
        title.text = String(localized: "attachments_title")
        title.accessibilityTraits = UIAccessibilityTraitHeader
        title.accessibilityIdentifier = "air.attach.title"
        let close = AirIconButton(icon: "x", label: String(localized: "alert_cancel"))
        close.accessibilityIdentifier = "air.attach.close"
        close.addTarget(self, action: #selector(backgroundTapped), for: .touchUpInside)
        close.setContentCompressionResistancePriority(.required, for: .horizontal)
        close.setContentHuggingPriority(.required, for: .horizontal)
        let top = UIStackView(arrangedSubviews: [title, close])
        top.axis = .horizontal
        top.alignment = .center
        top.spacing = KQSpace.x8

        var parts: [UIView] = [gripHolder, top]
        if let note = note {
            parts.append(makeNote(note))
        }
        optionButtons = items.enumerated().map { makeOption($1, index: $0) }
        optionRows.axis = .vertical
        optionRows.spacing = KQSpace.x8
        parts.append(optionRows)

        let column = AirKit.column(parts, spacing: KQSpace.x4)
        column.setCustomSpacing(KQSpace.x8, after: gripHolder)
        column.setCustomSpacing(KQSpace.x16, after: parts[parts.count - 2])
        sheet.addSubview(column)
        column.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x8)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.page)
            $0.bottom.equalTo(sheet.safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
        arrangeOptions()

        let drag = UIPanGestureRecognizer(target: self, action: #selector(sheetDragged(_:)))
        sheet.addGestureRecognizer(drag)
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            arrangeOptions()
        }
    }

    /// The items in rows of itemsPerRow, each the same width; a row with fewer keeps the width of a full row's items.
    private func arrangeOptions() {
        optionRows.arrangedSubviews.forEach { $0.removeFromSuperview() }
        optionButtons.forEach { $0.removeFromSuperview() }
        let across = AttachmentMenuController.itemsPerRow(
            count: optionButtons.count, accessibilitySizes: traitCollection.preferredContentSizeCategory.isAccessibilityCategory)
        var start = 0
        while start < optionButtons.count {
            let row = UIStackView()
            row.axis = .horizontal
            row.alignment = .top
            row.distribution = .fillEqually
            row.spacing = KQSpace.x2
            let end = min(start + across, optionButtons.count)
            optionButtons[start..<end].forEach { row.addArrangedSubview($0) }
            for _ in end..<(start + across) {
                row.addArrangedSubview(UIView())
            }
            optionRows.addArrangedSubview(row)
            start = end
        }
    }

    /// The line under the title, in the second ink: read by VoiceOver, never chosen.
    private func makeNote(_ text: String) -> UIView {
        let holder = UIView()
        holder.accessibilityIdentifier = "air.attach.note"
        let label = AirKit.note(text)
        label.accessibilityTraits = UIAccessibilityTraitStaticText
        holder.addSubview(label)
        label.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        return holder
    }

    /// An item: the round plate of the tint with the glyph in the action colour, the word under it, one button named by
    /// its word, at least the touch target high.
    private func makeOption(_ item: Item, index: Int) -> UIButton {
        let button = UIButton(type: .custom)
        button.tag = index
        button.isAccessibilityElement = true
        button.accessibilityTraits = UIAccessibilityTraitButton
        button.accessibilityLabel = item.title
        button.accessibilityIdentifier = item.identifier

        let plate = UIView()
        plate.backgroundColor = KQColor.selected
        plate.layer.cornerRadius = KQSize.targetIos / 2
        plate.isUserInteractionEnabled = false
        plate.isAccessibilityElement = false
        let glyph = UIImageView(image: AirIcon.image(item.icon))
        glyph.tintColor = KQColor.accent
        glyph.contentMode = .scaleAspectFit
        glyph.isAccessibilityElement = false
        plate.addSubview(glyph)
        glyph.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(KQSize.iconBar)
        }

        let word = AirKit.label(.caption, color: KQColor.ink, lines: 2)
        word.text = item.title
        word.textAlignment = .center
        word.isUserInteractionEnabled = false
        word.isAccessibilityElement = false

        button.addSubview(plate)
        button.addSubview(word)
        plate.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x4)
            $0.centerX.equalToSuperview()
            $0.size.equalTo(KQSize.targetIos)
        }
        word.snp.makeConstraints {
            $0.top.equalTo(plate.snp.bottom).offset(KQSpace.x6)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x2)
            $0.bottom.equalToSuperview().offset(-KQSpace.x4)
        }
        button.addTarget(self, action: #selector(optionTapped(_:)), for: .touchUpInside)
        button.addTarget(self, action: #selector(optionPressed(_:)), for: [.touchDown, .touchDragEnter])
        button.addTarget(self, action: #selector(optionReleased(_:)), for: [.touchUpInside, .touchUpOutside, .touchDragExit,
                                                                          .touchCancel])
        return button
    }

    // MARK: Showing and putting away

    private var slides: Bool {
        return !UIAccessibilityIsReduceMotionEnabled()
    }

    /// The speed of a drag down, in points a second, that puts the sheet away however short it was.
    private static let flickSpeed: CGFloat = 800

    /// Below the screen, where the sheet comes from and goes to; the screen's height while the sheet has none yet.
    private var awayTransform: CGAffineTransform {
        view.layoutIfNeeded()
        let height = sheet.bounds.height > 0 ? sheet.bounds.height : UIScreen.main.bounds.height
        return CGAffineTransform(translationX: 0, y: height)
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        guard animated, slides, let coordinator = transitionCoordinator else {
            return
        }
        sheet.transform = awayTransform
        coordinator.animate(alongsideTransition: { _ in
            self.sheet.transform = .identity
        }, completion: { _ in
            self.sheet.transform = .identity
        })
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        guard animated, slides, let coordinator = transitionCoordinator else {
            return
        }
        let away = awayTransform
        coordinator.animate(alongsideTransition: { _ in
            self.sheet.transform = away
        }, completion: nil)
    }

    /// A drag down follows the finger and puts the sheet away past a quarter of its height or at a flick; short of that
    /// it goes back.
    @objc private func sheetDragged(_ drag: UIPanGestureRecognizer) {
        let down = max(0, drag.translation(in: view).y)
        switch drag.state {
            case .changed:
                sheet.transform = CGAffineTransform(translationX: 0, y: down)
            case .ended, .cancelled:
                let flick = drag.velocity(in: view).y > AttachmentMenuController.flickSpeed
                if drag.state == .ended && (down > sheet.bounds.height / 4 || flick) {
                    dismiss(animated: true, completion: nil)
                }
                else {
                    UIView.animate(withDuration: KQMotion.duration(KQMotion.state)) {
                        self.sheet.transform = .identity
                    }
                }
            default:
                break
        }
    }

    @objc private func optionPressed(_ sender: UIButton) {
        sender.alpha = AirButton.pressedAlpha
    }

    @objc private func optionReleased(_ sender: UIButton) {
        sender.alpha = 1
    }

    @objc private func optionTapped(_ sender: UIButton) {
        guard sender.tag >= 0, sender.tag < items.count else {
            return
        }
        let item = items[sender.tag]
        dismiss(animated: true) {
            // Small hop so the presenting controller is fully settled before the action presents its own picker or
            // sheet.
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) {
                item.action()
            }
        }
    }

    @objc private func backgroundTapped() {
        dismiss(animated: true, completion: nil)
    }

    /// KHANDAQ (accessibility): VoiceOver's escape gesture (a two-finger Z) closes the menu, as a tap beside it does.
    override func accessibilityPerformEscape() -> Bool {
        dismiss(animated: true, completion: nil)
        return true
    }
}
