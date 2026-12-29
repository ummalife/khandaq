// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// KHANDAQ (inbox #122, docs/DESIGN-forward-multi.md section 4): the picker of a forward, and of a share from another
/// app. A sheet of the full height: a search, the chats in the order of ForwardTargets with a round check each, and,
/// once one is marked, the bar that names them, holds a comment and sends. A tap marks a chat; nothing goes until Send.
final class ForwardPicker: UIViewController {
    /// What the picker holds while it is open: the chats, taken once, the marks in the order given, and the search.
    struct Choice {
        private(set) var chats: [ForwardTargets.Chat]
        let privateOf: String?
        /// KHANDAQ (task 14, part 2): one chat at most: a tap on another row moves the mark there.
        let oneChat: Bool
        /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): whether a tap on the row of a chat asks for its
        /// place before it marks it: a group with topics, in the picker of a forward or a share; nil asks none.
        let asksPlace: ((ForwardTargets.Chat) -> Bool)?
        private(set) var chosen: [String] = []
        var query = ""
        /// The place chosen for each chat marked with one, with its title, by the id of the chat.
        private var places: [String: (place: ForumTopicPlace, title: String)] = [:]

        init(chats: [ForwardTargets.Chat], privateOf: String?, oneChat: Bool = false,
             asksPlace: ((ForwardTargets.Chat) -> Bool)? = nil) {
            self.chats = chats
            self.privateOf = privateOf
            self.oneChat = oneChat
            self.asksPlace = asksPlace
        }

        /// The rows shown now, for the search.
        var rows: [ForwardTargets.Chat] {
            return ForwardTargets.rows(chats, privateOf: privateOf, query: query)
        }

        /// The chats marked, in the order they were marked, each with the place chosen for it.
        var marked: [ForwardTargets.Chat] {
            let byId = Dictionary(chats.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
            return chosen.compactMap { id -> ForwardTargets.Chat? in
                guard var chat = byId[id] else {
                    return nil
                }
                if let kept = places[id] {
                    chat.place = kept.place
                    chat.placeTitle = kept.title
                }
                return chat
            }
        }

        func isChosen(_ chat: ForwardTargets.Chat) -> Bool {
            return chosen.contains(chat.id)
        }

        mutating func tap(_ chat: ForwardTargets.Chat) -> ForwardTargets.Tap {
            if oneChat, !chosen.isEmpty, !chosen.contains(chat.id), !chat.dimmed {
                chosen = [chat.id]
                return .marked
            }
            // KHANDAQ (GRP-16, section 8): a group with topics that may take a mark asks for its place first; one
            // marked gives up its mark and its place, as any chat does.
            if !chosen.contains(chat.id), !chat.dimmed, chosen.count < ForwardTargets.maxChats,
               asksPlace?(chat) ?? false {
                return .place
            }
            let said = ForwardTargets.tap(&chosen, chat)
            if said == .unmarked {
                places[chat.id] = nil
            }
            return said
        }

        /// KHANDAQ (GRP-16, section 8): `place`, titled `title`, chosen for `chat` in the sheet its tap opened: the
        /// chat marked with it, as a tap marks a chat that asks for none, and refused as such a tap is; a chat marked
        /// already keeps its turn and takes the new place.
        mutating func mark(_ chat: ForwardTargets.Chat, in place: ForumTopicPlace,
                           titled title: String) -> ForwardTargets.Tap {
            let said = chosen.contains(chat.id) ? ForwardTargets.Tap.marked : ForwardTargets.tap(&chosen, chat)
            if said == .marked {
                places[chat.id] = (place: place, title: title)
            }
            return said
        }

        /// The title of the place chosen for the chat `id`, marked; nil for one marked without a place, or not marked.
        func placeTitle(of id: String) -> String? {
            return chosen.contains(id) ? places[id]?.title : nil
        }

        /// The chats as they are now: one that went takes its mark with it (section 8), and its place.
        mutating func fill(_ chats: [ForwardTargets.Chat]) {
            self.chats = chats
            chosen = ForwardTargets.marked(chosen, chats: chats, privateOf: privateOf)
            places = places.filter { chosen.contains($0.key) }
        }
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): a place of a group with topics as the sheet of its
    /// places offers it: General or a topic, with the title and the tile of its row in the list of the group's topics,
    /// and why it takes nothing now (a topic closed to us); "" when it takes what is sent.
    struct Place: Equatable {
        let place: ForumTopicPlace
        let title: String
        let tile: AirTileView.Style
        let refusal: String

        var dimmed: Bool {
            return !refusal.isEmpty
        }

        /// The places the group of `chat` offers: the rows of the list of its topics (ForumTopicListController.rows),
        /// in its order, General first; a topic closed to us (ForumTopicScreens.closedToUs) says "The topic is
        /// closed". General never is closed. None for a group that is not here.
        static func places(of chat: OCTChat, groups: OCTSubmanagerGroups, objects: OCTSubmanagerObjects) -> [Place] {
            guard !chat.isInvalidated else {
                return []
            }
            let rows = ForumTopicListController.rows(of: chat, groups: groups, objects: objects,
                                                     timeFormatter: DateFormatter(type: .time),
                                                     dateFormatter: DateFormatter(type: .relativeDate))
            let closed = String(localized: "air_forum_topic_closed")
            var places: [Place] = []
            for (entry, place) in zip(rows.entries, rows.places) where place == .general || place.topicId != nil {
                let refusal = ForumTopicScreens.closedToUs(place.topicId, in: chat, groups: groups) ? closed : ""
                places.append(Place(place: place, title: entry.title, tile: AirRowCell.tileStyle(for: entry),
                                    refusal: refusal))
            }
            return places
        }
    }

    /// The chats chosen, in the order they were marked, and the comment as written.
    typealias Chosen = (_ chats: [ForwardTargets.Chat], _ comment: String) -> Void

