// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// A row of the Air list. KHANDAQ (redesign v2, C02; on Android air_row.xml, 85d3570df): the kit's chat row. The tile
/// (34 % corners) with the dot of a person online on its bottom end corner, ringed in the row's ground; the name and,
/// at the end of its line, the time (in the action colour while the chat has unread messages); under them our delivery
/// mark, the last message (a group's member strong before a middle dot; in ink while unread) and the bell off of a
/// muted chat, then the flags at the end. The words of the reach left the row with the dot
/// (docs/DESIGN-online-badge.md, decision O1): VoiceOver still hears them, and the sections Online now and Offline keep
/// theirs. 77 points high on a phone, 56 in the compact list (task 16, the profile's `density`), growing with its two
/// lines at the system's text size; at the accessibility text sizes each part of a line takes a line of its own.
final class AirRowCell: UITableViewCell {
    static let reuseIdentifier = "AirRowCell"

    private let tile = AirTileView(side: KQSize.tilePhone, initialsFont: KQFont.font(.body, weight: 600),
                                   cornerRadius: KQSize.tilePhone * KQRatio.avatarCorner)
    /// The dot of a person online (direct or through a relay), ringed in the row's surface.
    private let onlineDot = AirOnlineDot(ring: KQColor.surface)
    private let nameLabel = UILabel()
    private let timeLabel = UILabel()
    private let deliveryIcon = UIImageView()
    private let previewLabel = UILabel()
    private let transitFlag = AirTransitFlag()
    private let unreadBadge = AirCountBadge()
    private let reactionDisc = AirReactionDisc()
    private let atFlag = AirAtFlag()
    /// KHANDAQ (wave 1, 30.11.2026): the pin of a row pinned at the top of the list (ChatPinsStore).
    private let pinIcon = UIImageView(image: AirIcon.image("pin"))
    /// KHANDAQ (redesign v2, C02, docs/DESIGN-chatlist-badges.md §3): the kit's bell off after the preview of a muted
    /// chat, in the second ink; VoiceOver hears "muted" in the row's words instead.
    private let mutedIcon = UIImageView(image: AirIcon.image("bell-off"))
    /// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 43): the lock of a closed topic in the list of topics.
    private let lockIcon = UIImageView(image: AirIcon.image("lock"))
    private let top = UIStackView()
    private let last = UIStackView()
    private let topSpacer = UIView()
    private let spacer = UIView()
    private let bottom = UIStackView()
    private var minimumHeight: NSLayoutConstraint?
    private var mainTop: Constraint?
    private var mainBottom: Constraint?
    private var density = ChatListDensity.regular
    /// The entry shown, so the last message is drawn again in the fonts of a new text size: its words are attributed.
    private var entry: AirEntry?

    override init(style: UITableViewCellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)

        backgroundColor = KQColor.surface
        contentView.backgroundColor = .clear
        // KHANDAQ (redesign v2, C02 Select): the check of a row chosen is the system's white mark on the row's tint: on
        // the switch's action colour, whose white keeps 4.5:1 in both themes (tokens.json, switch-on). On ink the mark
        // was lost in the dark theme, white on near white. What the row draws keeps ink.
        tintColor = KQColor.switchOn
        contentView.tintColor = KQColor.ink

        let highlight = UIView()
        highlight.backgroundColor = KQColor.sunken
        selectedBackgroundView = highlight
        let picked = UIView()
        picked.backgroundColor = KQColor.selected
        multipleSelectionBackgroundView = picked

