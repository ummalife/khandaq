// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

protocol QRViewerControllerDelegate: class {
    func qrViewerControllerDidFinishPresenting()
}

/// The brightness of the screen, which a full-screen code raises while it is shown: a seam, so the tests give their
/// own and never touch the screen.
protocol AirScreenBrightness: class {
    var brightness: CGFloat { get set }
}

/// The brightness of the phone's screen.
final class AirMainScreenBrightness: AirScreenBrightness {
    var brightness: CGFloat {
        get {
            return UIScreen.main.brightness
        }
        set {
            UIScreen.main.brightness = newValue
        }
    }
}

/// A QR code full screen, so another phone reads it easily: a heading, a line under it, the code black on white at
/// the largest whole-module side up to qr-max inside space-24 margins, and Done. Used by My profile, the contact's and
/// the group's dossiers, and Export appearance.
///
/// KHANDAQ (inbox #182, Khandaq Testers 06.12.2026: "at night it blinds"; as Android since #1868,
/// docs/DESIGN-my-profile.md D2): the screen is no brighter by itself. Brightness under the code (the wallpaper's word,
/// the sun glyph) turns full brightness on, and a second tap gives the earlier brightness back; VoiceOver hears it as a
/// switch, selected while on. While it is on, the earlier brightness comes back while the app is in the background and
/// full brightness again when it comes back; the earlier one comes back when the screen goes, and Brightness is off when
/// it comes again. Before, the screen went to full brightness as it opened (task 20, F7).
///
/// KHANDAQ (redesign v2, C10 qr): the kit's page of a code: the code on its white card at the top, the heading under it
/// as the title and the line under that. Your own code (`own`) also carries what My profile does with it: the ID card
/// in groups of four, Copy ID and Copy link side by side with their toasts, and Share profile at the bottom; the code
/// there is at most qr-page.
class QRViewerController: UIViewController {
    /// Your own code's ID and link, for the actions of My profile under it.
    struct Own {
        let address: String
        let link: String
        /// KHANDAQ (task 46): your name as you set it (names: raw), for the preview of Share profile.
        var name: String? = nil
    }

    weak var delegate: QRViewerControllerDelegate?
    /// The pasteboard; the tests give their own.
    var copyText: (String) -> Void = { AppPasteboard.current.string = $0 }

    fileprivate let theme: Theme
    fileprivate let text: String
    // KHANDAQ (redesign stage 2): the contact dossier shows a contact's key, not your own ID.
    fileprivate let heading: String?
    fileprivate let subtitle: String?
    /// KHANDAQ (task 16, stage 5): the title of the screen; "My QR code" when none is given.
    fileprivate let screenTitle: String?
    fileprivate let screenBrightness: AirScreenBrightness
    /// The brightness before the code raised it; nil while it is not raised.
    fileprivate var savedBrightness: CGFloat?
    /// Brightness, which turns full brightness on and off.
    private(set) var brightnessButton: AirButton!
    /// Whether Brightness is on: the screen is at full brightness while the app is in front.
    var isBright: Bool {
        return brightnessButton?.isSelected ?? false
    }
    fileprivate var observers: [NSObjectProtocol] = []

    fileprivate let scroll = UIScrollView()
    fileprivate var hero: AirHeroView!
    let codeView = AirQRView()
    fileprivate let own: Own?
    fileprivate let actionRow = UIStackView()
    fileprivate let foot = UIView()
    private(set) var shareButton: AirButton?

    init(theme: Theme, text: String, heading: String? = nil, subtitle: String? = nil, screenTitle: String? = nil,
         own: Own? = nil, brightness: AirScreenBrightness = AirMainScreenBrightness()) {
        self.theme = theme
        self.text = text
        self.heading = heading
        self.subtitle = subtitle
        self.screenTitle = screenTitle
        self.own = own
        self.screenBrightness = brightness

        super.init(nibName: nil, bundle: nil)

        edgesForExtendedLayout = UIRectEdge()
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        observers.forEach(NotificationCenter.default.removeObserver)
    }