    private(set) var choice: Choice
    private let titleText: String
    private let summary: String?
    private let tiles: [String: (style: AirTileView.Style, photo: UIImage?)]
    /// KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 3): the key of the contact of a person's chat, by the id of
    /// the chat: their tile has the online dot. A group and Saved Messages are not in it.
    private let people: [String: String]
    private let presence: AirContactsOnline
    private let chosenHandler: Chosen
    private let leftHandler: (() -> Void)?
    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 10 rule 3): the verb of the button when the picker chooses chats for
    /// something other than a forward (Apply to chats); nil for Send. With one, nothing is written with the choice.
    private let actionTitle: String?
    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): the places a group with topics offers in the sheet its
    /// tap opens.
    private let placesOf: ((ForwardTargets.Chat) -> [Place])?
    private var answered = false

    private let tableView = UITableView(frame: .zero, style: .plain)
    private let searchBar = UISearchBar()
    private let emptyLabel = AirKit.label(.body, color: KQColor.ink2, lines: 0)
    private let bar = UIView()
    private let namesLabel = AirKit.label(.label, weight: 600, color: KQColor.ink, lines: 1)
    private let commentView = UITextView()
    private let commentPlaceholder = AirKit.label(.body, color: KQColor.ink3, lines: 1)
    private let counterLabel = AirKit.label(.caption, color: KQColor.ink3, lines: 1)
    private let sendButton = UIButton(type: .system)
    private var commentHeight: Constraint?

    /// `summary`: a line under the title (what a share holds); `left` runs when it closes without Send. `oneChat`: one
    /// chat at most is marked, and nothing is written with it (Send in a personal chat). `people`: whose presence the
    /// rows show and follow, read from `submanagerObjects` (MessageForwarder.people). KHANDAQ (GRP-16, section 8): a
    /// tap on a chat that `asksPlace` asks for its place in a sheet of those `placesOf` gives, and marks it with the
    /// one chosen.
    init(title: String,
         summary: String? = nil,
         chats: [ForwardTargets.Chat],
         tiles: [String: (style: AirTileView.Style, photo: UIImage?)],
         people: [String: String] = [:],
         submanagerObjects: OCTSubmanagerObjects? = nil,
         privateOf: String?,
         oneChat: Bool = false,
         actionTitle: String? = nil,
         asksPlace: ((ForwardTargets.Chat) -> Bool)? = nil,
         placesOf: ((ForwardTargets.Chat) -> [Place])? = nil,
         chosen: @escaping Chosen,
         left: (() -> Void)? = nil) {
        choice = Choice(chats: chats, privateOf: privateOf, oneChat: oneChat, asksPlace: asksPlace)
        self.placesOf = placesOf
        titleText = title
        self.actionTitle = actionTitle
        self.summary = summary
        self.tiles = tiles
        self.people = people
        presence = AirContactsOnline(submanagerObjects: submanagerObjects)
        chosenHandler = chosen
        leftHandler = left
        super.init(nibName: nil, bundle: nil)
        presence.onChange = { [weak self] changed in
            self?.showPresence(of: changed)
        }
        modalPresentationStyle = .pageSheet
        if let sheet = sheetPresentationController {
            sheet.detents = [.large()]
            sheet.prefersGrabberVisible = true
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.surface
        presentationController?.delegate = self
        view.accessibilityIdentifier = "forward.picker"

        let header = makeHeader()
        view.addSubview(header)
        header.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide).inset(KQSpace.x16)
        }

        searchBar.searchBarStyle = .minimal
        searchBar.placeholder = String(localized: "air_forward_search")
        searchBar.delegate = self
        searchBar.accessibilityIdentifier = "forward.search"
        view.addSubview(searchBar)
        searchBar.snp.makeConstraints {
            $0.top.equalTo(header.snp.bottom).offset(KQSpace.x8)
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide).inset(KQSpace.x8)
        }

        configureBar()
        view.addSubview(bar)
        bar.snp.makeConstraints {
            $0.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(view.keyboardLayoutGuide.snp.top)
        }

        tableView.dataSource = self
        tableView.delegate = self
        // KHANDAQ (redesign v2, C03 forward): the kit's rows, as high as their words, the kit's rule between them.
        tableView.rowHeight = UITableViewAutomaticDimension
        tableView.estimatedRowHeight = KQSize.rowDesk
        tableView.separatorStyle = .none
        tableView.backgroundColor = .clear
        tableView.keyboardDismissMode = .onDrag
        tableView.register(AirChatPickCell.self, forCellReuseIdentifier: AirChatPickCell.reuseId)
        tableView.accessibilityIdentifier = "forward.list"
        view.addSubview(tableView)
        tableView.snp.makeConstraints {
            $0.top.equalTo(searchBar.snp.bottom)
            $0.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(bar.snp.top)
        }

        emptyLabel.text = String(localized: "air_forward_none")
        emptyLabel.textAlignment = .center
        view.addSubview(emptyLabel)
        emptyLabel.snp.makeConstraints {
            $0.top.equalTo(searchBar.snp.bottom).offset(KQSpace.x32)
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide).inset(KQSpace.x24)
        }
        refresh()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        presence.start()
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        presence.stop()
    }

    private func makeHeader() -> UIView {
        let titleLabel = AirKit.label(.heading, weight: 600, color: KQColor.ink, lines: 1)
        titleLabel.text = titleText
        titleLabel.accessibilityTraits = UIAccessibilityTraitHeader
        let cancel = UIButton(type: .system)
        cancel.setTitle(String(localized: "alert_cancel"), for: .normal)
        cancel.titleLabel?.font = KQFont.font(.body)
        cancel.tintColor = KQColor.ink
        cancel.accessibilityIdentifier = "forward.cancel"
        cancel.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        cancel.setContentCompressionResistancePriority(.required, for: .horizontal)

        let top = UIStackView(arrangedSubviews: [titleLabel, cancel])
        top.axis = .horizontal
        top.alignment = .center
        top.spacing = KQSpace.x12
        let column = UIStackView(arrangedSubviews: [top])
        column.axis = .vertical
        column.spacing = KQSpace.x4
        if let summary = summary, !summary.isEmpty {
            let line = AirKit.label(.caption, color: KQColor.ink2, lines: 2)
            line.text = summary
            column.addArrangedSubview(line)
        }
        return column
    }

    private func configureBar() {
        bar.backgroundColor = KQColor.raised
        bar.isHidden = true
        bar.accessibilityIdentifier = "forward.bar"
        let rule = UIView()
        rule.backgroundColor = KQColor.line
        bar.addSubview(rule)
        rule.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.height.equalTo(KQStroke.hairline)
        }

        namesLabel.lineBreakMode = .byTruncatingTail
        namesLabel.accessibilityIdentifier = "forward.names"

        commentView.font = KQFont.font(.body)
        commentView.textColor = KQColor.ink
        commentView.backgroundColor = KQColor.sunken
        commentView.layer.cornerRadius = KQRadius.field
        commentView.isScrollEnabled = false
        commentView.textContainerInset = UIEdgeInsets(top: KQSpace.x8, left: KQSpace.x6, bottom: KQSpace.x8, right: KQSpace.x6)
        commentView.delegate = self
        commentView.accessibilityLabel = String(localized: "air_forward_comment_hint")
        commentView.accessibilityIdentifier = "forward.comment"
        commentPlaceholder.text = String(localized: "air_forward_comment_hint")
        commentPlaceholder.isAccessibilityElement = false
        commentView.addSubview(commentPlaceholder)
        commentPlaceholder.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x12)
            $0.top.equalToSuperview().offset(KQSpace.x8)
        }

        counterLabel.isHidden = true
        // KHANDAQ (task 14, part 2): one chat takes no comment, nor does a choice for something else (task 31).
        commentView.isHidden = choice.oneChat || actionTitle != nil
        sendButton.backgroundColor = KQColor.ink
        sendButton.setTitleColor(KQColor.onInk, for: .normal)
        sendButton.titleLabel?.font = KQFont.font(.label, weight: 600)
        sendButton.layer.cornerRadius = KQRadius.control
        sendButton.contentEdgeInsets = UIEdgeInsets(top: 0, left: KQSpace.x16, bottom: 0, right: KQSpace.x16)
        sendButton.accessibilityIdentifier = "forward.send"
        sendButton.addTarget(self, action: #selector(sendTapped), for: .touchUpInside)
        sendButton.setContentCompressionResistancePriority(.required, for: .horizontal)

        let field = UIStackView(arrangedSubviews: [commentView, sendButton])
        field.axis = .horizontal
        field.alignment = .bottom
        field.spacing = KQSpace.x8
        let column = UIStackView(arrangedSubviews: [namesLabel, field, counterLabel])
        column.axis = .vertical
        column.spacing = KQSpace.x8
        bar.addSubview(column)
        column.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x12)
            $0.leading.trailing.equalTo(bar.safeAreaLayoutGuide).inset(KQSpace.x16)
            $0.bottom.equalTo(bar.safeAreaLayoutGuide).offset(-KQSpace.x12)
        }
        sendButton.snp.makeConstraints {
            $0.height.equalTo(KQSize.targetIos)
        }
        commentView.snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
            commentHeight = $0.height.equalTo(KQSize.targetIos).priority(.high).constraint
        }
    }

    // MARK: - What it shows

    private func refresh() {
        tableView.reloadData()
        emptyLabel.isHidden = !choice.rows.isEmpty
        let marked = choice.marked
        bar.isHidden = marked.isEmpty
        namesLabel.text = Self.names(of: marked)
        sendButton.setTitle(actionTitle ?? Self.sendTitle(count: marked.count), for: .normal)
        sendButton.accessibilityLabel = actionTitle ?? Self.sendSpoken(count: marked.count)
    }

    /// Whether the row of `chat` has the online dot now.
    private func isOnline(_ chat: ForwardTargets.Chat) -> Bool {
        return people[chat.id].map(presence.isOnline) ?? false
    }

    /// KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 4): the contacts of the keys `changed` came online or went:
    /// their rows on the screen say it where they stand. No other row is drawn again, and none moves while the person
    /// chooses.
    private func showPresence(of changed: Set<String>) {
        let rows = choice.rows
        for cell in tableView.visibleCells {
            guard let row = cell as? AirChatPickCell, let index = tableView.indexPath(for: cell)?.row, index < rows.count,
                  let key = people[rows[index].id], changed.contains(key.uppercased()) else {
                continue
            }
            row.show(online: presence.isOnline(key), animated: true)
        }
    }

    /// The titles of the chosen, isolated, joined by the list separator of the app's language (NAMES.md 6.2).
    static func names(of chats: [ForwardTargets.Chat]) -> String {
        let formatter = ListFormatter()
        formatter.locale = Locale(identifier: AppLanguage.current)
        let titles = chats.map { NameDisplay.isolate($0.title) }
        return formatter.string(from: titles) ?? titles.joined(separator: ", ")
    }

    static func sendTitle(count: Int) -> String {
        return String(localized: "air_forward_send_format", count)
    }

    static func sendSpoken(count: Int) -> String {
        return String(localized: "air_forward_send_spoken", count)
    }

    private func updateComment() {
        commentPlaceholder.isHidden = !commentView.text.isEmpty
        // KHANDAQ (task 50, docs/LONG-TEXTS.md section 3): the characters of the words that go, the 4096 of a message.
        let counter = AirTextLimit.counterText(of: commentView.text.trimmingCharacters(in: .whitespacesAndNewlines))
        counterLabel.text = counter
        counterLabel.isHidden = counter == nil
        // One line, growing to five.
        let lineHeight = commentView.font?.lineHeight ?? 20
        let most = lineHeight * 5 + commentView.textContainerInset.top + commentView.textContainerInset.bottom
        let fits = commentView.sizeThatFits(CGSize(width: commentView.bounds.width, height: .greatestFiniteMagnitude)).height
        commentView.isScrollEnabled = fits > most
        commentHeight?.update(offset: max(KQSize.targetIos, min(fits, most)))
    }

    // MARK: - What the person does

    /// A tap on the row of `chat`, as the list takes it; what it said, for a test.
    @discardableResult
    func tap(_ chat: ForwardTargets.Chat) -> ForwardTargets.Tap {
        let said = choice.tap(chat)
        switch said {
            case .full:
                AirToast.show(String(localized: "air_forward_full"), in: view, above: bar.isHidden ? nil : bar)
            case .dimmed:
                AirToast.show(chat.refusal, in: view, above: bar.isHidden ? nil : bar)
            case .place:
                askPlace(of: chat)
            case .marked, .unmarked:
                break
        }
        refresh()
        return said
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): the places `chat`, a group with topics, offers.
    func places(of chat: ForwardTargets.Chat) -> [Place] {
        return placesOf?(chat) ?? []
    }

    /// The sheet of the places of `chat` over the picker; with none to offer, General, where it went before.
    private func askPlace(of chat: ForwardTargets.Chat) {
        let offered = places(of: chat)
        guard !offered.isEmpty else {
            choose(Place(place: .general, title: String(localized: "air_forum_topic_general"),
                         tile: .group(initials: ForumTopicScreens.generalGlyph,
                                      tone: ForumTopicScreens.tone(of: .general, chatId: chat.id)),
                         refusal: ""), for: chat)
            return
        }
        let sheet = ForwardPlaceSheet(group: chat.title, places: offered) { [weak self] place in
            self?.choose(place, for: chat)
        }
        present(sheet, animated: true, completion: nil)
    }

    /// KHANDAQ (GRP-16, section 8): `place` chosen for `chat` in the sheet of its places: the chat marked with it, its
    /// row saying the place under its title; refused as a tap is, with the same words. Nothing once the picker closed.
    func choose(_ place: Place, for chat: ForwardTargets.Chat) {
        guard !answered, let now = choice.chats.first(where: { $0.id == chat.id }) else {
            return
        }
        switch choice.mark(now, in: place.place, titled: place.title) {
            case .full:
                AirToast.show(String(localized: "air_forward_full"), in: view, above: bar.isHidden ? nil : bar)
            case .dimmed:
                AirToast.show(now.refusal, in: view, above: bar.isHidden ? nil : bar)
            case .marked, .unmarked, .place:
                break
        }
        refresh()
    }

    /// The chats as they are now (a contact removed, a group left while it is open).
    func fill(_ chats: [ForwardTargets.Chat]) {
        choice.fill(chats)
        if isViewLoaded {
            refresh()
        }
    }

    @objc private func sendTapped() {
        let chats = choice.marked
        guard !chats.isEmpty, !answered else {
            return
        }
        answered = true
        let comment = commentView.text ?? ""
        view.endEditing(true)
        let handler = chosenHandler
        dismiss(animated: true) {
            handler(chats, comment)
        }
    }

    @objc private func cancelTapped() {
        guard !answered else {
            return
        }
        answered = true
        view.endEditing(true)
        let left = leftHandler
        dismiss(animated: true) {
            left?()
        }
    }
}

