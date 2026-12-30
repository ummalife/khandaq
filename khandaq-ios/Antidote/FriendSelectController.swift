// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

protocol FriendSelectControllerDelegate: class {
    func friendSelectController(_ controller: FriendSelectController, didSelectFriend friend: OCTFriend)
    func friendSelectControllerCancel(_ controller: FriendSelectController)
}

/// A list to choose a contact or a group from, as a sheet over the tabs. KHANDAQ (21.12.2026): a swipe down is a Cancel
/// too, as of the app's other sheets, and `list` hears of it; nobody did before.
enum AirPickSheet {
    static func around(_ list: UIViewController & UIAdaptivePresentationControllerDelegate) -> UIViewController {
        let sheet = KhandaqNavigationController(rootViewController: list)
        sheet.modalPresentationStyle = .pageSheet
        sheet.sheetPresentationController?.prefersGrabberVisible = true
        sheet.presentationController?.delegate = list
        return sheet
    }

    /// KHANDAQ (22.12.2026): the page of a list to choose from, the contacts' and the groups' alike: the kit's search
    /// field at the top, 8 under the bar and 8 over the list, at the edges of the page and on a wider screen in the
    /// column of a page in its middle; the list on the page with no separator of the system's, its rows as high as their
    /// words; and why it lists nothing, at its top.
    static func lay(search: AirSearchField, table: UITableView, note: UILabel, in view: UIView) {
        view.backgroundColor = KQColor.bg
        table.register(AirPersonPickCell.self, forCellReuseIdentifier: AirPersonPickCell.reuseId)
        table.rowHeight = UITableViewAutomaticDimension
        table.estimatedRowHeight = KQSize.tileRow + 2 * KQSpacing.rowBlock
        table.separatorStyle = .none
        table.backgroundColor = .clear
        table.keyboardDismissMode = .onDrag
        table.contentInset.bottom = KQSpacing.page
        note.textAlignment = .center

        view.addSubview(table)
        view.addSubview(search)
        view.addSubview(note)
        search.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x8)
            $0.centerX.equalTo(view.safeAreaLayoutGuide)
            // The edges of the page, and on a wider screen the column of a page in its middle, as the rows.
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpacing.page).priority(999)
            $0.width.lessThanOrEqualTo(KQSize.textMeasure)
        }
        table.snp.makeConstraints {
            $0.top.equalTo(search.snp.bottom).offset(KQSpace.x8)
            $0.leading.trailing.bottom.equalToSuperview()
        }
        note.snp.makeConstraints {
            $0.top.equalTo(table).offset(KQSpace.x24)
            $0.leading.trailing.equalTo(search)
        }
    }

    /// The list ends above the keyboard: `change` is the keyboard's notification, `view` the page of the list.
    static func fit(_ table: UITableView, in view: UIView, to change: Notification) {
        guard let frame = (change.userInfo?[UIKeyboardFrameEndUserInfoKey] as? NSValue)?.cgRectValue else {
            return
        }
        let top = view.convert(frame, from: nil).minY
        let covered = change.name == .UIKeyboardWillHide ? 0 : max(0, view.bounds.maxY - top - view.safeAreaInsets.bottom)
        table.contentInset.bottom = covered + KQSpacing.page
        table.scrollIndicatorInsets.bottom = covered
    }
}

/// KHANDAQ (redesign v2, C07 New call; on Android FriendSelectSingleActivity.read_rows): a contact of a list to choose one
/// from: what their row says, and what their place goes by as the list opens.
struct AirPickPerson: Equatable {
    let person: AirContactPerson
    /// Their link is up, whatever our own node is doing; the row itself says nothing of it while our node is away.
    let isConnected: Bool
    /// Muted for good; a mute for a while moves nobody.
    let isMutedForGood: Bool
    /// When they were last seen, in seconds since 1970, by the time their row goes by; 0 for somebody never seen.
    let lastSeen: TimeInterval
    /// KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rules 5 and 8): their presence shows approximately
    /// (OnlineSeenNow.contact), whatever our own node is doing: neither their place nor their row tells whether they are
    /// connected, and they come after the others, by name.
    var isApproximate = false