    override func loadView() {
        loadViewWithBackgroundColor(KQColor.bg)

        installNavigationItems()
        createViews()
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        title = screenTitle ?? String(localized: "qr_screen_title")
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        let center = NotificationCenter.default
        observers = [
            center.addObserver(forName: .UIApplicationWillResignActive, object: nil, queue: .main) { [weak self] _ in
                self?.giveBrightnessBack()
            },
            center.addObserver(forName: .UIApplicationDidBecomeActive, object: nil, queue: .main) { [weak self] _ in
                guard let self = self, self.isBright else {
                    return
                }
                self.raiseBrightness()
            },
        ]
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        observers.forEach(NotificationCenter.default.removeObserver)
        observers = []
        giveBrightnessBack()
        brightnessButton?.isSelected = false
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        var room = view.bounds.width - view.safeAreaInsets.left - view.safeAreaInsets.right - 2 * KQSpace.x24
        if own != nil {
            // The kit's code on its own page (qr-page): room for the ID and the actions under it on a phone; a
            // whole-module side all the same.
            room = min(room, KQSize.qrPage)
        }
        let side = AirQRView.fullSide(modules: codeView.moduleCount, room: room, max: KQSize.qrMax,
                                      least: KQSize.qrCompact, scale: view.contentScaleFactor)
        if codeView.side != side {
            codeView.side = side
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // Copy ID and Copy link one above the other at the accessibility text sizes.
        actionRow.axis = traitCollection.preferredContentSizeCategory.isAccessibilityCategory ? .vertical : .horizontal
    }
}

extension QRViewerController {
    @objc func closeButtonPressed() {
        guard let delegate = delegate else {
            // Pushed without a coordinator (the contact dossier): Done goes back.
            navigationController?.popViewController(animated: true)
            return
        }
        delegate.qrViewerControllerDidFinishPresenting()
    }

    @objc func copyIdTapped() {
        guard let own = own else {
            return
        }
        copyText(own.address)
        AirToast.show(String(localized: "air_you_copied"), in: view, above: foot)
    }

    @objc func copyLinkTapped() {
        guard let own = own else {
            return
        }
        copyText(own.link)
        AirToast.show(String(localized: "air_you_link_copied"), in: view, above: foot)
    }

    /// Share profile, as My profile shares it.
    @objc func shareTapped() {
        guard let own = own, let button = shareButton else {
            return
        }
        // KHANDAQ (task 46): with the preview of your name and your tile (KhandaqLinkShare).
        let item = KhandaqLinkShare.own(link: own.link, name: own.name, traits: traitCollection)
        present(KhandaqLinkShare.sheet(item, from: button), animated: true, completion: nil)
    }

    /// Brightness: full brightness on, or the earlier brightness back.
    @objc func brightnessTapped() {
        let on = !isBright
        brightnessButton.isSelected = on
        if on {
            raiseBrightness()
        }
        else {
            giveBrightnessBack()
        }
    }

    /// Full brightness, the earlier one kept to give back.
    func raiseBrightness() {
        guard savedBrightness == nil else {
            return
        }
        savedBrightness = screenBrightness.brightness
        screenBrightness.brightness = 1
    }