        nameLabel.font = KQFont.font(.body, weight: 600)
        nameLabel.adjustsFontForContentSizeCategory = true
        nameLabel.textColor = KQColor.ink
        nameLabel.lineBreakMode = .byTruncatingTail
        nameLabel.setContentHuggingPriority(.defaultLow, for: .horizontal)
        nameLabel.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)

        timeLabel.font = KQFont.tabular(KQFont.font(.caption))
        timeLabel.adjustsFontForContentSizeCategory = true
        timeLabel.textColor = KQColor.ink2
        timeLabel.setContentHuggingPriority(.required, for: .horizontal)
        timeLabel.setContentCompressionResistancePriority(.required, for: .horizontal)

        deliveryIcon.contentMode = .scaleAspectFit
        deliveryIcon.accessibilityIdentifier = "air.row.delivery"
        deliveryIcon.setContentHuggingPriority(.required, for: .horizontal)
        // KHANDAQ (task 59): below its width (airHideableWidth), which its glyph of 24 points would overrule.
        deliveryIcon.setContentCompressionResistancePriority(.defaultHigh, for: .horizontal)

        previewLabel.font = KQFont.font(.label, weight: 400)
        previewLabel.adjustsFontForContentSizeCategory = true
        previewLabel.textColor = KQColor.ink2
        previewLabel.lineBreakMode = .byTruncatingTail
        previewLabel.setContentHuggingPriority(.defaultLow, for: .horizontal)
        previewLabel.setContentCompressionResistancePriority(.defaultLow - 1, for: .horizontal)

        topSpacer.setContentHuggingPriority(.defaultLow - 2, for: .horizontal)
        spacer.setContentHuggingPriority(.defaultLow - 2, for: .horizontal)

        [nameLabel, topSpacer, timeLabel].forEach { top.addArrangedSubview($0) }

        pinIcon.tintColor = KQColor.ink2
        pinIcon.contentMode = .scaleAspectFit
        pinIcon.isHidden = true
        pinIcon.accessibilityIdentifier = "air.row.pin"
        pinIcon.snp.makeConstraints {
            $0.width.equalTo(KQSize.iconSmall).priority(UIView.airHideableWidth)
            $0.height.equalTo(KQSize.iconSmall)
        }
        transitFlag.accessibilityIdentifier = "air.row.transit"

        // KHANDAQ (task 19 B, docs/DESIGN-chatlist-badges.md §3, D7): transit, new reaction, `@`, unread count, pin; the
        // pin moved from the start to the end, where it gives way to a mark or a count.
        let flags = UIStackView(arrangedSubviews: [transitFlag, reactionDisc, atFlag, unreadBadge, pinIcon])
        flags.axis = .horizontal
        flags.alignment = .center
        flags.spacing = KQSpace.x6
        flags.setContentHuggingPriority(.required, for: .horizontal)
        flags.setContentCompressionResistancePriority(.required, for: .horizontal)

        mutedIcon.tintColor = KQColor.ink2
        mutedIcon.contentMode = .scaleAspectFit
        mutedIcon.isHidden = true
        mutedIcon.isAccessibilityElement = false
        mutedIcon.accessibilityIdentifier = "air.row.muted"
        mutedIcon.setContentHuggingPriority(.required, for: .horizontal)
        mutedIcon.setContentCompressionResistancePriority(.defaultHigh, for: .horizontal)
        mutedIcon.snp.makeConstraints {
            $0.width.equalTo(KQSize.iconSmall).priority(UIView.airHideableWidth)
            $0.height.equalTo(KQSize.iconSmall)
        }
        lockIcon.tintColor = KQColor.ink2
        lockIcon.contentMode = .scaleAspectFit
        lockIcon.isHidden = true
        lockIcon.isAccessibilityElement = false
        lockIcon.accessibilityIdentifier = "air.row.topic.closed"
        lockIcon.setContentHuggingPriority(.required, for: .horizontal)
        lockIcon.setContentCompressionResistancePriority(.defaultHigh, for: .horizontal)
        lockIcon.snp.makeConstraints {
            $0.width.equalTo(KQSize.iconSmall).priority(UIView.airHideableWidth)
            $0.height.equalTo(KQSize.iconSmall)
        }

        last.addArrangedSubview(deliveryIcon)
        last.addArrangedSubview(previewLabel)
        last.addArrangedSubview(mutedIcon)
        last.addArrangedSubview(lockIcon)
        last.axis = .horizontal
        last.spacing = KQSpace.x4
        last.setCustomSpacing(KQSpace.x6, after: previewLabel)

        [last, spacer, flags].forEach { bottom.addArrangedSubview($0) }
        bottom.axis = .horizontal
        unreadBadge.apply(.counter)
        arrangeForTextSize()

        let main = UIStackView(arrangedSubviews: [top, bottom])
        main.axis = .vertical
        // The row's token holds its two lines with 2 between them (KQTypeScaleTokens.rowPhone, compact 56).
        main.spacing = KQSpace.x2

        contentView.addSubview(tile)
        contentView.addSubview(onlineDot)
        contentView.addSubview(main)

        tile.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x16)
            $0.centerY.equalToSuperview()
            $0.size.equalTo(KQSize.tilePhone)
        }
        // On the tile's bottom end corner, its ring a little past the tile's edges, as on the Contacts page.
        onlineDot.snp.makeConstraints {
            $0.size.equalTo(AirOnlineDot.side)
            $0.trailing.bottom.equalTo(tile).offset(KQStroke.focus)
        }
        main.snp.makeConstraints {
            $0.leading.equalTo(tile.snp.trailing).offset(KQSpace.x12)
            $0.trailing.equalToSuperview().offset(-KQSpace.x16)
            mainTop = $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x10).constraint
            mainBottom = $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x10).constraint
            $0.centerY.equalToSuperview()
        }
        deliveryIcon.snp.makeConstraints {
            $0.width.equalTo(KQSize.iconSmall).priority(UIView.airHideableWidth)
            $0.height.equalTo(KQSize.iconSmall)
        }
        minimumHeight = contentView.constrainMinimumRowHeight()
        show(density: ThemeAppearance.density)

        isAccessibilityElement = true
        accessibilityIdentifier = AirRowCell.identifier(for: .direct)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            arrangeForTextSize()
            show(density: density)
            if let entry = entry {
                showPreview(of: entry)
            }
        }
        // KHANDAQ (inbox #256): the glyph of the preview holds the ink it was drawn in (ChatListMedia.ink).
        else if let entry = entry, entry.previewGlyph != nil,
                traitCollection.hasDifferentColorAppearance(comparedTo: previousTraitCollection) {
            showPreview(of: entry)
        }
    }

    /// The height of a row of the list at least: its token, grown with its two lines at the system's text size
    /// (KQTypeScale.rowPoints; the interface size is the system's alone on iOS).
    static func minimumHeight(_ density: ChatListDensity, traits: UITraitCollection) -> CGFloat {
        let row = density == .compact ? KQTypeScaleTokens.rowPhoneCompact : KQTypeScaleTokens.rowPhone
        let body = row.lines.first?.points ?? 16
        let system = UIFontMetrics(forTextStyle: .body).scaledValue(for: body, compatibleWith: traits) / body
        return KQTypeScale.rowPoints(height: row.height, lines: row.lines, factor: KQFont.interfaceSize, system: system)
    }

    /// The rows of the list in the profile's density: the compact one keeps 6 points over and under its lines,
    /// so they fit its 56 points at the usual text size.
    func show(density: ChatListDensity) {
        self.density = density
        minimumHeight?.constant = AirRowCell.minimumHeight(density, traits: traitCollection)
        let margin = density == .compact ? KQSpace.x6 : KQSpace.x10
        mainTop?.update(offset: margin)
        mainBottom?.update(offset: -margin)
    }

    /// The name and the time on one line, then the last message and the flags on the next; at the accessibility text
    /// sizes each part under the one before, where beside each other they left a few letters of the name and of the
    /// last message. The name wraps at its words there, the message keeps two lines (it is an excerpt either way).
    private func arrangeForTextSize() {
        let stacked = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        top.axis = stacked ? .vertical : .horizontal
        top.alignment = stacked ? .leading : .center
        top.spacing = stacked ? KQSpace.x2 : KQSpace.x6
        topSpacer.airShowInStack(!stacked)
        nameLabel.numberOfLines = stacked ? 0 : 1
        nameLabel.lineBreakMode = stacked ? .byWordWrapping : .byTruncatingTail
        bottom.axis = stacked ? .vertical : .horizontal
        bottom.alignment = stacked ? .leading : .center
        bottom.spacing = stacked ? KQSpace.x2 : KQSpace.x8
        spacer.airShowInStack(!stacked)
        last.alignment = stacked ? .firstBaseline : .center
        previewLabel.numberOfLines = stacked ? 2 : 1
    }

    func configure(with entry: AirEntry, photo: UIImage?) {
        tile.configure(style: AirRowCell.tileStyle(for: entry), photo: photo)
        // A row that showed the person already fades the dot in and out; one given again to another does not.
        onlineDot.show(AirRowCell.showsOnlineDot(entry), animated: self.entry?.id == entry.id)

        nameLabel.text = entry.title

        // The kit's "fresh" row: the time in the action colour and the last message in ink while there is unread.
        let fresh = entry.unreadCount > 0
        timeLabel.text = entry.timeText
        timeLabel.textColor = fresh ? KQColor.accent : KQColor.ink2

        // KHANDAQ (task 59): what the row shows and hides, at once, whatever animation the list configures it in
        // (airShowInStack).
        UIView.performWithoutAnimation {
            timeLabel.airShowInStack(!entry.timeText.isEmpty)
            // KHANDAQ (task 59, docs/CHATLIST-LINE.md rule 14): the mark of our last message, before the words of a
            // message only.
            let mark = entry.shownDelivery
            switch mark {
                case .transit?:
                    // The kit's "on its way", as in the conversation and the flag of the row.
                    deliveryIcon.image = AirIcon.image("clock-3")
                    deliveryIcon.tintColor = KQColor.transit
                case .sent?:
                    deliveryIcon.image = AirIcon.image("check")
                    deliveryIcon.tintColor = KQColor.ink3
                case .delivered?:
                    deliveryIcon.image = AirIcon.image("check-double")
                    deliveryIcon.tintColor = AirRowCell.deliveredTint(for: entry.kind)
                case .seen?:
                    deliveryIcon.image = AirIcon.image("check-double")
                    deliveryIcon.tintColor = KQColor.markSeen
                case nil:
                    deliveryIcon.image = nil
            }
            deliveryIcon.airShowInStack(mark != nil)

            self.entry = entry
            showPreview(of: entry)

            transitFlag.configure(count: entry.transitCount)
            unreadBadge.setCount(entry.unreadCount, animated: false)
            let shown = Set(AirRowCell.flags(of: entry))
            reactionDisc.emoji = entry.reactionEmoji
            reactionDisc.airShowInStack(shown.contains(.reaction))
            atFlag.airShowInStack(shown.contains(.mention))
            pinIcon.airShowInStack(shown.contains(.pin))
            mutedIcon.airShowInStack(entry.isMuted)
            lockIcon.airShowInStack(entry.isClosedTopic)
        }

        accessibilityLabel = AirRowCell.accessibilityText(for: entry, reach: AirRowCell.reachText(entry.reach))
        accessibilityIdentifier = AirRowCell.identifier(for: entry.kind)
    }

    private func showPreview(of entry: AirEntry) {
        let font = KQFont.font(.label, weight: 400)
        previewLabel.attributedText = AirRowCell.previewText(for: entry, font: font, color: AirRowCell.previewColor(for: entry),
                                                             traits: traitCollection)
        previewLabel.airShowInStack(!entry.preview.isEmpty)
    }

    /// KHANDAQ (PRS-01, docs/DESIGN-online-badge.md O1): the dot on the tile of a person online, directly or through a
    /// relay, as far as our own node knows (AirReach.known: nothing while it is not online). Never a group, Saved
    /// Messages or a request still waiting. KHANDAQ (PRS-02, 12.6): nor somebody whose presence shows approximately.
    static func showsOnlineDot(_ entry: AirEntry) -> Bool {
        switch entry.kind {
            case .direct, .contact:
                return entry.reach.showsOnline
            case .group, .saved:
                return false
        }
    }

    /// The colour of the last message: a quiet hint (a request waiting, an empty Saved Messages) in the third ink, the
    /// message of a chat with unread messages in ink, any other in the second.
    static func previewColor(for entry: AirEntry) -> UIColor {
        if entry.previewStyle == .hint {
            return KQColor.ink3
        }
        return entry.unreadCount > 0 ? KQColor.ink : KQColor.ink2
    }

    /// The last message as the row draws it: in a group, the member who wrote it at 600 in ink, isolated in its own
    /// direction, then the dot between them (ForwardHeaders.dot, as a hit of the search) and the message (on Android
    /// AirRowPreview.line). KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 9): the glyph of a photo, a video, a voice
    /// message or an album before the message, in the second ink of `traits` whatever the colour of the words.
    static func previewText(for entry: AirEntry, font: UIFont, color: UIColor,
                            traits: UITraitCollection? = nil) -> NSAttributedString {
        let text = NSMutableAttributedString()
        if !entry.previewAuthor.isEmpty {
            let strong = KQFont.font(.label, weight: 600)
            text.append(NSAttributedString(string: NameDisplay.isolate(entry.previewAuthor),
                                           attributes: [.font: strong, .foregroundColor: KQColor.ink]))
            text.append(NSAttributedString(string: ForwardHeaders.dot, attributes: [.font: font, .foregroundColor: color]))
        }
        if let glyph = entry.previewGlyph {
            text.append(ChatListMedia.drawn(glyph, font: font, color: color, ink: ChatListMedia.ink(for: traits)))
        }
        text.append(NSAttributedString(string: entry.preview, attributes: [.font: font, .foregroundColor: color]))
        return text
    }

    /// KHANDAQ (task 19 B): the flags the row shows, in their order (ChatBadgeRows.flags).
    static func flags(of entry: AirEntry) -> [ChatBadgeRows.Flag] {
        let reactions = (entry.reactionEmoji ?? "").isEmpty ? 0 : entry.reactionCount
        return ChatBadgeRows.flags(transit: entry.transitCount, reactions: reactions, mentions: entry.mentionCount,
                                   unread: entry.unreadCount, pinned: entry.pinOrder != nil)
    }

    /// "air.row.direct", "air.row.group", "air.row.saved" or "air.row.contact": UI tests pick a row
    /// by what it is, not by its position or its words.
    static func identifier(for kind: AirEntry.Kind) -> String {
        switch kind {
            case .direct:
                return "air.row.direct"
            case .group:
                return "air.row.group"
            case .saved:
                return "air.row.saved"
            case .contact:
                return "air.row.contact"
        }
    }

    /// KHANDAQ (0.2.57): the two checks of our delivered last message. Muted in a 1:1 chat, as in its
    /// conversation, so the teal of seen stands out; a group and the Saved chat have no seen and keep the
    /// ink of 0.2.56 (SPEC: groups are unchanged).
    static func deliveredTint(for kind: AirEntry.Kind) -> UIColor {
        return kind == .direct ? KQColor.ink3 : KQColor.ink
    }

    static func tileStyle(for entry: AirEntry) -> AirTileView.Style {
        // KHANDAQ (GRP-16 stage 3, rule 43): a row of the list of topics, its glyph in its tone.
        if let glyph = entry.topicGlyph {
            return .group(initials: glyph, tone: entry.tone)
        }
        switch entry.kind {
            case .saved:
                return .saved
            case .group:
                return entry.isCommunity ? .community : .group(initials: AirInitials.from(entry.title), tone: entry.tone)
            case .direct, .contact:
                return entry.reach == .pending ? .pending : .person(initials: AirInitials.from(entry.title), tone: entry.tone)
        }
    }

    static func reachText(_ reach: AirReach) -> String {
        switch reach {
            case .direct:
                return String(localized: "air_reach_live")
            case .relay:
                return String(localized: "air_reach_relay")
            case .pending:
                return String(localized: "air_reach_pending")
            case .connecting:
                return String(localized: "air_reach_connecting")
            case .group(let online):
                return online > 0 ? String(localized: "air_reach_group_online", online) : String(localized: "air_reach_group_none")
            case .local:
                return ""
            case .ownNode:
                // KHANDAQ (UX-1, NET-01): nothing of presence is known while our own node is not online; the band over the
                // list says why.
                return ""
            case .approximate:
                // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6 and 12.7): the approximate words, which VoiceOver
                // says as they show.
                return reach.approximateWords?.text ?? ""
            case .away(let seconds):
                if seconds < 60 {
                    return String(localized: "air_reach_just_now")
                }
                if seconds < 3600 {
                    return String(localized: "air_reach_minutes", max(1, Int(seconds / 60)))
                }
                if seconds < 86400 {
                    return String(localized: "air_reach_hours", max(1, Int(seconds / 3600)))
                }
                if seconds < 86400 * 7 {
                    return String(localized: "air_reach_days", max(1, Int(seconds / 86400)))
                }
                return String(localized: "air_reach_long_ago")
        }
    }

    /// The row for VoiceOver: its name isolated before the words of it (UX-1, CNT-09).
    static func accessibilityText(for entry: AirEntry, reach: String, join: SpokenJoin = .current) -> String {
        var parts = [NameDisplay.spokenName(entry.title)].filter { !$0.isEmpty }
        if entry.pinOrder != nil {
            parts.append(String(localized: "air_pinned_a11y"))
        }
        // KHANDAQ (redesign v2, C02): right after the pinned word, as Android's row says it.
        if entry.isMuted {
            parts.append(String(localized: "air_row_muted"))
        }
        if !reach.isEmpty {
            parts.append(reach)
        }
        // KHANDAQ (task 59, docs/CHATLIST-LINE.md rule 14): the mark the row shows, none before a draft or typing.
        switch entry.shownDelivery {
            case .transit?:
                parts.append(String(localized: "air_delivery_transit"))
            case .sent?:
                parts.append(String(localized: "air_delivery_sent"))
            case .delivered?:
                parts.append(String(localized: "air_delivery_delivered"))
            case .seen?:
                parts.append(String(localized: "air_delivery_seen"))
            case nil:
                break
        }
        // KHANDAQ (redesign v2, C02): a group's member who wrote it, before the message, as the row draws them.
        if !entry.previewAuthor.isEmpty && !entry.preview.isEmpty {
            parts.append(NameDisplay.spokenName(entry.previewAuthor))
        }
        // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 12): the words of a caption after what their message is, as a
        // label and what it labels ("Photo: The sea"); the glyph says nothing.
        if !entry.preview.isEmpty {
            parts.append(entry.previewKind.map { $0 + join.afterLabel + entry.preview } ?? entry.preview)
        }
        if entry.transitCount > 0 {
            parts.append(String(localized: "air_transit_format", entry.transitCount))
        }
        if entry.unreadCount > 0 {
            // KHANDAQ (task 48, C; docs/PARITY.md APP-14): what the badge writes, "99+" past 99, in the language's digits.
            parts.append(String(localized: "air_unread_a11y", AirCountBadge.countText(entry.unreadCount)))
        }
        // KHANDAQ (task 19 B, docs/DESIGN-chatlist-badges.md §3): after the unread part, with their counts.
        if entry.reactionCount > 0 {
            parts.append(String(localized: "air_badge_reactions_a11y", entry.reactionCount))
        }
        if entry.mentionCount > 0 {
            parts.append(String(localized: "air_badge_mentions_a11y", entry.mentionCount))
        }
        if !entry.timeText.isEmpty {
            parts.append(entry.timeText)
        }
        // KHANDAQ (GRP-16 stage 3, rule 43): a closed topic says so after the rest, as its lock stands after them.
        if entry.isClosedTopic {
            parts.append(String(localized: "air_forum_topic_closed"))
        }
        return parts.joined(separator: join.parts)
    }
}