extension ForwardPicker: UIAdaptivePresentationControllerDelegate {
    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        // Swiped down: it leaves as Cancel does.
        guard !answered else {
            return
        }
        answered = true
        leftHandler?()
    }
}

extension ForwardPicker: UISearchBarDelegate {
    func searchBar(_ searchBar: UISearchBar, textDidChange searchText: String) {
        choice.query = searchText
        refresh()
    }

    func searchBarSearchButtonClicked(_ searchBar: UISearchBar) {
        searchBar.resignFirstResponder()
    }
}

extension ForwardPicker: UITextViewDelegate {
    func textViewDidChange(_ textView: UITextView) {
        updateComment()
    }
}

extension ForwardPicker: UITableViewDataSource, UITableViewDelegate {
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return choice.rows.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: AirChatPickCell.reuseId, for: indexPath)
        let rows = choice.rows
        if let row = cell as? AirChatPickCell, indexPath.row < rows.count {
            let chat = rows[indexPath.row]
            let tile = tiles[chat.id] ?? (.person(initials: AirInitials.from(chat.title), tone: AirTone.index(for: chat.id)), nil)
            row.configure(chat: chat, tile: tile, chosen: choice.isChosen(chat), online: isOnline(chat),
                          place: choice.placeTitle(of: chat.id))
            row.placeRule(at: indexPath.row)
        }
        return cell
    }

    /// The table makes a row ahead of its turn and keeps one that left the screen for a while: such a row missed what
    /// changed since (showPresence).
    func tableView(_ tableView: UITableView, willDisplay cell: UITableViewCell, forRowAt indexPath: IndexPath) {
        let rows = choice.rows
        if indexPath.row < rows.count {
            (cell as? AirChatPickCell)?.show(online: isOnline(rows[indexPath.row]), animated: false)
        }
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: false)
        let rows = choice.rows
        guard indexPath.row < rows.count else {
            return
        }
        tap(rows[indexPath.row])
    }
}

/// A row of the picker: the tile, the title, the line under it, and the round check at the end edge.
/// KHANDAQ (redesign v2, C03 forward): the kit's row of a chat to pick (.row of the plain list, on Android the rows of
/// AirForwardPicker): the chat's tile at 40 with its corners at 34 % of its side, its name and the line under it, a round
/// mark at the end where several may be marked, 10 over and under, 14 from the edges, 12 between, at least 56 high
/// (more as the text grows), and the kit's rule over every row but the first, the whole width. The forward picker's
/// rows (the groups a file opened in Khandaq may go to stood on them until 22.12.2026; GroupSelectController). KHANDAQ
/// (PRS-01): the tile of a contact online has the dot of the chat list, of a tile of 40.
final class AirChatPickCell: UITableViewCell {
    static let reuseId = "AirChatPickCell"

    private let tile = AirTileView(side: KQSize.tileHeader, initialsFont: KQFont.font(.label, weight: 600),
                                   cornerRadius: KQSize.tileHeader * KQRatio.avatarCorner)
    let onlineDot = AirOnlineDot(ring: KQColor.surface, dot: AirOnlineDot.side(onTile: KQSize.tileHeader))
    let titleLabel = AirKit.label(.body, color: KQColor.ink, lines: 2)
    let lineLabel = AirKit.label(.caption, color: KQColor.ink3, lines: 1)
    let mark = AirRoundMark()

    override init(style: UITableViewCellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)
        backgroundColor = .clear
        selectionStyle = .none
        isAccessibilityElement = true