    /// The brightness from before the code, once.
    func giveBrightnessBack() {
        guard let saved = savedBrightness else {
            return
        }
        savedBrightness = nil
        screenBrightness.brightness = saved
    }
}

private extension QRViewerController {
    func installNavigationItems() {
        navigationItem.rightBarButtonItem = UIBarButtonItem(
                title: String(localized: "change_password_done"),
                style: .done,
                target: self,
                action: #selector(QRViewerController.closeButtonPressed))
    }

    func createViews() {
        // KHANDAQ design (Figma): the heading of your ID and the line under it, with the QR.
        // KHANDAQ (task 16, stage 5): a code with no heading or no line under it (an appearance's, titled by its screen)
        // leaves none.
        // KHANDAQ (redesign v2, C10 qr): the kit's hero, the code at its top, the heading as its title.
        let headingText = heading ?? String(localized: "qr_my_id_heading")
        let subtitleText = subtitle ?? String(localized: "qr_my_id_subtitle")

        // The code stays black on white in both themes so it always scans (AirQRView).
        codeView.text = text
        codeView.setContentHuggingPriority(UILayoutPriority(999), for: .horizontal)
        codeView.setContentHuggingPriority(UILayoutPriority(999), for: .vertical)
        let hero = AirHeroView(top: codeView, title: headingText, message: subtitleText)
        hero.titleLabel.accessibilityIdentifier = "air.qr.heading"
        hero.messageLabel.accessibilityIdentifier = "air.qr.line"
        self.hero = hero

        // KHANDAQ (inbox #182): the brightness only by a tap, under the code and its words, as wide as its words.
        let brightness = AirButton(style: .normal, title: String(localized: "settings_wallpaper_brightness"), icon: "sun")
        brightness.accessibilityIdentifier = "air.qr.brightness"
        brightness.addTarget(self, action: #selector(brightnessTapped), for: .touchUpInside)
        brightnessButton = brightness
        let brightnessRow = UIView()
        brightnessRow.addSubview(brightness)
        brightness.snp.makeConstraints {
            $0.top.bottom.centerX.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
            $0.height.greaterThanOrEqualTo(AirButton.height)
            // As narrow as its glyph and words with the button's margins allow.
            $0.width.equalTo(0).priority(UILayoutPriority(1))
        }

        let column = AirKit.column([hero, brightnessRow], spacing: KQSpace.x14)
        view.addSubview(scroll)
        scroll.addSubview(column)
        if let own = own {
            let card = AirIdCard(title: String(localized: "my_tox_id"), key: own.address)
            card.accessibilityIdentifier = "air.qr.id"
            column.addArrangedSubview(card)

            let copyId = AirButton(style: .normal, title: String(localized: "air_you_copy"), icon: "copy")
            copyId.accessibilityIdentifier = "air.qr.copyId"
            copyId.addTarget(self, action: #selector(copyIdTapped), for: .touchUpInside)
            let copyLink = AirButton(style: .normal, title: String(localized: "air_you_copy_link"), icon: "link")
            copyLink.accessibilityIdentifier = "air.qr.copyLink"
            copyLink.addTarget(self, action: #selector(copyLinkTapped), for: .touchUpInside)
            for button in [copyId, copyLink] {
                actionRow.addArrangedSubview(button)
                button.snp.makeConstraints {
                    $0.height.greaterThanOrEqualTo(AirButton.height)
                }
            }
            actionRow.distribution = .fillEqually
            actionRow.spacing = KQSpace.x10
            actionRow.axis = traitCollection.preferredContentSizeCategory.isAccessibilityCategory ? .vertical : .horizontal
            column.addArrangedSubview(actionRow)

            // Share profile at the bottom of the screen, on the bar of the screen's foot (.screen-foot).
            let share = AirButton(style: .ink, title: String(localized: "air_you_share"), icon: "share")
            share.accessibilityIdentifier = "air.qr.share"
            share.addTarget(self, action: #selector(shareTapped), for: .touchUpInside)
            shareButton = share
            foot.backgroundColor = KQColor.surface
            foot.addSubview(share)
            view.addSubview(foot)
            share.snp.makeConstraints {
                $0.top.equalToSuperview().offset(KQSpace.x10)
                $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
                $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
                $0.bottom.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x10)
                // The kit's height; taller only for its words at the largest text sizes, never stretched by the page.
                $0.height.equalTo(AirButton.height).priority(UILayoutPriority(749))
                $0.height.greaterThanOrEqualTo(AirButton.height)
            }
            foot.snp.makeConstraints {
                $0.leading.trailing.bottom.equalToSuperview()
            }
        }
        scroll.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            if own != nil {
                $0.bottom.equalTo(foot.snp.top)
            }
            else {
                $0.bottom.equalToSuperview()
            }
        }
        column.snp.makeConstraints {
            $0.top.equalToSuperview()
            $0.bottom.equalToSuperview().inset(KQSpace.x24)
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(own == nil ? KQSpace.x24 : KQSpace.x16)
            $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(own == nil ? -KQSpace.x24 : -KQSpace.x16)
        }
        scroll.contentLayoutGuide.widthAnchor.constraint(equalTo: scroll.frameLayoutGuide.widthAnchor).isActive = true
    }
}
