// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

protocol EnterPinControllerDelegate: class {
    func enterPinController(_ controller: EnterPinController, successWithPin pin: String)

    // This method may be called only for ValidatePin state.
    func enterPinControllerFailure(_ controller: EnterPinController)

    /// KHANDAQ (task 18, I3): the .unlock state: what was typed, for the delegate to try at the lock. The answer comes
    /// back through `refuse`, `showWait` or the delegate closing the screen.
    func enterPinController(_ controller: EnterPinController, entered: String)
}

/// A PIN screen (redesign stage 4, E20): the lock that opens the app, on the lock ground of the call
/// screens, or the sheet that sets the PIN and confirms it. What the PIN does, how it is checked and
/// Face ID or Touch ID before it stay as they were; only the screens changed.
///
/// KHANDAQ (task 18, I3; docs/DESIGN-spaces.md 7): 4 or 6 cells, which submit at the last digit, or a password field,
/// which submits with Return. At the lock (.unlock) the delegate tries what was typed (LockSession, off the main thread)
/// and answers no earlier than 600 ms after the last key; every refusal has the same shake (none with reduced motion),
/// the same haptic (UINotificationFeedbackGenerator .error) and its words under the input.
class EnterPinController: UIViewController {
    enum State {
        /// The repetition of a new PIN: compared here with the first entry, as the lock's format reads both.
        case validatePin(validPin: String)
        case setPin
        /// The lock, or the current PIN of a change: the delegate tries it.
        case unlock
    }

    weak var delegate: EnterPinControllerDelegate?

    let state: State

    var topText: String {
        get {
            return pinInputView.topText
        }
        set {
            loadViewIfNeeded()
            pinInputView.topText = newValue
        }
    }

    var descriptionText: String? {
        get {
            return pinInputView.descriptionText
        }
        set {
            loadViewIfNeeded()
            pinInputView.descriptionText = newValue
        }
    }

    /// The wordmark above the title, on the lock.
    var showLogo: Bool = false {
        didSet {
            if isViewLoaded {
                logoView.isHidden = !showLogo
            }
        }
    }

    // KHANDAQ (audit #11): the coordinator switches the keypad off while a brute-force lockout is
    // running and back on when it expires, so the wait cannot be skipped by tapping through.
    var inputEnabled: Bool = true {
        didSet {
            if isViewLoaded {
                pinInputView.keysEnabled = inputEnabled
            }
        }
    }

    /// KHANDAQ (task 18, I5; DESIGN-spaces.md 9.1): Face ID or Touch ID offered at the lock; nil when not offered. Its
    /// press calls `onBiometric`.
    var biometric: (faceID: Bool, name: String)? {
        didSet {
            if isViewLoaded {
                pinInputView.setBiometric(faceID: biometric?.faceID, name: biometric?.name)
            }
        }
    }
    var onBiometric: (() -> Void)?

    /// KHANDAQ (task 18, I11; DESIGN-spaces.md 7.1, 11): "Forgot PIN?" under the input of the lock; its press calls
    /// `onForgot`. Hidden while nil.
    var onForgot: (() -> Void)? {
        didSet {
            if isViewLoaded {
                forgotButton.isHidden = onForgot == nil
            }
        }
    }
    private let forgotButton = UIButton(type: .system)

    /// The close button of the set-PIN sheet; the lock has none.
    var closeHandler: (() -> Void)? {
        didSet {
            if isViewLoaded {
                closeButton.isHidden = (closeHandler == nil)
            }
        }
    }

    private let isLock: Bool
    private var pinInputView: PinInputView!
    /// The side of the app's tile over the lock: the kit's PIN screen puts the profile's photo there at 74 points.
    static let tileSide: CGFloat = 74
    private let logoView = UIImageView()
    private let closeButton = AirIconButton(icon: "x", label: String(localized: "alert_cancel"))
    private let scroll = UIScrollView()

    private var enteredString: String = ""

