// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (redesign v2, C07 `calls`, COORDINATION 13a; on Android AirCallsPage, b6a5bb5f9): what a row of the Calls tab
/// shows, the call (AirCallsHistoryRows.Entry) with the person the chat list shows for it.
struct AirCallsPageRow: Equatable {
    let entry: AirCallsHistoryRows.Entry
    let person: AirContactPerson
}

/// The rows of the Calls tab out of the call entries the conversations keep, nothing stored and nothing written: the
/// calls with people (no group, no Saved Messages, none past the end of its auto-delete), at most
/// AirCallsHistoryRows.maxRows, newest first; a call with a person the profile does not hold is left out.
enum AirCallsPageReading {
    /// The call entries the conversations show.
    static var predicate: NSPredicate {
        return AutoDeleteSweeper.shown(NSPredicate(format: "messageCall != nil"))
    }

    /// The people by their key, as the chat list and the Contacts tab show them.
    static func people(_ people: [AirContactPerson]) -> [String: AirContactPerson] {
        var byKey: [String: AirContactPerson] = [:]
        for person in people {
            byKey[person.publicKey.uppercased()] = person
        }
        return byKey
    }

    /// The rows of `entries`, newest first, with their person; an entry whose person is not known is left out.
    static func rows(_ entries: [AirCallsHistoryRows.Entry], people: [String: AirContactPerson]) -> [AirCallsPageRow] {
        return AirCallsHistoryRows.rows(entries).compactMap { entry in
            people[entry.personKey.uppercased()].map { AirCallsPageRow(entry: entry, person: $0) }
        }
    }

    /// The entries of `messages` (call entries in the log's order) in the chats with one person: `personOf` gives the
    /// key of a chat's person, nil for a group, Saved Messages or a chat that is gone.
    static func entries(_ messages: Results<OCTMessageAbstract>, personOf: (String) -> String?) -> [AirCallsHistoryRows.Entry] {
        var entries: [AirCallsHistoryRows.Entry] = []
        let read = min(messages.count, AirCallsHistoryRows.maxRows * 2)
        for index in 0..<read {
            guard let message = messages.object(at: index), !message.isInvalidated, let call = message.messageCall,
                  let id = message.uniqueIdentifier, let key = personOf(message.chatUniqueIdentifier) else {
                continue
            }
            if let entry = AirCallsHistoryRows.entry(id: id, chatId: message.chatUniqueIdentifier, personKey: key,
                                                     date: message.date(), call: call,
                                                     outgoing: message.isOutgoing()) {
                entries.append(entry)
            }
        }
        return entries
    }
}

/// KHANDAQ (redesign v2, C07 `calls`; the kit's .km-person): a call in the Calls tab. The person as the chat list shows
/// them (the photo or the initials in their tone, the dot of someone online), under the name the glyph and the words of
/// the call, a missed one in the danger colour, glyph and words, the length after the app's separator, and the time it
/// ended at the end; under the words at the accessibility sizes. One button for VoiceOver: the name, the words, the
/// length, the time. A tap opens the conversation.
final class AirCallRow: UIControl {
    let row: AirCallsPageRow
    private let tile = AirTileView(side: KQSize.tileRow, initialsFont: KQFont.font(.label, weight: 600),
                                   cornerRadius: KQSize.tileRow * KQRatio.avatarCorner)
    private let dot = AirOnlineDot(ring: KQColor.surface, dot: AirOnlineDot.side(onTile: KQSize.tileRow))
    let nameLabel = AirKit.label(use: .personName, color: KQColor.ink, lines: 0)
    private let glyph = UIImageView()
    let wordsLabel = AirKit.label(use: .listSecondary, color: KQColor.ink2, lines: 0)
    let lengthLabel = AirKit.label(use: .listSecondary, color: KQColor.ink2)
    let timeLabel = AirKit.label(use: .listSecondary, color: KQColor.ink2)

    init(row: AirCallsPageRow, photo: UIImage?, time: String) {
        self.row = row
        super.init(frame: .zero)
        let person = row.person
        tile.configure(style: .person(initials: AirInitials.from(person.name), tone: person.tone), photo: photo)
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): no dot on somebody whose presence shows approximately.
        dot.isHidden = !person.reach.showsOnline
        nameLabel.text = person.name

