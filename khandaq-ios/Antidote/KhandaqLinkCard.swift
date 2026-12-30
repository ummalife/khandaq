// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

/// KHANDAQ (links, task 11): the one way a contact request goes, from New contact and from the card of a link
/// (docs/LINKS.md §7): objcTox's sendFriendRequest, as New contact has always sent it. Never
/// resendFriendRequestToAddress, which deletes the friend and adds it again.
enum AirContactRequest {
    /// The message that goes with a request when none was typed.
    static func message(typed: String) -> String {
        let text = typed.trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty ? String(localized: "add_contact_default_message_text") : text
    }

    /// Nil once the request went; the words of the refusal otherwise (toxcore's limits stay as they are).
    static func send(toAddress address: String, message: String, friends: OCTSubmanagerFriends) -> String? {
        do {
            try friends.sendFriendRequest(toAddress: address, message: message)
            return nil
        }
        catch let error as NSError {
            return OCTToxErrorFriendAdd(rawValue: error.code)?.strings().message ?? String(localized: "error_internal_message")
        }
    }
}

/// What the card of a person's link shows: the name, where it comes from, the status line and the one action.
struct AirLinkCardModel: Equatable {
    let target: KhandaqLink.Target
    let card: KhandaqLinkRoute.Card
    /// Plain text, in a label of its own.
    let name: String
    /// The name is the one the link gives: "Name given in the link" goes under it.
    let nameIsFromLink: Bool
    let status: String?

    /// `ownName`: the profile's name; `localName`: the name this device gives the contact, "" for none.
    static func make(target: KhandaqLink.Target, card: KhandaqLinkRoute.Card, ownName: String, localName: String) -> AirLinkCardModel {
        // "Contact #A1B2C3": the label of the key every screen names a nameless contact by (docs/NAMES.md §5.2).
        let fallback = NameDisplay.contact(nickname: nil, name: nil, publicKey: target.publicKey)
        var name: String
        var fromLink = false
        switch card.nameFrom {
            case .own:
                name = ownName.isEmpty ? String(localized: "air_you") : ownName
            case .local:
                name = localName.isEmpty ? fallback : localName
            case .link:
                let shown = target.displayName
                fromLink = !shown.isEmpty
                name = shown.isEmpty ? fallback : shown
        }
        return AirLinkCardModel(target: target, card: card, name: name, nameIsFromLink: fromLink, status: status(of: card.state))
    }

    static func status(of state: KhandaqLinkRoute.CardState) -> String? {
        switch state {
            case .selfLink:
                return String(localized: "link_card_status_self")
            case .blocked:
                return String(localized: "link_card_status_blocked")
            case .requestSent:
                return String(localized: "link_card_status_request_sent")
            case .requestReceived:
                return String(localized: "link_card_status_request_received")
            case .contact, .notContact, .member, .notMember:
                return nil
        }
    }

    /// The words on the button of the card's action.
    var actionTitle: String? {
        guard let action = card.actions.first else {
            return nil
        }
        switch action {
            case .unblock:
                return String(localized: "link_card_unblock")
            case .openChat:
                return String(localized: card.state == .contact ? "link_card_send_message" : "link_card_open_chat")
            case .acceptRequest:
                return String(localized: "link_card_accept")
            case .addContact:
                return String(localized: "link_card_add")
            case .openGroup, .joinGroup:
                // A group link opens the join sheet (ChatsTabCoordinator.joinGroupFromExternal), not this card.
                return nil
        }
    }
}

protocol AirLinkCardDelegate: class {
    /// The card as the profile sees the target now; `relation` forces one (the request that has just gone).
    func linkCardModel(for target: KhandaqLink.Target, relation: KhandaqLinkRoute.Relation?) -> AirLinkCardModel
    /// Does what was tapped. `done` gets the words of a refusal, nil once it is done.
    func linkCard(_ card: AirLinkCardController, perform action: KhandaqLinkRoute.Action, done: @escaping (String?) -> Void)
    func linkCardClose(_ card: AirLinkCardController)
}

/// The card of a person's link (docs/LINKS.md §7): the name (the link's, labelled as such, or the contact's), the
/// key label, what the profile knows of them, and the one action, which happens only on a tap. The button takes no
/// tap from the first until the answer; after "Add to contacts" the card turns into "request sent", so a second tap
/// cannot send again, and a button that has just taken a new action lets the rest of a double tap pass.
final class AirLinkCardController: AirScrollController {
    /// A tap this soon after the button took a new action is the second half of a double tap, not a choice of it.
    static let settleSeconds: TimeInterval = 0.6
    /// KHANDAQ (APP-13 i13, docs/SPOKEN.md section 4, the third way): what tells VoiceOver that the button took another
    /// name under its focus; the tests listen here, as for ChatVoiceMessageView.post.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }
    /// Whether VoiceOver's focus stands on `view`; the tests say where it stands.
    static var isFocused: (UIView) -> Bool = { view in
        return view.accessibilityElementIsFocused()
    }

