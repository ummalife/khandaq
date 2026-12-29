// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

class ChatListCell: BaseCell {
    struct Constants {
        // KHANDAQ design (Figma): 56pt avatar, 16pt side margin, 12pt gap to text.
        static let AvatarSize = 56.0
        static let AvatarLeftOffset = 16.0
        static let AvatarRightOffset = 12.0

        static let NicknameLabelHeight = 20.0
        static let PresenceLabelHeight = 16.0
        static let MessageLabelHeight = 18.0

        static let NicknameToDateMinOffset = 5.0
        static let DateToArrowOffset = 5.0
        // KHANDAQ (01.12.2026): the space before the pin of a pinned chat; none when there is no pin.
        static let PinLeadingOffset = 4.0

        static let RightOffset = -16.0
        static let VerticalOffset = 8.0
    }

    fileprivate var avatarView: ImageViewWithStatus!
    fileprivate var nicknameLabel: UILabel!
    fileprivate var presenceLabel: UILabel!
    fileprivate var messageLabel: UILabel!
    fileprivate var dateLabel: UILabel!
    fileprivate var arrowImageView: UIImageView!
    // KHANDAQ (#iOS favorite-marker): star shown after the name for favorited chats.
    fileprivate var favoriteImageView: UIImageView!
    fileprivate var pinImageView: UIImageView!
    fileprivate var pinLeadingConstraint: Constraint?
    // KHANDAQ (#30): numeric unread-count badge (Telegram-style pill) on the message row.
    fileprivate var unreadBadge: PaddedLabel!
    /// KHANDAQ (task 19 B): the disc of new reactions and the `@` of unread mentions, before the unread count.
    fileprivate let reactionDisc = AirReactionDisc()
    fileprivate let atFlag = AirAtFlag()
    fileprivate let marks = UIStackView()
    fileprivate var marksBeforeCount: Constraint?
    fileprivate var marksAtEnd: Constraint?
    fileprivate var shownModel: ChatListCellModel?
    /// The colour of the words of the message, kept to draw its glyph anew (showMessage).
    fileprivate var messageColor: UIColor?
    /// The pill of the unread count: 18 pt, taller once its figures grow with the person's text size.
    fileprivate var badgeHeight: CGFloat {
        return max(18, ceil(unreadBadge.font.lineHeight) + 2)
    }
    // KHANDAQ design: collapses to 0 height for chat rows (name + message only).
    fileprivate var presenceHeightConstraint: Constraint?

    override func setupWithTheme(_ theme: Theme, model: BaseCellModel) {
        super.setupWithTheme(theme, model: model)

        guard let chatModel = model as? ChatListCellModel else {
            assert(false, "Wrong model \(model) passed to cell \(self)")
            return
        }

        separatorInset.left = CGFloat(Constants.AvatarLeftOffset + Constants.AvatarSize + Constants.AvatarRightOffset)
        shownModel = chatModel

        avatarView.imageView.image = chatModel.avatar
        avatarView.userStatusView.isHidden = true

        nicknameLabel.text = chatModel.nickname
        nicknameLabel.textColor = theme.colorForType(.NormalText)

        // KHANDAQ (#iOS favorite-marker): small star after the name for favorited chats (nil image = no
        // star = 0 width, so the row is unchanged for non-favorites). SF Symbol → iOS 13+, nil on older.
        if chatModel.isFavorite, #available(iOS 13.0, *) {
            let config = UIImage.SymbolConfiguration(pointSize: 12.0, weight: .semibold)
            favoriteImageView.image = UIImage(systemName: "star.fill", withConfiguration: config)
            favoriteImageView.tintColor = theme.colorForType(.LinkText)
        }
        else {
            favoriteImageView.image = nil
        }
        // KHANDAQ (task 19 B, D7): the flags of the iPhone row: the pin gives way to a mark or to the unread count.
        let reactions = (chatModel.reactionEmoji ?? "").isEmpty ? 0 : chatModel.reactionCount
        let flags = ChatBadgeRows.flags(transit: 0, reactions: reactions, mentions: chatModel.mentionCount,
                                        unread: chatModel.unreadCount, pinned: chatModel.isPinned)
        let showsPin = flags.contains(.pin)
        // KHANDAQ (wave 1, 30.11.2026): a pin after the name of a pinned chat (ChatPinsStore), in the secondary colour.
        pinImageView.image = showsPin ? AirIcon.image("pin", side: 14.0) : nil
        pinImageView.tintColor = KQColor.ink2
        // KHANDAQ (01.12.2026): without a pin its space goes too, so the name keeps the width it had before pins
        // (4 pt more cut "dolor..." to "dolo...").
        pinLeadingConstraint?.update(offset: showsPin ? Constants.PinLeadingOffset : 0.0)
        reactionDisc.emoji = chatModel.reactionEmoji
        reactionDisc.isHidden = !flags.contains(.reaction)
        atFlag.isHidden = !flags.contains(.mention)
        marks.isHidden = reactionDisc.isHidden && atFlag.isHidden