    /// The input of the lock: LockVault.formatFour (the PIN of the builds before), formatSix or formatPassword.
    let format: UInt8
    private var pinLength: Int {
        return format == LockVault.formatPassword ? 0 : Int(format)
    }

    /// `lock`: the screen that opens the app, dark in both themes. Without it, a sheet in the app.
    init(theme: Theme, state: State, lock: Bool = false, format: UInt8 = LockVault.formatFour) {
        self.state = state
        self.isLock = lock
        self.format = format

        super.init(nibName: nil, bundle: nil)
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func loadView() {
        if isLock {
            view = AirCallBackdropView()
        }
        else {
            view = UIView()
            view.backgroundColor = KQColor.bg
        }
        view.accessibilityIdentifier = isLock ? "air.pin.lock" : "air.pin.sheet"

        pinInputView = PinInputView(pinLength: pinLength, ground: isLock ? .lock : .sheet)
        pinInputView.delegate = self
        pinInputView.keysEnabled = inputEnabled
        pinInputView.setBiometric(faceID: biometric?.faceID, name: biometric?.name)

        // KHANDAQ (brand, 18.12.2026): the app's tile of the launch screen in its Night form, the lock ground being dark
        // in both themes. An image view picks the variant by its own traits, so the traits are what is set.
        logoView.overrideUserInterfaceStyle = .dark
        logoView.image = UIImage(named: LaunchTileView.imageName)
        logoView.contentMode = .scaleAspectFit
        logoView.isHidden = !showLogo
        logoView.isAccessibilityElement = false

        // KHANDAQ (SEC-01; DESIGN-spaces.md 7.1): "Forgot password?" when the lock takes a password, as on Android
        // and the desktop.
        forgotButton.setTitle(EnterPinController.forgotTitle(format: format), for: .normal)
        forgotButton.titleLabel?.font = KQFont.font(.label)
        forgotButton.titleLabel?.adjustsFontForContentSizeCategory = true
        // KHANDAQ (redesign v2): the kit's link in a sheet (the action colour); white on the lock ground.
        forgotButton.tintColor = isLock ? KQColor.fixedWhite : KQColor.accent
        forgotButton.snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        forgotButton.accessibilityIdentifier = "air.pin.forgot"
        forgotButton.isHidden = onForgot == nil
        forgotButton.addTarget(self, action: #selector(forgotTapped), for: .touchUpInside)
        let column = AirKit.column([logoView, pinInputView, forgotButton], spacing: KQSpace.x24)
        column.alignment = .center
        let content = UIView()
        content.addSubview(column)
        scroll.addSubview(content)
        scroll.alwaysBounceVertical = false
        view.addSubview(scroll)

        closeButton.restingTint = KQColor.ink
        closeButton.accessibilityIdentifier = "air.pin.close"
        closeButton.isHidden = (closeHandler == nil)
        closeButton.addTarget(self, action: #selector(closeTapped), for: .touchUpInside)
        view.addSubview(closeButton)

        scroll.snp.makeConstraints {
            $0.edges.equalTo(view.safeAreaLayoutGuide)
        }
        content.snp.makeConstraints {
            $0.edges.equalTo(scroll.contentLayoutGuide)
            $0.width.equalTo(scroll.frameLayoutGuide)
            $0.height.greaterThanOrEqualTo(scroll.frameLayoutGuide)
        }
        // In the middle while it fits; scrolls at the largest text sizes.
        column.snp.makeConstraints {
            $0.centerX.equalToSuperview()
            $0.centerY.equalToSuperview().priority(.medium)
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x48)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x24)
            $0.leading.greaterThanOrEqualToSuperview().offset(KQSpace.x16)
            $0.trailing.lessThanOrEqualToSuperview().offset(-KQSpace.x16)
        }
        logoView.snp.makeConstraints {
            $0.height.equalTo(EnterPinController.tileSide)
            if let size = logoView.image?.size, size.height > 0 {
                $0.width.equalTo(logoView.snp.height).multipliedBy(size.width / size.height)
            }
        }
        closeButton.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x8)
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x8)
        }
    }

    override var preferredStatusBarStyle: UIStatusBarStyle {
        return isLock ? .lightContent : .default
    }

    override var shouldAutorotate: Bool {
        // KHANDAQ (task 23): upright on a phone; an iPad turns.
        return InterfaceIdiom.turnsOnTablet
    }

    override var supportedInterfaceOrientations: UIInterfaceOrientationMask {
        return InterfaceIdiom.uprightOnPhone
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if inputEnabled {
            pinInputView.focusPassword()
        }
    }

    func resetEnteredPin() {
        enteredString = ""
        pinInputView.enteredNumbersCount = enteredString.count
        pinInputView.clearPassword()
    }

    /// The same reaction for every refusal (7.3): the input shakes once (not with reduced motion), the haptic of an
    /// error, the words under it; then it empties.
    func refuse(_ words: String) {
        loadViewIfNeeded()
        pinInputView.shake()
        UINotificationFeedbackGenerator().notificationOccurred(.error)
        descriptionText = words
        resetEnteredPin()
        UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, words)
    }

    /// A wait of section 6 under the input, the keys off until it ends; nil gives the keys back.
    func showWait(_ words: String?) {
        loadViewIfNeeded()
        inputEnabled = words == nil
        if let words = words {
            descriptionText = words
            resetEnteredPin()
        }
    }

    /// "Forgot PIN?", or "Forgot password?" for a lock that takes a password.
    static func forgotTitle(format: UInt8) -> String {
        return String(localized: format == LockVault.formatPassword ? "air_lock_forgot_password" : "air_lock_forgot")
    }

    /// KHANDAQ (SEC-01): the title of the repetition of a new PIN, or of a new lock password.
    static func repeatTitle(format: UInt8) -> String {
        return String(localized: format == LockVault.formatPassword ? "air_lock_repeat_password" : "pin_confirm")
    }

    /// KHANDAQ (SEC-01): the words when the repetition differs.
    static func mismatchWords(format: UInt8) -> String {
        return String(localized: format == LockVault.formatPassword ? "air_lock_password_mismatch" : "pin_do_not_match")
    }

    @objc private func closeTapped() {
        closeHandler?()
    }

    @objc private func forgotTapped() {
        onForgot?()
    }
}

