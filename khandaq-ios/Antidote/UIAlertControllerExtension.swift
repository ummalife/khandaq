// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

extension UIAlertController {
    class func showErrorWithMessage(_ message: String, retryBlock: (() -> Void)?) {
        let words = errorWords(message: message)
        showWithTitle(words.title, message: words.message, retryBlock: retryBlock)
    }

    /// The words of an error known only by its sentence (redesign stage 3, E21). The sentence says what
    /// failed, so it is the title rather than a bare "Error" over it; "Internal error" says nothing, so
    /// it gives way to what to do.
    class func errorWords(message: String) -> (title: String, message: String?) {
        let empty = [String(localized: "error_internal_message"), String(localized: "error_general_unknown_message")]
        guard !message.isEmpty, !empty.contains(message) else {
            return (String(localized: "error_failed_generic"), String(localized: "error_try_again_message"))
        }
        return (message, nil)
    }

    /// `details` is the technical code for support: it waits under "Details" and can be copied there.
    class func showWithTitle(_ title: String, message: String? = nil, details: String? = nil, retryBlock: (() -> Void)?) {
        let alert = UIAlertController(title: title, message: message, preferredStyle: .alert)


        if let retryBlock = retryBlock {
            alert.addAction(UIAlertAction(title: String(localized: "error_retry_button"), style: .default) { _ in
                retryBlock()
            })

            alert.addAction(UIAlertAction(title: String(localized: "alert_cancel"), style: .cancel, handler: nil))
        }
        else {
            alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .cancel, handler: nil))
        }

        if let details = details {
            alert.addAction(UIAlertAction(title: String(localized: "error_details"), style: .default) { _ in
                showDetails(details)
            })
        }

        guard let visible = visibleViewController() else {
            return
        }

        visible.present(alert, animated: true, completion: nil)
    }

    /// The code under "Details" on its own, with Copy: also for an error that stands under a field.
    class func showDetails(_ details: String) {
        let alert = UIAlertController(title: String(localized: "error_details"),
                                      message: String(localized: "error_details_format", details),
                                      preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: String(localized: "error_details_copy"), style: .default) { _ in
            AppPasteboard.current.string = details
        })
        alert.addAction(UIAlertAction(title: String(localized: "error_ok_button"), style: .cancel, handler: nil))

        visibleViewController()?.present(alert, animated: true, completion: nil)
    }

    /// KHANDAQ (wave 10.12): `controller` over what is on screen, as an error is shown; false when nothing can show it.
    @discardableResult
    class func presentOverVisible(_ controller: UIViewController) -> Bool {
        guard let visible = visibleViewController() else {
            return false
        }
        visible.present(controller, animated: true, completion: nil)
        return true
    }

    /// KHANDAQ (MED-14, 25.12.2026): the controller a new alert stands over, the last one shown over the window: each
    /// one shown over another is followed up to the top, so that alerts stand one over another, the newest on top, as
    /// the sheets of Android do; one being taken down is passed over, and the one under it takes the new one. It took
    /// the first controller shown over the window, which might show another already: UIKit refused what came over it,
    /// the third of three alerts one after another. A navigation controller with no screen, or a tab bar controller
    /// with none chosen, is the top itself: the walk began again at the root of the window from nothing, and went round
    /// for ever with such a stack over it.
    class func visibleViewController(_ rootViewController: UIViewController? = nil) -> UIViewController? {
        var root: UIViewController

        if let rootViewController = rootViewController {
            root = rootViewController
        }
        else {
            let appDelegate = UIApplication.shared.delegate as? AppDelegate

            guard let controller = appDelegate?.window?.rootViewController else {
                return nil
            }

            root = controller
        }

        guard let presented = root.presentedViewController, !presented.isBeingDismissed else {
            return root
        }

        if let navigation = presented as? UINavigationController {
            guard let top = navigation.topViewController else {
                return navigation
            }
            return visibleViewController(top)
        }
        if let tabBar = presented as? UITabBarController {
            guard let selected = tabBar.selectedViewController else {
                return tabBar
            }
            return visibleViewController(selected)
        }

        return visibleViewController(presented)
    }
}
