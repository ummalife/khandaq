// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

protocol ProfileMainControllerDelegate: class {
    func profileMainControllerLogout(_ controller: ProfileMainController)
    func profileMainControllerDeleteProfile(_ controller: ProfileMainController)
    func profileMainControllerShowProfileDetails(_ controller: ProfileMainController)
    func profileMainControllerDidChangeAvatar(_ controller: ProfileMainController)
    func profileMainControllerDidChangeUserName(_ controller: ProfileMainController)
}

/// KHANDAQ (task 19C, CNT-11, NOT-09): your own status, Online, Away or Busy, picked on My profile as the desktop's
/// Status menu has it. Tox tells it to your contacts and keeps it in the profile. Nothing sets Away by itself on a phone.
/// While Busy, with Settings > Notifications > Sound while Busy off, messages come without a sound, here and in the
/// push extension, which reads it from the record the two share.
enum AirOwnStatus {
    static let all: [OCTToxUserStatus] = [OCTToxUserStatus.none, .away, .busy]

    /// The status of the session: Tox's when the session starts, then the one picked on My profile.
    static var current = OCTToxUserStatus.none {
        didSet {
            mirror()
        }
    }

    static func words(_ status: OCTToxUserStatus) -> String {
        switch status {
            case .away:
                return String(localized: "air_you_own_status_away")
            case .busy:
                return String(localized: "air_you_own_status_busy")
            default:
                return String(localized: "air_you_own_status_online")
        }
    }

    /// Busy without Sound while Busy: no chat sound (ChatSoundFacts.busyQuiet).
    static func quiet(status: OCTToxUserStatus = current, busySound: Bool = UserDefaultsManager().busySound) -> Bool {
        return status == .busy && !busySound
    }

    /// The push extension's copy of `quiet()`.
    static func mirror() {
        // KHANDAQ (task 18, I8): the extension's items are the main space's.
        guard !SpaceDefaults.inSecondSpace else {
            return
        }
        PushPreviewStore.mirror(busyQuiet: quiet())
    }
}

/// One item of More in the bar of My profile: what it is called, whether it can act now, what it does.
struct AirYouMoreItem {
    let identifier: String
    let title: String
    let isEnabled: Bool
    let perform: () -> Void
}

/// My profile (task 20, docs/DESIGN-my-profile.md), opened from the "you" block of the Air screen: who you are
/// first (your photo with the state of your node, your name, the state in short words), your status on a card, the
/// four actions of your link, then the compact card of your QR code, which opens full screen. Below them Details (how
/// the node is linked and the ID in its three parts, closed on every opening), Password and PIN, Log out and Delete
/// the profile from this device, each asked once with what it does. Name and status are edited where they stand; More
/// in the bar holds Edit name, Edit status, Change photo, Show QR code and Log out, each also on the page.
class ProfileMainController: AirScrollController {
    weak var delegate: ProfileMainControllerDelegate?

    /// The room from which the QR card stands beside who you are (section 2.2: list-column + space-32 + the QR
    /// column of 160 + 2 x space-16), the same rule as the desktop's and Android's.
    static let besideRoom: CGFloat = 576

    /// Where Copy link and Copy ID put their text: the clipboard of the phone; the tests give their own.
    var copyText: (String) -> Void = { AppPasteboard.current.string = $0 }
    /// The state of our node as the Network screen reads it.
    var networkState: () -> AirNetworkState = { AirSelfNetwork.state }
    /// The brightness the full-screen code raises and gives back: the screen's; the tests give their own.
    var screenBrightness: AirScreenBrightness = AirMainScreenBrightness()
    /// Whether the profile open now was made without a password (the note under Log out): the profile this device
    /// opened last; the tests give their own, so they never read the profile of the device they run on.
    var profileHasDeviceKey: () -> Bool = { ProfileDeviceKey.activeProfileHasKey }
    /// KHANDAQ (Password and PIN, 26.12.2026; docs/DESIGN-spaces.md 13.1): the format of the lock the profile opens
    /// behind after Log out, LockVault.formatPassword, formatFour or formatSix, or nil without a lock; what Log out
    /// means follows it. The coordinator reads the lock of this phone with the PIN record of the profile open now;
    /// the tests give their own.
    var lockFormat: () -> UInt8? = { nil }

    fileprivate weak var submanagerUser: OCTSubmanagerUser!
    fileprivate let theme: Theme

    // KHANDAQ (redesign v2, C10): the kit's face corners, and the camera badge on its corner.
    let photoButton = AirYouPhotoButton(side: KQSize.avatarLarge, cornerRadius: KQSize.avatarLarge * KQRatio.avatarCorner,
                                        initialsFont: KQFont.font(.display))
    fileprivate let cameraBadge = AirPhotoBadge()
    // KHANDAQ (task 20): the name wraps, as the status does, so a long name at a large size is never cut.
    let nameArea = AirYouTextArea(placeholder: String(localized: "air_you_name_placeholder"),
                                  maxBytes: Int(kOCTToxMaxNameLength), role: .display, centered: true)
    fileprivate let nameEdit = AirYouGlyphButton(icon: "edit", label: String(localized: "air_you_edit_name"))
    fileprivate lazy var nameRow = AirYouHugRow(field: nameArea, glyph: nameEdit)
    /// KHANDAQ (names, docs/NAMES.md §3): what is wrong with the name typed, or with the one kept from before the rules.
    fileprivate let nameNote = AirFieldNote(hint: nil)
    fileprivate let nameCheck = OwnNameCheck()
    /// A name typed that breaks a rule: the field keeps it, and nothing is saved until it is fixed.
    fileprivate var refusedName: String?
    let presence = AirYouPresencePill()
    // KHANDAQ (tester 8254): the status wraps onto as many lines as it takes instead of running off the field.
    // KHANDAQ (redesign v2, C10): a plain line in the middle under the state, the glyph right after it.
    let statusArea = AirYouTextArea(placeholder: String(localized: "air_you_status_placeholder"),
                                    maxBytes: Int(kOCTToxMaxStatusMessageLength), centered: true)
    fileprivate lazy var statusCard = AirYouStatusCard(field: statusArea,
                                                       glyph: AirYouGlyphButton(icon: "edit", label: String(localized: "air_you_edit_status")))
    /// KHANDAQ (task 19C, CNT-11): Status, Online, Away or Busy, under the status card; it opens the three.
    /// KHANDAQ (redesign v2, C10 `profile`; Android's ownStatusRow): the glyph of a status at its start and the chevron
    /// to its end, as the kit's row.
    let ownStatusRow = AirNotifyRow(inset: KQSpace.x16, compact: true, icon: "circle-dot", forward: true)
    let shareTile = AirYouTile(icon: "share", title: String(localized: "air_you_share"), danger: false, filled: true)
    let copyLinkTile = AirYouTile(icon: "link", title: String(localized: "air_you_copy_link"), danger: false)
    let copyTile = AirYouTile(icon: "copy", title: String(localized: "air_you_copy"), danger: false)
    // KHANDAQ (task 20, F1): Reset link keeps its name and its question; its glyph is in the danger colours.
    let resetTile = AirYouTile(icon: "refresh", title: String(localized: "air_you_reset_link"), danger: true)
    fileprivate lazy var tiles = AirYouTiles(tiles: [shareTile, copyLinkTile, copyTile, resetTile])
    let qrCard = AirYouQrCard()
    let details = AirYouDisclosure(title: String(localized: "air_you_details"))
    fileprivate let idParts = AirIdPartsView(showsConnection: true)
    /// What Log out means: it changes when a profile without a password gets one (stage 4).
    fileprivate let logoutNote = AirKit.note("")

    /// Who you are and your status, together: beside the QR card where there is room.
    fileprivate let identity = UIStackView()
    fileprivate let head = UIStackView()
    fileprivate var wide: Bool?
    fileprivate var networkObserver: NSObjectProtocol?
    private(set) var moreItems: [AirYouMoreItem] = []