        let texts = AirKit.column([titleLabel, lineLabel], spacing: KQSpace.x2)
        let row = UIStackView(arrangedSubviews: [tile, texts, mark])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpacing.rowGap
        contentView.addSubview(row)
        contentView.addSubview(onlineDot)
        row.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpacing.rowBlock)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
        }
        tile.snp.makeConstraints {
            $0.size.equalTo(KQSize.tileHeader)
        }
        onlineDot.snp.makeConstraints {
            $0.size.equalTo(onlineDot.outerSide)
            $0.trailing.bottom.equalTo(tile).offset(KQStroke.focus)
        }
        mark.snp.makeConstraints {
            $0.size.equalTo(KQSize.icon)
        }
        // On the anchor, not through SnapKit, which would turn off the content view's autoresizing mask and let the row
        // grow as wide as its longest name (AirRowCell's constrainMinimumRowHeight).
        let least = contentView.heightAnchor.constraint(greaterThanOrEqualToConstant: KQSize.rowDesk)
        least.priority = .defaultHigh
        least.isActive = true
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func setHighlighted(_ highlighted: Bool, animated: Bool) {
        super.setHighlighted(highlighted, animated: animated)
        contentView.backgroundColor = highlighted ? KQColor.selected : .clear
    }

    /// The rule over the row, shown on every row of the list but the first (`index` 0).
    func placeRule(at index: Int) {
        AirRowHairline.rule(contentView).show(at: index)
    }

    /// A row of the forward picker: the chat's words, why it takes no forward now (dimmed, with no mark), and its mark;
    /// `online`: the contact of the chat is. KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): `place`, the
    /// title of the place chosen for a group with topics marked, under its title, and heard after its name.
    func configure(chat: ForwardTargets.Chat, tile style: (style: AirTileView.Style, photo: UIImage?), chosen: Bool,
                   online: Bool = false, place: String? = nil) {
        show(title: chat.title, line: chat.dimmed ? chat.refusal : (place ?? ""), tile: style, dimmed: chat.dimmed)
        show(online: online, animated: false)
        mark.isHidden = chat.dimmed
        mark.isOn = chosen
        accessibilityLabel = place.map { chat.title + SpokenJoin.current.parts + $0 } ?? chat.title
        accessibilityHint = chat.dimmed ? chat.refusal : nil
        accessibilityTraits = chosen ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected : UIAccessibilityTraitButton
        accessibilityIdentifier = "forward.row." + chat.id
    }

    /// KHANDAQ (GRP-16, section 8): a row of the sheet of the places of a group: the place's tile and title, why it
    /// takes nothing now under them (dimmed), and no mark.
    func configure(place: ForwardPicker.Place) {
        show(title: place.title, line: place.refusal, tile: (place.tile, nil), dimmed: place.dimmed)
        show(online: false, animated: false)
        mark.isHidden = true
        mark.isOn = false
        accessibilityLabel = place.title
        accessibilityHint = place.dimmed ? place.refusal : nil
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityIdentifier = "forward.place." + (place.place.topicId ?? "general")
    }

    /// KHANDAQ (PRS-01): the online dot. The row has no words of presence, so VoiceOver hears "online" after the name.
    func show(online: Bool, animated: Bool) {
        onlineDot.show(online, animated: animated)
        accessibilityValue = online ? String(localized: "air_reach_live") : nil
    }

    private func show(title: String, line: String, tile style: (style: AirTileView.Style, photo: UIImage?), dimmed: Bool) {
        tile.configure(style: style.style, photo: style.photo)
        tile.alpha = dimmed ? 0.5 : 1
        titleLabel.text = title
        titleLabel.textColor = dimmed ? KQColor.ink3 : KQColor.ink
        lineLabel.text = line
        lineLabel.isHidden = line.isEmpty
    }
}

/// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): the sheet a tap on a group with topics opens over the
/// picker of a forward or a share: the group's name, then its places, General first, then its topics in the order of
/// the list of its topics, each with its tile and title; a topic closed to us dimmed, why under it. A tap on a place
/// closes the sheet and hands the place on, once; a tap on a dimmed one says why and chooses nothing; Cancel and a
/// swipe choose nothing. As Android's AirForwardPicker.choosePlace shows it. KHANDAQ (GRP-16, section 8): over the list
/// of Send to group of a file opened in Khandaq too (OpenedFileQuestion).
final class ForwardPlaceSheet: UIViewController {
    /// The name of the group, the heading of the sheet.
    let groupTitle: String
    let places: [ForwardPicker.Place]
    private let chosen: (ForwardPicker.Place) -> Void
    private let left: (() -> Void)?
    private var answered = false
    private let tableView = UITableView(frame: .zero, style: .plain)

    /// `left`: told once when Cancel or a swipe chose nothing; nil when that needs no word.
    init(group title: String, places: [ForwardPicker.Place], left: (() -> Void)? = nil,
         chosen: @escaping (ForwardPicker.Place) -> Void) {
        groupTitle = title
        self.places = places
        self.chosen = chosen
        self.left = left
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .pageSheet
        if let sheet = sheetPresentationController {
            sheet.detents = [.medium(), .large()]
            sheet.prefersGrabberVisible = true
        }
        presentationController?.delegate = self
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.surface
        view.accessibilityIdentifier = "forward.places"

        let titleLabel = AirKit.label(.heading, weight: 600, color: KQColor.ink, lines: 2)
        titleLabel.text = groupTitle
        titleLabel.accessibilityTraits = UIAccessibilityTraitHeader
        let cancel = UIButton(type: .system)
        cancel.setTitle(String(localized: "alert_cancel"), for: .normal)
        cancel.titleLabel?.font = KQFont.font(.body)
        cancel.tintColor = KQColor.ink
        cancel.accessibilityIdentifier = "forward.places.cancel"
        cancel.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        cancel.setContentCompressionResistancePriority(.required, for: .horizontal)
        let header = UIStackView(arrangedSubviews: [titleLabel, cancel])
        header.axis = .horizontal
        header.alignment = .center
        header.spacing = KQSpace.x12
        view.addSubview(header)
        header.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide).inset(KQSpace.x16)
        }

        tableView.dataSource = self
        tableView.delegate = self
        tableView.rowHeight = UITableViewAutomaticDimension
        tableView.estimatedRowHeight = KQSize.rowDesk
        tableView.separatorStyle = .none
        tableView.backgroundColor = .clear
        tableView.register(AirChatPickCell.self, forCellReuseIdentifier: AirChatPickCell.reuseId)
        tableView.accessibilityIdentifier = "forward.places.list"
        view.addSubview(tableView)
        tableView.snp.makeConstraints {
            $0.top.equalTo(header.snp.bottom).offset(KQSpace.x8)
            $0.leading.trailing.bottom.equalToSuperview()
        }
    }

    /// A tap on the row of `place`, as the list takes it: true when it chose the place. One dimmed says why.
    @discardableResult
    func tap(_ place: ForwardPicker.Place) -> Bool {
        guard !answered else {
            return false
        }
        if place.dimmed {
            AirToast.show(place.refusal, in: view)
            return false
        }
        answered = true
        let handler = chosen
        // Presented by nothing, it has nothing to close: the place goes on at once.
        guard presentingViewController != nil else {
            handler(place)
            return true
        }
        dismiss(animated: true) {
            handler(place)
        }
        return true
    }

    @objc private func cancelTapped() {
        guard !answered else {
            return
        }
        answered = true
        // Told at once: what stands under the sheet may take a tap again while the sheet goes.
        left?()
        dismiss(animated: true, completion: nil)
    }
}

extension ForwardPlaceSheet: UIAdaptivePresentationControllerDelegate {
    /// Swiped away: it chose nothing, as Cancel.
    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        guard !answered else {
            return
        }
        answered = true
        left?()
    }
}

extension ForwardPlaceSheet: UITableViewDataSource, UITableViewDelegate {
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return places.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: AirChatPickCell.reuseId, for: indexPath)
        if let row = cell as? AirChatPickCell, indexPath.row < places.count {
            row.configure(place: places[indexPath.row])
            row.placeRule(at: indexPath.row)
        }
        return cell
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: false)
        guard indexPath.row < places.count else {
            return
        }
        tap(places[indexPath.row])
    }
}

// MARK: - A forward to the chats chosen

/// KHANDAQ (inbox #122, docs/DESIGN-forward-multi.md sections 4 to 6): what the picker lists, what Send hands each chat
/// chosen and what the person is told after it.
extension MessageForwarder {
    /// A chat the picker lists, with what Send needs to reach it.
    struct Target {
        let chat: ForwardTargets.Chat
        let tile: (style: AirTileView.Style, photo: UIImage?)
        /// The chat; nil for Saved Messages not made yet and for a contact without a conversation.
        let octChat: OCTChat?
        let friend: OCTFriend?
    }

    /// The id of Saved Messages before the chat is made: Send makes it.
    static let savedMessagesId = "saved-messages"

