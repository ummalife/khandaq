// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

protocol SettingsMainControllerDelegate: class {
    func settingsMainControllerShowAppearance(_ controller: SettingsMainController)
    func settingsMainControllerShowLanguage(_ controller: SettingsMainController)
    func settingsMainControllerShowNotifications(_ controller: SettingsMainController)
    func settingsMainControllerShowSounds(_ controller: SettingsMainController)
    func settingsMainControllerShowPrivacy(_ controller: SettingsMainController)
    func settingsMainControllerShowChats(_ controller: SettingsMainController)
    func settingsMainControllerShowDataAndStorage(_ controller: SettingsMainController)
    func settingsMainControllerShowCalls(_ controller: SettingsMainController)
    func settingsMainControllerShowTransfer(_ controller: SettingsMainController)
    func settingsMainControllerShowAdvancedSettings(_ controller: SettingsMainController)
    func settingsMainControllerShowHelp(_ controller: SettingsMainController)
    func settingsMainControllerShowAboutScreen(_ controller: SettingsMainController)
    /// KHANDAQ (redesign v2, C11 `settings`): the profile card opens My profile, and the Network screen (E4) for
    /// VoiceOver.
    func settingsMainControllerShowProfile(_ controller: SettingsMainController)
    func settingsMainControllerShowNetworkState(_ controller: SettingsMainController)
    #if DEBUG
    func settingsMainControllerShowDebug(_ controller: SettingsMainController)
    #endif
}

/// Settings (redesign stage 3, E18): the sections by task, each opening a screen of its own. KHANDAQ (task 19C,
/// SET-06): the sections of every client in their order (design/DESIGN.md, "Settings on the phone"): Appearance,
/// Notifications, Sounds, Privacy, Chats, Data and storage, Calls, Profile transfer, Network, then Help and About;
/// Startup is left out, as iOS starts no app by itself. Debugging is there only in debug builds.
///
/// KHANDAQ (redesign v2, C11 `settings`): the same rows in the same order, each with the kit's glyph, in the mockup's five
/// groups: Appearance and Language; Notifications and Sounds; Privacy, Chats, Data and storage and Calls; Profile
/// transfer and Network; Help and About. As the root of the Settings tab (COORDINATION 13a; Android 81cd6619a and
/// e05271d85, W1) it opens with your profile card, and the groups lie flat on the page with no card under their rows
/// (a row is still shaded while pressed), 12 apart.
class SettingsMainController: AirScrollController, QRViewerControllerDelegate {
    weak var delegate: SettingsMainControllerDelegate?

    fileprivate let userDefaults = UserDefaultsManager()
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects?
    fileprivate weak var submanagerUser: OCTSubmanagerUser?
    private let theme: Theme
    /// The brightness your own QR page raises and gives back: the screen's; the tests give their own.
    var screenBrightness: AirScreenBrightness = AirMainScreenBrightness()
    /// The state of our node as the Network screen reads it; the tests give their own.
    var networkState: () -> AirNetworkState = { AirSelfNetwork.state }
    let profileCard = AirSettingsProfileCard()
    private var networkObserver: NSObjectProtocol?

    private let appearanceRow = AirSettingRow(title: String(localized: "air_settings_appearance"), icon: "palette")
    /// KHANDAQ (ideas 1, task 19C SET-06): the language on the first screen of Settings, where it is looked for first,
    /// with the one in effect beside it, as on every client; no section has it. Redesign v2 (C11 `language`): it opens
    /// Settings > Language (AirLanguageController) instead of an action sheet.
    private let languageRow = AirSettingRow(title: String(localized: "settings_language"), icon: "languages")