/// An incoming request, above the sections: who is asking (only the key is known until it is
/// accepted), what they wrote, and the two answers. A group invitation uses the same card: the group,
/// the contact who invites, "Join" and "Decline". KHANDAQ (redesign v2, C02; on Android d973a2321): the kit's request
/// card: the glyph of a person (of a group for an invitation) in the action colour before the tag and the time in
/// the second ink, the key or where it comes from under them, what they wrote 10 lower, then Decline and Accept side
/// by side and as wide, 12 lower: Decline the soft button, Accept the action's fill.
final class AirRequestCell: UITableViewCell {
    static let reuseIdentifier = "AirRequestCell"

    var onAccept: (() -> Void)?
    var onDecline: (() -> Void)?
    /// KHANDAQ (GRP-10, section 4, rule 9.1): an invitation's Join with a password.
    var onJoinWithPassword: (() -> Void)?

    private let card = UIView()
    /// The glyph of who asks: a person, or a group for an invitation; its place, 2 under the top.
    private let glyph = UIImageView(image: AirIcon.image("user"))
    private let glyphPlace = UIView()
    private let tagLabel = UILabel()
    private let timeLabel = UILabel()
    private let messageLabel = UILabel()
    private let keyLabel = UILabel()
    /// KHANDAQ (redesign v2, C08, the kit's .id-act of requests): Accept (Join for an invitation) with the check on the
    /// action's fill, Decline with the cross in the action colour on its soft plate.
    private let acceptButton = AirButton(style: .ink, title: String(localized: "contact_request_accept"), icon: "check")
    private let declineButton = AirButton(style: .normal, title: String(localized: "contact_request_decline"), icon: "x")
    private let passwordButton = AirQuietButton(title: String(localized: "air_invite_join_password"))
    /// The button at its own width under Join and Decline; hidden on any card but an invitation.
    private lazy var passwordLine = AirKit.leading(passwordButton)
    private let actions = UIStackView()
    private let tagLine = UIStackView()
    private let stack = UIStackView()
    /// The glyph, then the tag and the time over the key.
    private let head = UIStackView()

