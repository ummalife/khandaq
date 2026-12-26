// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 44): the ban list of a group, opened from the row Banned of its
 settings, for a founder or a moderator: each key banned here, the newest ban first, by the name this device saw last
 for it, else by the first 8 characters of the key, with the day of its ban, the key and Unban. Unban asks once, and the
 list says "No one is banned" once the last ban is lifted. It follows the moderation while it is open, which objcTox
 tells by its word that the members changed, and goes once we are no manager of the group, or the chat is deleted
 (rule 45). Android's AirGroupBansActivity.
 */
final class AirGroupBansController: AirScrollController {
    /// A key with no name seen goes by this many of its first characters.
    static let keyShown = 8

    private let chat: OCTChat
    private let submanagerGroups: OCTSubmanagerGroups
    private var peersObserver: NSObjectProtocol?

    init(chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) {
        self.chat = chat
        self.submanagerGroups = submanagerGroups
        super.init(nibName: nil, bundle: nil)
        hidesBottomBarWhenPushed = true
        title = String(localized: "air_group_moderation_banned_list")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        if let observer = peersObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    /// The name of a key as the list shows it: the one seen last, else its first 8 characters, in upper case.
    static func shownName(seen: String?, key: String) -> String {
        if let seen = seen, !seen.isEmpty {
            return seen
        }
        return String(key.uppercased().prefix(keyShown))
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.group.bans"
        if !chat.isInvalidated {
            observePeers()
        }
        read()
    }

    /// A change of the moderation of the group comes as objcTox's word that its members changed. The answer waits for
    /// the next turn of the main loop, as the settings' does: whoever posted may be inside a write.
    private func observePeers() {
        let chatId: String = chat.uniqueIdentifier
        let center = NotificationCenter.default
        let name = Notification.Name.octGroupPeersUpdated
        peersObserver = center.addObserver(forName: name, object: nil, queue: .main) { [weak self] note in
            let id = note.userInfo?[kOCTGroupPeersUpdatedChatUniqueIdentifierKey] as? String
            if let id = id, id != chatId {
                return
            }
            DispatchQueue.main.async {
                self?.read()
            }
        }
    }

    /// The bans as they are now, with the names of their keys; once we are no manager of the group, the list goes.
    private func read() {
        guard isViewLoaded else {
            return
        }
        guard !chat.isInvalidated, OCTGroupPhoto.isManager(role: submanagerGroups.selfRole(in: chat).rawValue) else {
            leave()
            return
        }
        column.arrangedSubviews.forEach { $0.removeFromSuperview() }
        let bans = submanagerGroups.groupModerationBans(in: chat)
        guard !bans.isEmpty else {
            let none = AirKit.body(String(localized: "air_group_moderation_no_one_banned"))
            none.accessibilityIdentifier = "air.group.bans.none"
            addSection(nil, views: [AirGroupCard.padded([none])])
            return
        }
        addSection(nil, rows: bans.map { row(of: $0) })
    }

    /// Out of the stack it is in, wherever it stands there.
    private func leave() {
        guard let navigation = navigationController else {
            return
        }
        navigation.setViewControllers(navigation.viewControllers.filter { $0 !== self }, animated: true)
    }

    /// A ban's row, as a member's row of the dossier: the tile, the name, the day of the ban, the key and Unban.
    private func row(of ban: OCTGroupModerationEntry) -> UIView {
        let key = ban.keyHex.uppercased()
        let seen = NameDisplay.memberCleanName(submanagerGroups.knownMemberName(forPublicKeyHex: key, in: chat))
        let name = Self.shownName(seen: seen, key: key)

        let tile = AirTileView(side: KQSize.tileRow)
        tile.configure(style: .person(initials: AirInitials.from(name), tone: AirTone.index(for: key)), photo: nil)
        tile.isAccessibilityElement = false
        let nameLabel = AirKit.label(use: .personName, lines: 2)
        nameLabel.text = name
        nameLabel.accessibilityIdentifier = "air.group.bans.name"
        var texts: [UIView] = [nameLabel]
        // The time is unsigned in the entry: one past what a day can say shows none.
        if ban.at > 0, ban.at < UInt64(Int64.max / 1000) {
            let day = AirKit.note(AirDayMark.text(for: Date(timeIntervalSince1970: TimeInterval(ban.at)),
                                                  locale: AppLanguage.locale))
            day.accessibilityIdentifier = "air.group.bans.day"
            texts.append(day)
        }
        let keyLabel = AirKit.label(.mono, color: KQColor.ink, lines: 0)
        keyLabel.text = AirKeyFormat.lines(key)
        keyLabel.accessibilityLabel = String(localized: "air_group_member_key_title")
        keyLabel.accessibilityValue = AirKeyFormat.groups(key).joined(separator: " ")
        keyLabel.accessibilityIdentifier = "air.group.bans.key"
        texts.append(keyLabel)
        let unban = AirButton(style: .normal, title: String(localized: "air_group_moderation_unban"))
        unban.accessibilityIdentifier = "air.group.bans.unban"
        unban.addAction(UIAction { [weak self, weak unban] _ in
            self?.askUnban(key: key, name: name, from: unban)
        }, for: .touchUpInside)
        texts.append(AirKit.leading(unban))

        let plate = AirKit.column(texts, spacing: KQSpace.x8)
        let line = UIStackView(arrangedSubviews: [tile, plate])
        line.axis = .horizontal
        line.alignment = .top
        line.spacing = KQSpace.x12
        tile.snp.makeConstraints {
            $0.size.equalTo(KQSize.tileRow)
        }
        let row = UIView()
        row.addSubview(line)
        line.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x10)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
        }
        return row
    }

    /// Unban asks once from below, with no message; made, a toast says it, or why not, and the list is read again
    /// either way.
    private func askUnban(key: String, name: String, from source: UIView?) {
        guard !chat.isInvalidated else {
            return
        }
        let sheet = AirConfirm.sheet(title: String(localized: "air_group_moderation_unban_question",
                                                   NameDisplay.isolate(name)),
                                     message: nil, verb: String(localized: "air_group_moderation_unban"),
                                     style: .default, source: source) { [weak self] in
            self?.unban(key: key, name: name)
        }
        present(sheet, animated: true, completion: nil)
    }

    private func unban(key: String, name: String) {
        let action = OCTGroupModerationAction()
        action.unban(author: key)
        let result: OCTGroupModerationActionResult = chat.isInvalidated ? .notAllowed
            : submanagerGroups.groupModerate(action, in: chat)
        AirToast.show(GroupModerationSheet.banWords(result, ban: false, name: name),
                      in: navigationController?.view ?? view)
        read()
    }
}