extension EnterPinController: PinInputViewDelegate {
    func pinInputView(_ view: PinInputView, numericButtonPressed i: Int) {
        guard inputEnabled else {
            return
        }

        guard pinLength > 0, enteredString.count < pinLength else {
            return
        }

        enteredString += "\(i)"
        pinInputView.enteredNumbersCount = enteredString.count

        if enteredString.count == pinLength {
            submit(enteredString)
        }
    }

    func pinInputView(_ view: PinInputView, passwordEntered password: String) {
        guard inputEnabled else {
            return
        }
        submit(password)
    }

    private func submit(_ typed: String) {
        switch state {
            case .validatePin(let validPin):
                // The two entries as the lock reads them (5.2): the same digits in any numerals, the same password.
                let same = LockVault.normalizeInput(typed, format: format).map {
                    $0 == LockVault.normalizeInput(validPin, format: format)
                } ?? false
                if same {
                    delegate?.enterPinController(self, successWithPin: typed)
                }
                else {
                    pinInputView.shake()
                    delegate?.enterPinControllerFailure(self)
                }
            case .setPin:
                delegate?.enterPinController(self, successWithPin: typed)
            case .unlock:
                delegate?.enterPinController(self, entered: typed)
        }
    }

    func pinInputViewBiometricPressed(_ view: PinInputView) {
        onBiometric?()
    }

    func pinInputViewDeleteButtonPressed(_ view: PinInputView) {
        guard enteredString.count > 0 else {
            return
        }

        enteredString = String(enteredString.dropLast())
        view.enteredNumbersCount = enteredString.count
    }
}