    /// The chats of the list of chats, as the picker takes them: Saved Messages, every chat, every contact without one;
    /// a key blocked is gone, and so is a group we left (22.12.2026, as on Android: nothing sent there would reach it);
    /// a group where we may only read is dimmed with its words.
    static func targets(manager: OCTManager) -> [Target] {
        let pins = ChatPinsStore.current
        let chats = manager.objects.chats()
        var targets: [Target] = []
        var savedSeen = false
        var withChat = Set<String>()
        for index in 0..<chats.count {
            let chat = chats[index]
            let id = chat.uniqueIdentifier ?? ""
            let title = displayName(for: chat)
            let latest = Int64(max(0, chat.lastActivityDateInterval) * 1000)
            if chat.isSavedMessages {
                savedSeen = true
                targets.append(Target(chat: ForwardTargets.Chat(id: id, kind: .saved, title: title, pinned: true,
                                                                pinIndex: 0, latestMs: latest, refusal: "", gone: .none),
                                      tile: (.saved, nil), octChat: chat, friend: nil))
                continue
            }
            let community = KhandaqCommunity.isCommunity(chat)
            let order = pins.order(of: chat)
            let pinned = community || order != nil
            let pinIndex = community ? -1 : max(0, (order ?? 1) - 1)
            let style = ChatListContent.tileStyle(for: chat, title: title)
            if chat.isGroup {
                // Left with its history, its number is -1, so the core says we may write there.
                let left = manager.groups.isGroupLeft(for: chat)
                let refusal = left ? "" : groupRefusal(chat, groups: manager.groups)
                targets.append(Target(chat: ForwardTargets.Chat(id: id, kind: .group, title: title, pinned: pinned,
                                                                pinIndex: pinIndex, latestMs: latest, refusal: refusal,
                                                                gone: left ? .left : .none),
                                      // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the group's photo.
                                      tile: (style, AirGroupPhoto.image(of: chat)), octChat: chat, friend: nil))
                continue
            }
            let friend = chat.friends.lastObject() as? OCTFriend
            if let key = friend?.publicKey {
                withChat.insert(key)
            }
            let blocked = friend.map { AirLocalStore.shared.isBlocked(publicKey: $0.publicKey) } ?? false
            targets.append(Target(chat: ForwardTargets.Chat(id: id, kind: .person, title: title, pinned: pinned,
                                                            pinIndex: pinIndex, latestMs: latest, refusal: "",
                                                            gone: blocked ? .blocked : .none),
                                  tile: (style, friend?.avatarData.flatMap { UIImage(data: $0) }), octChat: chat,
                                  friend: friend))
        }
        if !savedSeen {
            targets.append(Target(chat: ForwardTargets.Chat(id: savedMessagesId, kind: .saved,
                                                            title: String(localized: "saved_messages_title"), pinned: true,
                                                            pinIndex: 0, latestMs: 0, refusal: "", gone: .none),
                                  tile: (.saved, nil), octChat: nil, friend: nil))
        }
        // Contacts nobody has written to yet: a forward starts the conversation, as the row of the list does.
        let friends = manager.objects.friends()
        for index in 0..<friends.count {
            let friend = friends[index]
            guard !withChat.contains(friend.publicKey) else {
                continue
            }
            let title = friend.displayName
            let blocked = AirLocalStore.shared.isBlocked(publicKey: friend.publicKey)
            targets.append(Target(chat: ForwardTargets.Chat(id: friend.publicKey, kind: .person, title: title,
                                                            pinned: false, pinIndex: -1, latestMs: 0, refusal: "",
                                                            gone: blocked ? .blocked : .none),
                                  tile: (.person(initials: AirInitials.from(title), tone: AirTone.index(for: friend.publicKey)),
                                         friend.avatarData.flatMap { UIImage(data: $0) }),
                                  octChat: nil, friend: friend))
        }
        return targets
    }

    /// KHANDAQ (PRS-01): the key of the contact each person's chat of `targets` is with, by the id of the chat.
    static func people(of targets: [Target]) -> [String: String] {
        var people: [String: String] = [:]
        for target in targets where target.chat.kind == .person {
            people[target.chat.id] = target.friend?.publicKey
        }
        return people
    }

    /// Why a group takes no forward now: we may only read there ("Read only"); "" when we may write.
    static func groupRefusal(_ chat: OCTChat, groups: OCTSubmanagerGroups) -> String {
        guard chat.isGroup else {
            return ""
        }
        var voiceError: NSError?
        let voice = groups.groupVoiceState(for: chat, error: &voiceError)
        let right = AirGroupComposeRight.make(selfRole: groups.selfRole(in: chat), voiceState: voice)
        return right == .write ? "" : String(localized: "air_forward_read_only")
    }

    /// The chat of `target` to send to: made now for Saved Messages and for a contact without a conversation.
    static func resolve(_ target: Target, manager: OCTManager) -> OCTChat? {
        if let chat = target.octChat, !chat.isInvalidated {
            return chat
        }
        if target.chat.kind == .saved {
            return manager.objects.getOrCreateSavedMessagesChat()
        }
        if let friend = target.friend, !friend.isInvalidated {
            return manager.chats.getOrCreateChat(with: friend)
        }
        return nil
    }

    /// The entries of a forward that have something to forward: a text with words, a file, an album.
    static func forwardable(_ picked: [Picked]) -> [Picked] {
        return picked.filter { entry in
            switch entry {
                case .album:
                    return true
                case .message(let message):
                    guard !message.isInvalidated else {
                        return false
                    }
                    if let text = message.messageText?.text {
                        return !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    }
                    return message.messageFile != nil
                case .picture(let message, _), .lined(let message, _):
                    return !message.isInvalidated && message.messageFile != nil
            }
        }
    }

    /// Whether every file of `picked` is on this device and free to go (section 3): one still coming, deleted from the
    /// disk, or of Khandaq Community waiting for its tap keeps the whole forward back.
    static func filesHere(_ picked: [Picked], manager: OCTManager) -> Bool {
        for entry in picked {
            switch entry {
                case .album(let album):
                    // Whole or not at all: every item a row here, and each of their files on this device.
                    if album.items.isEmpty || album.items.contains(where: { $0 == nil })
                        || forwardableItems(of: album, manager: manager).count != album.items.count {
                        return false
                    }
                case .message(let message), .picture(let message, _), .lined(let message, _):
                    if message.messageFile != nil && !fileHere(message, manager: manager) {
                        return false
                    }
            }
        }
        return true
    }

    /// KHANDAQ (MED-14, docs/LARGE-FILES.md section 2): why the file of `message` is refused before a forward hands it
    /// to the core: it holds no bytes (a sealed file of the second space by what it holds), said by its name; nil when
    /// it holds some, or cannot be read, which its forward meets as before.
    static func emptyRefusal(of message: OCTMessageAbstract) -> String? {
        guard let file = message.messageFile, let path = file.filePath(), SpaceMedia.plainSize(path) == 0 else {
            return nil
        }
        return AirFileLimits.emptyText(name: file.fileName ?? (path as NSString).lastPathComponent)
    }

    private static func fileHere(_ message: OCTMessageAbstract, manager: OCTManager) -> Bool {
        guard !message.isInvalidated, let path = message.messageFile?.filePath(),
              FileManager.default.fileExists(atPath: path) else {
            return false
        }
        if let source = manager.objects.object(withUniqueIdentifier: message.chatUniqueIdentifier, for: .chat) as? OCTChat,
           KhandaqCommunity.fileHold(of: message, in: source) != .none {
            return false
        }
        return true
    }

    /// What the plan knows of each entry at Send: its kind, and whether it went meanwhile.
    static func facts(of picked: [Picked], manager: OCTManager) -> [ForwardTargets.Fact] {
        return picked.map { entry in
            switch entry {
                case .album(let album):
                    return ForwardTargets.Fact(kind: .album, gone: forwardableItems(of: album, manager: manager).isEmpty)
                case .message(let message), .picture(let message, _), .lined(let message, _):
                    if message.isInvalidated {
                        return ForwardTargets.Fact(kind: .text, gone: true)
                    }
                    if message.messageFile != nil {
                        return ForwardTargets.Fact(kind: .file, gone: !fileHere(message, manager: manager))
                    }
                    return ForwardTargets.Fact(kind: .text, gone: false)
            }
        }
    }

    /// The group a private message of `picked` belongs to: the picker does not list it (section 3).
    static func privateGroup(of picked: [Picked]) -> String? {
        for entry in picked {
            for row in entry.rows where !row.isInvalidated && row.groupPrivateMessage {
                return row.chatUniqueIdentifier
            }
        }
        return nil
    }

