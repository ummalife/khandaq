// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

private struct Constants {
    // KHANDAQ (#93): roomy multi-line editor (e.g. Status).
    static let MultilineFieldHeight = 160.0
}

/// KHANDAQ (redesign v2, C08 rename): a page of one field, drawn as the kit's field pages are (AirGroupFieldController):
/// the field on paper with the iOS corners under the title of the bar, what a name breaks under it, Done in the bar.
/// What it checks and hands over stays as it was.
class TextEditController: AirScrollController {
    fileprivate let theme: Theme

    fileprivate let defaultValue: String?
    fileprivate let multiline: Bool
    fileprivate let changeTextHandler: (String) -> Void
    fileprivate let userFinishedEditing: () -> Void

    fileprivate var lineField: AirLineField?
    fileprivate var textField: UITextField!
    fileprivate var textView: UITextView!
    /// KHANDAQ (names, docs/NAMES.md §3.3): an alias is an own name: checked as it is typed, what is wrong said under
    /// the field, Done off while it breaks a rule. Empty is allowed: it gives the contact their own name back.
    fileprivate let validatesName: Bool
    fileprivate var noteLabel: AirFieldNote?
    fileprivate let nameCheck = OwnNameCheck()

    /**
        Creates controller for editing single text field.

        - Parameters:
          - theme: Theme controller will use.
          - multiline: When true, uses a multi-line UITextView (Return inserts a newline) instead of a
            single-line field; finish editing via the navbar "Готово". Used for the Status editor (#93).
          - changeTextHandler: Handler called when user have changed the text.
          - userFinishedEditing: Handler called when user have finished editing.
     */
    init(theme: Theme, title: String, defaultValue: String?, multiline: Bool = false, validatesName: Bool = false,
         changeTextHandler: @escaping (String) -> Void, userFinishedEditing: @escaping () -> Void) {
        self.theme = theme
        self.defaultValue = defaultValue
        self.multiline = multiline
        self.validatesName = validatesName && !multiline
        self.changeTextHandler = changeTextHandler
        self.userFinishedEditing = userFinishedEditing

        super.init(nibName: nil, bundle: nil)

        self.title = title
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "text.edit.screen"
        createTextField()

        // The bar's back chevron and an explicit Done.
        navigationItem.rightBarButtonItem = UIBarButtonItem(
            title: String(localized: "change_password_done"),
            style: .done, target: self, action: #selector(TextEditController.donePressed))
    }

    @objc func donePressed() {
        guard handOver(currentText) else {
            return
        }
        userFinishedEditing()
    }

    /// Gives `text` to the handler; false for a name that breaks a rule, which is not given (validatesName). A name is
    /// given normalized, and only when it is not the one the editor opened with.
    @discardableResult
    fileprivate func handOver(_ text: String) -> Bool {
        guard validatesName else {
            changeTextHandler(text)
            return true
        }
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            if !(defaultValue ?? "").isEmpty {
                changeTextHandler("")
            }
            return true
        }
        guard let name = nameCheck.settle(text).normalized else {
            return false
        }
        if name != defaultValue {
            changeTextHandler(name)
        }
        return true
    }

    @objc fileprivate func nameChanged() {
        let text = currentText
        let verdict = nameCheck.textChanged(text)
        let allowed = text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || verdict.isValid
        navigationItem.rightBarButtonItem?.isEnabled = allowed
        if allowed {
            noteLabel?.showHint(nil)
            lineField?.hasError = false
        }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)

        activeEditor.becomeFirstResponder()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)

        handOver(currentText)
    }

    fileprivate var activeEditor: UIView {
        return multiline ? textView : textField
    }

    fileprivate var currentText: String {
        return multiline ? (textView.text ?? "") : (textField.text ?? "")
    }
}

private extension TextEditController {
    func createTextField() {
        if multiline {
            // KHANDAQ (#93): multi-line editor. Return inserts a newline; "Готово" finishes.
            textView = UITextView()
            textView.text = defaultValue
            textView.font = KQFont.font(.body)
            textView.adjustsFontForContentSizeCategory = true
            textView.backgroundColor = KQColor.surface
            textView.textColor = KQColor.ink
            textView.tintColor = KQColor.accent
            textView.layer.cornerRadius = KQRadius.fieldIos
            textView.layer.cornerCurve = .continuous
            textView.layer.masksToBounds = true
            textView.textContainerInset = UIEdgeInsets(top: KQSpace.x12, left: KQSpace.x10, bottom: KQSpace.x12,
                                                       right: KQSpace.x10)
            textView.returnKeyType = .default
            textView.accessibilityLabel = title
            textView.snp.makeConstraints {
                $0.height.equalTo(Constants.MultilineFieldHeight)
            }
            addSection(nil, views: [textView])
            return
        }

        // KHANDAQ (redesign v2): the kit's field, its title as the placeholder and the bar's title, as the field pages
        // of a group have it.
        let line = AirLineField(placeholder: title ?? "", secret: false)
        line.text = defaultValue ?? ""
        textField = line.field
        textField.accessibilityIdentifier = "text.edit.field"
        textField.accessibilityLabel = title
        // The field's own delegate stays (the kit's focus colour, the byte limit); Return finishes through onReturn.
        line.onReturn = { [weak self] in
            guard let self = self else {
                return
            }
            if self.handOver(self.currentText) {
                self.userFinishedEditing()
            }
        }
        textField.returnKeyType = .done
        textField.clearButtonMode = .whileEditing
        lineField = line
        var views: [UIView] = [line]

        if validatesName {
            let note = AirFieldNote(hint: nil)
            note.accessibilityIdentifier = "text.edit.name.note"
            views.append(note)
            noteLabel = note
            nameCheck.onWords = { [weak self] words in
                guard let self = self else {
                    return
                }
                let empty = self.currentText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                if let words = words, !empty {
                    self.lineField?.hasError = true
                    self.noteLabel?.showRefusal(words)
                }
                else {
                    self.lineField?.hasError = false
                    self.noteLabel?.showHint(nil)
                }
            }
            textField.addTarget(self, action: #selector(TextEditController.nameChanged), for: .editingChanged)
        }
        addSection(nil, views: views)
    }
}
