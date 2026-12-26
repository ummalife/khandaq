// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 8): what the screen does at each step that follows the entries, on
/// the main thread, in the order GroupModerationSheet.proceed calls them.
protocol GroupModerationSteps: AnyObject {
    /// Ours by `01 42` (rule 9), then `then` once they went or could not.
    func deleteOwn(_ own: [OCTMessageAbstract], then: @escaping () -> Void)
    /// Step 4: the member of this key, in upper case, becomes an observer.
    func makeObserver(key: String)
    /// Step 5: the mail of Report, written from the message as it was before Continue.
    func report()
    /// A toast.
    func say(_ words: String)
    /// Continue made it all.
    func done()
    /// The entries could not be made, and nothing of rule 8 was done.
    func notDone()
}

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 2): the moderation sheet of a group's Delete, as Android's
 GroupModerationSheet. It opens in place of today's question where rule 6 holds: we are a founder or a moderator of the
 group, it is connected, and every message chosen is ours with its id or one of a member we may moderate that rule 18
 can name, one of them at least a member's; what goes with a message chosen (the caption under a photo or a video, the
 items of an album) goes by the same rules. It shows today's title, then, while the members' messages have one author,
 More actions with the boxes of rule 7, all off, then Continue in the danger colour and Cancel. Continue makes the
 entries: the deletion of each member's message with what goes with it, Delete all from, then the ban (rule 8, step 1);
 once they went, ours by `01 42`; once those went or could not, the removal of the banned author; then Make observer,
 the mail of Report and the toast of the ban. When the entries cannot be made, nothing of it is done, and a toast says
 why. objcTox makes and keeps the entries on the main thread, so the steps follow one another there.
 */
enum GroupModerationSheet {
    /// What the sheet offers for the rows chosen, and what Continue makes of them (rules 6 to 10).
    struct Offer {
        let sheet: OCTGroupModerationSheet
        /// How many messages the person chose: the count of the title.
        let chosen: Int
        /// The one author of the members' messages, in upper case; nil for several (rule 10).
        let author: String?
        /// The author's name as the group's log names them (docs/NAMES.md), for the boxes and the toast of the ban;
        /// empty for several.
        let name: String
        /// Every member's row, the ones chosen and what goes with them, in their order.
        let members: [OCTMessageAbstract]
        /// Our own rows among them, which go by `01 42` (rule 9).
        let own: [OCTMessageAbstract]
        /// The member's message that Report sends: the one chosen, when one is; else nil.
        let reported: OCTMessageAbstract?

        func offers(_ box: String) -> Bool {
            return sheet.boxes.contains(box)
        }
    }

    /// The boxes as they stand when Continue is tapped (rule 7).
    struct Ticks {
        var report = false
        var deleteAll = false
        private(set) var ban = false
        var observer = false

        /// Make observer goes off with Ban on, as a ban removes them, and stays off until it is turned on again.
        mutating func setBan(_ on: Bool) {
            ban = on
            if on {
                observer = false
            }
        }

        /// Make observer can be turned on: not while Ban is on (rule 7).
        var observerOffered: Bool {
            return !ban
        }
    }

    /// Today's title (docs/MESSAGE-MENU.md 2.2), by how many the person chose.
    static func title(chosen: Int) -> String {
        return chosen <= 1 ? String(localized: "air_delete_message_question")
            : String(localized: "air_delete_messages_question", chosen)
    }