    override init(style: UITableViewCellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)

        backgroundColor = KQColor.surface
        contentView.backgroundColor = .clear
        selectionStyle = .none
        // The card is read and answered piece by piece: VoiceOver has to reach both buttons.
        isAccessibilityElement = false
        card.accessibilityIdentifier = "air.request"

        card.backgroundColor = KQColor.sunken
        card.layer.cornerRadius = KQRadius.card
        contentView.addSubview(card)

        tagLabel.text = String(localized: "air_request_tag")
        tagLabel.font = KQFont.font(.label, weight: 600)
        tagLabel.adjustsFontForContentSizeCategory = true
        tagLabel.textColor = KQColor.ink
        tagLabel.accessibilityTraits = UIAccessibilityTraitHeader
        // Where the line has no room for the whole tag beside the time (the accessibility text sizes, a
        // long translation), its words wrap whole instead of the tail being cut.
        tagLabel.numberOfLines = 0

        timeLabel.font = KQFont.tabular(KQFont.font(.caption))
        timeLabel.adjustsFontForContentSizeCategory = true
        timeLabel.textColor = KQColor.ink2
        timeLabel.setContentHuggingPriority(.required, for: .horizontal)
        timeLabel.setContentCompressionResistancePriority(.required, for: .horizontal)

        glyph.tintColor = KQColor.accent
        glyph.contentMode = .scaleAspectFit
        glyph.isAccessibilityElement = false