        let entry = row.entry
        let danger = AirCallsHistoryRows.danger(entry)
        let ink = danger ? KQColor.danger : KQColor.ink2
        glyph.image = AirIcon.image(AirCallRow.glyphName(AirCallsHistoryRows.glyph(entry)), side: KQSize.iconSmall)
        glyph.tintColor = ink
        glyph.contentMode = .center
        glyph.setContentHuggingPriority(.required, for: .horizontal)
        wordsLabel.text = AirCallsHistoryRows.words(entry)
        wordsLabel.textColor = ink
        let length = AirCallsHistoryRows.length(entry)
        lengthLabel.text = AirCallsHistoryRows.lengthShown(entry)
        lengthLabel.isHidden = length == nil
        lengthLabel.font = KQFont.tabular(lengthLabel.font)
        lengthLabel.setContentHuggingPriority(.required, for: .horizontal)
        timeLabel.text = time
        timeLabel.font = KQFont.tabular(timeLabel.font)
        timeLabel.setContentHuggingPriority(.required, for: .horizontal)
        timeLabel.setContentCompressionResistancePriority(.required, for: .horizontal)

        // The words, then the length after the app's separator, whose spaces are the gap (as the kit and Android's
        // d9edd7003 write a call); VoiceOver hears the length alone (spoken).
        let line = UIStackView(arrangedSubviews: [glyph, wordsLabel, lengthLabel])
        line.axis = .horizontal
        line.alignment = .firstBaseline
        line.spacing = KQSpace.x6
        line.setCustomSpacing(KQSpace.x4, after: glyph)
        line.setCustomSpacing(0, after: wordsLabel)
        let texts = AirKit.column([nameLabel, line], spacing: KQSpace.x2)
        texts.alignment = .leading
        let large = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        if large {
            texts.addArrangedSubview(timeLabel)
        }
        let content = UIStackView(arrangedSubviews: large ? [tile, texts] : [tile, texts, timeLabel])
        content.axis = .horizontal
        content.alignment = .center
        content.spacing = KQSpace.x12
        content.isUserInteractionEnabled = false
        addSubview(content)
        addSubview(dot)
        tile.setContentHuggingPriority(.required, for: .horizontal)
        tile.setContentCompressionResistancePriority(.required, for: .horizontal)
        content.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpacing.rowBlock)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
        }
        dot.snp.makeConstraints {
            $0.size.equalTo(dot.outerSide)
            $0.trailing.bottom.equalTo(tile).offset(KQStroke.focus)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(AirSettingRow.minHeight)
        }
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = AirCallsHistoryRows.spoken(name: person.name, words: wordsLabel.text ?? "", length: length,
                                                        time: time)
        accessibilityIdentifier = "air.calls.row"
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : UIColor.clear
        }
    }

    /// The kit's glyph of a call: missed, incoming or outgoing (COORDINATION 16).
    static func glyphName(_ glyph: AirCallsHistoryRows.Glyph) -> String {
        switch glyph {
            case .missed:
                return "phone-missed"
            case .incoming:
                return "phone-incoming"
            case .outgoing:
                return "phone-outgoing"
        }
    }
}

/// KHANDAQ (redesign v2, C07 `calls`, COORDINATION 13a; on Android AirCallsPage, b6a5bb5f9): the root of the Calls tab.
/// The bar has the title at its leading side; under it the calls with people, newest first, under their day ("Today",
/// "Yesterday", the date), each day a card of rows with a hairline between two; "No calls yet" while there is none; the
/// bar's "+" places a new call (onNewCall). A
/// tap on a row opens the conversation (onOpenChat with the person's key). Nothing is stored for the page: it reads the
/// call entries the conversations keep, as they show them, and the people as the Contacts tab does, and follows both;
/// it reads again as it comes on the screen and as the app comes back, so a call that just ended is there.
final class AirCallsPage: AirScrollController {
    /// A row was tapped: the key of the person whose conversation opens.
    var onOpenChat: ((String) -> Void)?
    /// KHANDAQ (redesign v2, C07, as Android's 145651cb5): New call, the kit's "+" of the bar: the contact picker, then
    /// the conversation of the one chosen, which places an audio call as its own call button does.
    var onNewCall: (() -> Void)?

    private weak var objects: OCTSubmanagerObjects?
    private var calls: Results<OCTMessageAbstract>?
    private var friends: Results<OCTFriend>?
    private var chats: Results<OCTChat>?
    private var tokens: [RLMNotificationToken] = []
    private var foregroundObserver: NSObjectProtocol?
    private let empty = AirKit.note(AirCallsHistoryRows.emptyText())
    /// The rows on the page now, newest first.
    private(set) var shown: [AirCallsPageRow] = []

