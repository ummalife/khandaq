// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// KHANDAQ (C04, 22.12.2026; docs/DESIGN-emoji.md 5): the tabs of the emoji panel, as the Android picker has them
/// (vanniktech's EmojiView): the recents, then the categories of its set in their order.
enum EmojiCategory: Int, CaseIterable {
    case recent
    case smileysAndPeople
    case animalsAndNature
    case foodAndDrink
    case activities
    case travelAndPlaces
    case objects
    case symbols
    case flags

    /// The categories of the set, the recents left out.
    static let ofTheSet = allCases.filter { $0 != .recent }

    /// The glyph of its tab, from the kit's set: the kit's own tabs for the recents (clock), the people (hand, its
    /// Gestures), nature (leaf), food (apple) and travel (tent); the nearest of the set for the others, which has no
    /// ball, lamp or flag.
    var icon: String {
        switch self {
            case .recent:
                return "clock"
            case .smileysAndPeople:
                return "hand"
            case .animalsAndNature:
                return "leaf"
            case .foodAndDrink:
                return "apple"
            case .activities:
                return "weight"
            case .travelAndPlaces:
                return "tent"
            case .objects:
                return "box"
            case .symbols:
                return "heart"
            case .flags:
                return "globe"
        }
    }

    /// Its name: what VoiceOver says for its tab, and the title over the recents while there are none.
    var title: String {
        switch self {
            case .recent:
                return String(localized: "air_emoji_recent")
            case .smileysAndPeople:
                return String(localized: "air_emoji_smileys")
            case .animalsAndNature:
                return String(localized: "air_emoji_animals")
            case .foodAndDrink:
                return String(localized: "air_emoji_food")
            case .activities:
                return String(localized: "air_emoji_activities")
            case .travelAndPlaces:
                return String(localized: "air_emoji_travel")
            case .objects:
                return String(localized: "air_emoji_objects")
            case .symbols:
                return String(localized: "air_emoji_symbols")
            case .flags:
                return String(localized: "air_emoji_flags")
        }
    }

    /// The name of its tab and its page for the tests: air.emoji.tab.<name>, air.emoji.page.<name>.
    var name: String {
        return String(describing: self)
    }
}

/// KHANDAQ (C04, 22.12.2026; docs/DESIGN-emoji.md 5): the emoji the panel can offer, by category: the set of the
/// Android picker (EmojiSetTables, written from tools/emoji/sources), without its skin tones, which iOS does not offer.
enum EmojiSet {
    /// Every emoji of each category of the set, in its order, before the rules.
    static let categories: [[String]] = EmojiSetTables.categories.map { text in
        return text.split(whereSeparator: { $0 == " " || $0 == "\n" }).map(String.init)
    }

    /// Every emoji of `category` before the rules; none for the recents.
    static func all(_ category: EmojiCategory) -> [String] {
        guard category != .recent else {
            return []
        }
        return categories[category.rawValue - 1]
    }

    /// What the panel offers of `category`: what the rules offer, with Hide emoji of living beings as
    /// `hidingLivingBeings`.
    static func offered(_ category: EmojiCategory, hidingLivingBeings: Bool) -> [String] {
        return all(category).filter { EmojiRules.offered($0, hidingLivingBeings: hidingLivingBeings) }
    }
}

/// KHANDAQ (C04, 22.12.2026; docs/DESIGN-emoji.md 5): the emoji a person picked last in the panel of the composer, the
/// newest first, each once, at most `limit` (vanniktech's RecentEmojiManager on Android keeps 40). They are kept in the
/// profile's own settings (ProfileSettings, in its encrypted database): on this device only, apart for each space,
/// erased with the profile, never in Export profile's backup (it carries the look of ProfileSettings alone, and a
/// restore makes them anew); nothing of them goes to UserDefaults. A pick from the list of a reaction adds nothing, as on
/// Android.
final class EmojiRecents {
    static let limit = 40

    private static weak var openObjects: OCTSubmanagerObjects?

    private let read: () -> [String]
    private let write: ([String]) -> Void

    init(read: @escaping () -> [String], write: @escaping ([String]) -> Void) {
        self.read = read
        self.write = write
    }