        messageLabel.font = KQFont.font(.body)
        messageLabel.adjustsFontForContentSizeCategory = true
        messageLabel.textColor = KQColor.ink
        messageLabel.numberOfLines = 0

        keyLabel.numberOfLines = 0
        keyLabel.adjustsFontForContentSizeCategory = true

        acceptButton.accessibilityIdentifier = "air.request.accept"
        declineButton.accessibilityIdentifier = "air.request.decline"
        // Side by side on the narrowest phone a long answer keeps its words before its glyph.
        acceptButton.yieldsIconToWords = true
        declineButton.yieldsIconToWords = true
        acceptButton.addTarget(self, action: #selector(acceptPressed), for: .touchUpInside)
        declineButton.addTarget(self, action: #selector(declinePressed), for: .touchUpInside)
        passwordButton.accessibilityIdentifier = "air.invite.joinWithPassword"
        passwordButton.addTarget(self, action: #selector(joinWithPasswordPressed), for: .touchUpInside)
        passwordLine.isHidden = true

        tagLine.addArrangedSubview(tagLabel)
        tagLine.addArrangedSubview(timeLabel)

        let words = AirKit.column([tagLine, keyLabel], spacing: KQSpace.x4)
        // The glyph 2 below the top, level with the tag's first line, as Android's card sets it.
        glyphPlace.addSubview(glyph)
        glyph.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x2)
            $0.leading.trailing.bottom.equalToSuperview()
            $0.size.equalTo(KQSize.icon)
        }
        glyphPlace.setContentHuggingPriority(.required, for: .horizontal)
        head.addArrangedSubview(glyphPlace)
        head.addArrangedSubview(words)
        head.axis = .horizontal
        head.alignment = .top
        head.spacing = KQSpace.x10

        [declineButton, acceptButton].forEach { actions.addArrangedSubview($0) }
        actions.spacing = KQSpace.x8
        actions.distribution = .fillEqually
        arrangeForTextSize()

        [head, messageLabel, actions, passwordLine].forEach { stack.addArrangedSubview($0) }
        stack.axis = .vertical
        stack.spacing = KQSpace.x8
        stack.setCustomSpacing(KQSpace.x10, after: head)
        stack.setCustomSpacing(KQSpace.x12, after: messageLabel)
        card.addSubview(stack)

        card.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x8)
            $0.bottom.equalToSuperview().offset(-KQSpace.x4)
            $0.leading.equalToSuperview().offset(KQSpace.x16)
            $0.trailing.equalToSuperview().offset(-KQSpace.x16)
        }
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(KQSpace.x16)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        onAccept = nil
        onDecline = nil
        onJoinWithPassword = nil
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            arrangeForTextSize()
        }
    }

    /// The two answers side by side, one above the other at the accessibility text sizes: beside each
    /// other a one-word answer (Decline in Russian) had no room left and broke inside the word. The time
    /// goes under the tag there for the same reason ("Group invitation" broke beside it at AX5).
    private func arrangeForTextSize() {
        let stacked = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        actions.axis = stacked ? .vertical : .horizontal
        actions.alignment = .fill
        // The glyph says nothing the tag does not; at these sizes its room keeps the tag's words whole.
        glyphPlace.isHidden = stacked
        tagLine.axis = stacked ? .vertical : .horizontal
        tagLine.alignment = stacked ? .leading : .firstBaseline
        tagLine.spacing = stacked ? KQSpace.x2 : KQSpace.x8
    }

    func configure(with request: AirRequest) {
        timeLabel.text = request.timeText
        passwordLine.isHidden = true
        glyph.image = AirIcon.image("user")
        if case let .group(name, inviter, inviterOnline) = request.kind {
            configureInvite(group: name, inviter: inviter, inviterOnline: inviterOnline)
            return
        }
        if case let .member(name, group) = request.kind {
            configureMember(name: name, group: group)
            return
        }
        card.accessibilityIdentifier = "air.request"
        accessibilityIdentifier = card.accessibilityIdentifier
        tagLabel.text = String(localized: "air_request_tag")
        acceptButton.setTitle(String(localized: "contact_request_accept"))
        acceptButton.accessibilityIdentifier = "air.request.accept"
        declineButton.accessibilityIdentifier = "air.request.decline"
        messageLabel.font = KQFont.font(.body)
        messageLabel.text = request.message
        messageLabel.isHidden = request.message.isEmpty
        // With nothing written, the answers stand 12 under the key.
        stack.setCustomSpacing(request.message.isEmpty ? KQSpace.x12 : KQSpace.x10, after: head)

        let key = AirRequestCell.groupedKey(request.publicKey)
        let text = String(localized: "air_request_key_format", key)
        let styled = NSMutableAttributedString(string: text, attributes: [
            NSAttributedStringKey.font: KQFont.font(.caption),
            NSAttributedStringKey.foregroundColor: KQColor.ink2,
        ])
        let range = (text as NSString).range(of: key)
        if range.location != NSNotFound {
            styled.addAttributes([
                NSAttributedStringKey.font: KQFont.font(.mono),
                NSAttributedStringKey.foregroundColor: KQColor.ink2,
            ], range: range)
        }
        keyLabel.attributedText = styled
        keyLabel.accessibilityLabel = String(localized: "air_request_key_format", key.replacingOccurrences(of: " ", with: ""))
    }

    private func configureInvite(group: String, inviter: String, inviterOnline: Bool) {
        glyph.image = AirIcon.image("users")
        stack.setCustomSpacing(KQSpace.x10, after: head)
        card.accessibilityIdentifier = "air.invite"
        accessibilityIdentifier = card.accessibilityIdentifier
        tagLabel.text = String(localized: "air_invite_tag")
        acceptButton.setTitle(String(localized: "air_invite_join"))
        acceptButton.accessibilityIdentifier = "air.invite.join"
        declineButton.accessibilityIdentifier = "air.invite.decline"
        passwordLine.isHidden = false
        messageLabel.font = KQFont.font(.body, weight: 600)
        messageLabel.text = group
        messageLabel.isHidden = false

        var text = String(localized: "air_invite_from_format", NameDisplay.isolate(inviter))
        if !inviterOnline {
            text += " " + String(localized: "air_invite_wait_format", NameDisplay.isolate(inviter))
        }
        let styled = NSMutableAttributedString(string: text, attributes: [
            NSAttributedStringKey.font: KQFont.font(.caption),
            NSAttributedStringKey.foregroundColor: KQColor.ink2,
        ])
        let range = (text as NSString).range(of: inviter)
        if range.location != NSNotFound {
            styled.addAttribute(NSAttributedStringKey.foregroundColor, value: KQColor.ink2, range: range)
        }
        keyLabel.attributedText = styled
        keyLabel.accessibilityLabel = text
    }

    /// KHANDAQ (26.11.2026): a member of a group who asks to become a contact: their name in the group, and the
    /// group it came from instead of a key to compare.
    private func configureMember(name: String, group: String) {
        stack.setCustomSpacing(KQSpace.x10, after: head)
        card.accessibilityIdentifier = "air.request.member"
        accessibilityIdentifier = card.accessibilityIdentifier
        tagLabel.text = String(localized: "air_request_tag")
        acceptButton.setTitle(String(localized: "contact_request_accept"))
        acceptButton.accessibilityIdentifier = "air.request.accept"
        declineButton.accessibilityIdentifier = "air.request.decline"
        messageLabel.font = KQFont.font(.body, weight: 600)
        messageLabel.text = name
        messageLabel.isHidden = false

        let text = String(localized: "air_request_from_group_format", NameDisplay.isolate(group))
        let styled = NSMutableAttributedString(string: text, attributes: [
            NSAttributedStringKey.font: KQFont.font(.caption),
            NSAttributedStringKey.foregroundColor: KQColor.ink2,
        ])
        let range = (text as NSString).range(of: group)
        if range.location != NSNotFound {
            styled.addAttribute(NSAttributedStringKey.foregroundColor, value: KQColor.ink2, range: range)
        }
        keyLabel.attributedText = styled
        keyLabel.accessibilityLabel = text
    }

    /// The first twelve characters of the key in groups of four: enough to compare with what the
    /// person sent, never mistaken for a whole ID.
    static func groupedKey(_ publicKey: String) -> String {
        let head = Array(publicKey.uppercased().prefix(12))
        return stride(from: 0, to: head.count, by: 4)
            .map { String(head[$0 ..< min($0 + 4, head.count)]) }
            .joined(separator: " ")
    }

    @objc private func acceptPressed() {
        onAccept?()
    }

    @objc private func declinePressed() {
        onDecline?()
    }

    @objc private func joinWithPasswordPressed() {
        onJoinWithPassword?()
    }
}