    /**
     Rule 6: what the sheet offers for `rows`, the first `chosen` of them the ones chosen and the rest what goes with
     them; nil where the sheet does not open and today's question asks.
     */
    static func offer(rows: [OCTMessageAbstract], chosen: Int, chat: OCTChat,
                      groups: OCTSubmanagerGroups) -> Offer? {
        guard chosen > 0, chosen <= rows.count, !chat.isInvalidated else {
            return nil
        }
        let ourRole = groups.selfRole(in: chat).rawValue
        var picked: [OCTGroupModerationSheetMessage] = []
        var members: [OCTMessageAbstract] = []
        var own: [OCTMessageAbstract] = []
        for (index, row) in rows.enumerated() {
            guard !row.isInvalidated else {
                return nil
            }
            let message = sheetMessage(of: row, chat: chat, groups: groups)
            if index < chosen {
                picked.append(message)
            }
            else if message.isPrivate || !message.named
                        || (message.author != nil && !OCTGroupModeration.mayModerate(actor: ourRole, target: message.role)) {
                // What goes with a message chosen goes by the same rules: one that cannot is today's question.
                return nil
            }
            if message.author == nil {
                own.append(row)
            }
            else {
                members.append(row)
            }
        }
        guard let sheet = OCTGroupModeration.sheet(connected: groups.isGroupConnected(for: chat), ourRole: ourRole,
                                                   messages: picked) else {
            return nil
        }
        let author = sheet.authors.count == 1 ? sheet.authors.first : nil
        var name = ""
        if let author = author {
            let written = members.first { authorKey(of: $0) == author }
                .flatMap { AirGroupTranscript.peerName(of: $0, in: chat, groups: groups) }
            name = written ?? NameDisplay.member(raw: nil, publicKey: author, peerId: nil)
        }
        let first = rows.first
        let reported = chosen == 1 && first?.isOutgoing() == false ? first : nil
        return Offer(sheet: sheet, chosen: chosen, author: author, name: name, members: members, own: own,
                     reported: reported)
    }

    /// Rule 8, step 1: the entries of Continue, in their order.
    static func action(_ offer: Offer, _ ticks: Ticks) -> OCTGroupModerationAction {
        let action = OCTGroupModerationAction()
        for row in offer.members where !row.isInvalidated {
            guard let author = authorKey(of: row) else {
                continue
            }
            if let file = row.messageFile {
                let fileId = OCTGroupModeration.fileAnchor(hex: file.groupMsgIdHashHex) ?? Data()
                action.deleteFile(author: author, fileId: fileId)
            }
            else if let text = row.messageText {
                action.deleteText(author: author, textId: UInt32(bitPattern: text.messageId))
            }
        }
        if let author = offer.author, offer.offers(kOCTGroupModerationBoxDeleteAll), ticks.deleteAll {
            action.purge(author: author)
        }
        if let author = offer.author, offer.offers(kOCTGroupModerationBoxBan), ticks.ban {
            action.ban(author: author)
        }
        return action
    }

    /**
     Continue, rule 8 in its order: the entries; once they went, ours by `01 42`; once those went or could not, the
     removal of the banned author; then the rest. When the entries cannot be made, nothing of it is done, with the words
     of why.
     */
    static func proceed(_ offer: Offer, _ ticks: Ticks, chat: OCTChat, groups: OCTSubmanagerGroups,
                        steps: GroupModerationSteps) {
        let action = self.action(offer, ticks)
        let result: OCTGroupModerationActionResult = chat.isInvalidated ? .notAllowed
            : groups.groupModerate(action, in: chat)
        guard result == .done else {
            steps.say(notDoneWords(result) ?? String(localized: "air_group_moderation_not_done"))
            steps.notDone()
            return
        }
        let bans = offer.author != nil && offer.offers(kOCTGroupModerationBoxBan) && ticks.ban
        // Step 3 waits for the end of step 2, whether ours went or not: only entries not made stop rule 8.
        let removal = {
            if bans, !chat.isInvalidated {
                groups.groupModerationRemoveBanned(action, in: chat)
            }
            rest(offer, ticks, steps: steps)
        }
        let own = offer.own.filter { !$0.isInvalidated }
        if own.isEmpty {
            removal()
        }
        else {
            steps.deleteOwn(own, then: removal)
        }
    }

    /// Rule 8: why the entries could not be made: the group not connected now in today's words, else "Not done. Try
    /// again."; nil when they were.
    static func notDoneWords(_ result: OCTGroupModerationActionResult) -> String? {
        switch result {
            case .done:
                return nil
            case .notConnected:
                return String(localized: "group_error_disconnected")
            case .notAllowed, .failed:
                return String(localized: "air_group_moderation_not_done")
            @unknown default:
                return String(localized: "air_group_moderation_not_done")
        }
    }

    /// Rules 43 and 44: the toast of a Ban or an Unban, the name isolated (docs/NAMES.md 6.2), or why not.
    static func banWords(_ result: OCTGroupModerationActionResult, ban: Bool, name: String) -> String {
        guard result == .done else {
            return notDoneWords(result) ?? String(localized: "air_group_moderation_not_done")
        }
        return String(localized: ban ? "air_group_moderation_banned_toast" : "air_group_moderation_unbanned_toast",
                      NameDisplay.isolate(name))
    }