    init(objects: OCTSubmanagerObjects?) {
        self.objects = objects
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "air_settings_calls")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        tokens.forEach { $0.invalidate() }
        if let observer = foregroundObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.calls.screen"
        let newCall = UIBarButtonItem(image: AirIcon.image("plus"), style: .plain, target: self,
                                      action: #selector(newCallTapped))
        // Said by VoiceOver and shown on a long press at the accessibility sizes (the bar's large content).
        newCall.title = String(localized: "air_call_new")
        newCall.accessibilityLabel = String(localized: "air_call_new")
        newCall.accessibilityIdentifier = "air.calls.new"
        navigationItem.rightBarButtonItem = newCall
        empty.textAlignment = .center
        empty.accessibilityIdentifier = "air.calls.empty"
        if let objects = objects {
            let calls = objects.messages(predicate: AirCallsPageReading.predicate)
                .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
            let friends = objects.friends()
            let chats = objects.chats()
            self.calls = calls
            self.friends = friends
            self.chats = chats
            // Realm reads the results off the main thread and tells the page here; nothing is read while a row draws.
            tokens.append(calls.addNotificationBlock { [weak self] _ in
                self?.showCalls()
            })
            tokens.append(friends.addNotificationBlock { [weak self] _ in
                self?.showCalls()
            })
        }
        foregroundObserver = NotificationCenter.default.addObserver(forName: .UIApplicationWillEnterForeground, object: nil,
                                                                    queue: .main) { [weak self] _ in
            self?.showCalls()
        }
        showCalls()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        showCalls()
    }

    /// A tap on the tab while the page is in front: the page goes back to its top.
    func scrollToTop() {
        scroll.setContentOffset(CGPoint(x: 0, y: -scroll.adjustedContentInset.top), animated: true)
    }

    /// The calls by day, read again: nothing is drawn again when they did not change.
    func showCalls() {
        guard isViewLoaded else {
            return
        }
        let next = readRows()
        guard next != shown || column.arrangedSubviews.isEmpty else {
            return
        }
        shown = next
        column.arrangedSubviews.forEach { $0.removeFromSuperview() }
        guard !next.isEmpty else {
            addSection(nil, views: [empty])
            return
        }
        let clock = MessageClock.formatter()
        for day in AirCallsHistoryRows.days(next.map { $0.entry }) {
            let byId = Dictionary(next.map { ($0.entry.id, $0) }, uniquingKeysWith: { first, _ in first })
            let rows = day.entries.compactMap { entry -> AirCallRow? in
                guard let row = byId[entry.id] else {
                    return nil
                }
                let photo = row.person.avatarData.flatMap { UIImage(data: $0) }
                let view = AirCallRow(row: row, photo: photo, time: clock.string(from: entry.date))
                view.addTarget(self, action: #selector(rowTapped(_:)), for: .touchUpInside)
                return view
            }
            let heading = AirKit.label(use: .sectionHead, color: KQColor.ink2, lines: 0)
            heading.text = AirCallsHistoryRows.title(of: day)
            heading.accessibilityTraits = UIAccessibilityTraitHeader
            let section = addSection(nil, views: [heading], rows: rows)
            section.accessibilityIdentifier = "air.calls.day"
        }
    }

    private func readRows() -> [AirCallsPageRow] {
        guard let calls = calls, let friends = friends else {
            return []
        }
        var personOfChat: [String: String] = [:]
        if let chats = chats {
            for index in 0..<chats.count {
                guard let chat = chats.object(at: index), !chat.isInvalidated, !chat.isGroup, !chat.isSavedMessages,
                      let id = chat.uniqueIdentifier, let friend = chat.friends.firstObject() as? OCTFriend,
                      !friend.isInvalidated else {
                    continue
                }
                personOfChat[id] = friend.publicKey
            }
        }
        let entries = AirCallsPageReading.entries(calls) { personOfChat[$0] }
        let people = AirContactPerson.people(friends: friends, ownNode: AirSelfNetwork.state,
                                             now: Date().timeIntervalSince1970)
        return AirCallsPageReading.rows(entries, people: AirCallsPageReading.people(people))
    }

    @objc private func newCallTapped() {
        onNewCall?()
    }

    @objc private func rowTapped(_ row: AirCallRow) {
        onOpenChat?(row.row.person.publicKey)
    }
}