    /// Sends `picked` to each of `chosen` (section 5): the comment, then each entry as a message of its own, through
    /// that chat's own path. `late` hears of a part the core refused afterwards: the title of its chat and why.
    static func send(_ picked: [Picked],
                     to chosen: [ForwardTargets.Chat],
                     comment: String,
                     targets: [String: Target],
                     manager: OCTManager,
                     late: @escaping (_ title: String, _ reason: String) -> Void) -> ForwardTargets.Result {
        let plan = ForwardTargets.plan(chosen, messages: facts(of: picked, manager: manager), comment: comment)
        var outcomes: [ForwardTargets.Outcome] = []
        // KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 6): the photos and videos that could not be cleaned, with
        // the chat each was for; once every chat had its turn, one question offers to send them as files. KHANDAQ
        // (16.12.2026, docs/DESIGN-forward-multi.md 5.1): with the line each was to go with.
        var unprepared: [(message: OCTMessageAbstract, chat: OCTChat, title: String, line: String?)] = []
        // KHANDAQ (GRP-16, section 8): the topic of the place chosen for each group, by the id of its chat.
        var topics: [String: String] = [:]
        for one in plan.chats {
            guard let target = targets[one.id], let chat = resolve(target, manager: manager) else {
                continue
            }
            let title = target.chat.title
            // KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 4): Saved Messages keeps the forward as one send,
            // in its order, its files copied off the main thread.
            if chat.isSavedMessages {
                let kept = savedSteps(one.sends, picked: picked, to: chat, manager: manager)
                keepInSaved(kept.steps)
                outcomes.append(ForwardTargets.Outcome(id: one.id, title: title, went: kept.handed, refusal: kept.refusal))
                continue
            }
            // KHANDAQ (GRP-16, section 8, docs/DESIGN-group-topics.md 12.2 rule 2 and 12.4): into the place chosen for
            // a group with topics, whose block opens each text and line of ours and whose topic goes in the id of each
            // file; General writes none. A topic closed to us since it was chosen takes nothing, as its field would
            // not.
            let topic = chat.isGroup ? chosen.first(where: { $0.id == one.id })?.place?.topicId : nil
            if ForumTopicScreens.closedToUs(topic, in: chat, groups: manager.groups) {
                outcomes.append(ForwardTargets.Outcome(id: one.id, title: title, went: false,
                                                       refusal: String(localized: "air_forum_topic_closed")))
                continue
            }
            if let topic = topic, let chatId = chat.uniqueIdentifier {
                topics[chatId] = topic
            }
            let failed: (String) -> Void = { reason in late(title, reason) }
            var handed = false
            var refusal = ""
            // A photo or a video that could not be cleaned: asked about after the forward, or at once once the forward
            // went on later (below).
            var asksNow = false
            let keep: Unprepared = { message, line in
                if asksNow {
                    offerAsFiles([(message: message, chat: chat, title: title, line: line)], manager: manager,
                                 late: late, topics: topics)
                }
                else {
                    unprepared.append((message: message, chat: chat, title: title, line: line))
                }
            }
            // KHANDAQ (inbox #153): in a group what comes after a picture with its caption waits for that caption, which
            // waits for its file's offer: the group sends what was written after a held caption first, and a text between
            // a picture and its caption keeps the caption from it.
            func goOn(from start: Int) {
                var index = start
                while index < one.sends.count {
                    let send = one.sends[index]
                    index += 1
                    switch send.kind {
                        case .comment:
                            sendComment(send.words, to: chat, manager: manager, topic: topic)
                            handed = true
                        case .text, .file:
                            let entry = picked.indices.contains(send.message) ? picked[send.message] : nil
                            let went: Bool
                            if case .message(let message)? = entry, message.messageFile == nil {
                                went = forward(message, to: chat, manager: manager, failed: failed, unprepared: keep,
                                               topic: topic)
                            }
                            else if case let (message, caption, line)? = Self.fileParts(entry) {
                                // KHANDAQ (MED-14, docs/LARGE-FILES.md section 2): an empty file is refused for the
                                // chat by its name before the core takes it, and nothing of it goes, its line neither;
                                // the sends after it go.
                                if let empty = emptyRefusal(of: message) {
                                    if refusal.isEmpty {
                                        refusal = empty
                                    }
                                    else if !refusal.contains(empty) {
                                        refusal += " " + empty
                                    }
                                    continue
                                }
                                // KHANDAQ (inbox #153): with its caption right after it. KHANDAQ (15.12.2026, inbox
                                // #171): a file with its line, which says whom it came from and holds that caption.
                                let next = index
                                let waits = chat.isGroup && next < one.sends.count
                                let rest: (() -> Void)? = waits ? { goOn(from: next) } : nil
                                went = forwardWithLine(message, line: line, caption: caption, to: chat, manager: manager,
                                                       failed: failed, unprepared: keep, topic: topic, then: rest)
                                if waits {
                                    if went {
                                        handed = true
                                    }
                                    else {
                                        refusal = String(localized: "group_file_send_failed")
                                    }
                                    return
                                }
                            }
                            else {
                                continue
                            }
                            if went {
                                handed = true
                            }
                            else if send.kind == .file {
                                refusal = String(localized: "group_file_send_failed")
                            }
                        case .album:
                            guard case .album(let album)? = picked.indices.contains(send.message) ? picked[send.message] : nil else {
                                continue
                            }
                            // KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): an album waits for its line, its
                            // caption, as a file does: nothing of ours comes between the album and its line.
                            let next = index
                            let waits = chat.isGroup && next < one.sends.count
                            let rest: (() -> Void)? = waits ? { goOn(from: next) } : nil
                            // KHANDAQ (task 50, section 6): an album the group refused before any item went names
                            // its chat with why.
                            var why = String(localized: "group_file_send_failed")
                            if forward(album, to: chat, manager: manager, failed: failed, unprepared: keep,
                                       topic: topic, then: rest, wentNowhere: { why = $0 }) {
                                handed = true
                            }
                            else {
                                refusal = why
                            }
                            if waits {
                                return
                            }
                    }
                }
            }
            goOn(from: 0)
            asksNow = true
            outcomes.append(ForwardTargets.Outcome(id: one.id, title: title, went: handed, refusal: refusal))
        }
        if !unprepared.isEmpty {
            offerAsFiles(unprepared, manager: manager, late: late, topics: topics)
        }
        return ForwardTargets.result(outcomes, deleted: plan.deleted)
    }

    /// KHANDAQ (wave 10.12, docs/MEDIA-METADATA.md section 6): the question for the photos and videos of a forward that
    /// could not be cleaned, after the forward: Send forwards each as a file, as it is, to its chat, with one sound.
    /// KHANDAQ (GRP-16, section 8): into the topic of `topics` of its chat, by the id of the chat (none: General).
    static func offerAsFiles(_ unprepared: [(message: OCTMessageAbstract, chat: OCTChat, title: String, line: String?)],
                             manager: OCTManager, late: @escaping (_ title: String, _ reason: String) -> Void,
                             topics: [String: String] = [:]) {
        var seen = Set<String>()
        var files: [URL] = []
        var names: [String] = []
        var video = false
        for item in unprepared where !item.message.isInvalidated {
            guard let file = item.message.messageFile, let path = file.filePath(), seen.insert(path).inserted else {
                continue
            }
            files.append(URL(fileURLWithPath: path))
            names.append(forwardFileName(for: file, diskPath: path))
            video = video || ChatFileMediaLoader.isVideoFile(uti: ChatFileMediaLoader.inferredUTI(for: file),
                                                             fileName: file.fileName)
        }
        guard !files.isEmpty else {
            return
        }
        let reason = String(localized: video ? "video_send_preparation_failed" : "error_failed_pick_media")
        DispatchQueue.main.async {
            OutgoingMedia.offerAsFiles(files, names: names, reason: reason, send: {
                if sendAsFiles(unprepared, manager: manager, late: late, topics: topics) {
                    AlertAudioPlayer.shared.playMessageSent()
                }
            }, cancel: {})
        }
    }

    /// KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): the photos and videos of a forward that could not be
    /// cleaned, each sent as a file, as it is, to its chat, with the line it was to go with, tied to it as the line of
    /// any file forwarded is; without one, alone. In a group each waits for the line of the one before it, so that
    /// nothing comes between a file and its line. True when one went at once (in a group, the first that went).
    /// KHANDAQ (GRP-16, section 8): into the topic of `topics` of its chat, by the id of the chat (none: General); a
    /// topic closed to us since takes nothing, and the chat is named with why.
    @discardableResult
    static func sendAsFiles(_ unprepared: [(message: OCTMessageAbstract, chat: OCTChat, title: String, line: String?)],
                            manager: OCTManager, late: @escaping (_ title: String, _ reason: String) -> Void,
                            topics: [String: String] = [:]) -> Bool {
        var went = false
        func go(_ index: Int) {
            guard index < unprepared.count else {
                return
            }
            let item = unprepared[index]
            let next = { go(index + 1) }
            guard !item.message.isInvalidated, !item.chat.isInvalidated else {
                next()
                return
            }
            let title = item.title
            let failed: (String) -> Void = { late(title, $0) }
            let chatId: String? = item.chat.uniqueIdentifier
            let topic = item.chat.isGroup ? chatId.flatMap { topics[$0] } : nil
            if ForumTopicScreens.closedToUs(topic, in: item.chat, groups: manager.groups) {
                failed(String(localized: "air_forum_topic_closed"))
                next()
                return
            }
            if let line = item.line, let forwardId = ForwardLine.newForwardId(),
               let lineTag = ForwardLine.tagHex(forwardId: forwardId, index: ForwardLine.lineIndex) {
                let waits = item.chat.isGroup
                went = forward(item.message, line: line, forwardId: forwardId, lineTag: lineTag, to: item.chat,
                               manager: manager, failed: failed, unprepared: nil, asFile: true, topic: topic,
                               then: waits ? next : {}) || went
                if !waits {
                    next()
                }
            }
            else {
                went = forward(item.message, to: item.chat, manager: manager, failed: failed, asFile: true,
                               topic: topic) || went
                next()
            }
        }
        go(0)
        return went
    }

