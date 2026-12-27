// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// KHANDAQ (26.11.2026, DESIGN-group-contacts-private-mentions.md): the members "@" offers above the field of a group,
/// as Telegram does: the tile, the name and the @handle of each, online first, then by name. A tap puts "@handle " in
/// place of what was typed; a space, or the caret leaving the word, closes it. KHANDAQ (PRS-01,
/// docs/DESIGN-online-badge.md): the order is the one the members came with: who comes online or goes changes their row
/// where it stands.
final class AirMentionPickerView: UIView {
    /// The member picked.
    var onPick: ((GroupMentionHelper.Candidate) -> Void)?

    private let scroll = UIScrollView()
    private let stack = UIStackView()
    private let rule = UIView()
    private var heightConstraint: Constraint?
    /// The members shown, in the order of the list.
    private var rows: [AirMentionRow] {
        return stack.arrangedSubviews.compactMap { $0 as? AirMentionRow }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.surface
        accessibilityIdentifier = "air.group.mentions"
        isHidden = true
        rule.backgroundColor = KQColor.line
        stack.axis = .vertical
        scroll.alwaysBounceVertical = false
        scroll.addSubview(stack)
        addSubview(scroll)
        addSubview(rule)

        rule.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.height.equalTo(KQStroke.hairline)
        }
        scroll.snp.makeConstraints {
            $0.top.equalTo(rule.snp.bottom)
            $0.leading.trailing.bottom.equalToSuperview()
        }
        stack.snp.makeConstraints {
            $0.edges.equalTo(scroll.contentLayoutGuide)
            $0.width.equalTo(scroll.frameLayoutGuide)
        }
        snp.makeConstraints {
            heightConstraint = $0.height.equalTo(0).constraint
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Shows `candidates`, or hides the list when there are none; `photos` by the members' keys. The members it shows
    /// already keep their places; other members come in the order given.
    func show(_ candidates: [GroupMentionHelper.Candidate], photos: [String: UIImage] = [:]) {
        guard !candidates.isEmpty else {
            hide()
            return
        }
        let rows = self.rows
        let now = Dictionary(candidates.map { ($0.member.identity, $0) }, uniquingKeysWith: { first, _ in first })
        if !isHidden, rows.count == candidates.count, Set(rows.map { $0.candidate.member.identity }) == Set(now.keys) {
            for row in rows {
                if let candidate = now[row.candidate.member.identity] {
                    row.update(candidate: candidate, photo: photos[candidate.member.publicKey])
                }
            }
        }
        else {
            rows.forEach { $0.removeFromSuperview() }
            for (index, candidate) in candidates.enumerated() {
                let row = AirMentionRow(candidate: candidate, photo: photos[candidate.member.publicKey])
                row.addTarget(self, action: #selector(rowPressed(_:)), for: .touchUpInside)
                // KHANDAQ (redesign v2, C04; Android b0be0b1a4): the kit's hairline between two member rows.
                AirRowHairline.rule(row).show(at: index)
                stack.addArrangedSubview(row)
            }
            scroll.contentOffset = .zero
        }
        isHidden = false
        updateHeight()
    }

    /// KHANDAQ (PRS-01): the members of the group as they are now: one shown who came online or went says it in their
    /// row. Nobody comes into the list or leaves it before the next letter.
    func follow(_ members: [AirGroupMember]) {
        guard !isHidden else {
            return
        }
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 6): a request or a link that changes what shows says it
        // in place too.
        let now = Dictionary(members.map { ($0.identity, $0) }, uniquingKeysWith: { first, _ in first })
        for row in rows {
            let shown = row.candidate.member
            let isOnline = now[shown.identity]?.isOnline ?? false
            let approximate = now[shown.identity]?.approximate ?? false
            if shown.isOnline != isOnline || shown.approximate != approximate {
                row.update(candidate: GroupMentionHelper.Candidate(
                               member: shown.with(isOnline: isOnline, lastSeen: shown.lastSeen).shown(approximately: approximate),
                               handle: row.candidate.handle),
                           photo: row.photo)
            }
        }
    }

    func hide() {
        isHidden = true
        rows.forEach { $0.removeFromSuperview() }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        updateHeight()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        setNeedsLayout()
    }

    /// As tall as its rows, at most four and a half of them (the half says there are more), and never more than
    /// half of the screen above the field.
    private func updateHeight() {
        let width = superview?.bounds.width ?? bounds.width
        guard !isHidden, width > 0 else {
            return
        }
        let content = stack.systemLayoutSizeFitting(CGSize(width: width, height: UILayoutFittingCompressedSize.height),
                                                    withHorizontalFittingPriority: .required,
                                                    verticalFittingPriority: .fittingSizeLevel).height
        let rowHeight = content / CGFloat(max(1, stack.arrangedSubviews.count))
        var limit = rowHeight * 4.5
        if let host = superview {
            limit = min(limit, host.bounds.height * 0.5)
        }
        let height = ceil(min(content, limit)) + KQStroke.hairline
        if abs((heightConstraint?.layoutConstraints.first?.constant ?? 0) - height) > 0.5 {
            heightConstraint?.update(offset: height)
        }
    }

    @objc private func rowPressed(_ row: AirMentionRow) {
        onPick?(row.candidate)
    }
}

/// A member in the list of "@": the tile with the dot of one online now, the name and the @handle. KHANDAQ (redesign
/// v2, C04; Android b0be0b1a4): the kit's member row (.km-person), as no mockup draws this list: the row's 10 by 14
/// (spacing.row), a tile of 44 (tile-row, it was 32), the name in personName (500), the handle in ink-2 (it was ink-3),
/// the selected ground while pressed and a hairline between two rows (AirRowHairline). KHANDAQ (PRS-01): the dot is the
/// chat list's, ringed in the list's colour; the row has no words of presence, so VoiceOver hears "online" after the
/// handle.
final class AirMentionRow: UIControl {
    /// The member as of the last update (update(candidate:photo:)), and their photo.
    private(set) var candidate: GroupMentionHelper.Candidate
    private(set) var photo: UIImage?
    private let tile = AirTileView(side: KQSize.tileRow, initialsFont: KQFont.font(.label, weight: 600),
                                   cornerRadius: KQSize.tileRow * KQRatio.avatarCorner)
    let onlineDot = AirOnlineDot(ring: KQColor.surface, dot: AirOnlineDot.side(onTile: KQSize.tileRow))
    private let nameLabel = AirKit.label(use: .personName, color: KQColor.ink, lines: 1)
    private let handleLabel = AirKit.label(.caption, color: KQColor.ink2, lines: 1)