/// A message that matched the command line: the conversation, the time, and the line with the match
/// set in ink. KHANDAQ (redesign v2, C02; on Android 6415e2188): the kit's hit (.cr-info mark): in a group its author
/// isolated before the words, a dot between them (ForwardHeaders.dot), the match strong in ink on the tint, the time
/// in the second ink.
final class AirMessageCell: UITableViewCell {
    static let reuseIdentifier = "AirMessageCell"

    private let tile = AirTileView(side: KQSize.tilePhone)
    private let titleLabel = UILabel()
    private let timeLabel = UILabel()
    private let snippetLabel = UILabel()

    override init(style: UITableViewCellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)

        backgroundColor = KQColor.surface
        contentView.backgroundColor = .clear
        let highlight = UIView()
        highlight.backgroundColor = KQColor.sunken
        selectedBackgroundView = highlight

        titleLabel.font = KQFont.font(.body, weight: 600)
        titleLabel.adjustsFontForContentSizeCategory = true
        titleLabel.textColor = KQColor.ink
        titleLabel.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)

        timeLabel.font = KQFont.tabular(KQFont.font(.caption))
        timeLabel.adjustsFontForContentSizeCategory = true
        timeLabel.textColor = KQColor.ink2
        timeLabel.setContentHuggingPriority(.required, for: .horizontal)
        timeLabel.setContentCompressionResistancePriority(.required, for: .horizontal)

        snippetLabel.adjustsFontForContentSizeCategory = true
        snippetLabel.lineBreakMode = .byTruncatingTail

        let top = UIStackView(arrangedSubviews: [titleLabel, timeLabel])
        top.axis = .horizontal
        top.alignment = .firstBaseline
        top.spacing = KQSpace.x8

        let main = UIStackView(arrangedSubviews: [top, snippetLabel])
        main.axis = .vertical
        main.spacing = KQSpace.x2

        contentView.addSubview(tile)
        contentView.addSubview(main)
        tile.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x16)
            $0.centerY.equalToSuperview()
            $0.size.equalTo(KQSize.tilePhone)
        }
        main.snp.makeConstraints {
            $0.leading.equalTo(tile.snp.trailing).offset(KQSpace.x12)
            $0.trailing.equalToSuperview().offset(-KQSpace.x16)
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x10)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x10)
            $0.centerY.equalToSuperview()
        }
        contentView.constrainMinimumRowHeight()

        isAccessibilityElement = true
        accessibilityIdentifier = "air.message"
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(with hit: AirMessageHit, query: String, tile style: AirTileView.Style, photo: UIImage?) {
        tile.configure(style: style, photo: photo)
        titleLabel.text = hit.title
        timeLabel.text = hit.timeText
        snippetLabel.attributedText = AirMessageCell.highlighted(hit.snippet, query: query, author: hit.author)
        accessibilityLabel = AirMessageCell.spokenText(for: hit)
    }

    /// KHANDAQ (inbox #181; design/DESIGN.md, "The list of what a search found"): a row of the list of what a search in
    /// a conversation found (ChatSearchList): the tile and the name of who wrote the message, the moment its bubble
    /// shows, and its line with each place of the query in the kit's mark. The row the steps stand at is on `selected`,
    /// where the places keep their strong ink on the same tint, and VoiceOver hears it is selected. VoiceOver hears a row
    /// as "name, words, day", the name isolated.
    func configure(found row: ChatSearchList.Row, line: ChatSearchLine, current: Bool) {
        tile.configure(style: row.tile, photo: row.photo)
        titleLabel.text = row.name
        timeLabel.text = row.time
        snippetLabel.attributedText = AirMessageCell.marked(line)
        backgroundColor = current ? KQColor.selected : KQColor.surface
        accessibilityLabel = [NameDisplay.spokenName(row.name), line.spoken, row.time]
            .filter { !$0.isEmpty }.joined(separator: SpokenJoin.current.parts)
        accessibilityTraits = current ? UIAccessibilityTraitSelected : UIAccessibilityTraitNone
    }

    /// The line of a row of the list of what a search found: in the second ink, each of its places strong in ink on the
    /// tint, as `highlighted` marks a match.
    static func marked(_ line: ChatSearchLine) -> NSAttributedString {
        let result = NSMutableAttributedString(string: line.text, attributes: [
            NSAttributedStringKey.font: KQFont.font(.label, weight: 400),
            NSAttributedStringKey.foregroundColor: KQColor.ink2,
        ])
        let length = result.length
        for place in line.places where place.location >= 0 && place.location + place.length <= length {
            result.addAttributes([
                NSAttributedStringKey.font: KQFont.font(.label, weight: 600),
                NSAttributedStringKey.foregroundColor: KQColor.ink,
                NSAttributedStringKey.backgroundColor: KQColor.selected,
            ], range: place)
        }
        return result
    }

    /// A hit for VoiceOver: the name of its chat isolated, then its author in a group, the words and the time (UX-1,
    /// CNT-09).
    static func spokenText(for hit: AirMessageHit, join: SpokenJoin = .current) -> String {
        return [NameDisplay.spokenName(hit.title), NameDisplay.spokenName(hit.author), hit.snippet, hit.timeText]
            .filter { !$0.isEmpty }.joined(separator: join.parts)
    }

    /// The line of a hit: the author isolated and the dot (ForwardHeaders.dot) in a group, then the words, the match
    /// strong in ink on the tint (the kit's mark); the author is never marked.
    static func highlighted(_ snippet: String, query: String, author: String = "") -> NSAttributedString {
        let prefix = author.isEmpty ? "" : NameDisplay.isolate(author) + ForwardHeaders.dot
        let result = NSMutableAttributedString(string: prefix + snippet, attributes: [
            NSAttributedStringKey.font: KQFont.font(.label, weight: 400),
            NSAttributedStringKey.foregroundColor: KQColor.ink2,
        ])
        let needle = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !needle.isEmpty else {
            return result
        }

        let text = result.string as NSString
        let start = (prefix as NSString).length
        var searchRange = NSRange(location: start, length: text.length - start)
        while searchRange.length > 0 {
            let found = text.range(of: needle, options: [.caseInsensitive, .diacriticInsensitive], range: searchRange)
            guard found.location != NSNotFound, found.length > 0 else {
                break
            }
            result.addAttributes([
                NSAttributedStringKey.font: KQFont.font(.label, weight: 600),
                NSAttributedStringKey.foregroundColor: KQColor.ink,
                NSAttributedStringKey.backgroundColor: KQColor.selected,
            ], range: found)
            let next = found.location + found.length
            searchRange = NSRange(location: next, length: text.length - next)
        }
        return result
    }
}