    init(theme: Theme, submanagerUser: OCTSubmanagerUser) {
        self.submanagerUser = submanagerUser
        self.theme = theme
        super.init(nibName: nil, bundle: nil)
        // KHANDAQ (task 20, F4): the page is My profile; the "you" block that opens it keeps "You".
        title = String(localized: "air_you_page_title")
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        if let observer = networkObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    /// Your photo at the head of the page, which the tile of the "you" block grows into.
    var photoPlate: UIView {
        return photoButton
    }

    /// Whether the profile has a whole ID yet: before it the actions wait and the card says so (F9).
    var idReady: Bool {
        guard let address = submanagerUser?.userAddress else {
            return false
        }
        return AirYouId.parts(of: address) != nil
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.you.screen"
        buildSections()
        networkObserver = NotificationCenter.default.addObserver(forName: AirSelfNetwork.didChange, object: nil, queue: .main) { [weak self] _ in
            self?.showNetwork()
        }
        refresh()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // Details is closed on every opening.
        details.setOpen(false)
        idParts.isHidden = true
        refresh()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        arrange(wide: column.bounds.width >= ProfileMainController.besideRoom)
    }
}

// MARK: - Sections

private extension ProfileMainController {
    func buildSections() {
        // More in the bar: five actions, each also on the page (F3).
        let more = UIBarButtonItem(image: AirIcon.image("more"), menu: nil)
        more.accessibilityLabel = String(localized: "air_you_more")
        more.accessibilityIdentifier = "air.you.more"
        navigationItem.rightBarButtonItem = more

        // 1. Who you are: the photo with the state of your node, the name, the state in words.
        // KHANDAQ (redesign v2, C10): the camera badge on the photo opens the same menu; the state is said in words
        // under the name, so the photo carries no dot of it.
        photoButton.addTarget(self, action: #selector(photoTapped), for: .touchUpInside)
        photoButton.showsStateDot = false
        cameraBadge.accessibilityIdentifier = "air.you.photo.badge"
        cameraBadge.addTarget(self, action: #selector(photoTapped), for: .touchUpInside)
        nameArea.textView.accessibilityIdentifier = "air.you.name"
        nameArea.textView.accessibilityLabel = String(localized: "air_you_name")
        nameArea.textView.returnKeyType = .done
        nameArea.onCommit = { [weak self] text in
            self?.commitName(text)
        }
        nameArea.onChange = { [weak self] text in
            self?.nameCheck.textChanged(text)
        }
        nameCheck.onWords = { [weak self] words in
            self?.showNameWords(words)
        }
        nameEdit.accessibilityIdentifier = "air.you.editName"
        nameEdit.addTarget(self, action: #selector(editName), for: .touchUpInside)
        // Hidden while it says nothing, so the screen keeps its layout (the stack gives a hidden view no spacing).
        nameNote.isHidden = true
        presence.addTarget(self, action: #selector(openNetwork), for: .touchUpInside)
        let who = AirKit.column([AirYouPhotoRow(photo: photoButton, badge: cameraBadge), nameRow, nameNote,
                                 AirYouCentered(presence), statusCard], spacing: KQSpace.x4)
        who.setCustomSpacing(KQSpace.x12, after: who.arrangedSubviews[0])

        // 2. The status on a card of its own, after an opening quote.
        // KHANDAQ (redesign v2, C10): a plain line in the middle with its glyph, under the state.
        statusArea.textView.accessibilityIdentifier = "air.you.status"
        statusArea.textView.accessibilityLabel = String(localized: "air_you_status")
        statusArea.textView.returnKeyType = .done
        statusArea.onCommit = { [weak self] text in
            self?.commitStatus(text)
        }
        statusCard.addTarget(self, action: #selector(editStatus), for: .touchUpInside)
        statusCard.glyph.addTarget(self, action: #selector(editStatus), for: .touchUpInside)
        identity.axis = .vertical
        // Redesign v2 (C10 `profile`): the blocks of the page stand the kit's gap apart (spacing.between), so the iOS
        // type sizes still leave items 1 to 5 in the first screen of a 390 x 844 phone.
        identity.spacing = KQSpacing.between
        identity.addArrangedSubview(who)
        // KHANDAQ (task 19C, CNT-11): your status for your contacts, one row on its plate under the status card.
        ownStatusRow.titleLabel.text = String(localized: "air_you_own_status")
        ownStatusRow.accessibilityLabel = ownStatusRow.titleLabel.text
        ownStatusRow.accessibilityIdentifier = "air.you.ownStatus"
        ownStatusRow.menuProvider = { [weak self] in
            return self?.ownStatusMenu()
        }
        let ownStatusPlate = UIView()
        ownStatusPlate.backgroundColor = KQColor.surface
        ownStatusPlate.layer.cornerRadius = KQRadius.card
        ownStatusPlate.clipsToBounds = true
        ownStatusPlate.addSubview(ownStatusRow)
        ownStatusRow.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        identity.addArrangedSubview(ownStatusPlate)

        // 3. The four actions of your link.
        shareTile.accessibilityIdentifier = "air.you.share"
        shareTile.addTarget(self, action: #selector(shareTapped), for: .touchUpInside)
        copyLinkTile.accessibilityIdentifier = "air.you.copyLink"
        copyLinkTile.addTarget(self, action: #selector(copyLinkTapped), for: .touchUpInside)
        copyTile.accessibilityIdentifier = "air.you.copy"
        copyTile.addTarget(self, action: #selector(copyTapped), for: .touchUpInside)
        resetTile.accessibilityIdentifier = "air.you.resetLink"
        resetTile.addTarget(self, action: #selector(resetLinkTapped), for: .touchUpInside)

        // 4. The QR card: a tap opens the code full screen.
        qrCard.addTarget(self, action: #selector(showQrFullScreen), for: .touchUpInside)

        head.axis = .vertical
        head.spacing = KQSpacing.between
        column.addArrangedSubview(head)

        // 5. Details: the ID in its parts, closed; then the protection of the profile.
        details.addTarget(self, action: #selector(detailsTapped), for: .touchUpInside)
        idParts.isHidden = true
        let security = AirSettingRow(title: String(localized: "air_you_security"), icon: "key-round")
        security.accessibilityIdentifier = "air.you.security"
        security.addTarget(self, action: #selector(securityTapped), for: .touchUpInside)
        // KHANDAQ (task 18, I9, S2; DESIGN-spaces.md 3.1, 5.1, 13.3): the second space has no password, Log out or Delete
        // profile here (OpenSpace.offersProfileActions): its profile secret is random and kept only under its key, its
        // lock leaves it, and Delete this space on its Lock page erases it.
        let ownProfile = OpenSpace.offersProfileActions
        // KHANDAQ (redesign v2, C10): Details and Password and PIN as rows of one card with their glyphs; the parts of
        // the ID open between them.
        addSection(nil, rows: ownProfile ? [details, idParts, security] : [details, idParts])

        // 6. Log out, with what it means said before it is pressed.
        // 7. Deleting the profile, set apart at the very bottom.
        // KHANDAQ (redesign v2, C10): both as rows of the last card, as the kit draws them (Delete in the danger colour,
        // and asked first as before); what Log out means stays said, as the card's footnote.
        if ownProfile {
            let logout = AirSettingRow(title: String(localized: "air_you_logout"), icon: "log-out")
            logout.accessibilityIdentifier = "air.you.logout"
            logout.addTarget(self, action: #selector(logoutTapped), for: .touchUpInside)
            let delete = AirSettingRow(title: String(localized: "air_you_delete"), danger: true, icon: "trash-2")
            delete.accessibilityIdentifier = "air.you.delete"
            delete.addTarget(self, action: #selector(deleteTapped), for: .touchUpInside)
            let leaving = addSection(nil, rows: [logout, delete])
            leaving.addArrangedSubview(logoutNote)
        }

        arrange(wide: false)
    }

    /// The phone order (who you are, the status, the actions, the QR card), or the QR card upright beside who you
    /// are with the actions under both, where there is room (section 2.2).
    func arrange(wide: Bool) {
        guard wide != self.wide else {
            return
        }
        self.wide = wide
        tiles.mostColumns = wide ? 4 : 2
        for view in head.arrangedSubviews {
            head.removeArrangedSubview(view)
            view.removeFromSuperview()
        }
        qrCard.shape = wide ? .upright : .beside
        if wide {
            let top = UIStackView(arrangedSubviews: [identity, qrCard])
            top.axis = .horizontal
            top.alignment = .top
            top.spacing = KQSpace.x32
            head.addArrangedSubview(top)
            head.addArrangedSubview(tiles)
        }
        else {
            for view in [identity, tiles, qrCard] as [UIView] {
                head.addArrangedSubview(view)
            }
        }
    }

    func refresh() {
        guard isViewLoaded, let user = submanagerUser else {
            return
        }
        logoutNote.text = logoutMessage
        let address = user.userAddress
        let ready = idReady
        qrCard.configure(link: ready ? ownLink : nil)
        for tile in [shareTile, copyLinkTile, copyTile, resetTile] {
            tile.isEnabled = ready
        }
        idParts.configure(address: address)

        let name = user.userName() ?? "" // names: raw (the editor of your own name; the tile shows it cleaned)
        if !nameArea.isEditing && refusedName == nil {
            nameArea.text = name
            // KHANDAQ (names, docs/NAMES.md §3.5): a name kept from before the rules says what is wrong with it here.
            showNameWords(name.isEmpty ? nil : OwnNameCheck.words(of: OwnNameCheck.verdict(name)))
        }
        if !statusArea.isEditing {
            statusArea.text = user.userStatusMessage() ?? ""
        }
        let photo = user.userAvatar().flatMap { UIImage(data: $0) }
        photoButton.configure(initials: AirInitials.from(NameDisplay.own(name)), photo: photo)
        ownStatusRow.setValue(AirOwnStatus.words(user.userStatus))
        showNetwork()
        buildMore()
    }

    /// D6, F5: the state of our node in short words and the dot of the "you" block; how it is linked, in the words of
    /// the Network screen's Link row, in Details.
    func showNetwork() {
        let state = networkState()
        presence.setState(state)
        photoButton.setState(state)
        idParts.setConnection(state)
    }

    func buildMore() {
        moreItems = [
            AirYouMoreItem(identifier: "air.you.more.editName", title: String(localized: "air_you_edit_name"), isEnabled: true) { [weak self] in
                self?.editName()
            },
            AirYouMoreItem(identifier: "air.you.more.editStatus", title: String(localized: "air_you_edit_status"), isEnabled: true) { [weak self] in
                self?.editStatus()
            },
            AirYouMoreItem(identifier: "air.you.more.changePhoto", title: String(localized: "air_you_change_photo"), isEnabled: true) { [weak self] in
                self?.photoTapped()
            },
            // F9: before the ID there is no code to show.
            AirYouMoreItem(identifier: "air.you.more.showQr", title: String(localized: "air_you_show_qr"), isEnabled: idReady) { [weak self] in
                self?.showQrFullScreen()
            },
        ]
        if OpenSpace.offersProfileActions {
            moreItems.append(AirYouMoreItem(identifier: "air.you.more.logout", title: String(localized: "air_you_logout"),
                                            isEnabled: true) { [weak self] in
                self?.logoutTapped()
            })
        }
        let actions = moreItems.map { item in
            UIAction(title: item.title, identifier: UIAction.Identifier(item.identifier),
                     attributes: item.isEnabled ? [] : .disabled) { _ in
                item.perform()
            }
        }
        navigationItem.rightBarButtonItem?.menu = UIMenu(title: "", children: actions)
    }
}

// MARK: - Actions

private extension ProfileMainController {
    @objc func shareTapped() {
        guard idReady, let link = ownLink else {
            return
        }
        // KHANDAQ (task 46): with the preview of our name and our tile (KhandaqLinkShare).
        let name = submanagerUser?.userName() // names: raw (KhandaqLinkShare cleans it)
        let item = KhandaqLinkShare.own(link: link, name: name, traits: traitCollection)
        present(KhandaqLinkShare.sheet(item, from: shareTile), animated: true, completion: nil)
    }

    /// KHANDAQ (links, task 11): your link (docs/LINKS.md §5), with your name as a hint; nil before the profile is up.
    var ownLink: String? {
        guard let user = submanagerUser else {
            return nil
        }
        return KhandaqLink.ownLink(address: user.userAddress, name: user.userName()) // names: raw (KhandaqLink cleans it)
    }

    @objc func copyLinkTapped() {
        guard idReady, let link = ownLink else {
            return
        }
        copyText(link)
        AirToast.show(String(localized: "air_you_link_copied"), in: view)
    }

    @objc func copyTapped() {
        guard idReady, let address = submanagerUser?.userAddress else {
            return
        }
        copyText(address)
        AirToast.show(String(localized: "air_you_copied"), in: view)
    }

    /// The pill: the Network screen, as the line under your name on the Air screen opens it (F5).
    @objc func openNetwork() {
        navigationController?.pushViewController(AirNetworkController(theme: theme), animated: true)
    }

    /// The QR card and More: your code full screen, the screen at full brightness while it is shown (D2, F7).
    /// KHANDAQ (redesign v2, C10 qr): with the ID, Copy ID, Copy link and Share profile under the code.
    @objc func showQrFullScreen() {
        guard presentedViewController == nil,
              let viewer = QRViewerController.ownCode(theme: theme, user: submanagerUser, brightness: screenBrightness) else {
            return
        }
        viewer.delegate = self
        viewer.copyText = copyText
        let navigation = KhandaqNavigationController(rootViewController: viewer)
        navigation.modalPresentationStyle = .fullScreen
        present(navigation, animated: true, completion: nil)
    }

    /// The glyph after the name and More: the caret in the name, all of it chosen.
    @objc func editName() {
        nameArea.beginEditing()
    }

    /// The glyph, a tap on the card of the status and More.
    @objc func editStatus() {
        statusArea.beginEditing()
    }

    @objc func detailsTapped() {
        let open = !details.isOpen
        details.setOpen(open)
        idParts.isHidden = !open
        if open {
            UIAccessibilityPostNotification(UIAccessibilityLayoutChangedNotification, idParts)
        }
    }

    func commitName(_ text: String) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let current = submanagerUser.userName() ?? "" // names: raw (what the editor compares with)
        // A name cannot be emptied: the field takes the name back.
        guard !trimmed.isEmpty, trimmed != current else {
            refusedName = nil
            nameArea.text = current
            showNameWords(current.isEmpty ? nil : OwnNameCheck.words(of: OwnNameCheck.verdict(current)))
            return
        }
        // KHANDAQ (names, docs/NAMES.md §3.3): a name that breaks a rule is not saved; the field keeps what was typed
        // and says what is wrong.
        guard let name = nameCheck.settle(text).normalized else {
            refusedName = text
            return
        }
        refusedName = nil
        guard name != current else {
            nameArea.text = current
            return
        }
        do {
            try submanagerUser.setUserName(name)
            nameArea.text = name
            refresh()
            delegate?.profileMainControllerDidChangeUserName(self)
            // KHANDAQ (APP-13 i3, DESIGN-spaces.md 7.1): a lock that comes ends the editing and saves, so "Saved" waits
            // for the lock to go (SpokenGate), as Android's ToastGate.say.
            SpokenGate.say(String(localized: "air_you_saved"), from: nameArea)
        }
        catch let error as NSError {
            nameArea.text = current
            handleErrorWithType(.toxSetInfoCodeName, error: error)
        }
    }

    private func showNameWords(_ words: String?) {
        nameNote.isHidden = words == nil
        if let words = words {
            nameNote.showRefusal(words)
        }
        else {
            nameNote.clear()
        }
    }

    func commitStatus(_ text: String) {
        let status = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let current = submanagerUser.userStatusMessage() ?? ""
        guard status != current else {
            statusArea.text = current
            return
        }
        do {
            try submanagerUser.setUserStatusMessage(status)
            statusArea.text = status
            SpokenGate.say(String(localized: "air_you_saved"), from: statusArea)
        }
        catch let error as NSError {
            statusArea.text = current
            handleErrorWithType(.toxSetInfoCodeStatusMessage, error: error)
        }
    }

    // E21: the questions of My profile come from below, say what happens in one sentence and put the verb
    // on the button. KHANDAQ (redesign v2, C10): as the kit's confirmation card (AirConfirm.card).
    /// KHANDAQ (links, task 11; task 20, F2): Reset link is the one change of the antispam (docs/LINKS.md §10): the
    /// link holds the antispam, so the old links, QR codes and the old ID stop taking requests.
    @objc func resetLinkTapped() {
        guard idReady else {
            return
        }
        let card = AirConfirm.card(title: String(localized: "air_you_reset_link_title"),
                                   message: String(localized: "air_you_reset_link_message"),
                                   verb: String(localized: "air_you_reset_link_action"),
                                   icon: "refresh-cw") { [weak self] in
            self?.resetLink()
        }
        present(card, animated: true, completion: nil)
    }

    @objc func securityTapped() {
        delegate?.profileMainControllerShowProfileDetails(self)
    }

    /// What logging out means for this profile: one with a password opens again with it, which stands for the PIN of
    /// a lock; one made without a password opens again without one (its key stays in this iPhone's keychain, stage 4),
    /// and with a lock on only after its PIN or its password (KHANDAQ, Password and PIN, 26.12.2026).
    private var logoutMessage: String {
        guard profileHasDeviceKey() else {
            return String(localized: "air_you_logout_message")
        }
        guard let format = lockFormat() else {
            return String(localized: "air_you_logout_message_device")
        }
        return String(localized: format == LockVault.formatPassword ? "air_you_logout_message_lock_password"
                                                                     : "air_you_logout_message_pin")
    }

    @objc func logoutTapped() {
        // Not a removal: the verb in the action colour.
        let card = AirConfirm.card(title: String(localized: "air_you_logout_title"),
                                   message: logoutMessage,
                                   verb: String(localized: "air_you_logout"),
                                   verbIcon: "log-out",
                                   icon: "log-out",
                                   style: .ink) { [weak self] in
            guard let self = self else {
                return
            }
            self.delegate?.profileMainControllerLogout(self)
        }
        present(card, animated: true, completion: nil)
    }

    @objc func deleteTapped() {
        let name = UserDefaultsManager().lastActiveProfile ?? ""
        let ownName = submanagerUser?.userName() ?? "" // names: raw (AirConfirm.ownFace cleans it with NameDisplay.own)
        let photo = submanagerUser?.userAvatar().flatMap { UIImage(data: $0) }
        let card = AirConfirm.card(title: String(localized: "air_you_delete_title"),
                                   message: String(localized: "air_you_delete_message_format", NameDisplay.isolate(name.isEmpty ? String(localized: "air_you") : name)),
                                   verb: String(localized: "air_you_delete_action"),
                                   verbIcon: "trash-2",
                                   face: AirConfirm.ownFace(name: ownName.isEmpty ? name : ownName, photo: photo)) { [weak self] in
            guard let self = self else {
                return
            }
            self.delegate?.profileMainControllerDeleteProfile(self)
        }
        present(card, animated: true, completion: nil)
    }
}

extension ProfileMainController {
    /// KHANDAQ (task 19C, CNT-11): Online, Away and Busy, the one of now checked; a pick goes to Tox, which tells the
    /// contacts and keeps it in the profile.
    func ownStatusMenu() -> UIMenu {
        let now = submanagerUser?.userStatus ?? AirOwnStatus.current
        let actions = AirOwnStatus.all.map { status -> UIAction in
            let action = UIAction(title: AirOwnStatus.words(status)) { [weak self] _ in
                self?.pickOwnStatus(status)
            }
            action.state = status == now ? .on : .off
            return action
        }
        return UIMenu(title: "", children: actions)
    }

    func pickOwnStatus(_ status: OCTToxUserStatus) {
        submanagerUser?.userStatus = status
        AirOwnStatus.current = status
        refresh()
    }

    /// The verb of Reset link: a new antispam, the code drawn again, the toast of the new link.
    func resetLink() {
        guard let user = submanagerUser else {
            return
        }
        user.nospam = AirYouId.newAntispam(replacing: user.nospam)
        refresh()
        AirToast.show(String(localized: "air_you_reset_link_done"), in: view)
    }
}

extension QRViewerController {
    /// KHANDAQ (redesign v2, C10 qr): your own QR page, as My profile and the profile card of Settings open it: your
    /// link's code with your name over it, your ID, Copy ID, Copy link and Share profile under it; nil while your ID
    /// is not there yet (before Tox is up).
    static func ownCode(theme: Theme, user: OCTSubmanagerUser?, brightness: AirScreenBrightness) -> QRViewerController? {
        guard let user = user, AirYouId.parts(of: user.userAddress) != nil else {
            return nil
        }
        let link = KhandaqLink.ownLink(address: user.userAddress, name: user.userName()) // names: raw (KhandaqLink cleans it)
        let name = NameDisplay.own(user.userName() ?? "")
        return QRViewerController(theme: theme,
                                  text: link,
                                  heading: name.isEmpty ? nil : name,
                                  subtitle: String(localized: "air_you_qr_scan"),
                                  own: QRViewerController.Own(address: user.userAddress, link: link,
                                                              name: user.userName()), // names: raw (KhandaqLinkShare cleans it)
                                  brightness: brightness)
    }
}

extension ProfileMainController: QRViewerControllerDelegate {
    func qrViewerControllerDidFinishPresenting() {
        dismiss(animated: true, completion: nil)
    }
}

// MARK: - Photo

extension ProfileMainController: UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [String : Any]) {
        dismiss(animated: true, completion: nil)

        guard let image = AirAvatarImage.picked(info) else {
            return
        }

        applyAvatarImage(image)
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        dismiss(animated: true, completion: nil)
    }
}

private extension ProfileMainController {
    @objc func photoTapped() {
        let alert = UIAlertController(title: nil, message: nil, preferredStyle: .actionSheet)
        alert.popoverPresentationController?.sourceView = photoButton
        alert.popoverPresentationController?.sourceRect = photoButton.bounds

        if UIImagePickerController.isSourceTypeAvailable(.camera) {
            alert.addAction(UIAlertAction(title: String(localized: "photo_from_camera"), style: .default) { [unowned self] _ -> Void in
                MediaPermission.requestCameraAccess(from: self) { granted in
                    guard granted else {
                        return
                    }

                    let controller = UIImagePickerController()
                    controller.sourceType = .camera
                    controller.delegate = self
                    // KHANDAQ (#8): let the user crop/zoom the shot before it becomes the avatar.
                    controller.allowsEditing = true
                    if UIImagePickerController.isCameraDeviceAvailable(.front) {
                        controller.cameraDevice = .front
                    }
                    self.present(controller, animated: true, completion: nil)
                }
            })
        }

        alert.addAction(UIAlertAction(title: String(localized: "photo_from_photo_library"), style: .default) { [unowned self] _ -> Void in
            if let controller = AirAvatarImage.libraryPicker(delegate: self) {
                self.present(controller, animated: true, completion: nil)
            }
        })

        if submanagerUser.userAvatar() != nil {
            alert.addAction(UIAlertAction(title: String(localized: "alert_delete"), style: .destructive) { [unowned self] _ -> Void in
                self.removeAvatar()
            })
        }

        alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))

        present(alert, animated: true, completion: nil)
    }

    func removeAvatar() {
        do {
            try submanagerUser.setUserAvatar(nil)
            refresh()
            delegate?.profileMainControllerDidChangeAvatar(self)
        }
        catch let error as NSError {
            handleErrorWithType(.changeAvatar, error: error)
        }
    }

    func applyAvatarImage(_ image: UIImage) {
        let data: Data
        do {
            data = try AirAvatarImage.pngData(AirAvatarImage.square(image))
        }
        catch {
            handleErrorWithType(.convertImageToPNG, error: nil)
            return
        }

        do {
            try submanagerUser.setUserAvatar(data)
            refresh()
            delegate?.profileMainControllerDidChangeAvatar(self)
        }
        catch let error as NSError {
            handleErrorWithType(.changeAvatar, error: error)
        }
    }
}

// MARK: - The avatar

/// KHANDAQ (ideas 1): a photo made into the avatar Tox carries, the same on "You" and on the first page of
/// the first launch: the square the person chose in the picker (the middle square of anything else), as
/// PNG within kOCTManagerMaxAvatarSize.
enum AirAvatarImage {
    struct PNGFromDataError: Error {}

    /// The photo library with the system's square crop; nil where there is no library.
    /// KHANDAQ (#8): PHPicker has no crop step, so the avatar was auto-center-cropped with no
    /// way to zoom/reposition. UIImagePickerController with allowsEditing gives the native
    /// move-and-scale square crop (and needs no photo permission since iOS 11).
    static func libraryPicker(delegate: UIImagePickerControllerDelegate & UINavigationControllerDelegate) -> UIImagePickerController? {
        guard UIImagePickerController.isSourceTypeAvailable(.photoLibrary) else {
            return nil
        }
        let controller = UIImagePickerController()
        controller.sourceType = .photoLibrary
        controller.delegate = delegate
        controller.allowsEditing = true
        return controller
    }

    /// What the picker hands back. KHANDAQ (#8): the picker runs with allowsEditing, so prefer the user's
    /// crop/zoom result.
    static func picked(_ info: [String: Any]) -> UIImage? {
        return (info[UIImagePickerControllerEditedImage] ?? info[UIImagePickerControllerOriginalImage]) as? UIImage
    }

    /// The middle square of a photo that is not square already.
    static func square(_ image: UIImage) -> UIImage {
        guard image.size.width != image.size.height else {
            return image
        }
        let side = min(image.size.width, image.size.height)
        let x = (image.size.width - side) / 2
        let y = (image.size.height - side) / 2
        return image.cropWithRect(CGRect(x: x, y: y, width: side, height: side))
    }

    static func pngData(_ image: UIImage) throws -> Data {
        var imageSize = image.size

        // Maximum png size will be (4 * width * height)
        // * 1.5 to get as big avatar size as possible
        while OCTToxFileSize(4 * imageSize.width * imageSize.height) > OCTToxFileSize(1.5 * Double(kOCTManagerMaxAvatarSize)) {
            imageSize.width *= 0.9
            imageSize.height *= 0.9
        }

        imageSize.width = ceil(imageSize.width)
        imageSize.height = ceil(imageSize.height)

        var data: Data
        var tempImage = image

        repeat {
            // UIGraphicsBeginImageContext throws on apps linked against the iOS 17+ SDK
            // (the avatar could not be set at all on iOS 26).
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            format.opaque = false
            let renderer = UIGraphicsImageRenderer(size: imageSize, format: format)
            let drawSize = imageSize
            tempImage = renderer.image { _ in
                tempImage.draw(in: CGRect(origin: CGPoint.zero, size: drawSize))
            }

            guard let theData = UIImagePNGRepresentation(tempImage) else {
                throw PNGFromDataError()
            }
            data = theData

            imageSize.width *= 0.9
            imageSize.height *= 0.9
        } while (OCTToxFileSize(data.count) > kOCTManagerMaxAvatarSize)

        return data
    }
}

// MARK: - Opening from the "you" block

/// The "you" block opening My profile (E17; task 20): your tile flies to the head of the page and grows as it
/// fades, while your photo at the head of the page comes out of the tile's place and grows to its own; the rest
/// of the screen comes in under them. Only transform and opacity move. With Reduce
/// Motion nothing travels: the screen fades in, at the capped duration. Going back is the usual pop, so
/// the edge swipe keeps working.
final class AirYouTransition: NSObject, UINavigationControllerDelegate, UIViewControllerAnimatedTransitioning {
    func navigationController(_ navigationController: UINavigationController,
                              animationControllerFor operation: UINavigationControllerOperation,
                              from fromVC: UIViewController,
                              to toVC: UIViewController) -> UIViewControllerAnimatedTransitioning? {
        guard operation == .push, fromVC is ChatListController, toVC is ProfileMainController else {
            return nil
        }
        return self
    }

    func transitionDuration(using transitionContext: UIViewControllerContextTransitioning?) -> TimeInterval {
        return KQMotion.duration(KQMotion.reveal)
    }

    func animateTransition(using context: UIViewControllerContextTransitioning) {
        guard let from = context.viewController(forKey: .from) as? ChatListController,
              let to = context.viewController(forKey: .to) as? ProfileMainController else {
            context.completeTransition(!context.transitionWasCancelled)
            return
        }
        let container = context.containerView
        to.view.frame = context.finalFrame(for: to)
        container.addSubview(to.view)
        to.view.layoutIfNeeded()
        guard context.isAnimated else {
            context.completeTransition(!context.transitionWasCancelled)
            return
        }

        let source = from.youTile
        let target = to.photoPlate
        let start = source.convert(source.bounds, to: container)
        let end = target.convert(target.bounds, to: container)
        let duration = transitionDuration(using: context)
        to.view.alpha = 0

        let travels = !UIAccessibilityIsReduceMotionEnabled() && source.window != nil
            && container.bounds.intersects(start) && start.width > 0 && end.width > 0
        guard travels, let snapshot = source.snapshotView(afterScreenUpdates: false) else {
            UIView.animate(withDuration: duration, animations: {
                to.view.alpha = 1
            }, completion: { _ in
                context.completeTransition(!context.transitionWasCancelled)
            })
            return
        }

        snapshot.frame = start
        container.addSubview(snapshot)
        source.alpha = 0
        target.transform = AirYouTransition.transform(laying: end, over: start)
        let overTheCard = AirYouTransition.transform(laying: start, over: end)

        let options = UIViewKeyframeAnimationOptions(rawValue: UIViewAnimationOptions.curveEaseInOut.rawValue)
        UIView.animateKeyframes(withDuration: duration, delay: 0, options: options, animations: {
            UIView.addKeyframe(withRelativeStartTime: 0, relativeDuration: 1) {
                to.view.alpha = 1
                target.transform = .identity
                snapshot.transform = overTheCard
            }
            // The tile is gone before its enlarged pixels could show.
            UIView.addKeyframe(withRelativeStartTime: 0, relativeDuration: 0.3) {
                snapshot.alpha = 0
            }
        }, completion: { _ in
            snapshot.removeFromSuperview()
            source.alpha = 1
            target.transform = .identity
            to.view.alpha = 1
            context.completeTransition(!context.transitionWasCancelled)
        })
    }

    /// Lays a view that stands at `frame` over `other`: centre onto centre, scaled by the widths.
    static func transform(laying frame: CGRect, over other: CGRect) -> CGAffineTransform {
        let scale = other.width / frame.width
        return CGAffineTransform(translationX: other.midX - frame.midX, y: other.midY - frame.midY)
            .scaledBy(x: scale, y: scale)
    }
}

// MARK: - The ID

/// Your ID as "You" shows it: its three parts, and a new antispam.
enum AirYouId {
    struct Parts: Equatable {
        let key: String
        let antispam: String
        let check: String
    }

    /// The key, the antispam and the check of a whole ID; nil for anything else.
    static func parts(of address: String) -> Parts? {
        let hex = AirToxId.clean(address)
        guard hex.count == AirToxId.length else {
            return nil
        }
        let key = String(hex.prefix(AirToxId.keyLength))
        let antispam = String(hex.dropFirst(AirToxId.keyLength).prefix(AirToxId.antispamLength))
        let check = String(hex.suffix(AirToxId.checkLength))
        return Parts(key: key, antispam: antispam, check: check)
    }

    /// Any other 32-bit number than the antispam in use: the old ID stops taking requests.
    static func newAntispam(replacing current: OCTToxNoSpam) -> OCTToxNoSpam {
        var value = current
        while value == current {
            value = OCTToxNoSpam.random(in: OCTToxNoSpam.min...OCTToxNoSpam.max)
        }
        return value
    }
}

/// The modules of a QR code, as CoreImage encodes them at level M, without CI's own margin of one module.
struct AirQRSymbol: Equatable {
    /// The level of today on iOS (F6).
    static let level = "M"

    let count: Int
    private let dark: [Bool]

    private static let context = CIContext()

    init?(text: String) {
        guard !text.isEmpty, let data = text.data(using: .utf8), let filter = CIFilter(name: "CIQRCodeGenerator") else {
            return nil
        }
        filter.setValue(data, forKey: "inputMessage")
        filter.setValue(AirQRSymbol.level, forKey: "inputCorrectionLevel")
        guard let output = filter.outputImage,
              let image = AirQRSymbol.context.createCGImage(output, from: output.extent),
              image.width == image.height, image.width > 2 else {
            return nil
        }
        let side = image.width
        var pixels = [UInt8](repeating: 255, count: side * side)
        let drawn: Bool = pixels.withUnsafeMutableBytes { buffer in
            guard let bitmap = CGContext(data: buffer.baseAddress, width: side, height: side, bitsPerComponent: 8,
                                         bytesPerRow: side, space: CGColorSpaceCreateDeviceGray(),
                                         bitmapInfo: CGImageAlphaInfo.none.rawValue) else {
                return false
            }
            bitmap.interpolationQuality = .none
            bitmap.draw(image, in: CGRect(x: 0, y: 0, width: side, height: side))
            return true
        }
        guard drawn else {
            return nil
        }
        // The first row of the bitmap is the top of the code.
        count = side - 2
        var modules = [Bool](repeating: false, count: count * count)
        for y in 0..<count {
            for x in 0..<count {
                modules[y * count + x] = pixels[(y + 1) * side + x + 1] < 128
            }
        }
        dark = modules
    }

    func isDark(x: Int, y: Int) -> Bool {
        return dark[y * count + x]
    }
}

/// A QR code, dark modules on white in both themes: that is what cameras read best (task 20, section 4). Every
/// module is the same whole number of device pixels, with a quiet zone of at least four modules; the rest of the
/// side goes to the white margin, so no module blurs into the next at any scale. The view asks for `side`, larger
/// when a module would fall under qr-module-min.
final class AirQRView: UIView {
    /// The largest side of a code (qr-max): the full-screen code of a tablet stops growing here.
    static let maxSide: CGFloat = KQSize.qrMax
    /// The white zone round the code, in modules, as the QR specification asks.
    static let quietModules = 4

    var text = "" {
        didSet {
            if text != oldValue {
                symbol = AirQRSymbol(text: text)
                invalidateIntrinsicContentSize()
                setNeedsDisplay()
            }
        }
    }

    /// The side the view asks for, quiet zone included.
    var side: CGFloat = KQSize.qrCompact {
        didSet {
            if side != oldValue {
                invalidateIntrinsicContentSize()
                setNeedsDisplay()
            }
        }
    }

    private(set) var symbol: AirQRSymbol?

    /// The modules across, without the quiet zone; 0 without a code.
    var moduleCount: Int {
        return symbol?.count ?? 0
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        // Set off by its ground, as every card is: no frame around it.
        backgroundColor = KQColor.fixedWhite
        layer.cornerRadius = KQRadius.card
        contentMode = .redraw
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitImage
        accessibilityLabel = String(localized: "air_you_qr")
        accessibilityHint = String(localized: "air_you_qr_hint")
        accessibilityIdentifier = "air.you.qr"
        // A QR code reads the same in every language: it is never mirrored.
        semanticContentAttribute = .forceLeftToRight
        snp.makeConstraints {
            $0.height.equalTo(snp.width)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var intrinsicContentSize: CGSize {
        let side = AirQRView.side(for: moduleCount, wanted: self.side, least: KQSize.qrModuleMin)
        return CGSize(width: side, height: side)
    }

    override func draw(_ rect: CGRect) {
        guard let context = UIGraphicsGetCurrentContext() else {
            return
        }
        paintModules(in: context, size: bounds.size, scale: contentScaleFactor)
    }

    /// The code as the view draws it at `scale`, on its white card with the corners of the card clear.
    func picture(scale: CGFloat) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        format.opaque = false
        let size = bounds.size
        return UIGraphicsImageRenderer(size: size, format: format).image { renderer in
            KQColor.fixedWhite.setFill()
            UIBezierPath(roundedRect: CGRect(origin: .zero, size: size), cornerRadius: KQRadius.card).fill()
            paintModules(in: renderer.cgContext, size: size, scale: scale)
        }
    }

    private func paintModules(in context: CGContext, size: CGSize, scale: CGFloat) {
        guard let symbol = symbol, scale > 0 else {
            return
        }
        let widthPixels = Int(floor(size.width * scale))
        let heightPixels = Int(floor(size.height * scale))
        let module = AirQRView.modulePixels(modules: symbol.count, sidePixels: min(widthPixels, heightPixels))
        let left = (widthPixels - module * symbol.count) / 2
        let top = (heightPixels - module * symbol.count) / 2
        context.saveGState()
        context.setShouldAntialias(false)
        context.scaleBy(x: 1 / scale, y: 1 / scale)
        context.setFillColor(KQColor.fixedBlack.cgColor)
        for y in 0..<symbol.count {
            var x = 0
            // A run of dark modules in a row is one rectangle.
            while x < symbol.count {
                guard symbol.isDark(x: x, y: y) else {
                    x += 1
                    continue
                }
                let start = x
                while x < symbol.count && symbol.isDark(x: x, y: y) {
                    x += 1
                }
                context.fill(CGRect(x: left + start * module, y: top + y * module, width: (x - start) * module, height: module))
            }
        }
        context.restoreGState()
    }

    /// Whole device pixels a module for `modules` across in `sidePixels`, the quiet zone included; at least 1.
    static func modulePixels(modules: Int, sidePixels: Int) -> Int {
        let span = modules + 2 * quietModules
        return max(1, sidePixels / max(1, span))
    }

    /// The side for `modules` across: `wanted`, or larger when a module would fall under `least`.
    static func side(for modules: Int, wanted: CGFloat, least: CGFloat) -> CGFloat {
        guard modules > 0 else {
            return wanted
        }
        return max(wanted, CGFloat(modules + 2 * quietModules) * least)
    }

    /// The side of the full-screen code: the largest whole number of device pixels a module, quiet zone included,
    /// that stands in `room` and is no larger than `max`; never under `least`, the compact side.
    static func fullSide(modules: Int, room: CGFloat, max maxSide: CGFloat, least: CGFloat, scale: CGFloat) -> CGFloat {
        guard modules > 0, scale > 0 else {
            return least
        }
        let span = modules + 2 * quietModules
        let module = Swift.max(1, Int(floor(Swift.min(room, maxSide) * scale)) / span)
        return Swift.max(least, CGFloat(module * span) / scale)
    }
}

/// The three parts of your ID, each named, in groups of four.
final class AirIdPartsView: UIView {
    /// On My profile, above the ID: how our node is linked, in the words of the Network screen's Link row; it reads in
    /// the language's direction. Sign-in shows the ID alone.
    let connectionValue = AirKit.label(.body, color: KQColor.ink, lines: 0)
    private weak var connection: UIView?
    private let keyValue = AirKit.label(.mono, color: KQColor.ink, lines: 0)
    private let antispamValue = AirKit.label(.mono, color: KQColor.ink, lines: 0)
    private let checkValue = AirKit.label(.mono, color: KQColor.ink, lines: 0)

    override convenience init(frame: CGRect) {
        self.init(showsConnection: false)
    }

    init(showsConnection: Bool) {
        super.init(frame: .zero)
        backgroundColor = KQColor.surface
        layer.cornerRadius = KQRadius.card
        accessibilityIdentifier = "air.you.id"

        let rows = [
            part(String(localized: "air_you_part_key"), keyValue),
            part(String(localized: "air_you_part_antispam"), antispamValue),
            part(String(localized: "air_you_part_check"), checkValue),
        ]
        let stack = AirKit.column(rows, spacing: KQSpace.x12)
        // An ID reads left to right in every language.
        stack.semanticContentAttribute = .forceLeftToRight
        var column: UIView = stack
        if showsConnection {
            connectionValue.textAlignment = .natural
            let connection = AirKit.column([caption(String(localized: "air_you_connection")), connectionValue],
                                           spacing: KQSpace.x4)
            connection.isAccessibilityElement = true
            connection.accessibilityIdentifier = "air.you.connection"
            column = AirKit.column([connection, stack], spacing: KQSpace.x12)
            self.connection = connection
            setConnection(.connecting)
        }
        addSubview(column)
        column.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(KQSpace.x16)
        }
    }

    /// Direct, via a relay, or not yet: the value of the Network screen's Link row for the state.
    func setConnection(_ state: AirNetworkState) {
        switch state {
            case .direct:
                connectionValue.text = String(localized: "air_network_link_direct")
            case .relay:
                connectionValue.text = String(localized: "air_network_link_relay")
            case .connecting, .restricted, .offline:
                connectionValue.text = String(localized: "air_network_link_none")
        }
        connection?.accessibilityLabel = String(localized: "air_you_connection")
        connection?.accessibilityValue = connectionValue.text
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(address: String) {
        guard let parts = AirYouId.parts(of: address) else {
            keyValue.text = address
            antispamValue.text = nil
            checkValue.text = nil
            return
        }
        set(keyValue, AirKeyFormat.lines(parts.key))
        set(antispamValue, AirKeyFormat.lines(parts.antispam))
        set(checkValue, AirKeyFormat.lines(parts.check))
    }

    private func caption(_ name: String) -> UILabel {
        let title = AirKit.label(.caption, color: KQColor.ink3)
        title.text = name
        return title
    }

    private func part(_ name: String, _ value: UILabel) -> UIView {
        let title = caption(name)
        value.isAccessibilityElement = true
        value.accessibilityLabel = name
        value.textAlignment = .left
        return AirKit.column([title, value], spacing: KQSpace.x4)
    }

    private func set(_ label: UILabel, _ text: String) {
        label.text = text
        label.accessibilityValue = text.replacingOccurrences(of: "\n", with: " ")
    }
}

/// Your photo, or your initials on the ink tile; a tap changes it. On My profile it carries the state of your node:
/// the dot of the "you" block (icon-small in a stroke-focus ring of the page colour) at its bottom end corner.
final class AirYouPhotoButton: UIControl {
    static let side: CGFloat = KQSpace.x64

    private let tile: AirTileView
    private let stateDot = UIView()
    private(set) var network: AirNetworkState?
    /// KHANDAQ (redesign v2, C10): off where the state is said in words beside the photo; the state is still kept.
    var showsStateDot = true {
        didSet {
            stateDot.isHidden = !showsStateDot || network == nil
        }
    }

    init(side: CGFloat = AirYouPhotoButton.side, cornerRadius: CGFloat = KQRadius.control,
         initialsFont: UIFont = KQFont.font(.caption, weight: 600)) {
        tile = AirTileView(side: side, initialsFont: initialsFont, cornerRadius: cornerRadius)
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = String(localized: "air_you_photo")
        accessibilityHint = String(localized: "air_you_photo_hint")
        accessibilityIdentifier = "air.you.photo"
        tile.isUserInteractionEnabled = false
        addSubview(tile)
        tile.snp.makeConstraints {
            $0.edges.equalToSuperview()
            $0.size.equalTo(side)
        }
        let ring = KQSize.iconSmall + 2 * KQStroke.focus
        stateDot.isHidden = true
        stateDot.isUserInteractionEnabled = false
        stateDot.layer.cornerRadius = ring / 2
        stateDot.layer.borderWidth = KQStroke.focus
        addSubview(stateDot)
        stateDot.snp.makeConstraints {
            $0.size.equalTo(ring)
            $0.trailing.bottom.equalToSuperview()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.6 : 1
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        stateDot.layer.borderColor = airCGColor(KQColor.bg)
    }

    func configure(initials: String, photo: UIImage?) {
        tile.configure(style: .me(initials: initials), photo: photo)
    }

    /// The dot of the state of your node (D6), in the colour of the "you" block.
    func setState(_ state: AirNetworkState) {
        network = state
        stateDot.isHidden = !showsStateDot
        stateDot.backgroundColor = AirYouPresencePill.dotColor(state)
        stateDot.layer.borderColor = airCGColor(KQColor.bg)
    }
}

/// KHANDAQ (redesign v2, C10): the photo in the middle with the camera badge on its bottom trailing corner, reaching a
/// little out of it as the kit draws it; the badge takes its taps there too.
final class AirYouPhotoRow: UIView {
    init(photo: UIView, badge: UIView) {
        super.init(frame: .zero)
        addSubview(photo)
        addSubview(badge)
        photo.snp.makeConstraints {
            $0.top.bottom.centerX.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
        }
        badge.snp.makeConstraints {
            $0.centerX.equalTo(photo.snp.trailing).offset(-KQSpace.x12)
            $0.centerY.equalTo(photo.snp.bottom).offset(-KQSpace.x12)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        return super.point(inside: point, with: event)
            || subviews.contains { !$0.isHidden && $0.isUserInteractionEnabled && $0.frame.contains(point) }
    }
}

/// KHANDAQ (tester 8254): a field for a text that wraps onto as many lines as it takes and grows with them, and
/// keeps what Tox carries (`maxBytes` in UTF-8). Return finishes the editing (a name or a status is one paragraph);
/// the text is handed over when the editing ends: Done, or a tap elsewhere. KHANDAQ (task 20): at rest it has no frame
/// and the ground of its place; while edited it is framed as before (raised, the ink line).
final class AirYouTextArea: UIView, UITextViewDelegate {
    let textView = UITextView()
    var onCommit: ((String) -> Void)?
    /// KHANDAQ (names, docs/NAMES.md §3.3): each change of the text, for the check of a name as it is typed.
    var onChange: ((String) -> Void)?
    /// The width it would take changed: the editing began or ended, or the text is another.
    var onLayoutChange: (() -> Void)?

    private let maxBytes: Int
    private let placeholderLabel = UILabel()
    private let role: KQFontRole

    var text: String {
        get {
            return textView.text ?? ""
        }
        set {
            textView.text = newValue
            updatePlaceholder()
            onLayoutChange?()
        }
    }

    var isEditing: Bool {
        return textView.isFirstResponder
    }

    init(placeholder: String, maxBytes: Int, role: KQFontRole = .body, centered: Bool = false) {
        self.maxBytes = maxBytes
        self.role = role
        super.init(frame: .zero)
        layer.cornerRadius = KQRadius.field
        layer.borderWidth = KQStroke.hairline

        let font = KQFont.font(role)
        textView.font = font
        textView.adjustsFontForContentSizeCategory = true
        textView.textColor = KQColor.ink
        textView.tintColor = KQColor.ink
        textView.backgroundColor = .clear
        textView.isScrollEnabled = false
        textView.autocorrectionType = .no
        textView.textAlignment = centered ? .center : .natural
        // The same inner margins as the one-line field: 12 at the sides, the text centred in 44 points.
        textView.textContainer.lineFragmentPadding = 0
        let vertical = max(0, (KQSize.targetIos - font.lineHeight) / 2)
        textView.textContainerInset = UIEdgeInsets(top: vertical, left: 0, bottom: vertical, right: 0)
        textView.delegate = self
        addSubview(textView)
        textView.snp.makeConstraints {
            $0.top.bottom.equalToSuperview()
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x12)
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }

        placeholderLabel.text = placeholder
        placeholderLabel.font = font
        placeholderLabel.adjustsFontForContentSizeCategory = true
        placeholderLabel.textColor = KQColor.ink3
        placeholderLabel.numberOfLines = 0
        placeholderLabel.textAlignment = textView.textAlignment
        placeholderLabel.isAccessibilityElement = false
        addSubview(placeholderLabel)
        placeholderLabel.snp.makeConstraints {
            $0.leading.trailing.equalTo(textView)
            $0.top.equalTo(textView).offset(vertical)
        }
        applyColors()
        updatePlaceholder()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The width of the text on one line with the margins of the field; the placeholder's while it is empty.
    var fittingWidth: CGFloat {
        let shown = text.isEmpty ? (placeholderLabel.text ?? "") : text
        let font = textView.font ?? KQFont.font(role)
        let width = (shown as NSString).size(withAttributes: [.font: font]).width
        // The caret stands after the last letter.
        return ceil(width) + 2 * KQSpace.x12 + KQStroke.focus
    }

    /// The middle of the first line, from the top of the field.
    var firstLineMiddle: CGFloat {
        let font = textView.font ?? KQFont.font(role)
        return textView.textContainerInset.top + font.lineHeight / 2
    }

    /// The caret in the field, all of the text chosen.
    func beginEditing() {
        guard textView.becomeFirstResponder() else {
            return
        }
        textView.selectedTextRange = textView.textRange(from: textView.beginningOfDocument, to: textView.endOfDocument)
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyColors()
        onLayoutChange?()
    }

    func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText string: String) -> Bool {
        if string == "\n" {
            textView.resignFirstResponder()
            return false
        }
        let current = textView.text ?? ""
        guard let swiftRange = Range(range, in: current) else {
            return false
        }
        let next = current.replacingCharacters(in: swiftRange, with: string)
        return next.utf8.count <= maxBytes && !next.contains("\n")
    }

    func textViewDidChange(_ textView: UITextView) {
        updatePlaceholder()
        onChange?(text)
    }

    func textViewDidBeginEditing(_ textView: UITextView) {
        applyColors()
        onLayoutChange?()
    }

    func textViewDidEndEditing(_ textView: UITextView) {
        applyColors()
        onCommit?(text)
        onLayoutChange?()
    }

    private func updatePlaceholder() {
        placeholderLabel.isHidden = !(textView.text ?? "").isEmpty
    }

    private func applyColors() {
        let focused = textView.isFirstResponder
        backgroundColor = focused ? KQColor.raised : .clear
        layer.borderColor = airCGColor(focused ? KQColor.ink : .clear)
    }
}

// MARK: - The views of My profile

/// A view at its own size in the middle of the width of a column.
final class AirYouCentered: UIView {
    init(_ content: UIView) {
        super.init(frame: .zero)
        addSubview(content)
        content.snp.makeConstraints {
            $0.top.bottom.centerX.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
            $0.trailing.lessThanOrEqualToSuperview()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

/// The `edit` glyph after the name and in the status card: icon-small in the third ink, a target of 44 points.
final class AirYouGlyphButton: UIButton {
    init(icon: String, label: String) {
        super.init(frame: .zero)
        setImage(AirIcon.image(icon, side: KQSize.iconSmall), for: .normal)
        tintColor = KQColor.ink3
        accessibilityLabel = label
        showsLargeContentViewer = true
        largeContentTitle = label
        largeContentImage = AirIcon.image(icon)
        snp.makeConstraints {
            $0.size.equalTo(KQSize.targetIos)
        }
        setContentHuggingPriority(.required, for: .horizontal)
        setContentCompressionResistancePriority(.required, for: .horizontal)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

/// The name in the middle of the column, as wide as it is, and the edit glyph right after it. While the name is
/// edited the field takes the whole width but the glyph's.
final class AirYouHugRow: UIView {
    let field: AirYouTextArea
    let glyph: UIView
    private var fieldWidth: Constraint?
    private var glyphMiddle: Constraint?

    init(field: AirYouTextArea, glyph: UIView) {
        self.field = field
        self.glyph = glyph
        super.init(frame: .zero)
        addSubview(field)
        addSubview(glyph)
        let pair = UILayoutGuide()
        addLayoutGuide(pair)
        pair.snp.makeConstraints {
            $0.leading.equalTo(field)
            $0.trailing.equalTo(glyph)
            $0.centerX.equalToSuperview()
        }
        field.snp.makeConstraints {
            $0.top.bottom.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
            fieldWidth = $0.width.equalTo(KQSize.targetIos).constraint
        }
        glyph.snp.makeConstraints {
            $0.leading.equalTo(field.snp.trailing)
            $0.trailing.lessThanOrEqualToSuperview()
            glyphMiddle = $0.centerY.equalTo(field.snp.top).offset(KQSize.targetIos / 2).constraint
        }
        field.onLayoutChange = { [weak self] in
            self?.setNeedsLayout()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        let room = max(KQSize.targetIos, bounds.width - KQSize.targetIos)
        let width = field.isEditing ? room : min(room, field.fittingWidth)
        fieldWidth?.update(offset: width)
        // The glyph beside the first line of the name.
        glyphMiddle?.update(offset: field.firstLineMiddle)
        super.layoutSubviews()
    }
}

/// D6, F5: the state of your node under your name in short words (online, connecting, offline) after the dot of the
/// "you" block; how it is linked is said in Details. A tap opens the Network screen.
final class AirYouPresencePill: UIControl {
    /// The dot stands on the first line of the words: when they wrap at the largest text sizes it stays beside that
    /// line, inside the pill, not halfway down the block. The row centres the dot's place and the words as before; the
    /// dot sits in its place, lifted to the middle of the first line when the words wrap.
    let dot = UIView()
    let words = AirKit.label(.label, color: KQColor.ink2, lines: 0)
    private(set) var network: AirNetworkState?
    private let dotPlace = UIView()
    private let row = UIStackView()
    private var dotLift: Constraint?

    override init(frame: CGRect) {
        super.init(frame: frame)
        // KHANDAQ (redesign v2, C10): the kit's line of the state (.id-online): no plate, the words of online in the
        // colour of its dot.
        backgroundColor = UIColor.clear
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityHint = String(localized: "air_net_hint")
        accessibilityIdentifier = "air.you.presence"
        dot.layer.cornerRadius = KQSize.dot / 2
        dot.isUserInteractionEnabled = false
        words.textAlignment = .natural
        row.addArrangedSubview(dotPlace)
        row.addArrangedSubview(words)
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpace.x6
        row.isUserInteractionEnabled = false
        addSubview(row)
        dotPlace.addSubview(dot)
        dotPlace.snp.makeConstraints {
            $0.size.equalTo(KQSize.dot)
        }
        dot.snp.makeConstraints {
            $0.size.equalTo(KQSize.dot)
            $0.centerX.equalToSuperview()
            dotLift = $0.centerY.equalToSuperview().constraint
        }
        row.snp.makeConstraints {
            $0.leading.trailing.equalToSuperview().inset(KQSpace.x12)
            $0.top.bottom.equalToSuperview().inset(KQSpace.x6)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.chip)
        }
    }

    /// The height of one line of the words at the text size of now, as the label measures it, in whole pixels.
    private func lineHeight() -> CGFloat {
        let room = CGRect(x: 0, y: 0, width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude)
        let scale = max(traitCollection.displayScale, 1)
        return ceil(words.textRect(forBounds: room, limitedToNumberOfLines: 1).height * scale) / scale
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    var text: String? {
        return words.text
    }

    func setState(_ state: AirNetworkState) {
        network = state
        words.text = AirYouPresencePill.words(state)
        dot.backgroundColor = AirYouPresencePill.dotColor(state)
        words.textColor = state == .direct || state == .relay ? KQColor.live : KQColor.ink2
        accessibilityLabel = words.text
    }

    /// The pill's words: online, connecting (a restricted network too, as elsewhere in NET-01) or offline. How the
    /// node is linked is said in Details.
    static func words(_ state: AirNetworkState) -> String {
        switch state {
            case .direct, .relay:
                return String(localized: "air_you_presence_online")
            case .connecting, .restricted:
                // The title of the Network screen for connecting, as it is.
                return String(localized: "air_network_title_connecting")
            case .offline:
                return String(localized: "air_you_presence_offline")
        }
    }

    /// The dot of a state, as the "you" block draws it.
    static func dotColor(_ state: AirNetworkState) -> UIColor {
        switch state {
            case .direct, .relay:
                return KQColor.live
            case .connecting, .restricted:
                return KQColor.ink3
            case .offline:
                return KQColor.danger
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        row.layoutIfNeeded()
        // One line: the dot in its place, in the middle of the words as the row centres them. Lines that wrap: lifted
        // to the middle of the first of them, in whole pixels.
        let line = lineHeight()
        let scale = max(traitCollection.displayScale, 1)
        let lift = words.bounds.height < 1.5 * line ? 0
            : ((words.frame.minY + line / 2 - dotPlace.frame.midY) * scale).rounded() / scale
        dotLift?.update(offset: lift)
        // Round as a pill of one line: words that wrap make a rounded box with the same ends, not a ball.
        let oneLine = max(KQSize.chip, line + 2 * KQSpace.x6)
        layer.cornerRadius = min(min(bounds.height, oneLine) / 2, KQRadius.round)
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.6 : 1
        }
    }
}

/// The status on a card: an opening quote, the status, the edit glyph. A tap anywhere on the card but the field
/// puts the caret in the field.
///
/// KHANDAQ (redesign v2, C10): the kit's status line (.id-edit.sub): no card and no quote, the words in the middle in the
/// second ink with the glyph right after them, as the name has it; the whole line still puts the caret in the field.
final class AirYouStatusCard: UIControl {
    let field: AirYouTextArea
    let glyph: AirYouGlyphButton
    private let row: AirYouHugRow

    init(field: AirYouTextArea, glyph: AirYouGlyphButton) {
        self.field = field
        self.glyph = glyph
        row = AirYouHugRow(field: field, glyph: glyph)
        super.init(frame: .zero)
        backgroundColor = UIColor.clear
        accessibilityIdentifier = "air.you.statusCard"
        glyph.accessibilityIdentifier = "air.you.editStatus"
        field.textView.textColor = KQColor.ink2
        addSubview(row)
        row.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        guard let hit = super.hitTest(point, with: event) else {
            return nil
        }
        // The field and the glyph take their own touches; the rest of the card is one button.
        if hit === glyph || hit.isDescendant(of: field) {
            return hit
        }
        return self
    }
}

/// An action of your link: a round glyph over its label, at most two lines, or the glyph at the start and the
/// label beside it when the tiles stand one a row. One a row with a word too wide to stand beside the glyph (the
/// largest text sizes on the narrowest phone), the glyph stays over the label and the label takes the whole width.
///
/// KHANDAQ (redesign v2, C10): the kit's action (.id-act): the glyph in the action colour without its disc (the danger
/// colour for Reset link), the label at the weight of a button; Share profile filled in the action colour.
final class AirYouTile: UIControl {
    let title: String
    private let danger: Bool
    private let filled: Bool
    private let circle = UIView()
    private let glyph = UIImageView()
    let label = AirKit.label(.label, weight: 600, color: KQColor.ink, lines: AirYouTiles.lines)
    private var upright: [Constraint] = []
    private var beside: [Constraint] = []

    /// The glyph at the start and the label beside it.
    var isWide = false {
        didSet {
            guard isWide != oldValue else {
                return
            }
            applyShape()
        }
    }
    /// One tile a row: the label takes as many lines as it needs.
    var standsAlone = false {
        didSet {
            guard standsAlone != oldValue else {
                return
            }
            applyShape()
        }
    }

    init(icon: String, title: String, danger: Bool, filled: Bool = false) {
        self.title = title
        self.danger = danger
        self.filled = filled
        super.init(frame: .zero)
        backgroundColor = KQColor.surface
        layer.cornerRadius = KQRadius.card
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = title
        circle.isUserInteractionEnabled = false
        glyph.image = AirIcon.image(icon)
        glyph.contentMode = .scaleAspectFit
        circle.addSubview(glyph)
        label.text = title
        label.isUserInteractionEnabled = false
        // The kit's size and weight of a button grow no further than the fourth accessibility size, where the old
        // caption ended: the longest Russian word of a tile stays whole on the narrowest phone.
        label.maximumContentSizeCategory = .accessibilityExtraLarge
        addSubview(circle)
        addSubview(label)
        circle.snp.makeConstraints {
            $0.size.equalTo(KQSize.icon)
        }
        // The kit's action is you-action high; taller only for longer words.
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.youAction)
        }
        glyph.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(KQSize.icon)
        }
        circle.snp.prepareConstraints {
            upright.append($0.top.equalToSuperview().inset(KQSpace.x12).constraint)
            upright.append($0.centerX.equalToSuperview().constraint)
            beside.append($0.leading.equalToSuperview().inset(KQSpace.x12).constraint)
            beside.append($0.centerY.equalToSuperview().constraint)
            beside.append($0.top.greaterThanOrEqualToSuperview().inset(KQSpace.x12).constraint)
        }
        label.snp.prepareConstraints {
            upright.append($0.top.equalTo(circle.snp.bottom).offset(KQSpace.x6).constraint)
            upright.append($0.leading.trailing.equalToSuperview().inset(KQSpace.x8).constraint)
            upright.append($0.bottom.lessThanOrEqualToSuperview().inset(KQSpace.x12).constraint)
            beside.append($0.leading.equalTo(circle.snp.trailing).offset(KQSpace.x12).constraint)
            beside.append($0.trailing.equalToSuperview().inset(KQSpace.x12).constraint)
            beside.append($0.centerY.equalToSuperview().constraint)
            beside.append($0.top.greaterThanOrEqualToSuperview().inset(KQSpace.x12).constraint)
        }
        applyShape()
        tint()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isEnabled: Bool {
        didSet {
            tint()
            accessibilityTraits = isEnabled ? UIAccessibilityTraitButton : UIAccessibilityTraitButton | UIAccessibilityTraitNotEnabled
        }
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.6 : 1
        }
    }

    /// Whether the label stands in `width` inside a tile of one row: two lines at most, no word broken.
    func fits(_ width: CGFloat) -> Bool {
        return AirYouTiles.labelFits(title, font: label.font, width: width - 2 * KQSpace.x8, lines: AirYouTiles.lines)
    }

    /// Whether every word of the label stands beside the glyph in a tile `width` wide.
    func wordsStandBeside(_ width: CGFloat) -> Bool {
        return AirYouTiles.labelFits(title, font: label.font, width: width - 3 * KQSpace.x12 - KQSize.icon,
                                     lines: Int.max)
    }

    private func applyShape() {
        (isWide ? upright : beside).forEach { $0.deactivate() }
        (isWide ? beside : upright).forEach { $0.activate() }
        label.numberOfLines = standsAlone ? 0 : AirYouTiles.lines
        label.textAlignment = isWide ? .natural : .center
    }

    private func tint() {
        if filled && isEnabled {
            backgroundColor = KQColor.accent
            glyph.tintColor = KQColor.onAccent
            label.textColor = KQColor.onAccent
            return
        }
        backgroundColor = KQColor.surface
        glyph.tintColor = !isEnabled ? KQColor.ink3 : danger ? KQColor.danger : KQColor.accent
        label.textColor = isEnabled ? KQColor.ink : KQColor.ink3
    }
}

/// The four actions: one row of four when every label stands in its tile, else two rows of two, else one tile a
/// row with the glyph at the start (docs/DESIGN-my-profile.md 2.1, item 4). The tiles of a row are as tall as the
/// tallest of them.
final class AirYouTiles: UIView {
    static let lines = 2

    let tiles: [AirYouTile]
    private let rows = UIStackView()
    private(set) var columns = 0
    /// KHANDAQ (redesign v2, C10): two a row at most on a phone, as the kit draws them; four where the page is wide.
    var mostColumns = 2 {
        didSet {
            if mostColumns != oldValue {
                setNeedsLayout()
            }
        }
    }

    init(tiles: [AirYouTile]) {
        self.tiles = tiles
        super.init(frame: .zero)
        rows.axis = .vertical
        rows.spacing = KQSpace.x8
        addSubview(rows)
        rows.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        arrange(columns: mostColumns)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        let count = AirYouTiles.columns(width: bounds.width, gap: KQSpace.x8, most: mostColumns) { width in
            self.tiles.allSatisfy { $0.fits(width) }
        }
        if bounds.width > 0 && count != columns {
            arrange(columns: count)
        }
        if columns == 1 {
            for tile in tiles {
                tile.isWide = tile.wordsStandBeside(bounds.width)
            }
        }
        super.layoutSubviews()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            setNeedsLayout()
        }
    }

    private func arrange(columns: Int) {
        self.columns = columns
        for row in rows.arrangedSubviews {
            rows.removeArrangedSubview(row)
            row.removeFromSuperview()
        }
        for start in stride(from: 0, to: tiles.count, by: columns) {
            let row = UIStackView(arrangedSubviews: Array(tiles[start..<min(tiles.count, start + columns)]))
            row.axis = .horizontal
            row.alignment = .fill
            row.distribution = .fillEqually
            row.spacing = KQSpace.x8
            rows.addArrangedSubview(row)
        }
        for tile in tiles {
            tile.standsAlone = columns == 1
            tile.isWide = columns == 1 && tile.wordsStandBeside(bounds.width)
        }
    }

    /// The columns of the tiles in `width`: four when `fits` says every label stands in the width of a tile of
    /// four, else two, else one; no more than `most`.
    static func columns(width: CGFloat, gap: CGFloat, most: Int = 4, fits: (CGFloat) -> Bool) -> Int {
        for columns in [4, 2] where columns <= most {
            let tile = (width - CGFloat(columns - 1) * gap) / CGFloat(columns)
            if fits(tile) {
                return columns
            }
        }
        return 1
    }

    /// Whether `text` stands in `width` in `lines` lines at most, no word wider than the width. The words are the
    /// system's words of the text, so Chinese, which has no spaces, is measured a word at a time too.
    static func labelFits(_ text: String, font: UIFont, width: CGFloat, lines: Int) -> Bool {
        guard width > 0 else {
            return false
        }
        let attributes: [NSAttributedStringKey: Any] = [.font: font]
        var wordsFit = true
        text.enumerateSubstrings(in: text.startIndex..<text.endIndex, options: .byWords) { word, _, _, stop in
            guard let word = word else {
                return
            }
            if ceil((word as NSString).size(withAttributes: attributes).width) > width {
                wordsFit = false
                stop = true
            }
        }
        guard wordsFit else {
            return false
        }
        let height = (text as NSString).boundingRect(with: CGSize(width: width, height: .greatestFiniteMagnitude),
                                                     options: [.usesLineFragmentOrigin, .usesFontLeading],
                                                     attributes: attributes, context: nil).height
        return Int(round(height / font.lineHeight)) <= lines
    }
}

/// The card of your QR code (D1): "My QR code" over "Scan to add me" at the start, the code at qr-compact at the
/// end; above it with the code in the middle when the words do not stand beside it; the code over its words where
/// the card stands beside who you are. One button: a tap opens the code full screen.
final class AirYouQrCard: UIControl {
    enum Shape {
        case beside
        case stacked
        case upright
    }

    let code = AirQRView()
    let titleLabel = AirKit.label(.heading, color: KQColor.ink, lines: 0)
    let hintLabel = AirKit.label(.caption, color: KQColor.ink2, lines: 0)
    /// KHANDAQ (redesign v2, C10 qr; as Android): the kit's "Make bigger" under the words, in the action colour after
    /// the maximize glyph, while there is a code to make bigger. What a tap on the card does; for the eye only,
    /// VoiceOver hears the card's own hint.
    let biggerLabel = AirKit.label(.label, color: KQColor.accent, lines: 0)
    let biggerLine = UIView()
    private let biggerGlyph = UIImageView(image: AirIcon.image("maximize-2", side: KQSize.iconSmall))
    private var biggerAtStart: Constraint?
    private var biggerInMiddle: Constraint?
    private let words = UIStackView()
    private let stack = UIStackView()
    /// Upright beside who you are the card is as wide as its code and its padding; who you are takes the rest.
    private var uprightWidth: NSLayoutConstraint?

    /// The shape the page asks for: beside on the phone, upright beside who you are. Upright needs no width to
    /// decide, so it is shown at once and the page lays out with the card's own width.
    var shape: Shape = .beside {
        didSet {
            if shape == .upright && shown != .upright {
                show(.upright)
            }
            setNeedsLayout()
        }
    }
    private(set) var shown: Shape?

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.surface
        layer.cornerRadius = KQRadius.card
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = String(localized: "air_you_qr")
        accessibilityIdentifier = "air.you.qrCard"
        titleLabel.text = String(localized: "qr_screen_title")
        code.side = KQSize.qrCompact
        code.isUserInteractionEnabled = false
        // The code keeps its side; the words take the rest of the card.
        for axis in [UILayoutConstraintAxis.horizontal, .vertical] {
            code.setContentHuggingPriority(UILayoutPriority(999), for: axis)
            code.setContentCompressionResistancePriority(UILayoutPriority(999), for: axis)
        }
        words.axis = .vertical
        words.spacing = KQSpace.x4
        words.addArrangedSubview(titleLabel)
        words.addArrangedSubview(hintLabel)
        biggerLabel.text = String(localized: "air_you_qr_bigger")
        biggerLabel.accessibilityIdentifier = "air.you.qrCard.bigger"
        biggerGlyph.tintColor = KQColor.accent
        biggerGlyph.contentMode = .scaleAspectFit
        let bigger = UIStackView(arrangedSubviews: [biggerGlyph, biggerLabel])
        bigger.axis = .horizontal
        bigger.alignment = .center
        bigger.spacing = KQSpace.x6
        biggerLine.addSubview(bigger)
        biggerGlyph.snp.makeConstraints {
            $0.size.equalTo(KQSize.iconSmall)
        }
        bigger.snp.makeConstraints {
            $0.top.bottom.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
            $0.trailing.lessThanOrEqualToSuperview()
            biggerAtStart = $0.leading.equalToSuperview().constraint
            biggerInMiddle = $0.centerX.equalToSuperview().constraint
        }
        biggerInMiddle?.deactivate()
        words.addArrangedSubview(biggerLine)
        words.setCustomSpacing(KQSpace.x6, after: hintLabel)
        stack.spacing = KQSpace.x16
        stack.alignment = .center
        stack.isUserInteractionEnabled = false
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview().inset(KQSpace.x16)
        }
        configure(link: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The code of your link, or none before the ID: then the card waits and says so (F9).
    func configure(link: String?) {
        code.text = link ?? ""
        isEnabled = link != nil
        biggerLine.isHidden = link == nil
        hintLabel.text = String(localized: link == nil ? "air_you_loading_id" : "air_you_qr_scan")
        accessibilityHint = link == nil ? hintLabel.text : String(localized: "air_you_qr_opens")
        accessibilityTraits = link == nil ? UIAccessibilityTraitButton | UIAccessibilityTraitNotEnabled : UIAccessibilityTraitButton
    }

    override func layoutSubviews() {
        var wanted = shape
        if wanted == .beside && !wordsStandBeside(width: bounds.width) {
            wanted = .stacked
        }
        if wanted != shown && bounds.width > 0 {
            show(wanted)
        }
        super.layoutSubviews()
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        setNeedsLayout()
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.6 : 1
        }
    }

    /// Beside the code the words need space-64 at least, no word broken, and no more height than the code.
    func wordsStandBeside(width: CGFloat) -> Bool {
        let room = width - 2 * KQSpace.x16 - code.intrinsicContentSize.width - KQSpace.x16
        guard room >= KQSpace.x64 else {
            return false
        }
        var texts: [(String, UIFont, CGFloat)] = [(titleLabel.text ?? "", titleLabel.font, room),
                                                  (hintLabel.text ?? "", hintLabel.font, room)]
        var height = KQSpace.x4
        if !biggerLine.isHidden {
            // Make bigger after its glyph, 6 under the hint.
            texts.append((biggerLabel.text ?? "", biggerLabel.font, room - KQSize.iconSmall - KQSpace.x6))
            height += KQSpace.x6
        }
        for (text, font, width) in texts {
            guard width > 0, AirYouTiles.labelFits(text, font: font, width: width, lines: Int.max) else {
                return false
            }
            height += ceil((text as NSString).boundingRect(with: CGSize(width: width, height: .greatestFiniteMagnitude),
                                                           options: [.usesLineFragmentOrigin, .usesFontLeading],
                                                           attributes: [.font: font], context: nil).height)
        }
        return height <= code.intrinsicContentSize.height
    }

    private func show(_ shape: Shape) {
        shown = shape
        for view in stack.arrangedSubviews {
            stack.removeArrangedSubview(view)
            view.removeFromSuperview()
        }
        let beside = shape == .beside
        stack.axis = beside ? .horizontal : .vertical
        stack.alignment = .center
        let alignment: NSTextAlignment = beside ? .natural : .center
        titleLabel.textAlignment = alignment
        hintLabel.textAlignment = alignment
        biggerLabel.textAlignment = alignment
        if beside {
            biggerInMiddle?.deactivate()
            biggerAtStart?.activate()
        }
        else {
            biggerAtStart?.deactivate()
            biggerInMiddle?.activate()
        }
        uprightWidth?.isActive = false
        uprightWidth = nil
        if shape == .upright {
            stack.addArrangedSubview(code)
            stack.addArrangedSubview(words)
            let width = widthAnchor.constraint(equalTo: code.widthAnchor, constant: 2 * KQSpace.x16)
            width.isActive = true
            uprightWidth = width
        }
        else {
            stack.addArrangedSubview(words)
            stack.addArrangedSubview(code)
        }
        if !beside {
            words.snp.remakeConstraints {
                $0.width.equalTo(stack)
            }
        }
        else {
            words.snp.removeConstraints()
        }
    }
}

/// Details: a row that opens and closes the parts of your ID, its chevron turning.
///
/// KHANDAQ (redesign v2, C10): a row of the card it shares with Password and PIN (.id-row): the ID card's glyph, the
/// title in ink, the chevron at the trailing end.
final class AirYouDisclosure: UIControl {
    private let titleLabel = AirKit.label(.body, color: KQColor.ink, lines: 0)
    private let chevron = UIImageView(image: AirIcon.image("chevron-down"))
    private(set) var isOpen = false

    init(title: String) {
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = title
        accessibilityIdentifier = "air.you.details"
        titleLabel.text = title
        chevron.tintColor = KQColor.ink2
        let glyph = UIImageView(image: AirIcon.image("id-card"))
        glyph.tintColor = KQColor.accent
        glyph.contentMode = .scaleAspectFit
        let row = UIStackView(arrangedSubviews: [glyph, titleLabel, chevron])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpace.x8
        row.isUserInteractionEnabled = false
        addSubview(row)
        glyph.snp.makeConstraints {
            $0.size.equalTo(KQSize.icon)
        }
        chevron.snp.makeConstraints {
            $0.size.equalTo(KQSize.iconSmall)
        }
        for view in [glyph, chevron] {
            view.setContentHuggingPriority(.required, for: .horizontal)
            view.setContentCompressionResistancePriority(.required, for: .horizontal)
        }
        row.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpacing.rowBlock)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(AirSettingRow.minHeight)
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func setOpen(_ open: Bool) {
        isOpen = open
        chevron.transform = open ? CGAffineTransform(rotationAngle: .pi) : .identity
    }
}