    /// Rule 8, steps 4 and 5, then the toast of the ban.
    private static func rest(_ offer: Offer, _ ticks: Ticks, steps: GroupModerationSteps) {
        if let author = offer.author, offer.offers(kOCTGroupModerationBoxMakeObserver), ticks.observer, !ticks.ban {
            steps.makeObserver(key: author)
        }
        if offer.offers(kOCTGroupModerationBoxReport), ticks.report {
            steps.report()
        }
        if offer.author != nil, offer.offers(kOCTGroupModerationBoxBan), ticks.ban {
            steps.say(banWords(.done, ban: true, name: offer.name))
        }
        steps.done()
    }

    /// A row of the sheet as rule 6 reads it: ours, or a member's with their role and whether toxcore lists them.
    private static func sheetMessage(of row: OCTMessageAbstract, chat: OCTChat,
                                     groups: OCTSubmanagerGroups) -> OCTGroupModerationSheetMessage {
        let isPrivate = row.groupPrivateMessage
        if row.isOutgoing() {
            return OCTGroupModerationSheetMessage(author: nil, role: kOCTGroupModerationRoleNone, listed: true,
                                                  named: named(row), isPrivate: isPrivate)
        }
        guard let author = authorKey(of: row) else {
            // No key to name it by: no entry can (rule 18).
            return OCTGroupModerationSheetMessage(author: "", role: kOCTGroupModerationRoleNone, listed: false,
                                                  named: false, isPrivate: isPrivate)
        }
        return OCTGroupModerationSheetMessage(author: author, role: groups.groupModerationRole(ofMember: author, in: chat),
                                              listed: groups.groupModerationLists(member: author, in: chat),
                                              named: named(row), isPrivate: isPrivate)
    }

    /// The key a member's row kept of its author when it came (AirGroupTranscript.authorKey), in upper case; nil when it
    /// is not 64 hex digits.
    private static func authorKey(of row: OCTMessageAbstract) -> String? {
        let key = AirGroupTranscript.authorKey(of: row).uppercased()
        return OCTGroupPhoto.isChatId(key) ? key : nil
    }

    /// Rule 18 can name it: a text whose id is not 0, a file with its 32-byte id, not all zeros.
    private static func named(_ row: OCTMessageAbstract) -> Bool {
        if let file = row.messageFile {
            return OCTGroupModeration.fileAnchor(hex: file.groupMsgIdHashHex) != nil
        }
        if let text = row.messageText {
            return text.messageId != 0
        }
        return false
    }
}

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 7): the sheet as the kit draws a weighty step, from below: today's title,
 More actions and its boxes on a card, all off (Make observer off and grey while Ban is on), Continue in the danger
 colour, and Cancel. Continue closes the sheet and then acts; Cancel or a swipe closes it.
 */
final class GroupModerationSheetController: UIViewController, UIAdaptivePresentationControllerDelegate {
    let offer: GroupModerationSheet.Offer
    private(set) var ticks = GroupModerationSheet.Ticks()
    private let perform: (GroupModerationSheet.Ticks) -> Void
    private let cancelled: () -> Void
    private var ended = false
    private let scroll = UIScrollView()
    private let stack = AirKit.column([], spacing: KQSpace.x14)
    private let titleLabel = AirKit.label(.display, color: KQColor.ink, lines: 0)
    private var headingLabel: UILabel?
    private var rows: [(box: String, row: AirSettingRow)] = []
    private(set) var continueButton: AirButton!
    private(set) var cancelButton: AirQuietButton!

