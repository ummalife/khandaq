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
/// the largest whole-module side up to qr-max inside space-24 margins, and Done. KHANDAQ (task 20, F7): the screen is
/// at full brightness while the code is shown; the earlier brightness comes back when it closes and while the app is
/// in the background, and full brightness again when the app comes back with the code still shown. Used by My profile,
/// the contact's and the group's dossiers.
class QRViewerController: UIViewController {
    weak var delegate: QRViewerControllerDelegate?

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
    fileprivate var observers: [NSObjectProtocol] = []

    fileprivate let scroll = UIScrollView()
    fileprivate let headingLabel = AirKit.label(.heading, color: KQColor.ink, lines: 0)
    fileprivate let subtitleLabel = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
    let codeView = AirQRView()

    init(theme: Theme, text: String, heading: String? = nil, subtitle: String? = nil, screenTitle: String? = nil,
         brightness: AirScreenBrightness = AirMainScreenBrightness()) {
        self.theme = theme
        self.text = text
        self.heading = heading
        self.subtitle = subtitle
        self.screenTitle = screenTitle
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
        installKhandaqCircleBackButton(theme: theme)
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        raiseBrightness()
        let center = NotificationCenter.default
        observers = [
            center.addObserver(forName: .UIApplicationWillResignActive, object: nil, queue: .main) { [weak self] _ in
                self?.giveBrightnessBack()
            },
            center.addObserver(forName: .UIApplicationDidBecomeActive, object: nil, queue: .main) { [weak self] _ in
                self?.raiseBrightness()
            },
        ]
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        observers.forEach(NotificationCenter.default.removeObserver)
        observers = []
        giveBrightnessBack()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let room = view.bounds.width - view.safeAreaInsets.left - view.safeAreaInsets.right - 2 * KQSpace.x24
        let side = AirQRView.fullSide(modules: codeView.moduleCount, room: room, max: KQSize.qrMax,
                                      least: KQSize.qrCompact, scale: view.contentScaleFactor)
        if codeView.side != side {
            codeView.side = side
        }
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
        // KHANDAQ design (Figma): "MyID вашего аккаунта" heading + subtitle above the QR.
        headingLabel.text = heading ?? String(localized: "qr_my_id_heading")
        headingLabel.textAlignment = .center
        subtitleLabel.text = subtitle ?? String(localized: "qr_my_id_subtitle")
        subtitleLabel.textAlignment = .center
        // KHANDAQ (task 16, stage 5): a code with no heading or no line under it (an appearance's, titled by its screen)
        // leaves none.
        headingLabel.isHidden = headingLabel.text?.isEmpty ?? true
        subtitleLabel.isHidden = subtitleLabel.text?.isEmpty ?? true

        // The code stays black on white in both themes so it always scans (AirQRView).
        codeView.text = text
        codeView.setContentHuggingPriority(UILayoutPriority(999), for: .horizontal)
        codeView.setContentHuggingPriority(UILayoutPriority(999), for: .vertical)
        let codeRow = AirYouCentered(codeView)

        let column = AirKit.column([headingLabel, subtitleLabel, codeRow], spacing: KQSpace.x8)
        column.setCustomSpacing(KQSpace.x24, after: subtitleLabel.isHidden ? headingLabel : subtitleLabel)
        view.addSubview(scroll)
        scroll.addSubview(column)
        scroll.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        column.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x24)
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x24)
            $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x24)
        }
        scroll.contentLayoutGuide.widthAnchor.constraint(equalTo: scroll.frameLayoutGuide.widthAnchor).isActive = true
    }
}
