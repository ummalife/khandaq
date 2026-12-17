// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

protocol SettingsAboutControllerDelegate: class {
    func settingsAboutControllerShowAcknowledgements(_ controller: SettingsAboutController)
}

/// Settings > About (E18), drawn as the other sections of Settings (redesign stage 5): the version and
/// the build, the site and the owner, then the toxcore version, then the licences. Rows that only say
/// a value are read as text, not as buttons.
///
/// KHANDAQ (redesign v2, C11 `about`): the kit's header first, the app's own icon over its name, and every row with
/// the kit's glyph. The mockup's Source code and About the Tox network have no place in the client (Android's).
class SettingsAboutController: AirScrollController {
    weak var delegate: SettingsAboutControllerDelegate?
    /// KHANDAQ (task 15): Check for updates, its status under it; nil on a copy that never checks.
    private var updateRow: AirSettingRow?

    init(theme: Theme) {
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "settings_about")
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "settings.about.screen"
        let info = Bundle.main.infoDictionary

        column.addArrangedSubview(SettingsAboutController.header(info: info))
        let version = valueRow("settings_khandaq_version", value: info?["CFBundleShortVersionString"] as? String, icon: "info")
        let build = valueRow("settings_khandaq_build", value: info?["CFBundleVersion"] as? String, icon: "code-xml")
        // KHANDAQ (18.08): bare hosts, the same on Android; a tap opens the whole address.
        let website = AirSettingRow(title: String(localized: "settings_website"), value: "khandaq.org", icon: "globe")
        website.onTap {
            AirAboutLinks.open("https://khandaq.org")
        }
        // The owner and developer, under the project's own site. The identifier is the QA regression's
        // hook: the Arabic catalogue transliterates the name, so a match on the text cannot pass there.
        let credit = AirSettingRow(title: String(localized: "settings_credit_owner"), value: "1sa.me", icon: "user")
        credit.accessibilityIdentifier = "about.ownerCredit"
        credit.onTap {
            AirAboutLinks.open("https://1sa.me/")
        }
        addSection(nil, rows: [version, build, website, credit])

        addUpdateSection()

        addSection(nil, rows: [valueRow("settings_toxcore_version", value: OCTTox.version(), icon: "network")])

        let licences = AirSettingRow(title: String(localized: "settings_acknowledgements"), icon: "file-text")
        licences.accessibilityIdentifier = "settings.about.licences"
        licences.onTap { [weak self] in
            if let self = self {
                self.delegate?.settingsAboutControllerShowAcknowledgements(self)
            }
        }
        addSection(nil, rows: [licences])
    }
}

private extension SettingsAboutController {
    /**
     KHANDAQ (task 15, docs/UPDATES.md sections 6 and 8): Check for updates, which checks at once with the switch off
     too and says under it how the last check went, and the switch of the automatic checks. Only on a copy that has a
     channel: a debug, Simulator or Xcode build never checks.
     */
    func addUpdateSection() {
        let flow = UpdateFlow.shared
        guard flow.check.supported else {
            return
        }
        let checkRow = AirSettingRow(title: String(localized: "update_check"), detail: flow.statusWords, opens: false,
                                     icon: "refresh-cw")
        checkRow.accessibilityIdentifier = "settings.about.updateCheck"
        checkRow.onTap {
            UpdateFlow.shared.checkByHand()
        }
        let autoRow = AirSettingRow.toggle(title: String(localized: "update_auto"), isOn: flow.check.auto,
                                           identifier: "settings.about.updateAuto", icon: "clock") { isOn in
            UpdateFlow.shared.check.auto = isOn
        }
        addSection(nil, rows: [checkRow, autoRow])
        updateRow = checkRow
        NotificationCenter.default.addObserver(self, selector: #selector(updateDidChange), name: UpdateFlow.didChange,
                                               object: nil)
    }

    @objc func updateDidChange() {
        updateRow?.setDetail(UpdateFlow.shared.statusWords)
    }

    /// A row that only says a value: no chevron, and VoiceOver reads it as text.
    func valueRow(_ titleKey: String, value: String?, icon: String) -> AirSettingRow {
        let row = AirSettingRow(title: String(localized: titleKey), value: value, opens: false, icon: icon)
        row.isUserInteractionEnabled = false
        row.accessibilityTraits = UIAccessibilityTraitStaticText
        return row
    }
}

extension SettingsAboutController {
    /// The kit's header of About (.id-hero): the app's own icon (the one on the home screen, read from the bundle) over
    /// the app's name. VoiceOver reads the name as the header; the icon is silent.
    static func header(info: [String: Any]?) -> UIView {
        let icon = UIImageView(image: appIcon(info: info))
        icon.contentMode = .scaleAspectFill
        icon.clipsToBounds = true
        // The rounding of an app icon at this side, as the kit's header draws it.
        icon.layer.cornerRadius = KQRadius.sheet
        icon.layer.cornerCurve = .continuous
        icon.isAccessibilityElement = false
        icon.accessibilityIdentifier = "settings.about.icon"
        icon.isHidden = icon.image == nil
        icon.snp.makeConstraints {
            $0.size.equalTo(iconSide)
        }
        let name = info?["CFBundleDisplayName"] as? String ?? info?["CFBundleName"] as? String ?? "Khandaq"
        let hero = AirHeroView(top: icon.isHidden ? nil : icon, title: name, message: nil)
        hero.titleLabel.accessibilityIdentifier = "settings.about.name"
        return hero
    }

    /// The side of the icon in the header: the kit's tile over a title.
    static let iconSide: CGFloat = KQSize.heroTile
    /// The largest of the app's icons the bundle lists, or nil (a test bundle without one).
    static func appIcon(info: [String: Any]?) -> UIImage? {
        guard let icons = info?["CFBundleIcons"] as? [String: Any],
              let primary = icons["CFBundlePrimaryIcon"] as? [String: Any],
              let files = primary["CFBundleIconFiles"] as? [String],
              let last = files.last else {
            return nil
        }
        return UIImage(named: last)
    }
}

private enum AirAboutLinks {
    static func open(_ address: String) {
        guard let url = URL(string: address) else {
            return
        }
        UIApplication.shared.open(url)
    }
}