    init(offer: GroupModerationSheet.Offer, perform: @escaping (GroupModerationSheet.Ticks) -> Void,
         cancelled: @escaping () -> Void) {
        self.offer = offer
        self.perform = perform
        self.cancelled = cancelled
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .pageSheet
        if let sheet = sheetPresentationController {
            sheet.prefersGrabberVisible = true
            sheet.preferredCornerRadius = KQRadius.sheetPhone
            if #available(iOS 16.0, *) {
                sheet.detents = [.custom { [weak self] context in
                    return min(self?.fittingHeight() ?? context.maximumDetentValue, context.maximumDetentValue)
                }]
            }
            else {
                sheet.detents = [.medium(), .large()]
            }
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The title: "Delete this message?", or of N messages.
    var titleText: String? {
        return titleLabel.text
    }

    /// More actions, over the boxes; nil without boxes.
    var headingText: String? {
        return headingLabel?.text
    }

    /// The words of the boxes, in their order.
    var boxTitles: [String] {
        return rows.map { $0.row.titleLabel.text ?? "" }
    }

    /// The row of a box (kOCTGroupModerationBoxReport and the others); nil for one the sheet does not offer.
    func box(_ box: String) -> AirSettingRow? {
        return rows.first { $0.box == box }?.row
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.bg
        view.accessibilityIdentifier = "air.group.moderation.sheet"
        presentationController?.delegate = self

        titleLabel.text = GroupModerationSheet.title(chosen: offer.chosen)
        titleLabel.textAlignment = .center
        titleLabel.accessibilityTraits = UIAccessibilityTraitHeader
        stack.addArrangedSubview(titleLabel)

        let boxes = offer.sheet.boxes
        if !boxes.isEmpty {
            let heading = AirKit.heading(String(localized: "air_group_moderation_more_actions"))
            stack.addArrangedSubview(heading)
            headingLabel = heading
            let card = AirKit.card()
            let column = AirKit.column([], spacing: 0)
            column.alignment = .fill
            for box in boxes {
                guard let words = words(of: box) else {
                    continue
                }
                let row = AirSettingRow.toggle(title: words, isOn: false,
                                               identifier: "air.group.moderation.box." + box) { [weak self] on in
                    self?.turned(box, on: on)
                }
                rows.append((box, row))
                column.addArrangedSubview(row)
            }
            AirKit.addRowHairlines(rows.map { $0.row })
            card.addSubview(column)
            column.snp.makeConstraints {
                $0.edges.equalToSuperview()
            }
            stack.addArrangedSubview(card)
        }

        let continueButton = AirButton(style: .dangerFill, title: String(localized: "air_group_moderation_continue"))
        continueButton.accessibilityIdentifier = "air.group.moderation.continue"
        continueButton.addTarget(self, action: #selector(continueTapped), for: .touchUpInside)
        stack.addArrangedSubview(continueButton)
        let cancelButton = AirQuietButton(title: String(localized: "alert_cancel"))
        cancelButton.accessibilityIdentifier = "air.group.moderation.cancel"
        cancelButton.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        let cancelRow = UIView()
        cancelRow.addSubview(cancelButton)
        cancelButton.snp.makeConstraints {
            $0.centerX.equalToSuperview()
            $0.top.bottom.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        stack.addArrangedSubview(cancelRow)
        self.continueButton = continueButton
        self.cancelButton = cancelButton

        view.addSubview(scroll)
        scroll.alwaysBounceVertical = false
        scroll.snp.makeConstraints {
            $0.edges.equalTo(view.safeAreaLayoutGuide)
        }
        scroll.addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x24)
            $0.bottom.equalToSuperview().offset(-KQSpace.x16)
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x16)
            $0.width.equalTo(scroll.frameLayoutGuide).offset(-2 * KQSpace.x16)
        }
    }

    /// The height the sheet asks for: its column with its margins (a detent leaves out the bottom of the safe area).
    func fittingHeight() -> CGFloat {
        loadViewIfNeeded()
        let width = view.bounds.width > 0 ? view.bounds.width : UIScreen.main.bounds.width
        let size = stack.systemLayoutSizeFitting(CGSize(width: width - 2 * KQSpace.x16,
                                                        height: UILayoutFittingCompressedSize.height),
                                                 withHorizontalFittingPriority: .required,
                                                 verticalFittingPriority: .fittingSizeLevel)
        return KQSpace.x24 + ceil(size.height) + KQSpace.x16
    }

    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        let cancelled = self.cancelled
        end {
            cancelled()
        }
    }

    /// The words of a box, the author's name isolated (docs/NAMES.md 6.2).
    private func words(of box: String) -> String? {
        switch box {
            case kOCTGroupModerationBoxReport:
                return String(localized: "chat_report_action")
            case kOCTGroupModerationBoxDeleteAll:
                return String(localized: "air_group_moderation_delete_all_from", NameDisplay.isolate(offer.name))
            case kOCTGroupModerationBoxBan:
                return String(localized: "air_group_moderation_ban_who", NameDisplay.isolate(offer.name))
            case kOCTGroupModerationBoxMakeObserver:
                return String(localized: "group_role_make_observer")
            default:
                return nil
        }
    }

    private func turned(_ box: String, on: Bool) {
        switch box {
            case kOCTGroupModerationBoxReport:
                ticks.report = on
            case kOCTGroupModerationBoxDeleteAll:
                ticks.deleteAll = on
            case kOCTGroupModerationBoxBan:
                ticks.setBan(on)
                offWhileBan()
            case kOCTGroupModerationBoxMakeObserver:
                ticks.observer = on && ticks.observerOffered
            default:
                break
        }
    }

    /// Make observer, off and grey while Ban is on (rule 7).
    private func offWhileBan() {
        guard let row = box(kOCTGroupModerationBoxMakeObserver), let toggle = row.accessorySwitch else {
            return
        }
        let offered = ticks.observerOffered
        if !offered {
            toggle.setOn(false, animated: true)
        }
        toggle.isEnabled = offered
        row.isEnabled = offered
        row.alpha = offered ? 1 : 0.4
    }

    @objc private func continueTapped() {
        let ticks = self.ticks
        let perform = self.perform
        end {
            perform(ticks)
        }
    }

    @objc private func cancelTapped() {
        let cancelled = self.cancelled
        end {
            cancelled()
        }
    }

    /// Closes the sheet once, then `then`; at once where the sheet was never shown.
    private func end(_ then: @escaping () -> Void) {
        guard !ended else {
            return
        }
        ended = true
        guard presentingViewController != nil, !isBeingDismissed else {
            then()
            return
        }
        dismiss(animated: true, completion: then)
    }
}