    init(candidate: GroupMentionHelper.Candidate, photo: UIImage? = nil) {
        self.candidate = candidate
        self.photo = photo
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityIdentifier = "air.group.mention"
        accessibilityHint = String(localized: "air_group_mention_hint")
        nameLabel.lineBreakMode = .byTruncatingTail
        handleLabel.lineBreakMode = .byTruncatingTail

        let texts = AirKit.column([nameLabel, handleLabel], spacing: 0)
        let row = UIStackView(arrangedSubviews: [tile, texts])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpace.x12
        row.isUserInteractionEnabled = false
        addSubview(row)
        addSubview(onlineDot)

        row.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpacing.rowBlock)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
        }
        tile.snp.makeConstraints {
            $0.size.equalTo(KQSize.tileRow)
        }
        onlineDot.snp.makeConstraints {
            $0.size.equalTo(onlineDot.outerSide)
            $0.trailing.bottom.equalTo(tile).offset(KQStroke.focus)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        showMember(animated: false)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : .clear
        }
    }

    /// The same member as they are now; a row whose member did not change is not drawn again.
    func update(candidate: GroupMentionHelper.Candidate, photo: UIImage?) {
        guard candidate != self.candidate || photo !== self.photo else {
            return
        }
        self.candidate = candidate
        self.photo = photo
        showMember(animated: true)
    }

    private func showMember(animated: Bool) {
        let member = candidate.member
        let handle = "@" + candidate.handle
        tile.configure(style: .person(initials: AirInitials.from(member.name), tone: AirTone.index(for: member.toneKey)), photo: photo)
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): no dot, and no "online", of somebody whose presence shows
        // approximately.
        onlineDot.show(member.showsOnline, animated: animated)
        nameLabel.text = member.name
        handleLabel.text = handle
        accessibilityLabel = member.name
        accessibilityValue = member.showsOnline
            ? handle + SpokenJoin.current.parts + String(localized: "air_reach_live") : handle
    }
}

