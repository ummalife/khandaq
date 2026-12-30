// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

protocol GroupSelectControllerDelegate: class {
    func groupSelectController(_ controller: GroupSelectController, didSelectGroup chat: OCTChat)
    func groupSelectControllerCancel(_ controller: GroupSelectController)
}

/// KHANDAQ (redesign v2, C07, 22.12.2026; on Android a share goes through the forward picker, with its search): the
/// groups a file opened in Khandaq may go to (Send to group), on the page the contacts of Send to contact stand on
/// (FriendSelectController): the kit's search field at the top, the groups under it on one card, a hairline between
/// two, each with its tile or its photo, its name and its topic under it; the one with the latest activity first. The
/// rows are those the list opened with: none moves while it is open. A tap hands the group on, once (again after its
/// place was not chosen, answerAgain); Cancel and a swipe down leave the list. Before, a plain table with no search.
/// Only the groups we are in: one we left is not listed, as it is not in Forward (docs/DESIGN-forward-multi.md
/// section 4), since nothing sent there would reach it.
final class GroupSelectController: UIViewController {
    /// A group of the list, with the words and the tile it opened with.
    struct Row {
        let chat: OCTChat
        let title: String
        let topic: String
        let tile: AirTileView.Style
    }

    weak var delegate: GroupSelectControllerDelegate?

    var userInfo: AnyObject?

    let search = AirSearchField(placeholder: String(localized: "air_forward_search"))
    let table = UITableView(frame: .zero, style: .plain)
    /// Why there is no group to choose.
    let note = AirKit.note("")
    /// The rows, in their order: the groups the search finds.
    private(set) var shown: [Row] = []

    /// Every group of the profile we are in as the list opened, the one with the latest activity first.
    private let groups: [Row]
    /// Which groups we left.
    private let submanagerGroups: OCTSubmanagerGroups
    /// A group was handed on or the list was left: it answers once.
    private var answered = false

    /// `theme` is not read: the list takes the kit's colours, as the contacts' does. `submanagerGroups` says which
    /// groups we left.
    init(theme: Theme, submanagerObjects: OCTSubmanagerObjects, submanagerGroups: OCTSubmanagerGroups,
         userInfo: AnyObject? = nil) {
        self.userInfo = userInfo
        self.submanagerGroups = submanagerGroups
        let chats = submanagerObjects.chats()
        var found = [OCTChat]()
        for index in 0..<chats.count {
            let chat = chats[index]
            if chat.isGroup && !submanagerGroups.isGroupLeft(for: chat) {
                found.append(chat)
            }
        }
        groups = found.sorted { $0.lastActivityDateInterval > $1.lastActivityDateInterval }.map(GroupSelectController.row)
        super.init(nibName: nil, bundle: nil)
        let cancel = UIBarButtonItem(title: String(localized: "alert_cancel"), style: .plain, target: self,
                                     action: #selector(cancelButtonPressed))
        cancel.accessibilityIdentifier = "air.pick.cancel"
        cancel.tintColor = KQColor.bar(.barInk, or: KQColor.ink)
        navigationItem.leftBarButtonItem = cancel
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "group.select.screen"

        search.accessibilityIdentifier = "group.select.search"
        search.onChange = { [weak self] _ in
            self?.showRows()
        }
        table.accessibilityIdentifier = "group.select.list"
        table.dataSource = self
        table.delegate = self
        note.accessibilityIdentifier = "group.select.nobody"
        AirPickSheet.lay(search: search, table: table, note: note, in: view)

        let center = NotificationCenter.default
        center.addObserver(self, selector: #selector(keyboardChanged(_:)), name: .UIKeyboardWillChangeFrame, object: nil)
        center.addObserver(self, selector: #selector(keyboardChanged(_:)), name: .UIKeyboardWillHide, object: nil)
        showRows()
    }

    @objc func cancelButtonPressed() {
        leave()
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): the group handed on asked for its place, and its sheet
    /// was left with none chosen: the list answers again, a tap and Cancel alike.
    func answerAgain() {
        answered = false
    }

    private func leave() {
        guard !answered else {
            return
        }
        answered = true
        view.endEditing(true)
        delegate?.groupSelectControllerCancel(self)
    }

    /// The list ends above the keyboard.
    @objc private func keyboardChanged(_ change: Notification) {
        AirPickSheet.fit(table, in: view, to: change)
    }

    /// The groups the search finds, in the order the list opened with.
    private func showRows() {
        shown = groups.filter { ForwardTargets.titleMatches($0.title, query: search.text) }
        search.isHidden = groups.isEmpty
        note.text = String(localized: groups.isEmpty ? "group_select_no_groups" : "air_forward_none")
        note.isHidden = !shown.isEmpty
        table.reloadData()
    }

    /// KHANDAQ (names, docs/NAMES.md §8): display-safe text; (task 27) as drawn, without the emoji the rules hide.
    private static func row(_ chat: OCTChat) -> Row {
        let title = KhandaqCommunity.displayName(for: chat) ?? NameDisplay.text(chat.groupName).map(EmojiShown.drawn)
            ?? String(localized: "group_chat_default_title")
        let topic = NameDisplay.text(chat.groupTopic).map(EmojiShown.drawn) ?? ""
        return Row(chat: chat, title: title, topic: topic, tile: ChatListContent.tileStyle(for: chat, title: title))
    }
}

extension GroupSelectController: UIAdaptivePresentationControllerDelegate {
    /// Swiped away: it leaves as Cancel does.
    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        leave()
    }
}

extension GroupSelectController: UITableViewDataSource, UITableViewDelegate {
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return shown.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: AirPersonPickCell.reuseId, for: indexPath)
        if let row = cell as? AirPersonPickCell, indexPath.row < shown.count {
            let group = shown[indexPath.row]
            // A group that went while the list was open keeps its words, with no photo.
            row.show(group: group.title, topic: group.topic, tile: group.tile, photo: AirGroupPhoto.image(of: group.chat))
            row.place(at: indexPath.row, of: shown.count)
            row.accessibilityIdentifier = "group.select.row"
        }
        return cell
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: false)
        // Nothing to hand on when the group went since the rows were drawn, or we left it.
        guard !answered, indexPath.row < shown.count, !shown[indexPath.row].chat.isInvalidated,
              !submanagerGroups.isGroupLeft(for: shown[indexPath.row].chat) else {
            return
        }
        answered = true
        view.endEditing(true)
        delegate?.groupSelectController(self, didSelectGroup: shown[indexPath.row].chat)
    }
}