        // KHANDAQ design (Figma): a chat row is exactly two lines — name + last message. The online /
        // last-seen presence is shown in Контакты, not here, so the presence line is always collapsed.
        presenceLabel.text = nil
        presenceLabel.isHidden = true
        presenceHeightConstraint?.update(offset: 0.0)

        showMessage(of: chatModel, color: chatModel.isDraft
            ? theme.colorForType(.BusyStatus)
            : theme.colorForType(.ChatListCellMessage))

        dateLabel.text = chatModel.dateText
        dateLabel.textColor = theme.colorForType(.ChatListCellMessage)

        // KHANDAQ design (Figma): rows have no unread tint and no trailing chevron — the green count
        // badge alone marks an unread chat.
        backgroundColor = .clear
        arrowImageView.isHidden = true

        // KHANDAQ (#30): numeric unread badge (caps at 99+).
        let unread = chatModel.unreadCount
        if unread > 0 {
            unreadBadge.isHidden = false
            unreadBadge.text = unread > 99 ? AppDigits.local("99+") : AppDigits.number(unread)
            unreadBadge.backgroundColor = theme.colorForType(.ChatListCellUnreadArrowBackground)
        } else {
            unreadBadge.isHidden = true
            unreadBadge.text = nil
        }
        // The marks stand next to the count, or at the end without one.
        if unreadBadge.isHidden {
            marksBeforeCount?.deactivate()
            marksAtEnd?.activate()
        }
        else {
            marksAtEnd?.deactivate()
            marksBeforeCount?.activate()
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // KHANDAQ (inbox #256): the glyph of the message holds the ink it was drawn in (ChatListMedia.ink).
        if let model = shownModel, model.messageGlyph != nil, let color = messageColor,
           traitCollection.hasDifferentColorAppearance(comparedTo: previousTraitCollection) {
            showMessage(of: model, color: color)
        }
    }

    /// The message of `model` in `color`. KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 9): a photo, a video, a
    /// voice message or an album after the glyph of its kind, in the second ink of the cell's appearance whatever the
    /// colour of the words.
    fileprivate func showMessage(of model: ChatListCellModel, color: UIColor) {
        messageColor = color
        guard let glyph = model.messageGlyph, let font = messageLabel.font else {
            messageLabel.text = model.message
            messageLabel.textColor = color
            return
        }
        let line = NSMutableAttributedString(attributedString: ChatListMedia.drawn(glyph, font: font, color: color,
                                                                                      ink: ChatListMedia.ink(for: traitCollection)))
        line.append(NSAttributedString(string: model.message, attributes: [.font: font, .foregroundColor: color]))
        messageLabel.attributedText = line
    }