    /// The recents of the profile `objects` belongs to; none once it is closed.
    static func of(_ objects: OCTSubmanagerObjects) -> EmojiRecents {
        return EmojiRecents(read: { [weak objects] in
            return objects?.getProfileSettings().emojiRecents ?? []
        }, write: { [weak objects] recents in
            guard let objects = objects else {
                return
            }
            let settings = objects.getProfileSettings()
            settings.emojiRecents = recents
            objects.saveProfileSettings(settings)
        })
    }

    /// The recents of the profile whose session runs: its own, each space's in its own database.
    static var current: EmojiRecents? {
        return openObjects.map { EmojiRecents.of($0) }
    }

    /// A session starts (RunningCoordinator): the panels keep the recents of its profile.
    static func open(_ objects: OCTSubmanagerObjects) {
        openObjects = objects
    }

    /// Another space opens (SpaceSingletons): nothing of the one that closed stays at hand.
    static func forget() {
        openObjects = nil
    }

    /// The recents as they are kept, the newest first.
    var emojis: [String] {
        return read()
    }

    /// `emoji` was picked: it comes first.
    func used(_ emoji: String) {
        write(EmojiRecents.adding(emoji, to: read()))
    }

    /// `recents` with `emoji` first and nowhere else, at most `limit`.
    static func adding(_ emoji: String, to recents: [String]) -> [String] {
        return Array(([emoji] + recents.filter { $0 != emoji }).prefix(limit))
    }
}

/// KHANDAQ (#15; redesign v2, C04, the kit's emoji panel; 22.12.2026 the categories and the recents, as the Android
/// picker): the panel of the composer, as the field's inputView (iOS gives an app no way to the emoji of the system's
/// keyboard), and the full list of a reaction (`forReaction`). The emoji stand over a row of tabs: the recents and the
/// eight categories of the set, the backspace at their end in the composer. A tab or a swipe sideways goes to its page,
/// which scrolls down; the column by the width, 44 points each. It opens on the recents, or on the first category while
/// there are none, and keeps its page after that (vanniktech's EmojiView). What it offers is what the rules offer with
/// the setting, read again each time it comes into a window, the recents too; the recents shown do not move while
/// their page is shown, and the list of a reaction adds nothing to them.
final class EmojiKeyboardView: UIView, UICollectionViewDataSource, UICollectionViewDelegateFlowLayout {
    var onPick: ((String) -> Void)?
    var onBackspace: (() -> Void)?
    /// The recents of the profile, read when the panel comes into a window; nil: none.
    var recents: EmojiRecents? = EmojiRecents.current

    /// The height of a row of emoji (the kit's target).
    static let rowHeight = KQSize.targetIos
    /// The row of tabs.
    static let barHeight = KQSize.tabsIos
    /// Around the emoji of a page, as the kit's .mm-emojis.
    static let gridInsets = UIEdgeInsets(top: KQSpace.x4, left: KQSpace.x10, bottom: KQSpace.x4, right: KQSpace.x10)
    /// The panel of the composer, as tall as before the tabs.
    static let composerHeight: CGFloat = 260

    /// The height of a panel that shows `rows` rows of emoji over its tabs.
    static func height(rows: CGFloat) -> CGFloat {
        return gridInsets.top + rows * rowHeight + barHeight
    }

    /// The emoji across a page `width` wide: as many of 44 as the width takes, at least one.
    static func columns(width: CGFloat) -> Int {
        let room = width - gridInsets.left - gridInsets.right
        return max(1, Int((room / rowHeight).rounded(.down)))
    }

    /// Whether it is the list of a reaction: no backspace, and a pick adds nothing to the recents.
    let forReaction: Bool
    /// What each page offers now, in the order of the tabs; the recents as their page shows them.
    private(set) var pages: [[String]]
    /// The page shown.
    private(set) var current: EmojiCategory = .smileysAndPeople

    /// Every emoji the categories offer now, in their order: the recents left out.
    var emojis: [String] {
        return EmojiCategory.ofTheSet.flatMap { pages[$0.rawValue] }
    }