    init(theme: Theme, submanagerObjects: OCTSubmanagerObjects?, submanagerUser: OCTSubmanagerUser? = nil) {
        self.theme = theme
        self.submanagerObjects = submanagerObjects
        self.submanagerUser = submanagerUser
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "settings_title")
    }

    deinit {
        if let networkObserver = networkObserver {
            NotificationCenter.default.removeObserver(networkObserver)
        }
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "settings.root"
        appearanceRow.accessibilityIdentifier = "settings.appearance"
        opens(appearanceRow) { $0.settingsMainControllerShowAppearance($1) }
        languageRow.accessibilityIdentifier = "settings.main.language"
        opens(languageRow) { $0.settingsMainControllerShowLanguage($1) }
        var reach = [
            row("air_settings_transfer", "settings.transfer", icon: "arrow-left-right") { $0.settingsMainControllerShowTransfer($1) },
            row("air_settings_network", "settings.network", icon: "network") { $0.settingsMainControllerShowAdvancedSettings($1) },
        ]
        // KHANDAQ (task 18, S2): no Profile transfer in the second space (OpenSpace.offersProfileActions).
        if !OpenSpace.offersProfileActions {
            reach.removeAll { $0.accessibilityIdentifier == "settings.transfer" }
        }
        profileCard.onProfile = { [weak self] in
            guard let self = self else {
                return
            }
            self.delegate?.settingsMainControllerShowProfile(self)
        }
        profileCard.onNetwork = { [weak self] in
            guard let self = self else {
                return
            }
            self.delegate?.settingsMainControllerShowNetworkState(self)
        }
        profileCard.qrButton.addTarget(self, action: #selector(showOwnCode), for: .touchUpInside)
        addSection(nil, views: [profileCard])
        addGroup([appearanceRow, languageRow])
        addGroup([
            row("air_settings_notifications", "settings.notifications", icon: "bell") { $0.settingsMainControllerShowNotifications($1) },
            row("air_settings_sounds", "settings.sounds", icon: "volume-2") { $0.settingsMainControllerShowSounds($1) },
        ])
        addGroup([
            row("air_privacy_title", "settings.privacy", icon: "lock") { $0.settingsMainControllerShowPrivacy($1) },
            row("air_settings_chats", "settings.chats", icon: "message-circle") { $0.settingsMainControllerShowChats($1) },
            row("air_settings_data_storage", "settings.data", icon: "hard-drive") { $0.settingsMainControllerShowDataAndStorage($1) },
            row("air_settings_calls", "settings.calls", icon: "phone") { $0.settingsMainControllerShowCalls($1) },
        ])
        addGroup(reach)
        addGroup([
            row("air_settings_help", "settings.help", icon: "circle-help") { $0.settingsMainControllerShowHelp($1) },
            row("settings_about", "settings.about", icon: "info") { $0.settingsMainControllerShowAboutScreen($1) },
        ])
        #if DEBUG
        // KHANDAQ (20.12.2026, the owner's promo films, DEMO_PROMO of the UI tests): a film shows Settings as a person
        // has them, without the row of the Debug builds.
        if !ProcessInfo.processInfo.arguments.contains("DEMO_PROMO") {
            addGroup([row("air_settings_debug", "settings.debug", icon: "settings") {
                $0.settingsMainControllerShowDebug($1)
            }])
        }
        #endif
        profileCard.setNetwork(networkState(), animated: false)
        networkObserver = NotificationCenter.default.addObserver(forName: AirSelfNetwork.didChange, object: nil,
                                                                 queue: .main) { [weak self] _ in
            guard let self = self else {
                return
            }
            self.profileCard.setNetwork(self.networkState(), animated: self.view.window != nil)
        }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        // The switch lives in the defaults; the database reads its own copy of it.
        submanagerObjects?.setGroupShowSystemMessages(userDefaults.groupShowSystemMessages)
        // KHANDAQ (task 16, stage 2b): the name of the theme in use (design/DESIGN.md, "Settings > Appearance").
        appearanceRow.setValue(ThemeAppearance.isCustom ? String(localized: "settings_your_colours")
                                                        : KQPalette.name(ThemeAppearance.theme, language: AppLanguage.current))
        languageRow.setValue(AppLanguage.choiceName)
        // Your name and photo as My profile left them; the QR code once your ID is there.
        refreshProfileCard()
    }

    func refreshProfileCard() {
        let user = submanagerUser
        let photo = user?.userAvatar().flatMap { UIImage(data: $0) }
        // KHANDAQ (names, docs/NAMES.md §7): your name as others see it, cleaned.
        profileCard.configure(name: NameDisplay.clean(user?.userName()), photo: photo,
                              codeReady: user.map { AirYouId.parts(of: $0.userAddress) != nil } ?? false)
    }

    /// The QR code of the card: your own QR page, as My profile opens it.
    @objc func showOwnCode() {
        guard presentedViewController == nil,
              let viewer = QRViewerController.ownCode(theme: theme, user: submanagerUser, brightness: screenBrightness) else {
            return
        }
        viewer.delegate = self
        let navigation = KhandaqNavigationController(rootViewController: viewer)
        navigation.modalPresentationStyle = .fullScreen
        present(navigation, animated: true, completion: nil)
    }

    func qrViewerControllerDidFinishPresenting() {
        dismiss(animated: true, completion: nil)
    }
}