    override func createViews() {
        super.createViews()

        avatarView = ImageViewWithStatus()
        contentView.addSubview(avatarView)

        nicknameLabel = UILabel()
        nicknameLabel.font = KQFont.font(.body, weight: 600)
        contentView.addSubview(nicknameLabel)

        presenceLabel = UILabel()
        presenceLabel.font = KQFont.font(.label, weight: 400)
        contentView.addSubview(presenceLabel)

        messageLabel = UILabel()
        messageLabel.font = KQFont.font(.label, weight: 400)
        contentView.addSubview(messageLabel)

        dateLabel = UILabel()
        dateLabel.font = KQFont.font(.caption)
        contentView.addSubview(dateLabel)

        // KHANDAQ (#iOS favorite-marker): small star after the name for favorited chats. No explicit width,
        // so a nil image (non-favorite) collapses to 0 and the date sits where it does today.
        favoriteImageView = UIImageView()
        favoriteImageView.contentMode = .scaleAspectFit
        favoriteImageView.setContentHuggingPriority(.required, for: .horizontal)
        favoriteImageView.setContentCompressionResistancePriority(.required, for: .horizontal)
        contentView.addSubview(favoriteImageView)

        pinImageView = UIImageView()
        pinImageView.contentMode = .scaleAspectFit
        pinImageView.setContentHuggingPriority(.required, for: .horizontal)
        pinImageView.setContentCompressionResistancePriority(.required, for: .horizontal)
        contentView.addSubview(pinImageView)

        let image = UIImage(named: "right-arrow")!.flippedToCorrectLayout()

        arrowImageView = UIImageView(image: image)
        arrowImageView.setContentCompressionResistancePriority(UILayoutPriority.required, for: .horizontal)
        contentView.addSubview(arrowImageView)

        unreadBadge = PaddedLabel()
        unreadBadge.font = KQFont.font(.caption, weight: 600)
        unreadBadge.textColor = .white
        unreadBadge.textAlignment = .center
        unreadBadge.layer.masksToBounds = true
        unreadBadge.layer.cornerRadius = badgeHeight / 2
        unreadBadge.isHidden = true
        unreadBadge.setContentCompressionResistancePriority(UILayoutPriority.required, for: .horizontal)
        contentView.addSubview(unreadBadge)

        marks.axis = .horizontal
        marks.alignment = .center
        marks.spacing = KQSpace.x6
        marks.addArrangedSubview(reactionDisc)
        marks.addArrangedSubview(atFlag)
        marks.isHidden = true
        contentView.addSubview(marks)
    }

