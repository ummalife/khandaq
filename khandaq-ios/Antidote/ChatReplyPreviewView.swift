// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// The plate over the field while a reply or an edit is begun. KHANDAQ (redesign v2, C03, the kit's .quote; mockups
/// reply, edit and editPending; on Android ChatReplyPreviewController): on the surface, the glyph of what the field
/// does in the action colour at the start (the reply's, the pencil of an edit, the clock of an edit of a message still
/// in transit), 12 to a rule of 3 in the action colour, 8 to the words: who the reply answers (or Editing, or In
/// transit) in the action colour (quote-title), the words of the message in the second ink (quote-text), and the cross
/// at the end, 44. Under the plate of an edit in transit, Cancel sending in danger. VoiceOver hears the words of before
/// over a reply ("In reply to Amina"); the plate shows the name alone, as the kit's quote and Android's.
final class ChatReplyPreviewView: UIView {
    var onCancel: (() -> Void)?
    /// Cancel sending under the plate of an edit in transit was tapped.
    var onCancelSending: (() -> Void)?
    private let glyphView = UIImageView()
    private let accentBar = UIView()
    private let headerLabel = UILabel()
    private let previewLabel = UILabel()
    private let cancelButton = AirIconButton(icon: "x", label: String(localized: "alert_cancel"))
    /// KHANDAQ (redesign v2, C03 editPending): under the plate while the message edited still waits in the tray.
    let cancelSendingButton = AirQuietButton(title: String(localized: "air_tray_cancel"), color: KQColor.danger)
    /// KHANDAQ (beta 8262): holds the bar at no height while it is hidden.
    private var collapsedConstraint: Constraint?
    /// The foot of the plate: at the words, or under Cancel sending while it shows.
    private var footAtWords: Constraint?
    private var footUnderCancelSending: Constraint?

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.surface