    /// KHANDAQ (15.12.2026, inbox #171): the file of an entry picked, with the caption under it and the line it came
    /// with (nil for none); nil for an entry that is no file.
    static func fileParts(_ entry: Picked?) -> (OCTMessageAbstract, OCTMessageAbstract?, OCTMessageAbstract?)? {
        switch entry {
            case .message(let message)? where message.messageFile != nil:
                return (message, nil, nil)
            case .picture(let message, let caption)?:
                return (message, caption, nil)
            case .lined(let message, let line)?:
                return (message, nil, line)
            default:
                return nil
        }
    }

    /// KHANDAQ (task 14, part 2): the steps that keep the sends of a forward in Saved Messages, in their order, whether
    /// any went, and the words of a file or an album that could not.
    static func savedSteps(_ sends: [ForwardTargets.Send], picked: [Picked], to chat: OCTChat,
                           manager: OCTManager) -> (steps: [SavedMessagesQueue.Step], handed: Bool, refusal: String) {
        var steps: [SavedMessagesQueue.Step] = []
        var handed = false
        var refusal = ""
        for send in sends {
            let entry = picked.indices.contains(send.message) ? picked[send.message] : nil
            switch send.kind {
                case .comment:
                    let words = send.words
                    steps.append(.text {
                        if !chat.isInvalidated {
                            manager.objects.addSavedNotes(words, to: chat)
                        }
                    })
                    handed = true
                case .text, .file:
                    let message: OCTMessageAbstract
                    var caption: OCTMessageAbstract?
                    var line: OCTMessageAbstract?
                    if case .message(let one)? = entry {
                        message = one
                    }
                    else if case let (one, words, lined)? = Self.fileParts(entry) {
                        message = one
                        caption = words
                        line = lined
                    }
                    else {
                        continue
                    }
                    // A file of Khandaq Community that waits for Accept stays where it is (forward).
                    if message.messageFile != nil,
                       let source = manager.objects.object(withUniqueIdentifier: message.chatUniqueIdentifier,
                                                           for: .chat) as? OCTChat,
                       KhandaqCommunity.fileHold(of: message, in: source) != .none {
                        if send.kind == .file {
                            refusal = String(localized: "group_file_send_failed")
                        }
                        continue
                    }
                    // KHANDAQ (inbox #153): a picture with its caption, a note right after its copy. KHANDAQ (inbox
                    // #171): a file with its line, a note after its copy too, under the tag of its forward.
                    let kept = message.messageFile != nil
                        ? savedStepsWithLine(of: message, line: line, caption: caption, to: chat, manager: manager)
                        : savedSteps(of: message, to: chat, manager: manager)
                    if let more = kept {
                        steps += more
                        handed = true
                    }
                    else if send.kind == .file {
                        refusal = String(localized: "group_file_send_failed")
                    }
                case .album:
                    guard case .album(let album)? = entry else {
                        continue
                    }
                    let more = savedSteps(of: album, to: chat, manager: manager)
                    if more.isEmpty {
                        refusal = String(localized: "group_file_send_failed")
                    }
                    else {
                        steps += more
                        handed = true
                    }
            }
        }
        return (steps, handed, refusal)
    }

    /// The comment of a forward, as a text of the composer of `chat`: in parts as the composer cuts a long one; kept in
    /// Saved Messages as a note of ours. KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): to a group a text of ours with no
    /// file, handed over whole (GroupWholeSend). KHANDAQ (GRP-16, section 8): into `topic` of the group (nil: General).
    static func sendComment(_ words: String, to chat: OCTChat, manager: OCTManager, topic: String? = nil) {
        if chat.isSavedMessages {
            manager.objects.addSavedNotes(words, to: chat)
            return
        }
        if chat.isGroup {
            GroupWholeSend.send(words, to: chat, with: manager.groups, topic: topic)
            return
        }
        sendPlainCaption(words, to: chat, manager: manager)
    }

    /// The words of the toast after Send, one line each.
    static func toastText(_ result: ForwardTargets.Result) -> String {
        return result.lines.map { line -> String in
            switch line.kind {
                case .forwarded:
                    return String(localized: "air_forward_done_many", line.count)
                case .notSent:
                    return String(localized: "air_forward_not_sent", NameDisplay.isolate(line.title), line.refusal)
                case .deleted:
                    return String(localized: "air_forward_deleted")
                case .notRead:
                    return String(localized: "air_file_prepare_failed")
            }
        }.joined(separator: "\n")
    }

    /// What the person is told after Send (section 6): one sound once something went; the one chat chosen opens; the
    /// toast counts the chats, and stays until it is closed when it names one. KHANDAQ (GRP-16, section 8): a group
    /// with topics opens on `place`, the place chosen for it (nil: none chosen).
    static func told(_ result: ForwardTargets.Result, opening chat: OCTChat?, at place: ForumTopicPlace? = nil,
                     in host: UIView?) {
        if result.sound {
            AlertAudioPlayer.shared.playMessageSent()
        }
        if let chat = chat, !chat.isInvalidated, result.open != nil {
            openChat(chat, at: place)
        }
        let text = toastText(result)
        guard !text.isEmpty, let host = host ?? AppDelegate.shared.window else {
            return
        }
        if result.held {
            AirToast.show(text, actionTitle: String(localized: "alert_ok"), seconds: 24 * 3600, in: host, action: {})
        }
        else {
            AirToast.show(text, in: host)
        }
    }

    /// A part the core refused after Send: the chat named, with why, until it is closed.
    /// KHANDAQ (DESIGN-spaces.md 7.1): in the app's own window, never a lock's: it can come after the lock did.
    static func toldLate(title: String, reason: String) {
        DispatchQueue.main.async {
            guard let host = AppDelegate.shared.window else {
                return
            }
            AirToast.show(String(localized: "air_forward_not_sent", NameDisplay.isolate(title), reason),
                          actionTitle: String(localized: "alert_ok"), seconds: 24 * 3600, in: host, action: {})
        }
    }

    private static func openChat(_ chat: OCTChat, at place: ForumTopicPlace? = nil) {
        guard let appDelegate = UIApplication.shared.delegate as? AppDelegate,
              let running = appDelegate.coordinator?.activeCoordinator as? RunningCoordinator else {
            return
        }
        running.activeSessionCoordinator?.showChatAfterForward(chat, at: place)
    }

    /// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): Send in a personal chat, from the question before a long
    /// send to a group: a picker of people only (no group, no Khandaq Community, no Saved Messages), one of them; the files
    /// at `paths` go to the one chosen, each refused as a person's file over the cap is, and their chat opens. To one who is
    /// no friend of ours now, or whom this device blocked, nothing goes, and it says so. False when it did not open.
    @discardableResult
    static func presentPersonalSend(paths: [String], from controller: UIViewController) -> Bool {
        guard !paths.isEmpty else {
            return false
        }
        return presentPersonalPicker(from: controller) { target, manager, host in
            sendPersonal(paths, to: target, manager: manager, in: host)
        }
    }

    /// KHANDAQ (task 24, D2): Send in a personal chat for the photos and videos of a group's send preview: the picker
    /// of people only, and the items and the caption go to the send preview of the one chosen (SharedMediaHandoff),
    /// whose chat opens; nothing goes to one who is no friend of ours now or whom this device blocked, and it says so.
    @discardableResult
    static func presentPersonalMedia(_ items: [MediaSendPreviewItem], caption: String,
                                     from controller: UIViewController) -> Bool {
        guard !items.isEmpty else {
            return false
        }
        return presentPersonalPicker(from: controller) { target, manager, host in
            if let refusal = AirLongSend.personalRefusal(friend: target.friend, name: target.chat.title,
                                                         isBlocked: { AirLocalStore.shared.isBlocked(publicKey: $0) }) {
                if let host = host {
                    AirToast.show(refusal, actionTitle: String(localized: "alert_ok"), seconds: 24 * 3600, in: host,
                                  action: {})
                }
                return
            }
            guard let chat = resolve(target, manager: manager), let chatId = chat.uniqueIdentifier else {
                return
            }
            SharedMediaHandoff.shared.hand(items, caption: caption, toChat: chatId)
            openChat(chat)
        }
    }