    weak var delegate: AirLinkCardDelegate?
    private(set) var model: AirLinkCardModel
    /// The time the settling is measured in (the tests set it).
    var clock: () -> TimeInterval = { CACurrentMediaTime() }

    private let nameLabel = AirKit.label(.heading, color: KQColor.ink, lines: 0)
    private let fromLinkLabel = AirKit.note(String(localized: "link_card_name_from_link"))
    private let keyLabel = AirKit.label(.mono, color: KQColor.ink2, lines: 1)
    private let statusLabel = AirKit.body("")
    private let actionButton = AirButton(style: .ink, title: "")
    private let actionNote = AirFieldNote(hint: nil)
    private let idButton = AirQuietButton(title: String(localized: "link_card_show_id"), color: KQColor.ink)
    private let idLabel = AirKit.label(.mono, color: KQColor.ink, lines: 0)
    private var isPerforming = false
    private var settledAt: TimeInterval = 0

    init(model: AirLinkCardModel) {
        self.model = model
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "link_card_title")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "link.card.screen"
        let close = UIBarButtonItem(title: String(localized: "qr_close_button"), style: .plain, target: self, action: #selector(closeTapped))
        close.accessibilityIdentifier = "link.card.close"
        close.tintColor = KQColor.bar(.barInk, or: KQColor.ink)
        navigationItem.leftBarButtonItem = close

        nameLabel.accessibilityIdentifier = "link.card.name"
        nameLabel.accessibilityTraits = UIAccessibilityTraitHeader
        fromLinkLabel.accessibilityIdentifier = "link.card.fromLink"
        keyLabel.accessibilityIdentifier = "link.card.key"
        statusLabel.accessibilityIdentifier = "link.card.status"
        addSection(nil, views: [AirKit.column([nameLabel, fromLinkLabel, keyLabel], spacing: KQSpace.x4), statusLabel])

        actionButton.accessibilityIdentifier = "link.card.action"
        actionButton.addTarget(self, action: #selector(actionTapped), for: .touchUpInside)
        actionNote.accessibilityIdentifier = "link.card.why"
        actionButton.snp.makeConstraints {
            $0.height.equalTo(KQSize.targetIos).priority(.medium)
        }
        addSection(nil, views: [actionButton, actionNote])

        idButton.accessibilityIdentifier = "link.card.showId"
        idButton.addTarget(self, action: #selector(idTapped), for: .touchUpInside)
        idLabel.accessibilityIdentifier = "link.card.id"
        idLabel.isHidden = true
        addSection(nil, views: [AirKit.leading(idButton), idLabel])
        apply()
    }

    /// A link for the target of a card already on screen reuses it instead of stacking another.
    func configure(_ model: AirLinkCardModel) {
        self.model = model
        if isViewLoaded {
            actionNote.clear()
            apply()
        }
    }

    private func apply() {
        nameLabel.text = model.name
        fromLinkLabel.isHidden = !model.nameIsFromLink
        keyLabel.text = model.target.label
        statusLabel.text = model.status
        statusLabel.isHidden = model.status == nil
        idLabel.text = AirKeyFormat.lines(model.target.ident)
        if let title = model.actionTitle {
            actionButton.setTitle(title)
            actionButton.isHidden = false
            actionButton.isEnabled = !isPerforming
        }
        else {
            actionButton.isHidden = true
        }
    }

    @objc private func actionTapped() {
        guard !isPerforming, clock() >= settledAt, let action = model.card.actions.first, let delegate = delegate else {
            return
        }
        isPerforming = true
        actionButton.isEnabled = false
        actionNote.clear()
        let target = model.target
        delegate.linkCard(self, perform: action) { [weak self] refusal in
            guard let self = self else {
                return
            }
            self.isPerforming = false
            if let refusal = refusal {
                self.actionNote.showError(refusal, details: false)
                self.apply()
                return
            }
            // A request that went is "sent" from now on, whatever the list says yet: a second tap opens the chat. A
            // card given another link meanwhile keeps that one.
            let forced: KhandaqLinkRoute.Relation? = action == .addContact ? .requestSent : nil
            let before = self.model
            if self.model.target == target, let next = self.delegate?.linkCardModel(for: target, relation: forced) {
                if next.card.actions != self.model.card.actions {
                    self.settledAt = self.clock() + AirLinkCardController.settleSeconds
                }
                self.model = next
            }
            self.apply()
            self.sayWhatChanged(since: before)
        }
    }

    /// KHANDAQ (APP-13 i13, docs/SPOKEN.md section 5; Android's LinkCardActivity.onAction, APP-13 a2): what the action
    /// done changed on the card. The card is not drawn anew here: VoiceOver's focus on the button stays on it and says
    /// nothing of the name the button took ("Open chat" after Add to contacts), which is said again there by a layout
    /// change that names the button; a focus that stood elsewhere stays. New words of the line of the relation
    /// ("Request sent, waiting for a reply.") come after it, after what VoiceOver says, through the lock's gate: the
    /// answer can come later than the tap.
    private func sayWhatChanged(since before: AirLinkCardModel) {
        if let title = model.actionTitle, title != before.actionTitle, !actionButton.isHidden,
           AirLinkCardController.isFocused(actionButton) {
            AirLinkCardController.post(UIAccessibilityLayoutChangedNotification, actionButton)
        }
        if let status = model.status, status != before.status {
            SpokenGate.say(status, from: statusLabel, queued: true, still: { [weak self] in
                self?.statusLabel.text == status && self?.statusLabel.isHidden == false
            })
        }
    }

    /// KHANDAQ (APP-13 i16, docs/SPOKEN.md section 4, the third way; Android's LinkCardActivity.renderCard, APP-13 a2):
    /// Show the whole ID shows it under the button, which takes the name Hide the ID, and back. VoiceOver says an
    /// element's name as its focus comes to it, not as it changes under it: a focus on the button hears its new name by
    /// a layout change that names the button, as Android's card drawn anew gives TalkBack's focus to Hide the ID in the
    /// place of Show the whole ID. A focus elsewhere stays and hears nothing; the ID is read where it shows.
    @objc private func idTapped() {
        idLabel.isHidden = !idLabel.isHidden
        idButton.setTitle(String(localized: idLabel.isHidden ? "link_card_show_id" : "link_card_hide_id"))
        if AirLinkCardController.isFocused(idButton) {
            AirLinkCardController.post(UIAccessibilityLayoutChangedNotification, idButton)
        }
    }

    @objc private func closeTapped() {
        delegate?.linkCardClose(self)
    }
}

// MARK: - The open profile shows the cards

extension ActiveSessionCoordinator: KhandaqLinkSession, AirLinkCardDelegate {
    var linkOwnPublicKey: String {
        return String(toxManager.user.userAddress.prefix(KhandaqLink.keyHex)).uppercased()
    }

    func linkRelation(of target: KhandaqLink.Target) -> KhandaqLinkRoute.Relation {
        let objects = toxManager.objects
        if target.kind == "g" {
            let groups = objects.chats(predicate: NSPredicate(format: "isGroup == YES AND groupChatIdHex ==[c] %@", target.ident))
            return groups.count > 0 && groups[0].groupNumber >= 0 ? .member : .none
        }
        let key = target.publicKey
        if AirLocalStore.shared.isBlocked(publicKey: key) {
            return .blocked
        }
        let friends = objects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", key))
        if friends.count > 0 {
            let friend = friends.firstObject
            let reach = AirReach.friend(connection: friend.connectionStatus,
                                        lastSeenOnlineInterval: friend.lastSeenOnlineInterval,
                                        now: Date().timeIntervalSince1970,
                                        askedAt: AirLocalStore.shared.askedAt(publicKey: friend.publicKey))
            return reach == .pending ? .requestSent : .friend
        }
        if objects.friendRequests(predicate: NSPredicate(format: "publicKey ==[c] %@", key)).count > 0 {
            return .requestReceived
        }
        return .none
    }

    func showLinkCard(_ card: KhandaqLinkRoute.Card, target: KhandaqLink.Target) {
        let host = linkHost()
        if card.kind == "group" {
            // The join sheet is the group's card: "Open the group" for a member, the key, the password and "Join"
            // otherwise; both wait for a tap.
            AirLinkSheets.dismissSheet(over: host) { [weak self] in
                self?.presentGroupJoin(chatIdHex: target.ident, from: AirLinkSheets.presenter(over: host))
            }
            return
        }
        AirLinkSheets.showCard(linkCardModel(for: target, relation: nil), over: host, delegate: self)
    }

    func showLinkError(_ message: KhandaqLink.Message, refusal: KhandaqLink.Refusal) {
        let alert = UIAlertController(title: nil, message: message.text, preferredStyle: .alert)
        switch message {
            case .damaged:
                alert.addAction(UIAlertAction(title: String(localized: "link_error_enter_id"), style: .default) { [weak self] _ in
                    self?.showNewContact(prefilledAddress: nil)
                })
            case .update:
                alert.addAction(UIAlertAction(title: String(localized: "link_error_update_action"), style: .default) { _ in
                    // The download section of the site, a fixed address: its iPhone row leads to the App Store.
                    if let url = URL(string: "https://" + KhandaqLink.host + "/#download") {
                        UIApplication.shared.open(url, options: [:], completionHandler: nil)
                    }
                })
            case .notKhandaq:
                break
        }
        alert.addAction(UIAlertAction(title: String(localized: message == .notKhandaq ? "error_ok_button" : "alert_cancel"),
                                      style: .cancel, handler: nil))
        AirLinkSheets.presenter(over: linkHost()).present(alert, animated: true, completion: nil)
    }

    func linkCardModel(for target: KhandaqLink.Target, relation: KhandaqLinkRoute.Relation?) -> AirLinkCardModel {
        let card = KhandaqLinkRoute.card(for: target, selfPublicKey: linkOwnPublicKey, relation: relation ?? linkRelation(of: target))
        let friends = toxManager.objects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", target.publicKey))
        // The name this device gives the contact and your own name, cleaned (docs/NAMES.md §5, §7).
        let localName = friends.count > 0 ? friends.firstObject.cleanName : ""
        let ownName = NameDisplay.clean(toxManager.user.userName())
        return AirLinkCardModel.make(target: target, card: card, ownName: ownName, localName: localName)
    }

    func linkCard(_ card: AirLinkCardController, perform action: KhandaqLinkRoute.Action, done: @escaping (String?) -> Void) {
        let target = card.model.target
        switch action {
            case .addContact:
                done(AirContactRequest.send(toAddress: target.ident, message: AirContactRequest.message(typed: ""), friends: toxManager.friends))
            case .unblock:
                // Unblocking does not add: the card turns into "Add to contacts".
                AirLocalStore.shared.unblock(publicKey: target.publicKey)
                done(nil)
            case .acceptRequest:
                let requests = toxManager.objects.friendRequests(predicate: NSPredicate(format: "publicKey ==[c] %@", target.publicKey))
                guard requests.count > 0 else {
                    done(nil)
                    return
                }
                do {
                    try toxManager.friends.approveKeepingItsTime(requests.firstObject)
                    done(nil)
                }
                catch let error as NSError {
                    done(OCTToxErrorFriendAdd(rawValue: error.code)?.strings().message ?? String(localized: "error_internal_message"))
                }
            case .openChat:
                done(nil)
                card.dismiss(animated: true) { [weak self] in
                    self?.openLinkChat(publicKey: target.publicKey)
                }
            case .openGroup, .joinGroup:
                done(nil)
        }
    }

    func linkCardClose(_ card: AirLinkCardController) {
        card.dismiss(animated: true, completion: nil)
    }
}

/// Where the cards of links show, over the screens of the open profile: never stacked, one at a time.
enum AirLinkSheets {
    /// Over whatever `host` has on screen, not over one going away.
    static func presenter(over host: UIViewController) -> UIViewController {
        var top = host
        while let presented = top.presentedViewController, !presented.isBeingDismissed {
            top = presented
        }
        return top
    }

    /// The card of a link or the join sheet of a group, when one is up over `host`.
    static func sheet(over host: UIViewController) -> UINavigationController? {
        var current = host.presentedViewController
        while let controller = current {
            if let navigation = controller as? UINavigationController, let root = navigation.viewControllers.first,
               root is AirLinkCardController || root is AirJoinGroupController {
                return navigation
            }
            current = controller.presentedViewController
        }
        return nil
    }

    /// A card already up goes before the next one comes.
    static func dismissSheet(over host: UIViewController, then show: @escaping () -> Void) {
        guard let sheet = sheet(over: host), let presenting = sheet.presentingViewController else {
            show()
            return
        }
        presenting.dismiss(animated: false, completion: show)
    }

    /// `model` in the card already on screen, else in a new one over what is on screen. The card it is in.
    @discardableResult
    static func showCard(_ model: AirLinkCardModel, over host: UIViewController, delegate: AirLinkCardDelegate?,
                         animated: Bool = true) -> AirLinkCardController {
        if let shown = sheet(over: host)?.viewControllers.first as? AirLinkCardController {
            shown.configure(model)
            return shown
        }
        let controller = AirLinkCardController(model: model)
        controller.delegate = delegate
        let navigation = PortraitNavigationController(rootViewController: controller)
        navigation.modalPresentationStyle = .formSheet
        if let sheet = navigation.sheetPresentationController {
            sheet.detents = [.medium(), .large()]
            sheet.prefersGrabberVisible = true
        }
        dismissSheet(over: host) {
            presenter(over: host).present(navigation, animated: animated, completion: nil)
        }
        return controller
    }
}
