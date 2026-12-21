// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

protocol GroupSelectControllerDelegate: class {
    func groupSelectController(_ controller: GroupSelectController, didSelectGroup chat: OCTChat)
    func groupSelectControllerCancel(_ controller: GroupSelectController)
}

class GroupSelectController: UIViewController {
    weak var delegate: GroupSelectControllerDelegate?

    var userInfo: AnyObject?

    fileprivate let theme: Theme
    fileprivate var groups: [OCTChat] = []

    fileprivate var placeholderView: UITextView!
    fileprivate var tableView: UITableView!

    init(theme: Theme, submanagerObjects: OCTSubmanagerObjects, userInfo: AnyObject? = nil) {
        self.theme = theme
        self.userInfo = userInfo

        let chats = submanagerObjects.chats()
        var groupList = [OCTChat]()
        for index in 0..<chats.count {
            let chat = chats[index]
            if chat.isGroup {
                groupList.append(chat)
            }
        }
        self.groups = groupList.sorted { $0.lastActivityDateInterval > $1.lastActivityDateInterval }

        super.init(nibName: nil, bundle: nil)

        addNavigationButtons()
        edgesForExtendedLayout = UIRectEdge()
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func loadView() {
        loadViewWithBackgroundColor(KQColor.surface)

        createTableView()
        createPlaceholderView()
        installConstraints()
        updateViewsVisibility()
    }
}

extension GroupSelectController {
    @objc func cancelButtonPressed() {
        delegate?.groupSelectControllerCancel(self)
    }
}

extension GroupSelectController: UIAdaptivePresentationControllerDelegate {
    /// Swiped away: it leaves as Cancel does.
    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        delegate?.groupSelectControllerCancel(self)
    }
}

extension GroupSelectController: UITableViewDataSource {
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return groups.count
    }

    /// KHANDAQ (redesign v2, C03): the kit's row of a chat to pick, as the forward picker's (AirChatPickCell): the group's
    /// tile, or its photo, its name and its topic under it, as the old cell showed them.
    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: AirChatPickCell.reuseId, for: indexPath)
        guard let row = cell as? AirChatPickCell, indexPath.row < groups.count, !groups[indexPath.row].isInvalidated else {
            return cell
        }
        let chat = groups[indexPath.row]
        // KHANDAQ (names, docs/NAMES.md §8): display-safe text.
        // KHANDAQ (task 27): as drawn, without the emoji the rules hide.
        let title = KhandaqCommunity.displayName(for: chat) ?? NameDisplay.text(chat.groupName).map(EmojiShown.drawn)
            ?? String(localized: "group_chat_default_title")
        let topic = NameDisplay.text(chat.groupTopic).map(EmojiShown.drawn) ?? ""
        row.configure(title: title, line: topic,
                      tile: (ChatListContent.tileStyle(for: chat, title: title), AirGroupPhoto.image(of: chat)),
                      identifier: "group.select.row")
        row.placeRule(at: indexPath.row)
        return cell
    }
}

extension GroupSelectController: UITableViewDelegate {
    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: true)
        guard indexPath.row < groups.count, !groups[indexPath.row].isInvalidated else {
            return
        }
        delegate?.groupSelectController(self, didSelectGroup: groups[indexPath.row])
    }
}

private extension GroupSelectController {
    func addNavigationButtons() {
        navigationItem.leftBarButtonItem = UIBarButtonItem(
                title: String(localized: "alert_cancel"),
                style: .plain,
                target: self,
                action: #selector(GroupSelectController.cancelButtonPressed))
    }

    func updateViewsVisibility() {
        placeholderView.isHidden = !groups.isEmpty
    }

    func createTableView() {
        tableView = UITableView()
        // KHANDAQ (redesign v2, C03): the kit's plain list on paper, its rows as high as their words, the kit's rule
        // between them.
        tableView.rowHeight = UITableViewAutomaticDimension
        tableView.estimatedRowHeight = KQSize.rowDesk
        tableView.separatorStyle = .none
        tableView.dataSource = self
        tableView.delegate = self
        tableView.backgroundColor = KQColor.surface
        tableView.accessibilityIdentifier = "group.select.list"
        ThemeChrome.installZeroHeightTableFooter(in: tableView, theme: theme)
        view.addSubview(tableView)
        tableView.register(AirChatPickCell.self, forCellReuseIdentifier: AirChatPickCell.reuseId)
    }

    func createPlaceholderView() {
        placeholderView = UITextView()
        placeholderView.text = String(localized: "group_select_no_groups")
        placeholderView.isEditable = false
        placeholderView.isScrollEnabled = false
        placeholderView.textAlignment = .center
        placeholderView.backgroundColor = KQColor.surface
        placeholderView.font = KQFont.font(.body)
        placeholderView.adjustsFontForContentSizeCategory = true
        placeholderView.textColor = KQColor.ink2
        view.addSubview(placeholderView)
    }

    func installConstraints() {
        tableView.snp.makeConstraints {
            $0.edges.equalTo(view)
        }

        placeholderView.snp.makeConstraints {
            $0.center.equalTo(view)
            $0.size.equalTo(placeholderView.sizeThatFits(CGSize(width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude)))
        }
    }
}