    /// The contacts of the profile, with a conversation or without one.
    static func people(friends: Results<OCTFriend>, ownNode: AirNetworkState = AirSelfNetwork.state,
                       now: TimeInterval = Date().timeIntervalSince1970) -> [AirPickPerson] {
        let store = AirLocalStore.shared
        let people = AirContactPerson.people(friends: friends, ownNode: ownNode, now: now)
        return zip(friends.allObjects(), people).map { friend, person in
            let asked = store.askedAt(publicKey: friend.publicKey)?.timeIntervalSince1970 ?? 0
            let approximate = OnlineSeenNow.contact(friend)
            // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): nothing of them heard since a return.
            let checking = ReturnCheck.shared.friendChecking(friend.friendNumber)
            return AirPickPerson(person: person,
                                 isConnected: !approximate && !checking && friend.connectionStatus != .none,
                                 isMutedForGood: ChatMute.isForever(store.mutedUntil(contactKey: friend.publicKey)),
                                 lastSeen: approximate ? 0 : (friend.lastSeenOnlineInterval > 0 ? friend.lastSeenOnlineInterval : asked),
                                 isApproximate: approximate)
        }
    }

    /// The order a list opens with, Android's: who is online first; among them, and among the rest, a contact muted for
    /// good after the others; then the one seen last first. Who is online is seen now, all alike. Ties by name. KHANDAQ
    /// (PRS-02): those whose presence shows approximately after all of them, by name.
    static func opening(_ people: [AirPickPerson], language: String = AppLanguage.current) -> [AirPickPerson] {
        let locale = Locale(identifier: language)
        return people.sorted { first, second in
            if first.isApproximate != second.isApproximate {
                return second.isApproximate
            }
            if first.isApproximate {
                return AirContactPerson.precedes(first.person, second.person, locale: locale)
            }
            if first.isConnected != second.isConnected {
                return first.isConnected
            }
            if first.isMutedForGood != second.isMutedForGood {
                return second.isMutedForGood
            }
            if !first.isConnected && first.lastSeen != second.lastSeen {
                return first.lastSeen > second.lastSeen
            }
            return AirContactPerson.precedes(first.person, second.person, locale: locale)
        }
    }

    /// A list to choose from keeps its rows where they stand while it is open (docs/DESIGN-online-badge.md 12.6, rule 6):
    /// the contacts of `standing` keep their places, those new to it come after them.
    static func arranged(_ people: [AirPickPerson], keeping standing: [AirPickPerson]) -> [AirPickPerson] {
        let now = Dictionary(people.map { ($0.person.publicKey, $0) }, uniquingKeysWith: { first, _ in first })
        let stood = Set(standing.map { $0.person.publicKey })
        return standing.compactMap { now[$0.person.publicKey] }
            + opening(people.filter { !stood.contains($0.person.publicKey) })
    }
}

/// KHANDAQ (redesign v2, C07; on Android FriendSelectSingleActivity): the contacts to choose one from, for New call of the
/// Calls tab and for a file opened in Khandaq (Send to contact). The kit's search field stays at the top of the page;
/// under it the contacts stand on one card, a hairline between two. The order is the one the list opened with
/// (AirPickPerson.opening): who comes online or goes says so where they stand, so no row moves under the finger. A tap
/// hands the contact on, once; Cancel and a swipe down leave the list.
final class FriendSelectController: UIViewController {
    weak var delegate: FriendSelectControllerDelegate?

    var userInfo: AnyObject?

    let search = AirSearchField(placeholder: String(localized: "air_invite_search"))
    let table = UITableView(frame: .zero, style: .plain)
    /// Why there is nobody to choose.
    let note = AirKit.note("")
    /// The rows, in their order: the contacts the search finds.
    private(set) var shown: [AirContactPerson] = []

    private let friends: Results<OCTFriend>
    /// Every contact, in the order they stand in while the list is open.
    private var people: [AirPickPerson] = []
    /// The photos of the rows, kept while their bytes stay the same.
    private var photos: [String: (data: Data, image: UIImage)] = [:]
    private var friendsToken: RLMNotificationToken?
    private var networkObserver: NSObjectProtocol?
    private var refreshTimer: Timer?
    /// A contact was handed on or the list was left: it answers once.
    private var answered = false

