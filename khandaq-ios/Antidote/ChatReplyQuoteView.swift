// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// The quote of a reply in its entry: a plate of the bubble with the name of the quoted person in their tone and their
/// words in the bubble's ink, without a bar at its edge (owner, 10.11: no coloured stripes). In the bubble of a text it is
/// placed by frames (sizeThatFits), in the body of a file it lays itself out.
final class ChatReplyQuoteView: UIControl {
    /// The room around its words.
    static let padding = CGSize(width: KQSpace.x8, height: KQSpace.x4)
    static let gap: CGFloat = KQSpace.x2

    var onTap: (() -> Void)?

    private let nameLabel = UILabel()
    private let previewLabel = UILabel()
    /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): the quote of a circle shows its first picture, round, 32
    /// across, at its start.
    let circleThumb = UIImageView()
    static let circleThumbSide: CGFloat = KQSize.chip
    private var nameLeading: Constraint?
    private var shownCirclePath: String?
    /// The tone of the quoted person; nil when nobody is known.
    private var tone: UIColor?
    private var fill = AirBubbleFill.other

    override init(frame: CGRect) {
        super.init(frame: frame)

        // A plain fill with a radius and nothing to clip: drawn in one pass.
        layer.cornerRadius = KQRadius.small

        showFonts()
        nameLabel.adjustsFontForContentSizeCategory = true
        nameLabel.numberOfLines = 1
        previewLabel.adjustsFontForContentSizeCategory = true
        previewLabel.numberOfLines = 2
        addSubview(nameLabel)
        addSubview(previewLabel)
        circleThumb.contentMode = .scaleAspectFill
        circleThumb.clipsToBounds = true
        circleThumb.backgroundColor = KQColor.sunken
        circleThumb.layer.cornerRadius = ChatReplyQuoteView.circleThumbSide / 2
        circleThumb.isHidden = true
        addSubview(circleThumb)

        nameLabel.snp.makeConstraints {
            nameLeading = $0.leading.equalToSuperview().offset(ChatReplyQuoteView.padding.width).constraint
            $0.trailing.equalToSuperview().inset(ChatReplyQuoteView.padding.width)
            $0.top.equalToSuperview().offset(ChatReplyQuoteView.padding.height)
        }
        circleThumb.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(ChatReplyQuoteView.padding.width)
            $0.centerY.equalToSuperview()
            $0.width.height.equalTo(ChatReplyQuoteView.circleThumbSide)
        }
        previewLabel.snp.makeConstraints {
            $0.leading.trailing.equalTo(nameLabel)
            $0.top.equalTo(nameLabel.snp.bottom).offset(ChatReplyQuoteView.gap)
            $0.bottom.equalToSuperview().offset(-ChatReplyQuoteView.padding.height)
        }

        addTarget(self, action: #selector(tapped), for: .touchUpInside)
        isHidden = true
        applyColors()
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func bind(meta: MessageReplyHelper.ReplyMeta?, theme: Theme) {
        guard let meta = meta, !meta.previewText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            isHidden = true
            onTap = nil
            return
        }

        // KHANDAQ (wave 1, 30.11.2026, inbox #89): a quote of a message of yours names you "You"
        // (MessageReplyHelper.namingYou), not by the name its header carries.
        let ownName = meta.localSenderName.flatMap { $0.isEmpty ? nil : $0 }
        let name = ownName ?? (meta.senderName.isEmpty
            ? String(localized: "chat_reply_unknown_sender")
            : meta.senderName)
        nameLabel.text = name
        tone = ChatReplyQuoteView.tone(of: meta)
        // KHANDAQ (inbox #10, 27.11): the quote of a message deleted here says so, not what the message said.
        previewLabel.text = meta.targetDeleted
            ? String(localized: "chat_reply_deleted")
            : MessageReplyHelper.quoteForDisplay(meta.previewText, maxLen: 160)
        showCircle(meta.targetDeleted ? nil : meta.circlePath)
        applyColors()
        isHidden = false
    }

    /// KHANDAQ (task 26): the first picture of the quoted circle, or none.
    private func showCircle(_ path: String?) {
        shownCirclePath = path
        circleThumb.isHidden = path == nil
        circleThumb.image = path.flatMap { ChatFileMediaLoader.cachedPreview(for: $0)?.image }
        nameLeading?.update(offset: ChatReplyQuoteView.padding.width + thumbRoom)
        if let path = path, circleThumb.image == nil {
            ChatFileMediaLoader.loadPreview(at: path) { [weak self] preview in
                guard let self = self, self.shownCirclePath == path else {
                    return
                }
                self.circleThumb.image = preview?.image
            }
        }
    }

    /// What the round picture takes at the start of the quote.
    private var thumbRoom: CGFloat {
        return circleThumb.isHidden ? 0 : ChatReplyQuoteView.circleThumbSide + KQSpace.x8
    }

    /// KHANDAQ (owner, 01.12.2026, bubbles): the name of the quoted person is in their tone, as over their messages; you
    /// in the tone of "You". nil when this device knows nobody of that key: then it is in the meta of the bubble.
    static func tone(of meta: MessageReplyHelper.ReplyMeta) -> UIColor? {
        if let own = meta.localSenderName, !own.isEmpty {
            return AirTone.you
        }
        guard let key = meta.knownAuthorKey, !key.isEmpty else {
            return nil
        }
        return AirTone.color(at: AirTone.index(for: key))
    }

    /// The colours of the bubble the quote stands in.
    /// KHANDAQ (task 16): a quote in a message is at the message size (uses quote-name, quote-text), at the text size
    /// of the traits it is shown in.
    private func showFonts() {
        nameLabel.font = KQTypeScale.font(.quoteName, traits: traitCollection)
        previewLabel.font = KQTypeScale.font(.quoteText, traits: traitCollection)
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            showFonts()
        }
    }

    func show(on fill: AirBubbleFill) {
        self.fill = fill
        applyColors()
    }

    private func applyColors() {
        backgroundColor = fill.plate
        nameLabel.textColor = tone ?? fill.meta
        previewLabel.textColor = fill.ink
    }

    /// The plate for a bubble whose parts may be as wide as `size`.
    override func sizeThatFits(_ size: CGSize) -> CGSize {
        let room = thumbRoom
        let inner = CGSize(width: max(0, size.width - 2 * ChatReplyQuoteView.padding.width - room), height: CGFloat.greatestFiniteMagnitude)
        let name = nameLabel.sizeThatFits(inner)
        let words = previewLabel.sizeThatFits(inner)
        let width = min(ceil(max(name.width, words.width)), inner.width) + 2 * ChatReplyQuoteView.padding.width + room
        let height = ceil(name.height) + ChatReplyQuoteView.gap + ceil(words.height) + 2 * ChatReplyQuoteView.padding.height
        return CGSize(width: width, height: max(height, room > 0 ? ChatReplyQuoteView.circleThumbSide + 2 * ChatReplyQuoteView.padding.height : 0))
    }

    @objc private func tapped() {
        onTap?()
    }
}
