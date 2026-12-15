// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

class LaunchPlaceholderController: UIViewController {
    // The picture of the launch screen (Info.plist, UILaunchScreen > UIImageName).
    private let logoView = UIImageView(image: UIImage(named: "login-logo"))
    private let spinner: UIActivityIndicatorView = {
        if #available(iOS 13.0, *) {
            return UIActivityIndicatorView(activityIndicatorStyle: .medium)
        }
        return UIActivityIndicatorView(activityIndicatorStyle: .gray)
    }()
    private let statusLabel = UILabel()

    override func viewDidLoad() {
        super.viewDidLoad()

        view.backgroundColor = ThemeAppearance.placeholderBackgroundColor

        logoView.translatesAutoresizingMaskIntoConstraints = false
        logoView.contentMode = .scaleAspectFit

        spinner.translatesAutoresizingMaskIntoConstraints = false
        statusLabel.translatesAutoresizingMaskIntoConstraints = false
        statusLabel.text = String(localized: "launch_loading")
        statusLabel.font = KQFont.font(.label, weight: 400)
        statusLabel.textColor = ThemeAppearance.placeholderSecondaryTextColor
        statusLabel.textAlignment = .center

        view.addSubview(logoView)
        view.addSubview(spinner)
        view.addSubview(statusLabel)

        // SET-05: the logo stays where the launch screen leaves it, so nothing moves as the app takes over. iOS
        // draws the picture of UILaunchScreen at its own size in the middle of the whole screen
        // (UIImageRespectsSafeAreaInsets off), and so does the placeholder; the spinner and the words come under it.
        // It stood 36 points higher and 240 points wide, and jumped up and shrank at every start.
        let logoSize = logoView.image?.size ?? .zero
        NSLayoutConstraint.activate([
            logoView.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            logoView.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            logoView.widthAnchor.constraint(equalToConstant: logoSize.width),
            logoView.heightAnchor.constraint(equalToConstant: logoSize.height),

            spinner.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            spinner.topAnchor.constraint(equalTo: logoView.bottomAnchor, constant: 28),

            statusLabel.topAnchor.constraint(equalTo: spinner.bottomAnchor, constant: 12),
            statusLabel.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 24),
            statusLabel.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -24),
        ])

        spinner.startAnimating()
    }
}
