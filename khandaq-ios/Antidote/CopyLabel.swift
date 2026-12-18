// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

class CopyLabel: UILabel {
    var copyable = true {
        didSet {
            recognizer.isEnabled = copyable
        }
    }

    /// KHANDAQ (29.11.2026, DESIGN-contact-ids.md §2): what Copy puts, as it is, in place of the text shown; nil puts the
    /// text, cleaned. VoiceOver says `copyDone` once Copy put it.
    var copyText: String?
    var copyDone: String?
    /// Where Copy puts it: a test gives a pasteboard of its own and leaves the device's alone.
    var pasteboard = AppPasteboard.current

    fileprivate var recognizer: UITapGestureRecognizer!

    override init(frame: CGRect) {
        super.init(frame: frame)

        isUserInteractionEnabled = true

        recognizer = UITapGestureRecognizer(target: self, action: #selector(CopyLabel.tapGesture))
        addGestureRecognizer(recognizer)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }
}

// MARK: Actions
extension CopyLabel {
    @objc func tapGesture() {
        // This fixes issue with calling UIMenuController after UIActionSheet was presented.
        let appDelegate = UIApplication.shared.delegate as! AppDelegate
        appDelegate.window?.makeKey()

        becomeFirstResponder()

        let menu = UIMenuController.shared
        menu.setTargetRect(frame, in: superview!)
        menu.setMenuVisible(true, animated: true)
    }
}

// MARK: Copying
extension CopyLabel {
    override func copy(_ sender: Any?) {
        if let copyText = copyText {
            pasteboard.string = copyText
            if let done = copyDone {
                UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, done)
            }
            return
        }

        let raw = text ?? ""
        if let normalized = normalizedToxAddress(from: raw) {
            pasteboard.string = normalized
            return
        }

        let sanitized = sanitizeAddressInput(raw)
        pasteboard.string = sanitized.isEmpty ? raw : sanitized
    }

    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool {
        return action == #selector(copy(_:))
    }

    override var canBecomeFirstResponder : Bool {
        return true
    }
}