    init(submanagerObjects: OCTSubmanagerObjects, userInfo: AnyObject? = nil) {
        self.userInfo = userInfo
        friends = submanagerObjects.friends()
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
        friendsToken?.invalidate()
        refreshTimer?.invalidate()
        if let observer = networkObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        NotificationCenter.default.removeObserver(self)
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.pick.screen"

        search.accessibilityIdentifier = "air.pick.search"
        search.onChange = { [weak self] _ in
            self?.showRows()
        }
        table.accessibilityIdentifier = "air.pick.list"
        table.dataSource = self
        table.delegate = self
        note.accessibilityIdentifier = "air.pick.nobody"
        AirPickSheet.lay(search: search, table: table, note: note, in: view)

        friendsToken = friends.addNotificationBlock { [weak self] _ in
            self?.follow()
        }
        let center = NotificationCenter.default
        networkObserver = center.addObserver(forName: AirSelfNetwork.didChange, object: nil, queue: .main) { [weak self] _ in
            self?.follow()
        }
        center.addObserver(self, selector: #selector(keyboardChanged(_:)), name: .UIKeyboardWillChangeFrame, object: nil)
        center.addObserver(self, selector: #selector(keyboardChanged(_:)), name: .UIKeyboardWillHide, object: nil)
        follow()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        follow()
        refreshTimer?.invalidate()
        // "5 min ago" grows older while the list is open; nothing runs while it is away.
        refreshTimer = Timer.scheduledTimer(withTimeInterval: AirContactsPage.refreshInterval, repeats: true) { [weak self] _ in
            self?.follow()
        }
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        refreshTimer?.invalidate()
        refreshTimer = nil
    }

    @objc func cancelButtonPressed() {
        leave()
    }

    private func leave() {
        guard !answered else {
            return
        }
        answered = true
        view.endEditing(true)
        delegate?.friendSelectControllerCancel(self)
    }

    /// The list ends above the keyboard.
    @objc private func keyboardChanged(_ change: Notification) {
        AirPickSheet.fit(table, in: view, to: change)
    }
}

// MARK: - What it shows

private extension FriendSelectController {
    /// The contacts as they are now, each in the place they stand in.
    func follow() {
        people = AirPickPerson.arranged(AirPickPerson.people(friends: friends), keeping: people)
        showRows()
    }

    /// The rows of the contacts the search finds. While they are the same contacts, one who changed says so in their own
    /// row, and no other is drawn again.
    func showRows() {
        let next = people.map { $0.person }.filter { ForwardTargets.titleMatches($0.name, query: search.text) }
        let before = shown
        shown = next
        search.isHidden = people.isEmpty
        note.text = String(localized: people.isEmpty ? "air_invite_no_contacts" : "air_invite_nobody_found")
        note.isHidden = !next.isEmpty
        guard before.map({ $0.publicKey }) == next.map({ $0.publicKey }) else {
            table.reloadData()
            return
        }
        var needsHeights = false
        for case let row as AirPersonPickCell in table.visibleCells {
            guard let index = table.indexPath(for: row)?.row, index < next.count, row.person != next[index] else {
                continue
            }
            row.show(next[index], photo: photo(of: next[index]), animated: true)
            needsHeights = needsHeights || !row.fitsItsHeight
        }
        // The words under a name came, went or took another line: at a large text size the row has another height.
        if needsHeights {
            UIView.performWithoutAnimation {
                table.beginUpdates()
                table.endUpdates()
            }
        }
    }

    func photo(of person: AirContactPerson) -> UIImage? {
        guard let data = person.avatarData else {
            return nil
        }
        if let kept = photos[person.publicKey], kept.data == data {
            return kept.image
        }
        let image = UIImage(data: data)
        photos[person.publicKey] = image.map { (data: data, image: $0) }
        return image
    }
}

extension FriendSelectController: UIAdaptivePresentationControllerDelegate {
    /// Swiped away: it leaves as Cancel does.
    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        leave()
    }
}

extension FriendSelectController: UITableViewDataSource, UITableViewDelegate {
    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return shown.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: AirPersonPickCell.reuseId, for: indexPath)
        if let row = cell as? AirPersonPickCell, indexPath.row < shown.count {
            let person = shown[indexPath.row]
            row.show(person, photo: photo(of: person), animated: false)
            row.place(at: indexPath.row, of: shown.count)
        }
        return cell
    }

    /// The table makes a row ahead of its turn and keeps one that left the screen for a while: such a row missed what
    /// changed since (showRows).
    func tableView(_ tableView: UITableView, willDisplay cell: UITableViewCell, forRowAt indexPath: IndexPath) {
        guard let row = cell as? AirPersonPickCell, indexPath.row < shown.count, row.person != shown[indexPath.row] else {
            return
        }
        row.show(shown[indexPath.row], photo: photo(of: shown[indexPath.row]), animated: false)
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: false)
        guard !answered, indexPath.row < shown.count else {
            return
        }
        // Nobody to hand on when the contact went since the rows were drawn.
        let key = shown[indexPath.row].publicKey
        guard let friend = friends.objects(with: NSPredicate(format: "publicKey == %@", key)).object(at: 0) else {
            return
        }
        answered = true
        view.endEditing(true)
        delegate?.friendSelectController(self, didSelectFriend: friend)
    }
}

