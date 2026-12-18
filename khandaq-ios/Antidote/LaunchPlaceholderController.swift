// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (launch, 18.12.2026, the owner's "a placeholder at the start, so the app opens smoothly"): the ground and the
/// tile of the start as iOS draws the launch screen (Info.plist, UILaunchScreen): the kit's bg of the default palette,
/// and the app's tile (Pine on light, Night on dark, from the brand's icon) at the size of its picture in the middle of
/// the whole window.
final class LaunchTileView: UIView {
    /// The picture of the launch screen (UILaunchScreen > UIImageName).
    static let imageName = "launch-tile"

    let tile = UIImageView(image: UIImage(named: LaunchTileView.imageName))

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = ThemeAppearance.launchBackgroundColor
        isUserInteractionEnabled = false
        tile.contentMode = .scaleAspectFit
        tile.isAccessibilityElement = false
        tile.translatesAutoresizingMaskIntoConstraints = false
        addSubview(tile)
        // SET-05: where iOS leaves its picture, so nothing moves as the app takes over (UIImageRespectsSafeAreaInsets
        // off: the middle of the whole screen, at the picture's own size).
        let size = tile.image?.size ?? .zero
        NSLayoutConstraint.activate([
            tile.centerXAnchor.constraint(equalTo: centerXAnchor),
            tile.centerYAnchor.constraint(equalTo: centerYAnchor),
            tile.widthAnchor.constraint(equalToConstant: size.width),
            tile.heightAnchor.constraint(equalToConstant: size.height),
        ])
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

/// The screen between the launch screen and the first screen of the app: the launch screen again, in the theme chosen
/// in the app (SET-05), with no words. A start that takes longer than a moment shows the spinner under the tile.
class LaunchPlaceholderController: UIViewController {
    /// How long a start goes before the spinner shows under the tile.
    static let spinnerDelay: TimeInterval = 1.0

    let tileView = LaunchTileView()
    let spinner = UIActivityIndicatorView(activityIndicatorStyle: .medium)

    override func viewDidLoad() {
        super.viewDidLoad()

        view.backgroundColor = ThemeAppearance.launchBackgroundColor
        tileView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(tileView)

        spinner.translatesAutoresizingMaskIntoConstraints = false
        spinner.hidesWhenStopped = true
        spinner.accessibilityLabel = String(localized: "launch_loading")
        view.addSubview(spinner)

        NSLayoutConstraint.activate([
            tileView.topAnchor.constraint(equalTo: view.topAnchor),
            tileView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            tileView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            tileView.trailingAnchor.constraint(equalTo: view.trailingAnchor),

            spinner.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            spinner.topAnchor.constraint(equalTo: tileView.tile.bottomAnchor, constant: KQSpace.x28),
        ])

        DispatchQueue.main.asyncAfter(deadline: .now() + LaunchPlaceholderController.spinnerDelay) { [weak self] in
            guard let self = self, self.view.window != nil else {
                return
            }
            self.spinner.startAnimating()
        }
    }
}

/// KHANDAQ (launch, 18.12.2026): the placeholder of the start goes as a short fade over the first screen, which is
/// already there and takes touches: the tile grows a little as it fades, and with Reduce Motion the two only cross,
/// nothing moving. Nothing waits for it; the start is not any longer for it.
enum LaunchCurtain {
    /// How much the tile grows as it fades.
    static let tileGrowth: CGFloat = 1.08

    /// Lays the placeholder's look over `window`, whose first screen just took the placeholder's place, and fades it.
    @discardableResult
    static func lift(over window: UIWindow) -> UIView {
        let curtain = LaunchTileView(frame: window.bounds)
        curtain.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        curtain.accessibilityIdentifier = "air.launch.curtain"
        curtain.accessibilityElementsHidden = true
        window.addSubview(curtain)
        let still = UIAccessibilityIsReduceMotionEnabled()
        let animator = UIViewPropertyAnimator(duration: KQMotion.duration(KQMotion.layout), timingParameters: KQMotion.easeExit)
        animator.addAnimations {
            curtain.alpha = 0
            if !still {
                curtain.tile.transform = CGAffineTransform(scaleX: tileGrowth, y: tileGrowth)
            }
        }
        animator.addCompletion { _ in
            curtain.removeFromSuperview()
        }
        animator.startAnimation()
        return curtain
    }
}
