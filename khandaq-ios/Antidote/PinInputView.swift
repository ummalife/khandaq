// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

protocol PinInputViewDelegate: class {
    func pinInputView(_ view: PinInputView, numericButtonPressed i: Int)
    func pinInputViewDeleteButtonPressed(_ view: PinInputView)
    /// KHANDAQ (task 18, I3): Return in the password field of a lock that takes a password.
    func pinInputView(_ view: PinInputView, passwordEntered password: String)
    /// KHANDAQ (task 18, I5): Face ID or Touch ID was asked for at the lock.
    func pinInputViewBiometricPressed(_ view: PinInputView)
}

/// The PIN pad (redesign stage 4, E20): the title and the line under it, the cells of the PIN
/// (.kq-pin) that take a dot for each digit, and the keypad in the thumb's reach.
/// On the lock ground, dark in both themes, it is white on the translucent controls of the call
/// screens; in a sheet it is ink on paper. The keypad keeps its order in every language.
///
/// KHANDAQ (redesign v2, C01 `pin`): the kit's pad (.id-dots, .key): dots that fill for each digit (the action colour
/// in a sheet, white on the lock), pill keys of 100 x 54 with 10 between them that narrow on a narrow screen, Face ID or
/// Touch ID and Delete as glyph keys in the bottom corners. The lock keeps its dark ground and shows no photo and no
/// name (owner's decision 16.12, DESIGN-spaces.md 7.1).
///
/// KHANDAQ (task 18, I3; docs/DESIGN-spaces.md 7.2, 7.4): 4 or 6 cells, or, with a pinLength of 0, a password field in
/// their place and no keypad: secure entry (no suggestions, no learning), Return submits.
class PinInputView: UIView {
    enum Ground {
        case lock
        case sheet
    }

    weak var delegate: PinInputViewDelegate?

    /// Entered numbers. Must be in 0...pinLength range.
    var enteredNumbersCount: Int = 0 {
        didSet {
            enteredNumbersCount = min(max(enteredNumbersCount, 0), pinLength)
            updateCells()
        }
    }

    var topText: String {
        get {
            return titleLabel.text ?? ""
        }
        set {
            titleLabel.text = newValue
            cellsView.accessibilityLabel = newValue
            passwordField?.accessibilityLabel = newValue
        }
    }

    var descriptionText: String? {
        get {
            return descriptionLabel.text
        }
        set {
            descriptionLabel.text = newValue
            descriptionLabel.isHidden = (newValue ?? "").isEmpty
        }
    }

    /// KHANDAQ (SEC-01; DESIGN-spaces.md 7.4): the title, where a screen reader is taken as the step appears.
    var titleElement: UIView {
        return titleLabel
    }

    /// Off while a lockout runs: the keys stand dimmed and take no taps.
    var keysEnabled = true {
        didSet {
            for key in keys {
                key.isEnabled = keysEnabled
            }
            deleteButton.isEnabled = keysEnabled
            passwordField?.isEnabled = keysEnabled
        }
    }

    /// The password field of a lock that takes a password; nil for a PIN.
    private(set) var passwordField: UITextField?

    private let pinLength: Int
    private let ground: Ground
    private let titleLabel: UILabel
    private let descriptionLabel: UILabel
    private let cellsView = UIStackView()
    private var cells = [AirPinCell]()
    private var keys = [AirPinKey]()
    private let deleteButton = UIButton(type: .system)
    /// KHANDAQ (task 18, I5; DESIGN-spaces.md 7.1, 9.1): Face ID or Touch ID at the lock, the same whichever space it
    /// opens: in the corner the keypad leaves empty, or under the password field. Hidden until the lock offers it.
    let biometricButton = UIButton(type: .system)