    /// The pages side by side, one shown at a time.
    let pager = UIScrollView()
    private var grids: [UICollectionView] = []
    private let bar = UIView()
    private let tabRow = UIStackView()
    private var tabs: [EmojiBarButton] = []
    private let backspaceButton: EmojiBarButton
    /// Whether the page to open on was chosen: once, the first time the panel came into a window.
    private var opened = false
    /// The pages whose emoji are given to their grid: the one shown and those beside it.
    private var loaded = Set<EmojiCategory>()
    private var laidOut = CGSize.zero
    private var laidOutRightToLeft = false
    /// While the pages are placed by the panel rather than by a finger: their scroll says nothing of the page shown.
    private var placing = false
    /// The height of the empty recents for a width and a text size, measured once.
    private var emptyHeight: (width: CGFloat, size: UIContentSizeCategory, height: CGFloat)?

    /// `forReaction`: the panel of a reaction, which picks one emoji: no backspace.
    init(theme: Theme, forReaction: Bool = false) {
        self.forReaction = forReaction
        let hiding = EmojiShown.hidesLivingBeings
        pages = EmojiCategory.allCases.map {
            EmojiKeyboardView.offered($0, hidingLivingBeings: hiding, forReaction: forReaction)
        }
        backspaceButton = EmojiBarButton(icon: "delete", title: String(localized: "pin_delete"),
                                         identifier: "air.emoji.backspace")

        super.init(frame: CGRect(x: 0, y: 0, width: UIScreen.main.bounds.width, height: EmojiKeyboardView.composerHeight))

        autoresizingMask = [.flexibleWidth, .flexibleHeight]
        // KHANDAQ (redesign v2, C04, the kit's emoji panel, mockup emoji): the panel on bg, its tabs on sunken, in
        // ink-2 and the open one in accent on the selected ground, each a target of 44.
        backgroundColor = KQColor.bg

        pager.isPagingEnabled = true
        pager.showsHorizontalScrollIndicator = false
        pager.showsVerticalScrollIndicator = false
        pager.alwaysBounceVertical = false
        pager.scrollsToTop = false
        pager.contentInsetAdjustmentBehavior = .never
        pager.delegate = self
        pager.accessibilityIdentifier = "air.emoji.pager"
        addSubview(pager)

        for category in EmojiCategory.allCases {
            let layout = UICollectionViewFlowLayout()
            layout.scrollDirection = .vertical
            layout.minimumInteritemSpacing = 0
            layout.minimumLineSpacing = 0
            layout.sectionInset = EmojiKeyboardView.gridInsets
            layout.itemSize = CGSize(width: EmojiKeyboardView.rowHeight, height: EmojiKeyboardView.rowHeight)
            let grid = UICollectionView(frame: .zero, collectionViewLayout: layout)
            grid.tag = category.rawValue
            grid.backgroundColor = .clear
            grid.alwaysBounceVertical = true
            grid.scrollsToTop = false
            grid.contentInsetAdjustmentBehavior = .never
            grid.dataSource = self
            grid.delegate = self
            grid.register(EmojiCell.self, forCellWithReuseIdentifier: EmojiCell.reuseId)
            grid.register(EmojiRecentsEmpty.self, forSupplementaryViewOfKind: UICollectionElementKindSectionHeader,
                          withReuseIdentifier: EmojiRecentsEmpty.reuseId)
            grid.accessibilityIdentifier = "air.emoji.page." + category.name
            pager.addSubview(grid)
            grids.append(grid)
        }

        bar.backgroundColor = KQColor.sunken
        bar.accessibilityIdentifier = "air.emoji.bar"
        addSubview(bar)

        tabRow.axis = .horizontal
        tabRow.distribution = .fillEqually
        tabRow.alignment = .center
        bar.addSubview(tabRow)
        for category in EmojiCategory.allCases {
            let tab = EmojiBarButton(icon: category.icon, title: category.title,
                                     identifier: "air.emoji.tab." + category.name)
            tab.tag = category.rawValue
            tab.addTarget(self, action: #selector(tabTapped(_:)), for: .touchUpInside)
            tabRow.addArrangedSubview(tab)
            tabs.append(tab)
        }
        backspaceButton.addTarget(self, action: #selector(backspaceTapped), for: .touchUpInside)
        if !forReaction {
            tabRow.addArrangedSubview(backspaceButton)
        }

        bar.snp.makeConstraints {
            $0.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(safeAreaLayoutGuide.snp.bottom)
            $0.height.equalTo(EmojiKeyboardView.barHeight)
        }
        tabRow.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(EmojiKeyboardView.gridInsets.left)
            $0.trailing.equalToSuperview().offset(-EmojiKeyboardView.gridInsets.right)
            $0.top.bottom.equalToSuperview()
        }
        for button in tabRow.arrangedSubviews {
            button.snp.makeConstraints {
                $0.height.equalTo(KQSize.targetIos)
            }
        }
        pager.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(bar.snp.top)
        }
        showCurrent()
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The grid of `category`'s page.
    func grid(of category: EmojiCategory) -> UICollectionView {
        return grids[category.rawValue]
    }

    /// Goes to the page of `category` at once, as a tap on its tab does.
    func show(_ category: EmojiCategory) {
        if category == .recent {
            reloadRecents()
        }
        setCurrent(category)
        placePager()
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil {
            refresh()
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let size = pager.bounds.size
        guard size.width > 0, size.height > 0 else {
            return
        }
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        let item = itemSize(width: size.width)
        placing = true
        defer {
            placing = false
        }
        for grid in grids {
            let place = rightToLeft ? grids.count - 1 - grid.tag : grid.tag
            let frame = CGRect(x: CGFloat(place) * size.width, y: 0, width: size.width, height: size.height)
            if grid.frame != frame {
                grid.frame = frame
            }
            if let layout = grid.collectionViewLayout as? UICollectionViewFlowLayout, layout.itemSize != item {
                layout.itemSize = item
                layout.invalidateLayout()
            }
        }
        pager.contentSize = CGSize(width: size.width * CGFloat(grids.count), height: size.height)
        if laidOut != size || laidOutRightToLeft != rightToLeft {
            // The emoji of a page run from its start: from the right once the panel is turned.
            if laidOutRightToLeft != rightToLeft {
                grids.forEach { $0.collectionViewLayout.invalidateLayout() }
            }
            laidOut = size
            laidOutRightToLeft = rightToLeft
            placePager()
        }
    }

    // MARK: Pages

    /// What the rules offer now, the recents among it, and the page to open on the first time.
    private func refresh() {
        let hiding = EmojiShown.hidesLivingBeings
        for category in EmojiCategory.ofTheSet {
            pages[category.rawValue] = EmojiKeyboardView.offered(category, hidingLivingBeings: hiding,
                                                                 forReaction: forReaction)
        }
        pages[EmojiCategory.recent.rawValue] = offeredRecents()
        if !opened {
            opened = true
            let first = EmojiCategory.ofTheSet.first { !pages[$0.rawValue].isEmpty } ?? .smileysAndPeople
            current = pages[EmojiCategory.recent.rawValue].isEmpty ? first : .recent
        }
        loaded = []
        showCurrent()
        grids.forEach { $0.reloadData() }
        placePager()
    }

    /// What a page offers: the rules' emoji; the list of a reaction only those a reaction packet carries, of at most 16
    /// bytes (MSG-45, D13; docs/QUICK-REACTION.md 11): a pick of a longer one went nowhere.
    private static func offered(_ category: EmojiCategory, hidingLivingBeings: Bool, forReaction: Bool) -> [String] {
        let offered = EmojiSet.offered(category, hidingLivingBeings: hidingLivingBeings)
        return forReaction ? offered.filter { QuickReaction.carried($0) } : offered
    }

    /// The recents the rules offer now, of those the set holds, in their order.
    private func offeredRecents() -> [String] {
        guard let recents = recents?.emojis, !recents.isEmpty else {
            return []
        }
        let offered = Set(emojis)
        return recents.filter { offered.contains($0) }
    }

    private func reloadRecents() {
        pages[EmojiCategory.recent.rawValue] = offeredRecents()
        grids[EmojiCategory.recent.rawValue].reloadData()
    }

    private func setCurrent(_ category: EmojiCategory) {
        guard category != current || loaded.isEmpty else {
            return
        }
        current = category
        showCurrent()
    }

    /// The tab of the page shown marked, and that page and those beside it given their emoji.
    private func showCurrent() {
        for tab in tabs {
            tab.isCurrent = tab.tag == current.rawValue
        }
        let near = [current.rawValue - 1, current.rawValue, current.rawValue + 1].compactMap { EmojiCategory(rawValue: $0) }
        for category in near where !loaded.contains(category) {
            loaded.insert(category)
            grids[category.rawValue].reloadData()
        }
    }

    private func pageOffset(of category: EmojiCategory) -> CGFloat {
        let place = laidOutRightToLeft ? grids.count - 1 - category.rawValue : category.rawValue
        return CGFloat(place) * pager.bounds.width
    }

    private func placePager() {
        guard pager.bounds.width > 0 else {
            return
        }
        let was = placing
        placing = true
        pager.setContentOffset(CGPoint(x: pageOffset(of: current), y: 0), animated: false)
        placing = was
    }

    private func itemSize(width: CGFloat) -> CGSize {
        let room = width - EmojiKeyboardView.gridInsets.left - EmojiKeyboardView.gridInsets.right
        let scale = window?.screen.scale ?? UIScreen.main.scale
        let side = (room / CGFloat(EmojiKeyboardView.columns(width: width)) * scale).rounded(.down) / scale
        return CGSize(width: side, height: EmojiKeyboardView.rowHeight)
    }

    @objc private func tabTapped(_ sender: UIControl) {
        guard let category = EmojiCategory(rawValue: sender.tag) else {
            return
        }
        show(category)
    }

    @objc private func backspaceTapped() {
        onBackspace?()
    }

    private func picked(_ emoji: String) {
        if !forReaction {
            recents?.used(emoji)
            // The page of the recents takes the pick when it is not the one shown: its emoji do not move under a finger.
            if current != .recent {
                reloadRecents()
            }
        }
        onPick?(emoji)
    }

    // MARK: UIScrollViewDelegate

    func scrollViewDidScroll(_ scrollView: UIScrollView) {
        guard scrollView === pager, !placing, pager.bounds.width > 0, laidOut.width > 0 else {
            return
        }
        let place = Int((pager.contentOffset.x / pager.bounds.width).rounded())
        let index = laidOutRightToLeft ? grids.count - 1 - place : place
        if let category = EmojiCategory(rawValue: index), category != current {
            setCurrent(category)
        }
    }

    // MARK: UICollectionViewDataSource

    func collectionView(_ collectionView: UICollectionView, numberOfItemsInSection section: Int) -> Int {
        guard let category = EmojiCategory(rawValue: collectionView.tag), loaded.contains(category) else {
            return 0
        }
        return pages[category.rawValue].count
    }

    func collectionView(_ collectionView: UICollectionView, cellForItemAt indexPath: IndexPath) -> UICollectionViewCell {
        let cell = collectionView.dequeueReusableCell(withReuseIdentifier: EmojiCell.reuseId, for: indexPath) as! EmojiCell
        cell.emoji = emoji(at: indexPath, in: collectionView)
        return cell
    }

    func collectionView(_ collectionView: UICollectionView, viewForSupplementaryElementOfKind kind: String,
                        at indexPath: IndexPath) -> UICollectionReusableView {
        let view = collectionView.dequeueReusableSupplementaryView(ofKind: kind, withReuseIdentifier: EmojiRecentsEmpty.reuseId,
                                                                   for: indexPath)
        if let empty = view as? EmojiRecentsEmpty {
            empty.onAction = { [weak self] in
                guard let self = self else {
                    return
                }
                self.show(EmojiCategory.ofTheSet.first { !self.pages[$0.rawValue].isEmpty } ?? .smileysAndPeople)
            }
        }
        return view
    }

    // MARK: UICollectionViewDelegateFlowLayout

    func collectionView(_ collectionView: UICollectionView, layout collectionViewLayout: UICollectionViewLayout,
                        referenceSizeForHeaderInSection section: Int) -> CGSize {
        guard collectionView.tag == EmojiCategory.recent.rawValue, loaded.contains(.recent),
              pages[EmojiCategory.recent.rawValue].isEmpty, collectionView.bounds.width > 0 else {
            return .zero
        }
        let width = collectionView.bounds.width
        let size = traitCollection.preferredContentSizeCategory
        if let known = emptyHeight, known.width == width, known.size == size {
            return CGSize(width: width, height: known.height)
        }
        let height = EmojiRecentsEmpty.height(width: width)
        emptyHeight = (width, size, height)
        return CGSize(width: width, height: height)
    }

    func collectionView(_ collectionView: UICollectionView, didSelectItemAt indexPath: IndexPath) {
        guard let emoji = emoji(at: indexPath, in: collectionView) else {
            return
        }
        picked(emoji)
    }

    private func emoji(at indexPath: IndexPath, in collectionView: UICollectionView) -> String? {
        guard let category = EmojiCategory(rawValue: collectionView.tag), indexPath.item < pages[category.rawValue].count else {
            return nil
        }
        return pages[category.rawValue][indexPath.item]
    }
}

/// A button of the row of tabs: the kit's glyph in a target of 44, in ink-2; the tab of the page shown in accent on
/// the selected ground, as the kit's .mm-tabs .mm-current.
private final class EmojiBarButton: UIControl {
    private let iconView = UIImageView()

    init(icon: String, title: String, identifier: String) {
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = title
        accessibilityIdentifier = identifier
        layer.cornerRadius = KQRadius.buttonIos
        layer.cornerCurve = .continuous

        iconView.image = AirIcon.image(icon)
        iconView.contentMode = .scaleAspectFit
        iconView.tintColor = KQColor.ink2
        iconView.isUserInteractionEnabled = false
        addSubview(iconView)
        iconView.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(KQSize.icon)
        }
        // At the accessibility text sizes a long press shows the glyph and its name large.
        AirLargeContent.show(on: self, title: title, image: iconView.image)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The tab of the page shown.
    var isCurrent = false {
        didSet {
            applyLook()
            accessibilityTraits = isCurrent ? UIAccessibilityTraitButton | UIAccessibilityTraitSelected
                : UIAccessibilityTraitButton
        }
    }

    override var isHighlighted: Bool {
        didSet {
            applyLook()
        }
    }

    private func applyLook() {
        backgroundColor = isCurrent || isHighlighted ? KQColor.selected : .clear
        iconView.tintColor = isCurrent ? KQColor.accent : (isHighlighted ? KQColor.ink : KQColor.ink2)
    }
}

/// An emoji of a page: a button for VoiceOver, which says its name.
private final class EmojiCell: UICollectionViewCell {
    static let reuseId = "EmojiCell"
    let label = UILabel()

    var emoji: String? {
        didSet {
            label.text = emoji
            accessibilityLabel = emoji
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        // The kit's 26 points (.mm-emojis .mm-btn).
        label.font = UIFont.systemFont(ofSize: 26)
        label.textAlignment = .center
        contentView.addSubview(label)
        label.snp.makeConstraints { $0.edges.equalToSuperview() }
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

/// The page of the recents while there are none: the kit's empty state of the panel (Recent, "You have not used emoji
/// yet.", All emoji, which goes to the first category), without its badge, for which a panel has no room.
private final class EmojiRecentsEmpty: UICollectionReusableView {
    static let reuseId = "EmojiRecentsEmpty"
    var onAction: (() -> Void)?

    private let empty = EmojiRecentsEmpty.made()

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "air.emoji.recent.empty"
        empty.onAction = { [weak self] in
            self?.onAction?()
        }
        addSubview(empty)
        empty.snp.makeConstraints { $0.edges.equalToSuperview() }
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    private static func made() -> AirEmptyView {
        let view = AirEmptyView(title: EmojiCategory.recent.title, body: String(localized: "air_emoji_recent_empty"),
                                action: String(localized: "air_emoji_all"), glyph: EmojiCategory.recent.icon)
        view.badge.isHidden = true
        return view
    }

    /// Its height in a page `width` wide, at the text size of the app.
    static func height(width: CGFloat) -> CGFloat {
        let fitting = made().systemLayoutSizeFitting(CGSize(width: width, height: UILayoutFittingCompressedSize.height),
                                                     withHorizontalFittingPriority: .required,
                                                     verticalFittingPriority: .fittingSizeLevel)
        return ceil(fitting.height)
    }
}