// MARK: - The field of a group

extension ChatGroupController {
    /// The list above the field, laid out over the foot of the transcript, above the reply being written.
    func installMentionPicker() {
        view.addSubview(mentionPicker)
        mentionPicker.snp.makeConstraints {
            $0.leading.trailing.equalTo(view)
            $0.bottom.equalTo(replyController.previewView.snp.top)
        }
        mentionPicker.onPick = { [weak self] candidate in
            self?.insertMention(candidate)
        }
        chatInputView.onSelectionChanged = { [weak self] in
            self?.updateMentionPicker()
        }
    }

    /// The handle of every member of the group now, by key.
    var groupMentionHandles: [String: String] {
        return GroupMentionHelper.handles(for: groupMembers)
    }

    /// The block of the members `text` mentions (DESIGN-group-contacts-private-mentions.md): every "@handle" of a
    /// member now, with the member's key; empty when it mentions nobody.
    func mentionBlock(for text: String) -> String {
        return GroupMentionHelper.block(for: GroupMentionHelper.mentions(in: text, handles: groupMentionHandles))
    }

    /// `text` with the block of the members it mentions in front of it.
    func textWithMentionBlock(_ text: String) -> String {
        return mentionBlock(for: text) + text
    }

    /// KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): the block of the members `text` mentions as Send puts it before the
    /// words, after the header of the reply being written: none when the head would hold 1372 bytes or more with it
    /// (AirGroupComposeLimit.headFits). KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 3): 1348 in a topic, the
    /// one the text goes into (ForumTopicPlace.sendsInto).
    func sentMentionBlock(for text: String) -> String {
        let block = mentionBlock(for: text)
        let header = MessageReplyHelper.encode(replyController.pendingMeta, bodyText: "")
        let topic = place.sendsInto(replyController.pendingMeta)
        return AirGroupComposeLimit.headFits(header + block, topic: topic) ? block : ""
    }

    /// Opens, filters or closes the list for the word at the caret.
    func updateMentionPicker() {
        // KHANDAQ (28.11.2026): an edit keeps the block of the members the message mentioned; it names nobody new.
        guard groupComposeRight == .write, messageEditor?.isEditing != true, chatInputView.isEditingText,
              chatInputView.selectedRange.length == 0,
              let typed = GroupMentionHelper.typedMention(in: chatInputView.text, caret: chatInputView.selectedRange.location) else {
            mentionPicker.hide()
            return
        }
        var offered = groupMembers.filter { !groupTestClientKeys.contains($0.publicKey.uppercased()) }
        // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 21): while the member list is hidden from us, the founder, the
        // moderators and the authors this device keeps in the group's log; a mention typed by hand stays one.
        if groupMemberListHidden {
            offered = AirGroupHiddenList.mentionable(offered, hidden: true, authors: groupLogAuthorKeys())
        }
        mentionPicker.show(GroupMentionHelper.candidates(from: offered, handles: groupMentionHandles, query: typed.query),
                           photos: groupMemberPhotos.byMember)
    }

    /// The authors of the group's log (AirGroupHiddenList.authors), read again at most every 5 s while "@" is typed.
    func groupLogAuthorKeys() -> Set<String> {
        let now = Date().timeIntervalSince1970
        if let read = groupLogAuthors, now >= read.readAt, now - read.readAt < 5 {
            return read.keys
        }
        guard let objects = submanagerObjects, let groups = submanagerGroups else {
            return []
        }
        let keys = AirGroupHiddenList.authors(in: chat, submanagerObjects: objects, submanagerGroups: groups)
        groupLogAuthors = (now, keys)
        return keys
    }

    /// "@handle " in place of the word being typed.
    func insertMention(_ candidate: GroupMentionHelper.Candidate) {
        guard let typed = GroupMentionHelper.typedMention(in: chatInputView.text, caret: chatInputView.selectedRange.location) else {
            mentionPicker.hide()
            return
        }
        chatInputView.replaceText(in: typed.range, with: "@" + candidate.handle + " ")
        mentionPicker.hide()
    }
}