    init(pinLength: Int, ground: Ground) {
        self.pinLength = pinLength
        self.ground = ground
        let ink = ground == .lock ? KQColor.fixedWhite : KQColor.ink
        titleLabel = AirKit.label(.heading, color: ink, lines: 0)
        descriptionLabel = AirKit.label(.label, color: ground == .lock ? KQColor.fixedWhite : KQColor.ink2, lines: 0)
        super.init(frame: .zero)

        titleLabel.textAlignment = .center
        titleLabel.accessibilityTraits = UIAccessibilityTraitHeader
        titleLabel.accessibilityIdentifier = "air.pin.title"
        descriptionLabel.textAlignment = .center
        descriptionLabel.isHidden = true
        descriptionLabel.accessibilityIdentifier = "air.pin.note"

        for _ in 0..<pinLength {
            cells.append(AirPinCell(ground: ground))
        }
        let field = pinLength == 0 ? makePasswordField() : nil
        passwordField = field
        cellsView.axis = .horizontal
        cellsView.spacing = KQSpace.x16
        cellsView.semanticContentAttribute = .forceLeftToRight
        cells.forEach { cellsView.addArrangedSubview($0) }
        cellsView.isAccessibilityElement = true
        cellsView.accessibilityIdentifier = "air.pin.cells"

        let words = AirKit.column([titleLabel, descriptionLabel], spacing: KQSpace.x6)
        words.alignment = .fill
        let column: UIStackView
        configureBiometricButton()
        if let field = field {
            column = AirKit.column([words, field, biometricButton], spacing: KQSpace.x24)
            field.snp.makeConstraints {
                $0.width.equalToSuperview()
                $0.height.greaterThanOrEqualTo(KQSize.pageField)
            }
            biometricButton.snp.makeConstraints {
                $0.size.equalTo(KQSpace.x64)
            }
        } else {
            column = AirKit.column([words, cellsView, makeKeypad()], spacing: KQSpace.x24)
        }
        column.alignment = .center
        column.setCustomSpacing(KQSpace.x32, after: cellsView)
        addSubview(column)
        column.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        words.snp.makeConstraints {
            $0.width.equalToSuperview()
        }
        updateCells()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// Kept for the callers of the old pad: the colours follow the traits by themselves.
    func applyColors() {
        updateCells()
    }

    /// A wrong PIN: the cells shake once (the field, for a password).
    func shake() {
        if let field = passwordField {
            field.airShakeOnce()
        } else {
            cellsView.airShakeOnce()
        }
    }

    /// KHANDAQ (task 18, I5): the button of Face ID (true) or Touch ID (false) with its name for VoiceOver; nil hides it.
    func setBiometric(faceID: Bool?, name: String?) {
        // keysEnabled is not asked here: Face ID stays offered during a wait, and the lock refuses it then (section 6).
        guard let faceID = faceID else {
            biometricButton.isHidden = true
            return
        }
        // KHANDAQ (redesign v2): the kit's glyphs of a face and a fingerprint.
        biometricButton.setImage(AirIcon.image(faceID ? "scan-face" : "fingerprint", side: AirPinKey.glyphSide), for: .normal)
        biometricButton.accessibilityLabel = name
        biometricButton.isHidden = false
    }

    private func configureBiometricButton() {
        biometricButton.tintColor = ground == .lock ? KQColor.fixedWhite : KQColor.ink
        biometricButton.accessibilityIdentifier = "air.pin.biometric"
        biometricButton.isHidden = true
        biometricButton.addTarget(self, action: #selector(biometricTapped), for: .touchUpInside)
    }

    @objc private func biometricTapped() {
        delegate?.pinInputViewBiometricPressed(self)
    }

    /// The password field emptied, after an answer.
    func clearPassword() {
        passwordField?.text = ""
    }

    /// The keyboard up for the password field.
    func focusPassword() {
        passwordField?.becomeFirstResponder()
    }

    private func makePasswordField() -> UITextField {
        let field = UITextField()
        field.isSecureTextEntry = true
        field.autocorrectionType = .no
        field.autocapitalizationType = .none
        field.spellCheckingType = .no
        field.smartDashesType = .no
        field.smartQuotesType = .no
        field.smartInsertDeleteType = .no
        // Not offered to a password manager: the lock's password is not the profile's.
        field.textContentType = UITextContentType(rawValue: "")
        field.returnKeyType = .go
        field.enablesReturnKeyAutomatically = true
        field.font = KQFont.font(.body)
        field.adjustsFontForContentSizeCategory = true
        // A password is written left to right in every language, as on Android.
        field.semanticContentAttribute = .forceLeftToRight
        field.textAlignment = .left
        // KHANDAQ (redesign v2): the corners of the kit's field (.id-field), 14 in from its side.
        field.layer.cornerRadius = KQRadius.fieldIos
        field.layer.cornerCurve = .continuous
        field.layer.borderWidth = KQStroke.hairline
        field.leftView = UIView(frame: CGRect(x: 0, y: 0, width: KQSpace.x14, height: 1))
        field.leftViewMode = .always
        field.accessibilityIdentifier = "air.pin.password"
        switch ground {
            case .lock:
                field.backgroundColor = KQColor.mediaControl
                field.textColor = KQColor.fixedWhite
                field.tintColor = KQColor.fixedWhite
                field.layer.borderColor = airCGColor(KQColor.fixedWhite)
            case .sheet:
                field.backgroundColor = KQColor.surface
                field.textColor = KQColor.ink
                field.tintColor = KQColor.accent
                field.layer.borderColor = airCGColor(UIColor.clear)
        }
        field.addTarget(self, action: #selector(passwordReturn), for: .editingDidEndOnExit)
        return field
    }

    @objc private func passwordReturn() {
        guard let text = passwordField?.text, !text.isEmpty else {
            return
        }
        delegate?.pinInputView(self, passwordEntered: text)
    }

    @objc private func keyTapped(_ key: AirPinKey) {
        delegate?.pinInputView(self, numericButtonPressed: key.digit)
    }

    @objc private func deleteTapped() {
        delegate?.pinInputViewDeleteButtonPressed(self)
    }

    private func updateCells() {
        for (index, cell) in cells.enumerated() {
            cell.isFilled = index < enteredNumbersCount
            cell.isCurrent = index == enteredNumbersCount
        }
        if pinLength > 0 {
            cellsView.accessibilityValue = String(localized: "air_pin_entered_format", enteredNumbersCount, pinLength)
        }
    }

    /// 1 to 9 in three rows, then 0 with Delete after it.
    private func makeKeypad() -> UIView {
        var rows = [UIStackView]()
        for row in 0..<3 {
            let digits = (1...3).map { row * 3 + $0 }
            rows.append(keyRow(digits.map { makeKey($0) }))
        }

        // KHANDAQ (redesign v2): Delete as the kit's glyph key; VoiceOver hears its word.
        deleteButton.setImage(AirIcon.image("delete", side: AirPinKey.glyphSide), for: .normal)
        deleteButton.accessibilityLabel = String(localized: "pin_delete")
        deleteButton.tintColor = ground == .lock ? KQColor.fixedWhite : KQColor.ink
        deleteButton.accessibilityIdentifier = "air.pin.delete"
        deleteButton.addTarget(self, action: #selector(deleteTapped), for: .touchUpInside)
        // The corner left of 0 holds Face ID or Touch ID when the lock offers them, and stays empty otherwise.
        let corner = UIView()
        corner.addSubview(biometricButton)
        biometricButton.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        rows.append(keyRow([corner, makeKey(0), deleteButton]))
        for view in [corner, deleteButton] {
            AirPinKey.size(view)
        }

        let keypad = AirKit.column(rows, spacing: KQSpace.x10)
        keypad.semanticContentAttribute = .forceLeftToRight
        return keypad
    }

    private func makeKey(_ digit: Int) -> AirPinKey {
        let key = AirPinKey(digit: digit, ground: ground)
        key.addTarget(self, action: #selector(keyTapped(_:)), for: .touchUpInside)
        keys.append(key)
        return key
    }

    private func keyRow(_ views: [UIView]) -> UIStackView {
        let row = UIStackView(arrangedSubviews: views)
        row.axis = .horizontal
        row.spacing = KQSpace.x10
        row.distribution = .fillEqually
        row.semanticContentAttribute = .forceLeftToRight
        return row
    }
}

/// A cell of the PIN (.kq-pin). KHANDAQ (redesign v2, .id-dots i): a dot of 14 with a ring of 2, filled once its digit is
/// entered: the action colour in a sheet, white on the lock.
final class AirPinCell: UIView {
    static let side: CGFloat = KQSize.pinDot
    static let ring: CGFloat = KQSpace.x2

    var isFilled = false {
        didSet {
            applyColors()
        }
    }

    var isCurrent = false {
        didSet {
            applyColors()
        }
    }

    private let ground: PinInputView.Ground
    private let dot = UIView()

    init(ground: PinInputView.Ground) {
        self.ground = ground
        super.init(frame: .zero)
        dot.layer.cornerRadius = AirPinCell.side / 2
        dot.layer.borderWidth = AirPinCell.ring
        addSubview(dot)
        dot.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(AirPinCell.side)
        }
        // The row of dots keeps the height of the kit's (.id-dots: 18 over and under them).
        snp.makeConstraints {
            $0.width.equalTo(AirPinCell.side)
            $0.height.equalTo(AirPinCell.side + 2 * KQSpace.x16 + KQSpace.x4)
        }
        applyColors()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyColors()
    }

    private func applyColors() {
        let filledColor = ground == .lock ? KQColor.fixedWhite : KQColor.accent
        let ringColor = isFilled ? filledColor : (ground == .lock ? KQColor.fixedWhite : KQColor.ink2)
        dot.backgroundColor = isFilled ? filledColor : UIColor.clear
        dot.layer.borderColor = airCGColor(ringColor)
    }
}

/// A key of the PIN keypad with its digit. Pressed, it turns over like a call control.
///
/// KHANDAQ (redesign v2, .key): a pill of 100 x 54 (narrower when the screen is), at least the 44 of a target; paper in
/// a sheet, the translucent control on the lock; the digit in the display size at medium weight.
final class AirPinKey: UIControl {
    static let keySize = CGSize(width: KQSpace.x64 + KQSpace.x32 + KQSpace.x4, height: KQSize.pinKey)
    static let glyphSide: CGFloat = KQSize.icon + KQSpace.x4

    let digit: Int
    private let ground: PinInputView.Ground
    private let label = UILabel()

    /// The size of a key, or of a glyph key beside them: 100 x 54 while there is room; taller for a digit at the
    /// largest text sizes.
    static func size(_ view: UIView) {
        view.snp.makeConstraints {
            $0.width.equalTo(AirPinKey.keySize.width).priority(.high)
            $0.width.greaterThanOrEqualTo(KQSize.targetIos)
            $0.height.equalTo(AirPinKey.keySize.height).priority(.high)
            $0.height.greaterThanOrEqualTo(AirPinKey.keySize.height)
        }
    }

    init(digit: Int, ground: PinInputView.Ground) {
        self.digit = digit
        self.ground = ground
        super.init(frame: .zero)
        layer.cornerRadius = AirPinKey.keySize.height / 2
        layer.cornerCurve = .continuous
        label.font = KQFont.tabular(KQFont.font(.display, weight: 500))
        label.adjustsFontForContentSizeCategory = true
        // At the largest text sizes the digit shrinks to stay inside its circle.
        label.adjustsFontSizeToFitWidth = true
        label.minimumScaleFactor = 0.5
        label.text = AirPinKey.numeral(digit)
        label.textAlignment = .center
        label.isUserInteractionEnabled = false
        // The key grows rather than clip its digit.
        label.setContentCompressionResistancePriority(.required, for: .vertical)
        addSubview(label)
        label.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.width.lessThanOrEqualToSuperview().offset(-KQSpace.x16)
            $0.height.lessThanOrEqualToSuperview().offset(-KQSpace.x4)
        }
        AirPinKey.size(self)
        isAccessibilityElement = true
        accessibilityLabel = String(digit)
        accessibilityTraits = UIAccessibilityTraitButton | UIAccessibilityTraitKeyboardKey
        accessibilityIdentifier = String(digit)
        applyColors()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            applyColors()
        }
    }

    override var isEnabled: Bool {
        didSet {
            alpha = isEnabled ? 1 : 0.4
            if isEnabled {
                accessibilityTraits &= ~UIAccessibilityTraitNotEnabled
            }
            else {
                accessibilityTraits |= UIAccessibilityTraitNotEnabled
            }
        }
    }

    /// The digit as the app's language writes it (Arabic-Indic digits in Arabic).
    static func numeral(_ digit: Int) -> String {
        return AppDigits.number(digit)
    }

    private func applyColors() {
        switch ground {
            case .lock:
                backgroundColor = isHighlighted ? KQColor.fixedWhite : KQColor.mediaControl
                label.textColor = isHighlighted ? KQColor.lockTop : KQColor.fixedWhite
            case .sheet:
                backgroundColor = isHighlighted ? KQColor.selected : KQColor.surface
                label.textColor = KQColor.ink
        }
    }
}