extension ChatGroupController {
    /**
     KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 6): the moderation sheet in place of today's question of Delete, for
     `rows`, the first `chosen` of them the ones the person chose; false where it does not open. A sheet of the kit, as
     its confirmation card is. `ended` once Continue made it all.
     */
    func presentModerationSheet(rows: [OCTMessageAbstract], chosen: Int, ended: (() -> Void)? = nil) -> Bool {
        guard let groups = submanagerGroups,
              let offer = GroupModerationSheet.offer(rows: rows, chosen: chosen, chat: chat, groups: groups) else {
            return false
        }
        // The mail of Report, from the message as it was (rule 7): Continue deletes it.
        let mail = offer.reported.map { GroupReport(chat: chat, message: $0, groups: groups) }
        let sheet = GroupModerationSheetController(offer: offer, perform: { [weak self] ticks in
            guard let self = self, let groups = self.submanagerGroups, !self.chat.isInvalidated else {
                return
            }
            let steps = ChatGroupModerationSteps(screen: self, mail: mail, ended: ended)
            GroupModerationSheet.proceed(offer, ticks, chat: self.chat, groups: groups, steps: steps)
        }, cancelled: {})
        present(sheet, animated: true, completion: nil)
        return true
    }
}

/// The steps of rule 8 on the screen of the group.
private final class ChatGroupModerationSteps: GroupModerationSteps {
    private weak var screen: ChatGroupController?
    private let mail: GroupReport?
    private let ended: (() -> Void)?

    init(screen: ChatGroupController, mail: GroupReport?, ended: (() -> Void)?) {
        self.screen = screen
        self.mail = mail
        self.ended = ended
    }

    func deleteOwn(_ own: [OCTMessageAbstract], then: @escaping () -> Void) {
        // Ours go by 01 42, as Delete for everyone sends them (rule 9); the entries took the members'.
        if let screen = screen, let groups = screen.submanagerGroups {
            for row in own where !row.isInvalidated {
                groups.deleteGroupMessage(forBoth: row, in: screen.chat)
            }
        }
        then()
    }

    func makeObserver(key: String) {
        guard let screen = screen, let groups = screen.submanagerGroups, !screen.chat.isInvalidated else {
            return
        }
        guard let peer = AirGroupMembers.peer(key: key, peerId: 0, in: screen.chat, submanagerGroups: groups) else {
            say(String(localized: "group_role_set_failed"))
            return
        }
        do {
            try groups.setPeerRole(.observer, peerId: UInt32(bitPattern: peer.peerId), in: screen.chat)
        }
        catch {
            say(String(localized: "group_role_set_failed"))
        }
    }

    func report() {
        guard let screen = screen, let mail = mail else {
            return
        }
        mail.present(from: screen)
    }

    func say(_ words: String) {
        guard let screen = screen else {
            return
        }
        AirToast.show(words, in: screen.view, above: screen.groupToastAnchor)
    }

    func done() {
        ended?()
    }

    func notDone() {
        // Nothing of rule 8 was made: the person's choice stays as it was, and the toast said why.
    }
}