/// A section heading with its count: "Online now 3". The count rolls when it changes. KHANDAQ (redesign v2): the
/// heading in the kit's section label (section-label, 14 at 500); since C02 (on Android fcbc63c78, the kit's .sec-cap)
/// in the second ink, 16 under the row above it and 16 in from the side, 6 over its rows.
final class AirSectionHeaderView: UITableViewHeaderFooterView {
    static let reuseIdentifier = "AirSectionHeaderView"

    private let titleLabel = UILabel()
    private let countLabel = AirRollingLabel()
    private(set) var kind: AirSectionKind?

    override init(reuseIdentifier: String?) {
        super.init(reuseIdentifier: reuseIdentifier)

        let ground = UIView()
        ground.backgroundColor = KQColor.surface
        backgroundView = ground

        titleLabel.font = KQFont.font(.sectionLabel)
        titleLabel.adjustsFontForContentSizeCategory = true
        titleLabel.textColor = KQColor.ink2

        countLabel.font = KQFont.tabular(KQFont.font(.caption, weight: 500))
        countLabel.textColor = KQColor.ink2

        contentView.addSubview(titleLabel)
        contentView.addSubview(countLabel)
        titleLabel.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x16)
            $0.top.equalToSuperview().offset(KQSpace.x16)
            $0.bottom.equalToSuperview().offset(-KQSpace.x6)
            $0.trailing.lessThanOrEqualTo(countLabel.snp.leading).offset(-KQSpace.x8)
        }
        countLabel.snp.makeConstraints {
            $0.trailing.equalToSuperview().offset(-KQSpace.x16)
            $0.centerY.equalTo(titleLabel)
        }

        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitHeader
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(kind: AirSectionKind, title: String, count: Int, animated: Bool) {
        let previous = AppDigits.integer(countLabel.text) ?? 0
        let sameSection = self.kind == kind
        self.kind = kind
        titleLabel.text = title
        // In the digits of the app's language (UX-1, CNT-10).
        countLabel.setText(AppDigits.number(count), animated: animated && sameSection, upward: count > previous)
        accessibilityLabel = title + SpokenJoin.current.parts + AppDigits.number(count)
        accessibilityIdentifier = "air.section." + AirSectionHeaderView.name(of: kind)
    }

    static func name(of kind: AirSectionKind) -> String {
        switch kind {
            case .requests:
                return "requests"
            case .pinned:
                return "pinned"
            case .live:
                return "live"
            case .chats:
                return "chats"
            case .saved:
                return "saved"
            case .messages:
                return "messages"
        }
    }
}

private extension UIView {
    /// At least a row high, set on the anchor rather than through SnapKit: SnapKit would turn off the
    /// content view's autoresizing mask, and the row would then grow as wide as its longest name.
    @discardableResult
    func constrainMinimumRowHeight() -> NSLayoutConstraint {
        let minimumHeight = heightAnchor.constraint(greaterThanOrEqualToConstant: KQSize.rowPhone)
        minimumHeight.priority = .defaultHigh
        minimumHeight.isActive = true
        return minimumHeight
    }
}