private extension SettingsMainController {
    typealias Show = (SettingsMainControllerDelegate, SettingsMainController) -> Void

    /// A group of the list: its rows flat on the page, no card and no rule under them, 12 below what stands over it.
    func addGroup(_ rows: [UIView]) {
        guard let above = column.arrangedSubviews.last else {
            return
        }
        let group = AirKit.column(rows, spacing: 0)
        group.accessibilityIdentifier = SettingsMainController.groupIdentifier
        column.addArrangedSubview(group)
        column.setCustomSpacing(KQSpace.x12, after: above)
    }

    /// A row that opens a section through the delegate, with the kit's glyph of the section.
    func row(_ titleKey: String, _ identifier: String, icon: String, show: @escaping Show) -> AirSettingRow {
        let row = AirSettingRow(title: String(localized: titleKey), icon: icon)
        row.accessibilityIdentifier = identifier
        opens(row, show: show)
        return row
    }

    func opens(_ row: AirSettingRow, show: @escaping Show) {
        row.onTap { [weak self] in
            guard let self = self, let delegate = self.delegate else {
                return
            }
            show(delegate, self)
        }
    }
}

extension SettingsMainController {
    /// The identifier of a group of the list, for the tests.
    static let groupIdentifier = "settings.group"
}

/// KHANDAQ (redesign v2, C11 `settings`; Android AirProfileCard, 81cd6619a, e05271d85 and 30f0364f6): your profile card at
/// the top of the Settings tab, as the kit's (.id-owner): your tile, your name and the state of your node under it, the
/// QR code at the end. A tap anywhere on the card but its QR code opens My profile; the QR code opens your own QR page,
/// at rest until your ID is there. The line says Online for our node, directly or through a relay (the Network screen
/// tells which); every other state in the words of the line of Chats. VoiceOver hears the card as "You", your name and
/// that state, with the Network screen as its action, and the QR code apart.
final class AirSettingsProfileCard: UIView {
    var onProfile: (() -> Void)?
    var onNetwork: (() -> Void)?

    let owner = AirSettingsProfileOwner()
    let tile = AirTileView(side: KQSize.tilePhone)
    let nameLabel = AirKit.label(.label, weight: 600, color: KQColor.ink, lines: 2)
    let stateDot = UIView()
    let stateLabel = AirKit.label(.caption, color: KQColor.ink2, lines: 0)
    let qrButton = AirIconButton(icon: "qr-code", label: String(localized: "air_you_show_qr"))
    private var name = ""
    private(set) var network: AirNetworkState = .connecting

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "settings.profile"
        backgroundColor = KQColor.surface
        layer.cornerRadius = KQRadius.cardPhone
        layer.cornerCurve = .continuous
        clipsToBounds = true

