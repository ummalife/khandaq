// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// The quote of a reply in its entry: a plate of the bubble with the name of the quoted person in their tone and their
/// words in the bubble's ink, without a bar at its edge (owner, 10.11: no coloured stripes). In the bubble of a text it is
/// placed by frames (sizeThatFits), in the body of a file it lays itself out. KHANDAQ (redesign v2, C03/C06, the kit's
/// `.km-quote`; Android 7f5667c5a): the plate's radius is `field` 8 and the reply glyph, small (16), stands 4 before the
/// name in the name's colour; the words under the name start at the plate's padding, as Android's.
final class ChatReplyQuoteView: UIControl {
    /// The room around its words.
    static let padding = CGSize(width: KQSpace.x8, height: KQSpace.x4)
    static let gap: CGFloat = KQSpace.x2

    var onTap: (() -> Void)?

    private let nameLabel = UILabel()
    private let previewLabel = UILabel()
    /// The reply glyph before the name.
    private let glyph = UIImageView(image: AirIcon.image("reply"))
    /// What the glyph takes before the name: the glyph and 4 after it.
    static let glyphRoom: CGFloat = KQSize.iconSmall + KQSpace.x4
    /// KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): the quote of a circle shows its first picture, round, 32
    /// across, at its start: a layer of the plate (no view among its words) whose picture is drawn round once, so
    /// nothing of it is masked as the log scrolls.
    let circleThumb = CALayer()
    static let circleThumbSide: CGFloat = KQSize.chip
    private var nameLeading: Constraint?
    private var shownCirclePath: String?
    /// The tone of the quoted person; nil when nobody is known.
    private var tone: UIColor?
    /// KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 7): a quote in a group, whose name Colored names in groups colours.
    private var inGroup = false
    private var fill = AirBubbleFill.other

    override init(frame: CGRect) {
        super.init(frame: frame)

        // A plain fill with a radius and nothing to clip: drawn in one pass.
        layer.cornerRadius = KQRadius.field

        showFonts()
        nameLabel.adjustsFontForContentSizeCategory = true
        nameLabel.numberOfLines = 1
        previewLabel.adjustsFontForContentSizeCategory = true
        previewLabel.numberOfLines = 2
        // KHANDAQ (21.12.2026): the plate is as tall as whole points (sizeThatFits), its two lines are not. The room left
        // over goes to the line of the name, in whose middle the name and its glyph stand. While either line could take
        // it, UIKit gave it now to the one, now to the other, and the words stood a pixel higher or lower by chance.
        previewLabel.setContentHuggingPriority(.defaultHigh, for: .vertical)
        glyph.contentMode = .scaleAspectFit
        glyph.isAccessibilityElement = false
        addSubview(glyph)
        addSubview(nameLabel)
        addSubview(previewLabel)
        circleThumb.contentsGravity = kCAGravityResize
        circleThumb.isHidden = true
        layer.addSublayer(circleThumb)

        glyph.snp.makeConstraints {
            nameLeading = $0.leading.equalToSuperview().offset(ChatReplyQuoteView.padding.width).constraint
            $0.centerY.equalTo(nameLabel)
            $0.size.equalTo(KQSize.iconSmall)
        }
        nameLabel.snp.makeConstraints {
            $0.leading.equalTo(glyph.snp.trailing).offset(KQSpace.x4)
            $0.trailing.equalToSuperview().inset(ChatReplyQuoteView.padding.width)
            $0.top.equalToSuperview().offset(ChatReplyQuoteView.padding.height)
            // The line of the name is never lower than its glyph (sizeThatFits reckons so too).
            $0.height.greaterThanOrEqualTo(KQSize.iconSmall)
        }
        previewLabel.snp.makeConstraints {
            $0.leading.equalTo(glyph)
            $0.trailing.equalTo(nameLabel)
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

    func bind(meta: MessageReplyHelper.ReplyMeta?, theme: Theme, inGroup: Bool = false) {
        self.inGroup = inGroup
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
        // KHANDAQ (inbox #10, 27.11): the quote of a message deleted here says so, not what the message said. KHANDAQ
        // (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): else what it says now, once it was edited.
        previewLabel.text = meta.targetDeleted
            ? String(localized: "chat_reply_deleted")
            : MessageReplyHelper.quoteForDisplay(meta.shownWords, maxLen: 160)
        showCircle(meta.targetDeleted ? nil : meta.circlePath)
        applyColors()
        isHidden = false
    }

    /// KHANDAQ (task 26): the picture of the quoted circle, or none; its cover, as the conversation shows it (task 47).
    private func showCircle(_ path: String?) {
        shownCirclePath = path
        circleThumb.isHidden = path == nil
        showThumb(path.flatMap { ChatFileMediaLoader.cachedPreview(for: $0, circle: true)?.image }, path: path)
        nameLeading?.update(offset: ChatReplyQuoteView.padding.width + thumbRoom)
        if let path = path, circleThumb.contents == nil {
            ChatFileMediaLoader.loadPreview(at: path, circle: true) { [weak self] preview in
                guard let self = self, self.shownCirclePath == path else {
                    return
                }
                self.showThumb(preview?.image, path: path)
            }
        }
        setNeedsLayout()
    }

    /// The picture of the quoted circle drawn round once at its side, on the sunken disc until it comes.
    private func showThumb(_ image: UIImage?, path: String?) {
        let side = ChatReplyQuoteView.circleThumbSide
        let drawn = image.map { VideoCircleImages.round($0, side: side, key: path.map { $0 + "|quote" }) }
            ?? VideoCircleImages.disc(side: side, colour: KQColor.sunken.resolvedColor(with: traitCollection))
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        circleThumb.contents = image == nil && path == nil ? nil : drawn.cgImage
        circleThumb.contentsScale = drawn.scale
        CATransaction.commit()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        guard !circleThumb.isHidden else {
            return
        }
        let side = ChatReplyQuoteView.circleThumbSide
        let padding = ChatReplyQuoteView.padding.width
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        circleThumb.frame = CGRect(x: rightToLeft ? bounds.width - padding - side : padding, y: (bounds.height - side) / 2,
                                   width: side, height: side)
        CATransaction.commit()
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
        nameLabel.textColor = fill.nameColor(tone: tone, inGroup: inGroup)
        glyph.tintColor = nameLabel.textColor
        previewLabel.textColor = fill.ink
    }

    /// The plate for a bubble whose parts may be as wide as `size`.
    override func sizeThatFits(_ size: CGSize) -> CGSize {
        let room = thumbRoom
        let inner = CGSize(width: max(0, size.width - 2 * ChatReplyQuoteView.padding.width - room), height: CGFloat.greatestFiniteMagnitude)
        let glyphRoom = ChatReplyQuoteView.glyphRoom
        let name = nameLabel.sizeThatFits(CGSize(width: max(0, inner.width - glyphRoom), height: inner.height))
        let words = previewLabel.sizeThatFits(inner)
        let width = min(ceil(max(name.width + glyphRoom, words.width)), inner.width) + 2 * ChatReplyQuoteView.padding.width + room
        let nameLine = max(ceil(name.height), KQSize.iconSmall)
        let height = nameLine + ChatReplyQuoteView.gap + ceil(words.height) + 2 * ChatReplyQuoteView.padding.height
        return CGSize(width: width, height: max(height, room > 0 ? ChatReplyQuoteView.circleThumbSide + 2 * ChatReplyQuoteView.padding.height : 0))
    }

    @objc private func tapped() {
        onTap?()
    }
}