    /// The picker of Send in a personal chat: people only, one of them; `chosen` gets the one chosen.
    private static func presentPersonalPicker(from controller: UIViewController,
                                              chosen: @escaping (Target, OCTManager, UIView?) -> Void) -> Bool {
        guard let manager = toxManager else {
            return false
        }
        let people = targets(manager: manager).filter { $0.chat.kind == .person }
        var byId: [String: Target] = [:]
        var tiles: [String: (style: AirTileView.Style, photo: UIImage?)] = [:]
        for target in people {
            byId[target.chat.id] = target
            tiles[target.chat.id] = target.tile
        }
        let host = controller.view.window
        let picker = ForwardPicker(title: String(localized: "air_long_send_personal"),
                                   chats: people.map { $0.chat },
                                   tiles: tiles,
                                   people: self.people(of: people),
                                   submanagerObjects: manager.objects,
                                   privateOf: nil,
                                   oneChat: true,
                                   chosen: { chats, _ in
                                       guard let one = chats.first, let target = byId[one.id] else {
                                           return
                                       }
                                       chosen(target, manager, host)
                                   })
        controller.present(picker, animated: true, completion: nil)
        return true
    }

    /// The files of Send in a personal chat to the person of `target`.
    private static func sendPersonal(_ paths: [String], to target: Target, manager: OCTManager, in host: UIView?) {
        if let refusal = AirLongSend.personalRefusal(friend: target.friend, name: target.chat.title,
                                                     isBlocked: { AirLocalStore.shared.isBlocked(publicKey: $0) }) {
            if let host = host {
                AirToast.show(refusal, actionTitle: String(localized: "alert_ok"), seconds: 24 * 3600, in: host, action: {})
            }
            return
        }
        guard let chat = resolve(target, manager: manager) else {
            return
        }
        for path in paths {
            if let refusal = AirFileLimits.personRefusal(forFileAt: path) {
                UIAlertController.showWithTitle(String(localized: "error_failed_send_file"), message: refusal, retryBlock: nil)
                continue
            }
            manager.files.sendFile(atPath: path, moveToUploads: true, to: chat, failureBlock: { error in
                DispatchQueue.main.async {
                    handleErrorWithType(.sendFileToFriend, error: error as NSError)
                }
            })
        }
        openChat(chat)
    }

    /// Forward from a chat: the picker over `controller` for `picked`, oldest first; Send goes to every chat chosen.
    /// Files not on this device yet keep it shut and say so. `ended` runs once it closed, sent or not; `sent` once Send
    /// went (KHANDAQ, inbox #168: Select ends then, and stays after Cancel). False when it did not open.
    @discardableResult
    static func present(_ picked: [Picked], from controller: UIViewController, ended: (() -> Void)? = nil,
                        sent: (() -> Void)? = nil) -> Bool {
        guard let manager = toxManager else {
            return false
        }
        let entries = forwardable(picked)
        guard !entries.isEmpty else {
            return false
        }
        guard filesHere(entries, manager: manager) else {
            AirToast.show(String(localized: "air_forward_files_away"), in: controller.view)
            return false
        }
        let picker = forwardPicker(entries, manager: manager, host: controller.view.window, ended: ended, sent: sent)
        controller.present(picker, animated: true, completion: nil)
        return true
    }

    /// The picker of a forward of `entries`, forwardable and here: the chats of the list of chats, a group with topics
    /// asking for its place (GRP-16); Send goes to every chat chosen, such a group into the place chosen for it, and
    /// says so over `host`; the one chat chosen opens, on that place.
    static func forwardPicker(_ entries: [Picked], manager: OCTManager, host: UIView?, ended: (() -> Void)? = nil,
                              sent: (() -> Void)? = nil) -> ForwardPicker {
        let all = targets(manager: manager)
        var byId: [String: Target] = [:]
        var tiles: [String: (style: AirTileView.Style, photo: UIImage?)] = [:]
        for target in all {
            byId[target.chat.id] = target
            tiles[target.chat.id] = target.tile
        }
        return ForwardPicker(title: String(localized: "air_forward_title"),
                             chats: all.map { $0.chat },
                             tiles: tiles,
                             people: people(of: all),
                             submanagerObjects: manager.objects,
                             privateOf: privateGroup(of: entries),
                             asksPlace: { asksPlace($0, targets: byId, groups: manager.groups) },
                             placesOf: { places(of: $0, targets: byId, manager: manager) },
                             chosen: { chats, comment in
                                 let result = send(entries, to: chats, comment: comment, targets: byId,
                                                   manager: manager, late: toldLate)
                                 let opened = result.open.flatMap { byId[$0] }.flatMap { resolve($0, manager: manager) }
                                 // KHANDAQ (GRP-16): a group with topics opens on the place it went into.
                                 let place = result.open.flatMap { id in chats.first { $0.id == id } }?.place
                                 told(result, opening: opened, at: place, in: host)
                                 sent?()
                                 ended?()
                             },
                             left: ended)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 8): whether a tap on `chat` asks for its place: a group
    /// with topics (ForumTopicScreens.hasTopics), here and not left.
    static func asksPlace(_ chat: ForwardTargets.Chat, targets: [String: Target], groups: OCTSubmanagerGroups) -> Bool {
        guard chat.kind == .group, let group = targets[chat.id]?.octChat, !group.isInvalidated else {
            return false
        }
        return ForumTopicScreens.hasTopics(group, groups: groups)
    }

    /// The places the group of `chat` offers in the sheet its tap opens (ForwardPicker.Place.places); none for a chat
    /// that is no group here.
    static func places(of chat: ForwardTargets.Chat, targets: [String: Target],
                       manager: OCTManager) -> [ForwardPicker.Place] {
        guard chat.kind == .group, let group = targets[chat.id]?.octChat, !group.isInvalidated else {
            return []
        }
        return ForwardPicker.Place.places(of: group, groups: manager.groups, objects: manager.objects)
    }

    /// KHANDAQ (16.12.2026, docs/MESSAGE-MENU.md version 2, section 2.2): Save to Saved Messages of the menu of a
    /// message: what Send of the picker keeps in Saved Messages alone, without the picker, under the same header (the
    /// files copied off the main thread by its path of Saved Messages). The person stays in the chat; a toast says it
    /// is saved, or, in the words of Forward, that a message deleted meanwhile was not or that a file is not here. No
    /// sound and nothing over the wire. False when nothing was kept.
    @discardableResult
    static func saveToSaved(_ picked: [Picked], from controller: UIViewController) -> Bool {
        guard let manager = toxManager else {
            return false
        }
        let entries = forwardable(picked)
        guard !entries.isEmpty else {
            return false
        }
        guard filesHere(entries, manager: manager) else {
            AirToast.show(String(localized: "air_forward_files_away"), in: controller.view)
            return false
        }
        guard let chat = manager.objects.getOrCreateSavedMessagesChat(), !chat.isInvalidated else {
            return false
        }
        let id = chat.uniqueIdentifier ?? savedMessagesId
        let saved = ForwardTargets.Chat(id: id, kind: .saved, title: String(localized: "saved_messages_title"),
                                        pinned: true, pinIndex: 0, latestMs: 0, refusal: "", gone: .none)
        let target = Target(chat: saved, tile: (.saved, nil), octChat: chat, friend: nil)
        let result = send(entries, to: [saved], comment: "", targets: [id: target], manager: manager, late: toldLate)
        let text = savedToastText(result)
        guard !text.isEmpty, let host = controller.view.window ?? AppDelegate.shared.window else {
            return result.open != nil
        }
        if result.held {
            AirToast.show(text, actionTitle: String(localized: "alert_ok"), seconds: 24 * 3600, in: host, action: {})
        }
        else {
            AirToast.show(text, in: host)
        }
        return result.open != nil
    }

    /// The words of the toast after Save to Saved Messages: "Saved to Saved Messages" once Saved Messages took
    /// something, over what Forward says of a message deleted meanwhile or of a part that did not go.
    static func savedToastText(_ result: ForwardTargets.Result) -> String {
        let more = toastText(result)
        guard result.open != nil else {
            return more
        }
        let saved = String(localized: "air_msg_saved_to_saved")
        return more.isEmpty ? saved : saved + "\n" + more
    }
}