        glyphView.contentMode = .scaleAspectFit
        glyphView.tintColor = KQColor.accent
        glyphView.isAccessibilityElement = false
        accentBar.backgroundColor = KQColor.accent
        headerLabel.font = KQFont.font(.quoteTitle)
        headerLabel.adjustsFontForContentSizeCategory = true
        headerLabel.textColor = KQColor.accent
        headerLabel.numberOfLines = 1
        previewLabel.font = KQFont.font(.quoteText)
        previewLabel.adjustsFontForContentSizeCategory = true
        previewLabel.textColor = KQColor.ink2
        previewLabel.numberOfLines = 2
        headerLabel.accessibilityIdentifier = "air.chat.quote.title"
        previewLabel.accessibilityIdentifier = "air.chat.quote.words"
        cancelButton.accessibilityIdentifier = "air.chat.quote.cancel"
        cancelButton.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        cancelSendingButton.accessibilityIdentifier = "air.chat.quote.cancelSending"
        cancelSendingButton.addTarget(self, action: #selector(cancelSendingTapped), for: .touchUpInside)
        cancelSendingButton.isHidden = true

        addSubview(glyphView)
        addSubview(accentBar)
        addSubview(headerLabel)
        addSubview(previewLabel)
        addSubview(cancelButton)
        addSubview(cancelSendingButton)
        glyphView.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x12)
            $0.centerY.equalTo(accentBar)
            $0.size.equalTo(KQSize.icon)
        }
        accentBar.snp.makeConstraints {
            $0.leading.equalTo(glyphView.snp.trailing).offset(KQSpace.x12)
            $0.top.equalTo(headerLabel)
            $0.bottom.equalTo(previewLabel)
            $0.width.equalTo(KQStroke.rule)
        }
        cancelButton.snp.makeConstraints {
            $0.trailing.equalToSuperview().offset(-KQSpace.x12)
            $0.centerY.equalTo(accentBar)
        }
        headerLabel.snp.makeConstraints {
            $0.leading.equalTo(accentBar.snp.trailing).offset(KQSpace.x8)
            $0.trailing.equalTo(cancelButton.snp.leading).offset(-KQSpace.x8)
            $0.top.equalToSuperview().offset(KQSpace.x8)
        }
        previewLabel.snp.makeConstraints {
            $0.leading.trailing.equalTo(headerLabel)
            $0.top.equalTo(headerLabel.snp.bottom).offset(KQSpace.x2)
            footAtWords = $0.bottom.equalToSuperview().offset(-KQSpace.x6).priority(999).constraint
        }
        cancelSendingButton.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x12)
            $0.trailing.lessThanOrEqualToSuperview().offset(-KQSpace.x12)
            $0.top.equalTo(previewLabel.snp.bottom).offset(KQSpace.x6)
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
            footUnderCancelSending = $0.bottom.equalToSuperview().priority(999).constraint
        }
        footUnderCancelSending?.deactivate()
        // KHANDAQ (beta 8262): the bar stands between the log and the field, and hidden it still took the
        // height of its content: 16 pt before any reply and 45 pt after one, sent or cancelled, until the
        // chat was opened again. The log ended at that blank band, so a message scrolled near the field was
        // cut off above it. Hidden, the bar now takes no room and the log reaches the field.
        snp.makeConstraints {
            collapsedConstraint = $0.height.equalTo(0).constraint
        }
        isHidden = true
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The kit's colours are the design system's: the theme names nothing here any more (kept for the callers).
    func apply(theme: Theme) {
    }

    func show(meta: MessageReplyHelper.ReplyMeta, theme: Theme) {
        // KHANDAQ (0.2.59): over a message of yours the bar says "In reply to yourself" ("In reply to" + "You" put
        // "You" in the wrong grammatical case in Russian); only a message of yours has a local name
        // (ChatReplyController). KHANDAQ (redesign v2, W1 on Android): the plate shows who, VoiceOver the words.
        setMode(glyph: "reply", title: ChatReplyPreviewView.shownTitle(for: meta), spoken: ChatReplyPreviewView.title(for: meta),
                inTransit: false)
        showsEdit = false
        previewLabel.text = MessageReplyHelper.quoteForDisplay(meta.previewText, maxLen: 120)
        collapsedConstraint?.deactivate()
        isHidden = false
    }

    /// KHANDAQ (redesign v2, C03): who the plate over a reply names, as the kit's quote: "You" over a message of
    /// yours, the name its head carries, isolated, or "Reply to a message" when it carries none (on Android barTitle).
    static func shownTitle(for meta: MessageReplyHelper.ReplyMeta) -> String {
        switch ReplyHeads.over(meta) {
            case .yourself:
                return meta.localSenderName.flatMap { $0.isEmpty ? nil : $0 } ?? String(localized: "air_you")
            case .name(let name):
                return NameDisplay.isolate(name)
            case .message:
                return String(localized: "chat_reply_header_message")
        }
    }

    /// KHANDAQ (02.12.2026, inbox #115): what the bar says over a reply begun: "In reply to yourself" over a message of
    /// yours, "In reply to" and the name its head carries, or "Reply to a message" when it carries none (ReplyHeads.over).
    /// It said "In reply to Unknown", or "In reply to" and nothing.
    static func title(for meta: MessageReplyHelper.ReplyMeta) -> String {
        switch ReplyHeads.over(meta) {
            case .yourself:
                return String(localized: "chat_reply_header_self")
            case .name(let name):
                // KHANDAQ (UX-1, CNT-09): the name isolated in our words (NAMES.md §6.2).
                return String(localized: "chat_reply_header", NameDisplay.isolate(name))
            case .message:
                return String(localized: "chat_reply_header_message")
        }
    }

    /// KHANDAQ (28.11.2026): the bar over the field while a message of yours is edited in it (ChatMessageEditor):
    /// "Editing" and the words of the message as they were, as the reply bar has the quote. KHANDAQ (redesign v2, C03
    /// editPending): `inTransit`, the message still waits in the tray: the clock, "In transit" and Cancel sending
    /// under the plate.
    func showEditing(excerpt: String, theme: Theme, inTransit: Bool = false) {
        let title = String(localized: inTransit ? "air_filter_transit" : "chat_edit_bar_title")
        setMode(glyph: inTransit ? "clock-3" : "pencil", title: title, spoken: title, inTransit: inTransit)
        showsEdit = true
        previewLabel.text = MessageReplyHelper.quoteForDisplay(excerpt, maxLen: 120)
        collapsedConstraint?.deactivate()
        isHidden = false
    }

    /// Whether the plate shows an edit of a message still in transit (Cancel sending under it).
    var showsTransit: Bool {
        return !cancelSendingButton.isHidden
    }

    /// KHANDAQ (redesign v2, C03 editPending): the plate of an edit follows whether its message still waits in the
    /// tray, the words as they are; a plate of a reply, or none, stays as it is.
    func setEditInTransit(_ inTransit: Bool) {
        guard showsEdit, inTransit != showsTransit else {
            return
        }
        let title = String(localized: inTransit ? "air_filter_transit" : "chat_edit_bar_title")
        setMode(glyph: inTransit ? "clock-3" : "pencil", title: title, spoken: title, inTransit: inTransit)
    }

    /// Whether the plate shows an edit, in transit or not.
    private(set) var showsEdit = false

    func hidePreview() {
        setMode(glyph: nil, title: nil, spoken: nil, inTransit: false)
        showsEdit = false
        isHidden = true
        collapsedConstraint?.activate()
    }

    private func setMode(glyph: String?, title: String?, spoken: String?, inTransit: Bool) {
        glyphView.image = glyph.flatMap { AirIcon.image($0) }
        headerLabel.text = title
        headerLabel.accessibilityLabel = spoken
        cancelSendingButton.isHidden = !inTransit
        if inTransit {
            footAtWords?.deactivate()
            footUnderCancelSending?.activate()
        }
        else {
            footUnderCancelSending?.deactivate()
            footAtWords?.activate()
        }
    }

    @objc private func cancelTapped() {
        onCancel?()
    }

    @objc private func cancelSendingTapped() {
        onCancelSending?()
    }
}