    override func installConstraints() {
        super.installConstraints()

        avatarView.snp.makeConstraints {
            $0.leading.equalTo(contentView).offset(Constants.AvatarLeftOffset)
            $0.centerY.equalTo(contentView)
            $0.size.equalTo(Constants.AvatarSize)
        }

        nicknameLabel.snp.makeConstraints {
            $0.leading.equalTo(avatarView.snp.trailing).offset(Constants.AvatarRightOffset)
            $0.top.equalTo(contentView).offset(Constants.VerticalOffset)
            // At least: a taller face (Arabic, the person's text size) makes the row taller.
            $0.height.greaterThanOrEqualTo(Constants.NicknameLabelHeight)
        }

        messageLabel.snp.makeConstraints {
            $0.leading.equalTo(nicknameLabel)
            $0.trailing.equalTo(contentView).offset(Constants.RightOffset)
            $0.top.equalTo(presenceLabel.snp.bottom).offset(4.0)
            $0.bottom.equalTo(contentView).offset(-Constants.VerticalOffset)
            $0.height.greaterThanOrEqualTo(Constants.MessageLabelHeight)
        }

        presenceLabel.snp.makeConstraints {
            $0.leading.trailing.equalTo(nicknameLabel)
            $0.top.equalTo(nicknameLabel.snp.bottom)
            presenceHeightConstraint = $0.height.equalTo(Constants.PresenceLabelHeight).constraint
        }

        favoriteImageView.snp.makeConstraints {
            $0.leading.equalTo(nicknameLabel.snp.trailing).offset(4.0)
            $0.centerY.equalTo(nicknameLabel)
        }

        pinImageView.snp.makeConstraints {
            pinLeadingConstraint = $0.leading.equalTo(favoriteImageView.snp.trailing).offset(0.0).constraint
            $0.centerY.equalTo(nicknameLabel)
        }

        dateLabel.snp.makeConstraints {
            $0.leading.greaterThanOrEqualTo(pinImageView.snp.trailing).offset(Constants.NicknameToDateMinOffset)
            $0.trailing.equalTo(contentView).offset(Constants.RightOffset)
            $0.top.equalTo(nicknameLabel)
            $0.height.equalTo(nicknameLabel)
        }

        arrowImageView.snp.makeConstraints {
            $0.centerY.equalTo(dateLabel)
            $0.leading.greaterThanOrEqualTo(dateLabel.snp.trailing).offset(Constants.DateToArrowOffset)
            $0.trailing.equalTo(contentView).offset(Constants.RightOffset)
        }

        // KHANDAQ (#30): unread pill pinned to the trailing edge of the message row.
        unreadBadge.snp.makeConstraints {
            $0.trailing.equalTo(contentView).offset(Constants.RightOffset)
            $0.centerY.equalTo(messageLabel)
            $0.height.equalTo(badgeHeight)
            $0.width.greaterThanOrEqualTo(badgeHeight)
        }

        // KHANDAQ (task 19 B): the marks before the count (setupWithTheme picks one of the two).
        marks.snp.makeConstraints {
            $0.centerY.equalTo(messageLabel)
            marksBeforeCount = $0.trailing.equalTo(unreadBadge.snp.leading).offset(-KQSpace.x6).constraint
            marksAtEnd = $0.trailing.equalTo(contentView).offset(Constants.RightOffset).constraint
        }
        marksAtEnd?.deactivate()
    }
}

// Accessibility
extension ChatListCell {
    override var isAccessibilityElement: Bool {
        get {
            return true
        }
        set {}
    }

    override var accessibilityLabel: String? {
        get {
            var label = nicknameLabel.text ?? ""
            if let presence = presenceLabel.text, !presence.isEmpty {
                label += SpokenJoin.current.parts + presence
            }

            return label
        }
        set {}
    }

    override var accessibilityValue: String? {
        get {
            // KHANDAQ (task 19 B): the marks after the words, as the iPhone row says them.
            var parts = [spokenMessage, dateLabel.text ?? ""]
            if !reactionDisc.isHidden, let model = shownModel {
                parts.append(String(localized: "air_badge_reactions_a11y", model.reactionCount))
            }
            if !atFlag.isHidden, let model = shownModel {
                parts.append(String(localized: "air_badge_mentions_a11y", model.mentionCount))
            }
            return parts.joined(separator: SpokenJoin.current.parts)
        }
        set {}
    }

    override var accessibilityTraits: UIAccessibilityTraits {
        get {
                return UIAccessibilityTraitSelected
        }
        set {}
    }

    /// KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 12): the message as it is said: its glyph says nothing, and the
    /// words of a caption come after what their message is, as a label and what it labels ("Photo: The sea").
    fileprivate var spokenMessage: String {
        guard let model = shownModel, model.messageGlyph != nil else {
            return messageLabel.text ?? ""
        }
        return model.messageKind.map { $0 + SpokenJoin.current.afterLabel + model.message } ?? model.message
    }
}

/// KHANDAQ (#30): UILabel with horizontal padding so the unread pill looks right for 2+ digits / "99+".
private class PaddedLabel: UILabel {
    private let hPad: CGFloat = 6.0

    override func drawText(in rect: CGRect) {
        super.drawText(in: rect.insetBy(dx: hPad, dy: 0))
    }

    override var intrinsicContentSize: CGSize {
        let size = super.intrinsicContentSize
        return CGSize(width: size.width + hPad * 2, height: size.height)
    }
}