        owner.accessibilityIdentifier = "settings.profile.owner"
        owner.accessibilityHint = String(localized: "air_you_hint")
        owner.addTarget(self, action: #selector(ownerTapped), for: .touchUpInside)
        owner.accessibilityCustomActions = [
            UIAccessibilityCustomAction(name: String(localized: "air_settings_network"), target: self,
                                        selector: #selector(networkAction)),
        ]
        addSubview(owner)
        owner.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }

        stateDot.layer.cornerRadius = KQSize.dot / 2
        stateDot.isUserInteractionEnabled = false
        let stateRow = UIStackView(arrangedSubviews: [stateDot, stateLabel])
        stateRow.axis = .horizontal
        // The dot sits on the first line's baseline, where the lower-case letters stand.
        stateRow.alignment = .firstBaseline
        stateRow.spacing = KQSpace.x6
        let words = UIStackView(arrangedSubviews: [nameLabel, stateRow])
        words.axis = .vertical
        words.alignment = .leading
        words.spacing = KQSpace.x2
        let row = UIStackView(arrangedSubviews: [tile, words])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpace.x12
        row.isUserInteractionEnabled = false
        addSubview(row)
        addSubview(qrButton)
        qrButton.accessibilityIdentifier = "settings.profile.qr"
        tile.snp.makeConstraints {
            $0.size.equalTo(KQSize.tilePhone)
        }
        stateDot.snp.makeConstraints {
            $0.size.equalTo(KQSize.dot)
        }
        row.snp.makeConstraints {
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpacing.rowBlock)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpacing.rowBlock)
            $0.centerY.equalToSuperview()
            $0.leading.equalToSuperview().offset(KQSpacing.rowInline)
            $0.trailing.lessThanOrEqualTo(qrButton.snp.leading).offset(-KQSpace.x8)
        }
        qrButton.snp.makeConstraints {
            $0.trailing.equalToSuperview().offset(-KQSpace.x4)
            $0.centerY.equalToSuperview()
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.tilePhone + 2 * KQSpacing.rowBlock)
        }
        // VoiceOver: the card as one ("You", the name, the state) and its QR code; not the words again inside it.
        accessibilityElements = [owner, qrButton]
        configure(name: "", photo: nil, codeReady: false)
        setNetwork(.connecting, animated: false)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Your name (empty for none: "You") and photo; `codeReady` while your ID is there to show.
    func configure(name: String, photo: UIImage?, codeReady: Bool) {
        self.name = name.isEmpty ? String(localized: "air_you") : name
        nameLabel.text = self.name
        tile.configure(style: .me(initials: AirInitials.from(self.name)), photo: photo)
        qrButton.isEnabled = codeReady
        qrButton.alpha = codeReady ? 1 : 0.4
        qrButton.accessibilityTraits = codeReady ? UIAccessibilityTraitButton
                                                 : UIAccessibilityTraitButton | UIAccessibilityTraitNotEnabled
        updateAccessibility()
    }

    /// The state of our node in words; they cross-fade when `animated`, at once with Reduce Motion.
    func setNetwork(_ state: AirNetworkState, animated: Bool) {
        let changed = state != network
        network = state
        let shown = AirSettingsProfileCard.look(of: state)
        let update = {
            self.stateLabel.text = shown.words
            self.stateLabel.textColor = shown.text
            self.updateAccessibility()
        }
        stateDot.backgroundColor = shown.dot
        if animated && changed && window != nil && !UIAccessibilityIsReduceMotionEnabled() {
            UIView.transition(with: stateLabel, duration: KQMotion.duration(KQMotion.state),
                              options: .transitionCrossDissolve, animations: update, completion: nil)
        }
        else {
            update()
        }
    }

    /// What the line says of our node, and the colours of its dot and words.
    static func look(of state: AirNetworkState) -> (words: String, dot: UIColor, text: UIColor) {
        switch state {
            case .direct, .relay:
                return (String(localized: "air_you_presence_online"), KQColor.live, KQColor.ink2)
            case .connecting:
                return (String(localized: "air_net_connecting"), KQColor.ink3, KQColor.ink2)
            case .restricted:
                return (String(localized: "air_net_restricted"), KQColor.ink3, KQColor.ink2)
            case .offline:
                return (String(localized: "air_net_offline"), KQColor.danger, KQColor.danger)
        }
    }

    private func updateAccessibility() {
        owner.accessibilityLabel = [AirSelfView.spokenYou(name), stateLabel.text ?? ""].filter { !$0.isEmpty }
            .joined(separator: SpokenJoin.current.parts)
    }

    @objc private func ownerTapped() {
        onProfile?()
    }

    @objc private func networkAction() -> Bool {
        onNetwork?()
        return true
    }
}

/// The card's target behind its tile and words: the whole card but its QR code, shaded while pressed.
final class AirSettingsProfileOwner: UIControl {
    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : .clear
        }
    }
}