/// KHANDAQ (redesign v2, C07; on Android friend_select_single_single_list_item_view_custom): a contact to choose at a tap,
/// the kit's row of a person on the card of the list: the tile of a row (44) 14 in with the dot of somebody online, the
/// name, and under it the reach in the words of the lists, online in the live colour, by either link; nothing of it while
/// our own node is not online. The rows draw the card between them: its corners on the first and the last, the kit's rule
/// over every row but the first. VoiceOver reads the name, then the words. KHANDAQ (22.12.2026): a group to choose
/// (GroupSelectController) stands on the same row, its topic in the place of the words and no dot.
final class AirPersonPickCell: UITableViewCell {
    static let reuseId = "AirPersonPickCell"

    private(set) var person: AirContactPerson?
    let plate = UIView()
    private let tile = AirTileView(side: KQSize.tileRow)
    let onlineDot = AirOnlineDot(ring: KQColor.surface, dot: AirOnlineDot.side(onTile: KQSize.tileRow))
    let nameLabel = AirKit.label(use: .personName, color: KQColor.ink, lines: 2)
    let reachLabel = AirKit.label(.caption, color: KQColor.ink2, lines: 2)

    override init(style: UITableViewCellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)
        backgroundColor = .clear
        selectionStyle = .none
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityIdentifier = "air.pick.person"
        plate.backgroundColor = KQColor.surface
        plate.layer.cornerCurve = .continuous

        let texts = AirKit.column([nameLabel, reachLabel], spacing: KQSpace.x2)
        let row = UIStackView(arrangedSubviews: [tile, texts])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpacing.rowGap
        contentView.addSubview(plate)
        plate.addSubview(row)
        plate.addSubview(onlineDot)
        plate.snp.makeConstraints {
            $0.top.bottom.centerX.equalToSuperview()
            // The edges of the page, held stronger than a long name pulls, and at most the column of a page.
            $0.leading.equalToSuperview().offset(KQSpacing.page).priority(999)
            $0.width.lessThanOrEqualTo(KQSize.textMeasure)
        }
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
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func setHighlighted(_ highlighted: Bool, animated: Bool) {
        super.setHighlighted(highlighted, animated: animated)
        plate.backgroundColor = highlighted ? KQColor.selected : KQColor.surface
    }

    /// `animated`: the row showed the same contact already, so the dot comes or goes with its fade.
    func show(_ person: AirContactPerson, photo: UIImage?, animated: Bool) {
        self.person = person
        let style: AirTileView.Style = person.reach == .pending ? .pending
            : .person(initials: AirInitials.from(person.name), tone: person.tone)
        tile.configure(style: style, photo: photo)
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): no dot, and the approximate words, of somebody whose
        // presence shows approximately.
        onlineDot.show(person.reach.showsOnline, animated: animated)
        nameLabel.text = person.name
        let words = AirPersonPickCell.words(for: person.reach)
        reachLabel.text = words
        reachLabel.textColor = person.reach.showsOnline ? KQColor.live : KQColor.ink2
        reachLabel.isHidden = words.isEmpty
        accessibilityLabel = person.name
        accessibilityValue = words
    }

    /// A group: its tile or its photo, its name, and its topic under it in ink-2 while it has one.
    func show(group title: String, topic: String, tile style: AirTileView.Style, photo: UIImage?) {
        person = nil
        tile.configure(style: style, photo: photo)
        onlineDot.show(false, animated: false)
        nameLabel.text = title
        reachLabel.text = topic
        reachLabel.textColor = KQColor.ink2
        reachLabel.isHidden = topic.isEmpty
        accessibilityLabel = title
        accessibilityValue = topic.isEmpty ? nil : topic
    }

    /// The corners of the card and the rule over the row, by its place among the `count` rows.
    func place(at index: Int, of count: Int) {
        var corners: CACornerMask = []
        if index == 0 {
            corners.formUnion([.layerMinXMinYCorner, .layerMaxXMinYCorner])
        }
        if index == count - 1 {
            corners.formUnion([.layerMinXMaxYCorner, .layerMaxXMaxYCorner])
        }
        plate.layer.maskedCorners = corners
        plate.layer.cornerRadius = corners.isEmpty ? 0 : KQRadius.cardPhone
        AirRowHairline.rule(plate).show(at: index)
    }

    /// Whether the row still has the height its words need.
    var fitsItsHeight: Bool {
        let needed = systemLayoutSizeFitting(CGSize(width: bounds.width, height: 0), withHorizontalFittingPriority: .required,
                                             verticalFittingPriority: .fittingSizeLevel).height
        return abs(needed - bounds.height) < 1
    }

    /// Online by either link, else how long ago they were seen, as the chat list says it (AirRowCell.reachText).
    static func words(for reach: AirReach) -> String {
        return reach.showsOnline ? String(localized: "air_reach_live") : AirRowCell.reachText(reach)
    }
}
