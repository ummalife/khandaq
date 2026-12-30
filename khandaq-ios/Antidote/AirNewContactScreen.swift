// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// "New contact" (design/redesign/02-plan.md, E11): the ID field with its ruler (key, antispam, check),
// the verdict in words before anything is sent, Scan QR, the message that goes with the request, and
// your own ID with Copy at the bottom. After sending, the screen turns into "Request on its way" with
// the path picture; the person is in the list as "waiting for reply" from then on.
// KHANDAQ (redesign v2, C08 requestSent, main's decision 17.12): the kit's hero instead of the path picture: the amber
// clock while the request waits, their tile with the dot of someone online once they accept; the card of the ID the
// request went to; Done filled at the foot.

protocol AirNewContactControllerDelegate: class {
    /// Opens the camera; `take` gets the codes of each picture it reads until it takes them (takeCodes), and the camera
    /// closes then.
    func newContactScanQR(_ controller: AirNewContactController, take: @escaping ([String]) -> Bool)
    func newContactOpenChat(_ controller: AirNewContactController, publicKey: String)
    func newContactOpenRequests(_ controller: AirNewContactController)
    func newContactDidFinish(_ controller: AirNewContactController)
    /// KHANDAQ (redesign v2, C08; main 17.12, DECISIONS-W1): your own QR page, as My profile opens it.
    func newContactShowOwnQR(_ controller: AirNewContactController)
}

// MARK: - Ruler

/// One bar of the ruler: the sunken track and the filled part from the left edge. The ruler follows
/// the ID it measures, which reads left to right in every language.
final class AirRulerBar: UIView {
    private let fill = UIView()
    private var fraction: CGFloat = 0

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.sunken
        layer.cornerRadius = KQSize.bar / 2
        clipsToBounds = true
        fill.layer.cornerRadius = KQSize.bar / 2
        addSubview(fill)
        snp.makeConstraints {
            $0.height.equalTo(KQSize.bar)
        }
        setState(.filling)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// KHANDAQ (redesign v2, C08): the kit's bars fill in the action colour; a wrong check stays red.
    func setState(_ state: AirRulerState) {
        switch state {
            case .filling:
                fill.backgroundColor = KQColor.accent
            case .good:
                fill.backgroundColor = KQColor.accent
            case .bad:
                fill.backgroundColor = KQColor.danger
        }
    }

    func setFraction(_ value: CGFloat, animated: Bool) {
        fraction = min(1, max(0, value))
        guard animated, window != nil else {
            setNeedsLayout()
            return
        }
        UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), delay: 0, options: [.curveEaseOut, .beginFromCurrentState], animations: {
            self.layoutFill()
        }, completion: nil)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        layoutFill()
    }

    private func layoutFill() {
        fill.frame = CGRect(x: 0, y: 0, width: bounds.width * fraction, height: bounds.height)
    }
}

/// The three parts of an ID: the key (64), antispam (8) and the check (4), each with its count. The
/// parts keep the proportions of the design system (64 : 16 : 12), so the short ones stay readable;
/// at the accessibility text sizes they stand one under the other. Key, antispam and check stand left
/// to right in Arabic too: under the ID, whose characters run that way.
final class AirIdRulerView: UIView {
    private struct Part {
        let name: String
        let bar = AirRulerBar()
        let nameLabel = AirKit.label(.caption, color: KQColor.ink2)
        let countLabel = AirKit.label(.caption, weight: 500, color: KQColor.ink2)
        let view = UIView()
    }

    private var parts: [Part] = []
    private let stack = UIStackView()
    private var widthConstraints: [Constraint] = []
    /// The proportions of the parts give way to a name that needs more room (its label holds its width
    /// at the default high compression resistance, 750).
    static let shareLayoutPriority: Float = 700

    override init(frame: CGRect) {
        super.init(frame: frame)
        let names = [String(localized: "air_nc_ruler_key"), String(localized: "air_nc_ruler_antispam"), String(localized: "air_nc_ruler_check")]
        stack.spacing = KQSpace.x6
        stack.alignment = .top
        stack.semanticContentAttribute = .forceLeftToRight
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        for name in names {
            let part = Part(name: name)
            part.nameLabel.text = name
            part.nameLabel.adjustsFontSizeToFitWidth = true
            part.nameLabel.minimumScaleFactor = 0.75
            part.countLabel.font = KQFont.tabular(KQFont.font(.caption, weight: 500))
            // The name over its count: "antispam" and "check" have a quarter of the key's width.
            let labels = AirKit.column([part.nameLabel, part.countLabel], spacing: 0)
            let column = AirKit.column([part.bar, labels], spacing: KQSpace.x6)
            for view in [part.view, column, labels, part.bar, part.nameLabel, part.countLabel] {
                view.semanticContentAttribute = .forceLeftToRight
            }
            part.nameLabel.textAlignment = .left
            part.countLabel.textAlignment = .left
            part.view.addSubview(column)
            column.snp.makeConstraints {
                $0.edges.equalToSuperview()
            }
            part.view.isAccessibilityElement = true
            part.view.accessibilityIdentifier = "air.newContact.ruler.\(parts.count)"
            stack.addArrangedSubview(part.view)
            parts.append(part)
        }
        arrange()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        if previousTraitCollection?.preferredContentSizeCategory != traitCollection.preferredContentSizeCategory {
            arrange()
        }
    }

    private func arrange() {
        widthConstraints.forEach { $0.deactivate() }
        widthConstraints = []
        let vertical = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        stack.axis = vertical ? .vertical : .horizontal
        stack.spacing = vertical ? KQSpace.x8 : KQSpace.x6
        guard !vertical, parts.count == 3 else {
            return
        }
        // 64fr 16fr 12fr: the key part is four times the antispam part, the check three quarters of it.
        // Below the names' hold on their width, as an fr column of the web never gets narrower than its
        // content: on a 375 point phone the Russian name of the check needs more than its share.
        parts[0].view.snp.makeConstraints {
            widthConstraints.append($0.width.equalTo(parts[1].view).multipliedBy(4).priority(AirIdRulerView.shareLayoutPriority).constraint)
        }
        parts[2].view.snp.makeConstraints {
            widthConstraints.append($0.width.equalTo(parts[1].view).multipliedBy(0.75).priority(AirIdRulerView.shareLayoutPriority).constraint)
        }
    }

    func update(count: Int, check: AirRulerState, animated: Bool) {
        for (index, size) in AirRulerPart.parts(count: count).enumerated() where index < parts.count {
            let part = parts[index]
            part.bar.setFraction(CGFloat(size.filled) / CGFloat(size.size), animated: animated)
            part.countLabel.text = "\(size.filled)/\(size.size)"
            let state: AirRulerState = index == 2 ? check : .filling
            part.bar.setState(state)
            part.nameLabel.textColor = state == .bad ? KQColor.danger : KQColor.ink2
            part.countLabel.textColor = state == .bad ? KQColor.danger : KQColor.ink2
            part.view.accessibilityLabel = String(localized: "air_nc_ruler_part_format", part.name, size.filled, size.size)
        }
    }

    /// The check part shakes once when the check fails; nothing moves with reduced motion.
    func shakeCheck() {
        guard parts.count == 3, !UIAccessibilityIsReduceMotionEnabled() else {
            return
        }
        let shake = CAKeyframeAnimation(keyPath: "transform.translation.x")
        shake.values = [0, -KQSpace.x4, KQSpace.x4, -KQSpace.x2, 0]
        shake.keyTimes = [0, 0.3, 0.6, 0.85, 1]
        shake.duration = 0.32
        shake.timingFunction = CAMediaTimingFunction(name: kCAMediaTimingFunctionEaseOut)
        parts[2].view.layer.add(shake, forKey: "shake")
    }
}

// MARK: - Fields

/// A framed multi-line field (.kq-id-input, .kq-input): surface, a strong hairline that turns to ink
/// while it has focus, and a placeholder of our own (no UITextView+Placeholder: it crashed on delete).
final class AirFramedTextView: UIView, UITextViewDelegate {
    let textView = UITextView()
    private let placeholderLabel: UILabel
    var shouldChange: ((NSRange, String) -> Bool)?
    var onChange: (() -> Void)?
    var onReturn: (() -> Void)?
    var onFocus: (() -> Void)?
    /// KHANDAQ (redesign v2): the kit's field (.id-field): paper with the corners of a field and no line at rest, the
    /// action colour round it while it is typed in, 14 in from its edges. Opt-in: the other forms keep their frame.
    var kitLook = false {
        didSet {
            applyLook()
        }
    }
    private var placeholderTop: Constraint?
    private var placeholderLeading: Constraint?

    init(role: KQFontRole, placeholder: String, minHeight: CGFloat) {
        // The placeholder is a sentence of the interface, in the body face whatever the field holds: an ID or a key is
        // mono, but a hint in mono left the faces of Arabic script, its letters set apart (Sindhi, 0.2.104).
        placeholderLabel = AirKit.label(.body, weight: 400, color: KQColor.ink3, lines: 0)
        super.init(frame: .zero)
        backgroundColor = KQColor.surface
        layer.cornerRadius = KQRadius.field
        layer.borderWidth = KQStroke.hairline
        textView.backgroundColor = .clear
        textView.font = role == .monoEntry ? KQFont.font(role) : KQFont.font(role, weight: 400)
        textView.adjustsFontForContentSizeCategory = true
        textView.textColor = KQColor.ink
        textView.tintColor = KQColor.ink
        textView.isScrollEnabled = false
        textView.textContainerInset = UIEdgeInsets(top: KQSpace.x10, left: KQSpace.x12, bottom: KQSpace.x10, right: KQSpace.x12)
        textView.textContainer.lineFragmentPadding = 0
        textView.delegate = self
        textView.smartDashesType = .no
        textView.smartQuotesType = .no
        textView.smartInsertDeleteType = .no
        addSubview(textView)
        textView.snp.makeConstraints {
            $0.edges.equalToSuperview()
            $0.height.greaterThanOrEqualTo(minHeight)
        }
        placeholderLabel.text = placeholder
        placeholderLabel.isUserInteractionEnabled = false
        placeholderLabel.isAccessibilityElement = false
        addSubview(placeholderLabel)
        placeholderLabel.snp.makeConstraints {
            placeholderTop = $0.top.equalToSuperview().offset(KQSpace.x10).constraint
            placeholderLeading = $0.leading.equalToSuperview().offset(KQSpace.x12).constraint
            $0.trailing.lessThanOrEqualToSuperview().offset(-KQSpace.x12)
            // A placeholder of two lines makes the frame taller instead of running out of it.
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x10)
        }
        applyBorder()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    var text: String {
        get {
            return textView.text ?? ""
        }
        set {
            textView.text = newValue
            refreshPlaceholder()
        }
    }

    func setPlaceholder(_ text: String) {
        placeholderLabel.text = text
    }

    func refreshPlaceholder() {
        placeholderLabel.isHidden = !(textView.text ?? "").isEmpty
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyBorder()
    }

    private func applyBorder() {
        if kitLook {
            layer.borderColor = airCGColor(textView.isFirstResponder ? KQColor.accent : UIColor.clear)
        }
        else {
            layer.borderColor = airCGColor(textView.isFirstResponder ? KQColor.ink : KQColor.lineStrong)
        }
    }

    private func applyLook() {
        let inset = kitLook ? KQSpace.x14 : KQSpace.x12
        let top = kitLook ? KQSpace.x14 : KQSpace.x10
        layer.cornerRadius = kitLook ? KQRadius.fieldIos : KQRadius.field
        layer.cornerCurve = kitLook ? .continuous : .circular
        layer.borderWidth = kitLook ? KQStroke.strong : KQStroke.hairline
        textView.tintColor = kitLook ? KQColor.accent : KQColor.ink
        textView.textContainerInset = UIEdgeInsets(top: top, left: inset, bottom: top, right: inset)
        placeholderTop?.update(offset: top)
        placeholderLeading?.update(offset: inset)
        applyBorder()
    }

    func textView(_ textView: UITextView, shouldChangeTextIn range: NSRange, replacementText text: String) -> Bool {
        if text == "\n", let onReturn = onReturn {
            onReturn()
            return false
        }
        return shouldChange?(range, text) ?? true
    }

    func textViewDidChange(_ textView: UITextView) {
        refreshPlaceholder()
        onChange?()
    }

    func textViewDidBeginEditing(_ textView: UITextView) {
        UIView.animate(withDuration: KQMotion.duration(KQMotion.tap)) {
            self.applyBorder()
        }
        onFocus?()
    }

    func textViewDidEndEditing(_ textView: UITextView) {
        UIView.animate(withDuration: KQMotion.duration(KQMotion.tap)) {
            self.applyBorder()
        }
    }
}

// MARK: - Screen

final class AirNewContactController: AirScrollController {
    /// KHANDAQ (APP-13 i2, docs/SPOKEN.md section 5): what the screen tells a screen reader by itself, "Request
    /// accepted", goes through here; the tests listen.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }
    /// KHANDAQ (APP-13 i19): whether VoiceOver's focus stands on `view`; the tests say where it stands.
    static var isFocused: (UIView) -> Bool = { view in
        return view.accessibilityElementIsFocused()
    }

    /// The screens whose "Request accepted" a lock held back: each says it once the last lock goes, if it still shows.
    private static let waiting = NSHashTable<AirNewContactController>.weakObjects()

    private static let lockWatch: NSObjectProtocol = NotificationCenter.default.addObserver(
        forName: .khandaqLockCoverDidChange, object: nil, queue: nil) { _ in
        AirNewContactController.sayHeldAccepted()
    }

    weak var delegate: AirNewContactControllerDelegate?

    private weak var submanagerFriends: OCTSubmanagerFriends?
    private weak var submanagerObjects: OCTSubmanagerObjects?
    /// KHANDAQ (26.11.2026): to tell the key of a member of one of our groups (keyLine).
    private weak var submanagerGroups: OCTSubmanagerGroups?
    private let ownAddress: String
    private let prefilled: String?
    private let blocks: AirLocalStore

    private let idField = AirFramedTextView(role: .monoEntry, placeholder: String(localized: "air_nc_id_placeholder"), minHeight: KQSize.idField)
    private let fieldAction = AirQuietButton(title: String(localized: "air_nc_paste"))
    private let clearAction = AirQuietButton(title: String(localized: "air_nc_clear"))
    private let ruler = AirIdRulerView()
    private let verdictLabel = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
    /// KHANDAQ (redesign v2, C08): the glyph before the verdict (.id-note): a tick for an ID in order, a warning for a
    /// refusal; none while the ID is typed.
    private let verdictGlyph = UIImageView()
    private let verdictLink = AirQuietButton(title: String(localized: "air_nc_open_chat"), color: KQColor.ink)
    private let scanButton = AirButton(style: .normal, title: String(localized: "air_nc_scan"), icon: "scan")
    private let photoButton = AirButton(style: .normal, title: String(localized: "air_nc_scan_photo"), icon: "image")
    private let messageField = AirFramedTextView(role: .body, placeholder: "", minHeight: KQSize.field)
    private let messageError = AirKit.label(.caption, color: KQColor.danger, lines: 0)
    private let sendButton = AirButton(style: .ink, title: String(localized: "air_nc_send"), icon: "user-plus")
    private let whyLabel = AirKit.note("")
    private let sendError = AirKit.label(.caption, color: KQColor.danger, lines: 0)
    /// "Send request" stays above the keyboard (E11, phone): the form scrolls behind it.
    private let sendBar = UIView()
    private let sendBarBackground = UIView()

    private var verdict: AirIdVerdict = .empty
    /// What the field says of the 64 characters of a key (DESIGN-contact-ids.md §3): your own, a contact's, a member's of
    /// one of our groups, whom the screen offers to ask instead (DESIGN-group-contacts-private-mentions.md), or nobody's.
    private var keyLine: AirKeyLine?
    /// The ID the form last drew: the error over Send from the last Send is that ID's (sendError).
    private var drawnHex = ""
    private var formHeight: CGFloat = 0
    private var sentKey: String?
    /// The top of "Request on its way": the clock while it waits, their tile once they accept.
    private var sentTop: UIView?
    private var sentTitle: UILabel?
    private var sentText: UILabel?
    private let doneBar = UIView()
    /// Whether a lock held "Request accepted" back: said once the last lock goes, if the screen still shows it.
    private var acceptedHeld = false
    private var friendToken: RLMNotificationToken?
    private var friendResults: Results<OCTFriend>?

    /// `prefilled`: an ID from the command line or a link, checked as if pasted.
    init(submanagerFriends: OCTSubmanagerFriends,
         submanagerObjects: OCTSubmanagerObjects,
         submanagerGroups: OCTSubmanagerGroups? = nil,
         ownAddress: String,
         prefilled: String?,
         blocks: AirLocalStore = AirLocalStore.shared) {
        self.submanagerFriends = submanagerFriends
        self.submanagerObjects = submanagerObjects
        self.submanagerGroups = submanagerGroups
        self.ownAddress = ownAddress
        self.prefilled = prefilled
        self.blocks = blocks
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "air_new_contact")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        friendToken?.invalidate()
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.newContact.screen"
        // KHANDAQ (redesign v2, C08; main 17.12, DECISIONS-W1; Android d70cd6e33): your QR code at the end of the bar
        // opens your own QR page, as My profile shows it, once your ID is there. Your ID with Copy stays in the form.
        if AirYouId.parts(of: ownAddress) != nil {
            let ownQR = UIBarButtonItem(image: AirIcon.image("qr-code"), style: .plain, target: self, action: #selector(ownQRTapped))
            ownQR.accessibilityLabel = String(localized: "air_you_show_qr")
            ownQR.accessibilityIdentifier = "air.newContact.ownQr"
            navigationItem.rightBarButtonItem = ownQR
        }
        buildForm()
        if let prefilled = prefilled {
            setId(AirToxId.clean(prefilled), fromUser: true)
        }
        else {
            refresh(animated: false, fromUser: false)
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if sentKey == nil, prefilled == nil, idField.text.isEmpty {
            idField.textView.becomeFirstResponder()
        }
    }

    // MARK: Form

    private func buildForm() {
        let tv = idField.textView
        tv.autocapitalizationType = .allCharacters
        tv.autocorrectionType = .no
        tv.spellCheckingType = .no
        tv.keyboardType = .asciiCapable
        tv.returnKeyType = .done
        tv.accessibilityIdentifier = "air.newContact.id"
        tv.accessibilityLabel = String(localized: "air_nc_id_label")
        idField.onReturn = { [weak self] in
            self?.idField.textView.resignFirstResponder()
        }
        idField.shouldChange = { [weak self] range, text in
            self?.edit(range: range, replacement: text)
            return false
        }

        fieldAction.accessibilityIdentifier = "air.newContact.paste"
        fieldAction.addTarget(self, action: #selector(pasteTapped), for: .touchUpInside)
        clearAction.accessibilityIdentifier = "air.newContact.clear"
        clearAction.addTarget(self, action: #selector(clearTapped), for: .touchUpInside)
        idField.kitLook = true
        messageField.kitLook = true

        verdictLabel.accessibilityIdentifier = "air.newContact.verdict"
        verdictLink.accessibilityIdentifier = "air.newContact.verdictLink"
        verdictLink.addTarget(self, action: #selector(verdictLinkTapped), for: .touchUpInside)

        scanButton.accessibilityIdentifier = "air.newContact.scan"
        scanButton.addTarget(self, action: #selector(scanTapped), for: .touchUpInside)
        photoButton.accessibilityIdentifier = "air.newContact.photo"
        photoButton.addTarget(self, action: #selector(photoTapped), for: .touchUpInside)
        photoButton.isHidden = !UIImagePickerController.isSourceTypeAvailable(.photoLibrary)
        let scanRow = AirKit.buttonRow([scanButton, photoButton], traits: traitCollection)

        // KHANDAQ (redesign v2, C08): the heading with Paste or Clear at its end, the verdict after its glyph.
        let idLabel = AirKit.heading(String(localized: "air_nc_id_label"))
        idLabel.isAccessibilityElement = false
        let head = UIStackView(arrangedSubviews: [idLabel, fieldAction, clearAction])
        head.axis = .horizontal
        head.alignment = .center
        head.spacing = KQSpace.x12
        idLabel.setContentHuggingPriority(.defaultLow, for: .horizontal)
        for action in [fieldAction, clearAction] {
            action.setContentHuggingPriority(.required, for: .horizontal)
            action.setContentCompressionResistancePriority(.required, for: .horizontal)
        }
        verdictGlyph.contentMode = .scaleAspectFit
        verdictGlyph.isAccessibilityElement = false
        verdictGlyph.accessibilityIdentifier = "air.newContact.verdictGlyph"
        verdictGlyph.setContentHuggingPriority(.required, for: .horizontal)
        verdictGlyph.snp.makeConstraints {
            $0.size.equalTo(KQSize.iconSmall + KQSpace.x2)
        }
        let verdictRow = UIStackView(arrangedSubviews: [verdictGlyph, verdictLabel])
        verdictRow.axis = .horizontal
        verdictRow.alignment = .top
        verdictRow.spacing = KQSpace.x8
        let idSection = addSection(nil, views: [head, idField, ruler, verdictRow, AirKit.leading(verdictLink), scanRow])
        idSection.spacing = KQSpace.x12
        idSection.setCustomSpacing(KQSpace.x14, after: verdictRow)

        messageField.setPlaceholder(String(localized: "add_contact_default_message_text"))
        messageField.textView.accessibilityIdentifier = "air.newContact.message"
        messageField.textView.accessibilityLabel = String(localized: "air_nc_message_label")
        messageField.onChange = { [weak self] in
            self?.refresh(animated: true, fromUser: false)
            self?.revealFocused(animated: false)
        }
        for field in [idField, messageField] {
            field.onFocus = { [weak self] in
                DispatchQueue.main.async {
                    self?.revealFocused(animated: true)
                }
            }
        }
        messageError.text = String(localized: "air_nc_message_too_long")
        messageError.isHidden = true
        addSection(String(localized: "air_nc_message_label"), views: [messageField, messageError], note: String(localized: "air_nc_message_note"))

        sendButton.accessibilityIdentifier = "air.newContact.send"
        sendButton.addTarget(self, action: #selector(sendTapped), for: .touchUpInside)
        whyLabel.accessibilityIdentifier = "air.newContact.why"
        sendError.isHidden = true
        sendError.accessibilityIdentifier = "air.newContact.error"
        installSendBar()

        // KHANDAQ (redesign v2, C08): your ID in the kit's ID card, Copy as the link at the end of its heading; your QR
        // code is the glyph at the end of the bar (main 17.12, DECISIONS-W1).
        let ownCard = AirIdCard(title: String(localized: "air_nc_own_title"), key: AirToxId.clean(ownAddress))
        let own = ownCard.keyLabel
        own.accessibilityLabel = String(localized: "air_nc_own_title")
        own.accessibilityValue = AirKeyFormat.groups(AirToxId.clean(ownAddress)).joined(separator: " ")
        own.accessibilityIdentifier = "air.newContact.ownId"
        let copy = AirQuietButton(title: String(localized: "air_nc_copy"))
        copy.accessibilityIdentifier = "air.newContact.copyOwn"
        copy.addTarget(self, action: #selector(copyOwnTapped), for: .touchUpInside)
        copy.setContentHuggingPriority(.required, for: .horizontal)
        copy.setContentCompressionResistancePriority(.required, for: .horizontal)
        ownCard.setHeadAccessory(copy)
        addSection(nil, views: [ownCard], note: String(localized: "air_nc_own_note"))
    }

    private func installSendBar() {
        adjustsForKeyboard = false
        // KHANDAQ (redesign v2, C08): the kit's foot (.screen-foot): paper under the page, no rule.
        sendBarBackground.backgroundColor = KQColor.surface
        sendBar.backgroundColor = KQColor.surface
        view.addSubview(sendBarBackground)
        view.addSubview(sendBar)
        let stack = AirKit.column([sendError, sendButton, whyLabel], spacing: KQSpace.x6)
        sendBar.addSubview(stack)
        sendBar.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            sendBar.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            sendBar.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            sendBar.bottomAnchor.constraint(equalTo: view.keyboardLayoutGuide.topAnchor),
        ])
        sendBarBackground.snp.makeConstraints {
            $0.top.equalTo(sendBar)
            $0.leading.trailing.bottom.equalToSuperview()
        }
        stack.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x10)
            $0.bottom.equalToSuperview().offset(-KQSpace.x10)
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
        // The button has no height of its own above 44 points: without this the bar, not the form,
        // takes the free height.
        sendButton.snp.makeConstraints {
            $0.height.equalTo(AirButton.height).priority(.medium)
        }
        scroll.snp.remakeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(sendBar.snp.top)
        }
    }

    /// The field being typed in stays clear of the send bar: the form scrolls, the bar does not move.
    private func revealFocused(animated: Bool, layout: Bool = true) {
        let focused = [idField, messageField].first { $0.textView.isFirstResponder }
        guard let field = focused, sentKey == nil else {
            return
        }
        if layout {
            view.layoutIfNeeded()
        }
        // Worked out here, not left to scrollRectToVisible: a field taller than the room above the send
        // bar is not pulled to its top while the end of it is typed in.
        let rect = field.convert(field.bounds, to: scroll).insetBy(dx: 0, dy: -KQSpace.x12)
        let inset = scroll.adjustedContentInset
        let visible = scroll.bounds.height - inset.top - inset.bottom
        var offset = scroll.contentOffset.y
        if rect.maxY > offset + inset.top + visible {
            offset = rect.maxY - visible - inset.top
        }
        if rect.minY < offset + inset.top, rect.height <= visible {
            offset = rect.minY - inset.top
        }
        let lowest = max(-inset.top, scroll.contentSize.height + inset.bottom - scroll.bounds.height)
        offset = min(max(offset, -inset.top), lowest)
        guard abs(offset - scroll.contentOffset.y) > 0.5 else {
            return
        }
        scroll.setContentOffset(CGPoint(x: scroll.contentOffset.x, y: offset), animated: animated && !UIAccessibilityIsReduceMotionEnabled())
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        // The keyboard came up or grew (another layout, the suggestions bar): the form got shorter.
        let height = scroll.bounds.height
        if height < formHeight {
            revealFocused(animated: false, layout: false)
        }
        formHeight = height
    }

    /// The ID field takes only the hex of an ID and shows it in groups of four; the cursor stays after
    /// the same character it was after. Deleting the space between groups deletes the character before it.
    private func edit(range: NSRange, replacement: String) {
        let current = idField.text as NSString
        guard range.location != NSNotFound, NSMaxRange(range) <= current.length else {
            return
        }
        var range = range
        if replacement.isEmpty, range.length == 1, current.substring(with: range) == " ", range.location > 0 {
            range = NSRange(location: range.location - 1, length: 2)
        }
        let edited = current.replacingCharacters(in: range, with: replacement)
        let caret = range.location + (replacement as NSString).length
        let before = (edited as NSString).substring(to: min(caret, (edited as NSString).length))
        let hexBefore = min(AirToxId.clean(before).count, AirToxId.length)
        setId(AirToxId.clean(edited), fromUser: true, caretAfter: hexBefore)
    }

    private func setId(_ hex: String, fromUser: Bool, caretAfter: Int? = nil) {
        let grouped = AirToxId.grouped(hex)
        idField.text = grouped
        let hexCount = caretAfter.map { min($0, hex.count) } ?? hex.count
        let offset = hexCount + max(0, (hexCount - 1) / 4) + (hexCount > 0 && hexCount % 4 == 0 && hexCount < hex.count ? 1 : 0)
        if let position = idField.textView.position(from: idField.textView.beginningOfDocument, offset: min(offset, (grouped as NSString).length)) {
            idField.textView.selectedTextRange = idField.textView.textRange(from: position, to: position)
        }
        refresh(animated: true, fromUser: fromUser)
    }

    private var currentHex: String {
        return AirToxId.clean(idField.text)
    }

    /// The line for 64 characters: the first of the four cases of DESIGN-contact-ids.md §3 that holds.
    private func decideKey(_ hex: String) -> AirKeyLine? {
        let objects = submanagerObjects
        let groups = submanagerGroups
        let chats = groupChats()
        let ownKey = String(AirToxId.clean(ownAddress).prefix(AirToxId.keyLength))
        return AirKeyLine.of(key: hex, isOwn: { key in
            key == ownKey || chats.contains { chat in
                groups?.groupSelfPublicKey(for: chat)?.caseInsensitiveCompare(key) == .orderedSame
            }
        }, contact: { [weak self] key in
            guard let self = self else {
                return nil
            }
            let contactKey = objects.flatMap { objects -> String? in
                let friends = objects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", key))
                return friends.count > 0 ? friends.firstObject.publicKey : nil
            } ?? chats.lazy.compactMap { chat in groups?.contactPublicKey(forMemberPublicKeyHex: key, in: chat) }.first
            return contactKey.map { (publicKey: $0, name: self.contactName($0)) }
        }, member: { key in
            guard let objects = objects, let groups = groups else {
                return nil
            }
            return AirGroupMemberMatch.find(hex: key, submanagerObjects: objects, submanagerGroups: groups)
        }, isWaiting: { match in
            groups?.hasWaitingContactOfferToMember(withPublicKeyHex: match.memberKey, in: match.chat) ?? false
        })
    }

    /// The group chats of the profile.
    private func groupChats() -> [OCTChat] {
        guard let results = submanagerObjects?.objects(for: .chat, predicate: NSPredicate(format: "isGroup == YES")) else {
            return []
        }
        return (0..<results.count).compactMap { results.object(at: $0) as? OCTChat }.filter { !$0.isInvalidated }
    }

    private func decide(_ hex: String) -> AirIdVerdict {
        return AirIdVerdict.of(hex: hex, ownAddress: ownAddress, isContact: { [weak self] key in
            (self?.submanagerObjects?.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", key)).count ?? 0) > 0
        }, hasRequest: { [weak self] key in
            (self?.submanagerObjects?.friendRequests(predicate: NSPredicate(format: "publicKey ==[c] %@", key)).count ?? 0) > 0
        }, isBlocked: { [weak self] key in
            self?.blocks.isBlocked(publicKey: key) ?? false
        })
    }

    private var messageBytes: Int {
        return messageField.text.trimmingCharacters(in: .whitespacesAndNewlines).lengthOfBytes(using: .utf8)
    }

    private func refresh(animated: Bool, fromUser: Bool) {
        let hex = currentHex
        if hex != drawnHex {
            // KHANDAQ (CNT-13, as Android's refreshVerdict): an error from the last Send belongs to that ID, and goes
            // with it; a message typed keeps it.
            sendError.isHidden = true
            drawnHex = hex
        }
        let previous = verdict
        let previousLine = keyLine
        verdict = decide(hex)
        if case .partial = verdict {
            keyLine = decideKey(hex)
        }
        else {
            keyLine = nil
        }
        fieldAction.isHidden = !hex.isEmpty
        clearAction.isHidden = hex.isEmpty
        ruler.update(count: hex.count, check: verdict.checkState, animated: animated)
        if fromUser, verdict == .badCheck, previous != .badCheck {
            ruler.shakeCheck()
        }

        var link: String?
        switch verdict {
            case .empty:
                verdictLabel.text = String(localized: "air_nc_verdict_empty")
                verdictLabel.textColor = KQColor.ink3
            case .partial(let left):
                if let line = keyLine {
                    verdictLabel.text = line.text
                    verdictLabel.textColor = line == .own ? KQColor.danger : KQColor.ink2
                    link = line.link
                }
                else {
                    verdictLabel.text = String(localized: "air_nc_verdict_left", left)
                    verdictLabel.textColor = KQColor.ink2
                }
            case .badCheck:
                verdictLabel.text = String(localized: "air_nc_verdict_bad")
                verdictLabel.textColor = KQColor.danger
            case .badKey:
                verdictLabel.text = String(localized: "air_nc_id_not_valid")
                verdictLabel.textColor = KQColor.danger
            case .own:
                verdictLabel.text = String(localized: "air_nc_verdict_own")
                verdictLabel.textColor = KQColor.danger
            case .contact(let key):
                verdictLabel.text = String(localized: "air_nc_verdict_contact_format", NameDisplay.isolate(contactName(key)))
                verdictLabel.textColor = KQColor.ink2
                link = String(localized: "air_nc_open_chat")
            case .theyAsked:
                verdictLabel.text = String(localized: "air_nc_verdict_they_asked")
                verdictLabel.textColor = KQColor.ink2
                link = String(localized: "air_nc_open_requests")
            case .blocked:
                verdictLabel.text = String(localized: "air_nc_verdict_blocked")
                verdictLabel.textColor = KQColor.ink2
            case .ok:
                verdictLabel.text = String(localized: "air_nc_verdict_ok")
                verdictLabel.textColor = KQColor.accent
        }
        // The glyph follows the colour the words were given: a tick for an ID in order, a warning for a refusal.
        if verdictLabel.textColor == KQColor.accent {
            verdictGlyph.image = AirIcon.image("circle-check")
            verdictGlyph.tintColor = KQColor.accent
            verdictGlyph.isHidden = false
        }
        else if verdictLabel.textColor == KQColor.danger {
            verdictGlyph.image = AirIcon.image("circle-alert")
            verdictGlyph.tintColor = KQColor.danger
            verdictGlyph.isHidden = false
        }
        else {
            verdictGlyph.isHidden = true
        }
        // KHANDAQ (APP-13 i19, docs/SPOKEN.md section 5): the link goes, its offer now waiting: VoiceOver's focus on it
        // goes to the line of the verdict above it, which says what became of the offer, as Android's does (APP-13
        // a7); it went with the link.
        let focusFromLink = link == nil && !verdictLink.isHidden && AirNewContactController.isFocused(verdictLink)
        verdictLink.isHidden = link == nil
        if let link = link {
            verdictLink.setTitle(link)
        }
        if focusFromLink {
            AirNewContactController.post(UIAccessibilityLayoutChangedNotification, verdictLabel)
        }

        let tooLong = messageBytes > Int(kOCTToxMaxFriendRequestLength)
        messageError.isHidden = !tooLong
        sendButton.isEnabled = verdict.address != nil && !tooLong
        switch verdict {
            case .own:
                whyLabel.text = String(localized: "air_nc_why_own")
            case .badCheck, .badKey:
                whyLabel.text = String(localized: "air_nc_why_fix")
            case .contact:
                whyLabel.text = String(localized: "air_nc_why_contact")
            case .theyAsked:
                whyLabel.text = String(localized: "air_nc_why_they_asked")
            case .ok, .blocked:
                whyLabel.text = tooLong ? String(localized: "air_nc_message_too_long") : nil
            case .empty, .partial:
                // KHANDAQ (CNT-13, as Android's refreshVerdict): a key of 64 characters has its own line, which says
                // what it is and what to do instead: nothing under Send then.
                whyLabel.text = keyLine == nil ? String(localized: "air_nc_why_whole") : nil
        }
        whyLabel.isHidden = sendButton.isEnabled || whyLabel.text == nil
        sendButton.accessibilityHint = sendButton.isEnabled ? nil : whyLabel.text

        // KHANDAQ (APP-13 i12, docs/SPOKEN.md section 5): the verdict that turns into another kind is said after what
        // VoiceOver says, the key it echoes first; it was said at once, over that echo.
        if fromUser, kind(previous) != kind(verdict), let text = verdictLabel.text, kind(verdict) != 0 {
            AirNewContactController.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(text))
        }
        else if fromUser, keyLine != nil, keyLine != previousLine, let text = verdictLabel.text {
            AirNewContactController.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(text))
        }
    }

    /// The verdicts VoiceOver announces when one turns into another: not every character typed.
    private func kind(_ verdict: AirIdVerdict) -> Int {
        switch verdict {
            case .empty, .partial:
                return 0
            case .badCheck, .badKey:
                return 1
            case .own:
                return 2
            case .contact, .theyAsked:
                return 3
            case .blocked, .ok:
                return 4
        }
    }

    private func contactName(_ key: String) -> String {
        guard let friends = submanagerObjects?.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", key)), friends.count > 0 else {
            return String(localized: "air_nc_them")
        }
        let nick = friends.firstObject.cleanName
        return nick.isEmpty ? String(localized: "air_nc_them") : nick
    }

    // MARK: Actions

    @objc private func pasteTapped() {
        guard let raw = AppPasteboard.current.string, !raw.isEmpty else {
            return
        }
        setId(AirToxId.clean(raw), fromUser: true)
    }

    @objc private func clearTapped() {
        setId("", fromUser: false)
        idField.textView.becomeFirstResponder()
    }

    @objc private func verdictLinkTapped() {
        switch verdict {
            case .contact(let key):
                delegate?.newContactOpenChat(self, publicKey: key)
            case .theyAsked:
                delegate?.newContactOpenRequests(self)
            case .partial:
                switch keyLine {
                    case .contact(let key, _)?:
                        delegate?.newContactOpenChat(self, publicKey: key)
                    case .member(let member, false)?:
                        guard let groups = submanagerGroups else {
                            break
                        }
                        view.endEditing(true)
                        offer(to: member, submanagerGroups: groups)
                    default:
                        break
                }
            default:
                break
        }
    }

    /// KHANDAQ (CNT-13, Android's AirNewContactActivity.followVerdict): the offer to the member the line of a key
    /// names, and what became of it. One that went: its toast stands on the stack New contact goes from, and the screen
    /// is done. One that did not go: its words stand under Send and are the hint of Send, said once after what
    /// VoiceOver says of the tap (design/DESIGN.md, Errors and questions on the phone: errors never come as toasts);
    /// the link stays to ask again, and the next change of the form draws the line anew. One that waits for the member,
    /// or a member who is a contact already: the toast says so, and the line changes to say it.
    private func offer(to member: AirGroupMemberMatch, submanagerGroups groups: OCTSubmanagerGroups) {
        var said: String?
        let result = AirGroupContactOffer.send(toMemberKey: member.memberKey, name: member.name, in: member.chat,
                                               submanagerGroups: groups) { text in
            said = text
        }
        guard let outcome = result, let text = said else {
            return
        }
        switch outcome {
            case .sent:
                let stack: UIView = navigationController?.view ?? view
                delegate?.newContactDidFinish(self)
                AirToast.show(text, in: stack)
            case .failed:
                whyLabel.text = text
                whyLabel.isHidden = false
                sendButton.accessibilityHint = text
                AirNewContactController.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(text))
            default:
                AirToast.show(text, in: view)
                refresh(animated: true, fromUser: false)
        }
    }

    @objc private func scanTapped() {
        view.endEditing(true)
        delegate?.newContactScanQR(self) { [weak self] codes in
            return self?.takeCodes(codes) ?? false
        }
    }

    @objc private func photoTapped() {
        view.endEditing(true)
        let picker = UIImagePickerController()
        picker.sourceType = .photoLibrary
        picker.delegate = self
        present(picker, animated: true, completion: nil)
    }

    /// KHANDAQ (parity CNT-03): the codes of one picture, by the camera or from a photo, read as docs/LINKS.md
    /// section 7 says (AirQrCodes): a person's link gives its ID, and a bare ID or key goes in as if pasted; a link of
    /// ours that does not open says why (section 4.1). True when the codes said one of these, and the camera closes
    /// then; anything else, a group's link too, holds no ID, and the camera reads on. An ID in other words is not taken
    /// out.
    @discardableResult
    func takeCodes(_ codes: [String]) -> Bool {
        let outcome = AirQrCodes.read(codes)
        if outcome.target?.kind != "g", let hex = outcome.hex {
            setId(hex, fromUser: true)
            return true
        }
        if let message = outcome.message {
            AirToast.show(message.text, in: view)
            return true
        }
        return false
    }

    /// A photo picked: its codes, read from its file when the picker gives one (AirQrCodes.photoCodes); a photo of
    /// nothing New contact takes says there is no ID in it.
    func takeQrPhoto(_ decoded: UIImage?, file: URL? = nil) {
        if !takeCodes(AirQrCodes.photoCodes(file: file, decoded: decoded)) {
            AirToast.show(String(localized: "air_nc_wrong_qr"), in: view)
        }
    }

    @objc private func copyOwnTapped() {
        AppPasteboard.current.string = AirToxId.clean(ownAddress)
        AirToast.show(String(localized: "air_nc_copied"), in: view)
    }

    @objc private func ownQRTapped() {
        view.endEditing(true)
        delegate?.newContactShowOwnQR(self)
    }

    @objc private func sendTapped() {
        view.endEditing(true)
        refresh(animated: false, fromUser: false)
        guard let address = verdict.address, let submanagerFriends = submanagerFriends else {
            return
        }
        // KHANDAQ (links, task 11): the same request the card of a link sends (AirContactRequest).
        if let text = AirContactRequest.send(toAddress: address, message: AirContactRequest.message(typed: messageField.text),
                                             friends: submanagerFriends) {
            // Said where the action is, not in an alert (E21); after what VoiceOver says of the tap and of the
            // keyboard that goes (APP-13 i12, docs/SPOKEN.md section 5).
            sendError.text = text
            sendError.isHidden = false
            AirNewContactController.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(text))
            return
        }
        let key = String(address.prefix(AirToxId.keyLength))
        if case .blocked = verdict {
            blocks.unblock(publicKey: key)
        }
        showSent(key: key, address: address)
    }

    // MARK: Request on its way

    private func showSent(key: String, address: String) {
        sentKey = key
        // The bar of a request sent is the way back and the title only (the kit's requestSent), as on Android.
        navigationItem.rightBarButtonItem = nil
        sendBar.removeFromSuperview()
        sendBarBackground.removeFromSuperview()
        column.arrangedSubviews.forEach { $0.removeFromSuperview() }

        // The amber clock in the transit pair: the request waits, nothing more is claimed about it.
        let top = UIView()
        let clock = AirHeroTile(icon: "clock-3", tint: KQColor.transit)
        clock.backgroundColor = KQColor.transitSoft
        clock.accessibilityIdentifier = "air.newContact.clock"
        top.addSubview(clock)
        clock.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        top.accessibilityIdentifier = "air.newContact.path"
        top.isAccessibilityElement = true
        top.accessibilityLabel = String(localized: "air_nc_path_label_format", String(localized: "air_nc_them"))
        sentTop = top
        let hero = AirHeroView(top: top, title: String(localized: "air_nc_sent_title"),
                               message: String(localized: "air_nc_sent_text"))
        hero.titleLabel.accessibilityIdentifier = "air.newContact.sentTitle"
        sentTitle = hero.titleLabel
        sentText = hero.messageLabel
        // The whole ID the request went to.
        let card = AirIdCard(title: String(localized: "air_nc_id_label"), key: address)
        card.accessibilityIdentifier = "air.newContact.sentId"
        let section = addSection(nil, views: [hero, card])
        section.setCustomSpacing(KQSpace.x14, after: hero)

        // Done, filled, at the foot of the screen (.screen-foot).
        let done = AirButton(style: .ink, title: String(localized: "air_nc_done"))
        done.accessibilityIdentifier = "air.newContact.done"
        done.addTarget(self, action: #selector(doneTapped), for: .touchUpInside)
        doneBar.backgroundColor = KQColor.surface
        doneBar.addSubview(done)
        view.addSubview(doneBar)
        done.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x10)
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
            $0.bottom.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x10)
            $0.height.equalTo(AirButton.height).priority(UILayoutPriority(749))
            $0.height.greaterThanOrEqualTo(AirButton.height)
        }
        doneBar.snp.makeConstraints {
            $0.leading.trailing.bottom.equalToSuperview()
        }
        scroll.snp.remakeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(doneBar.snp.top)
        }

        column.alpha = 0
        UIView.animate(withDuration: KQMotion.duration(KQMotion.reveal)) {
            self.column.alpha = 1
        }
        // KHANDAQ (APP-13 i19): through the screen's own post, which the tests hear.
        AirNewContactController.post(UIAccessibilityScreenChangedNotification, hero.titleLabel)
        watchFriend(key: key)
    }

    /// While the screen is open, the dashed line turns solid when the person accepts and comes online.
    private func watchFriend(key: String) {
        guard let objects = submanagerObjects else {
            return
        }
        let results = objects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", key))
        friendResults = results
        friendToken = results.addNotificationBlock { [weak self] _ in
            self?.friendChanged()
        }
    }

    private func friendChanged() {
        // KHANDAQ (APP-13 i2): Results hands each answer of Realm to the main queue later, so its first answer and a
        // change queued with it both come here; the first that finds them online ends the watch, and an answer queued
        // before that finds no watch and says nothing ("Request accepted" was said twice).
        guard friendToken != nil, let results = friendResults, results.count > 0, !results.firstObject.isInvalidated,
              results.firstObject.isConnected else {
            return
        }
        let friend = results.firstObject
        friendToken?.invalidate()
        friendToken = nil
        let name = friend.cleanName.isEmpty ? String(localized: "air_nc_them") : friend.cleanName
        // Their tile with the dot of someone online in place of the clock. How the link goes (direct or through a
        // relay) is said in their profile, as the chat's header has it, not here.
        if let top = sentTop {
            top.subviews.forEach { $0.removeFromSuperview() }
            let tile = AirNewContactController.acceptedTile(initials: AirInitials.from(name), toneKey: friend.publicKey)
            top.addSubview(tile)
            tile.snp.makeConstraints {
                $0.edges.equalToSuperview()
            }
            top.accessibilityLabel = String(localized: "air_nc_path_live_format", NameDisplay.isolate(name))
        }
        sentTitle?.text = String(localized: "air_nc_accepted_title")
        sentText?.text = String(localized: "air_nc_accepted_text_format", NameDisplay.isolate(name))
        sayAccepted()
    }

    /// KHANDAQ (APP-13 i2, docs/SPOKEN.md sections 4 and 5; Android AirNewContactActivity.watchFriend, the title of its
    /// pane): the other side accepted, so VoiceOver's focus stays where the person left it (rule 3: nothing the other
    /// side does moves it), and the new title is said after what VoiceOver is saying. Under a lock it waits for the
    /// last lock to go (DESIGN-spaces.md 7.1), and is said then if the screen still shows it.
    private func sayAccepted() {
        guard let words = sentTitle?.text, !words.isEmpty, view.window != nil else {
            return
        }
        if PinAuthorizationCoordinator.isUnderLock(view) {
            _ = AirNewContactController.lockWatch
            acceptedHeld = true
            AirNewContactController.waiting.add(self)
            return
        }
        AirNewContactController.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(words))
    }

    /// "Request accepted" held under a lock, said once when no lock is up any more by a screen still on the screen.
    private static func sayHeldAccepted() {
        guard !PinAuthorizationCoordinator.isLockScreenShown else {
            return
        }
        let screens = waiting.allObjects
        waiting.removeAllObjects()
        for screen in screens where screen.acceptedHeld {
            screen.acceptedHeld = false
            if screen.viewIfLoaded?.window != nil, let words = screen.sentTitle?.text, !words.isEmpty {
                post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(words))
            }
        }
    }

    @objc private func doneTapped() {
        delegate?.newContactDidFinish(self)
    }

    /// The person's tile once they accept: their initials in their tone, the size of the hero's disc, the dot of
    /// someone online on its corner.
    static func acceptedTile(initials: String, toneKey: String) -> UIView {
        let holder = UIView()
        let tile = AirTileView(side: KQSize.heroDisc, initialsFont: KQFont.font(.display), cornerRadius: KQRadius.heroDisc)
        tile.configure(style: .person(initials: initials, tone: AirTone.index(for: toneKey)), photo: nil)
        tile.accessibilityIdentifier = "air.newContact.tile"
        let ring = AirOnlineDot.side
        let dot = AirOnlineDot()
        dot.accessibilityIdentifier = "air.newContact.online"
        holder.addSubview(tile)
        holder.addSubview(dot)
        tile.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        dot.snp.makeConstraints {
            $0.size.equalTo(ring)
            $0.trailing.bottom.equalTo(tile).offset(KQStroke.focus)
        }
        return holder
    }
}

extension AirNewContactController: UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [String: Any]) {
        picker.dismiss(animated: true) { [weak self] in
            guard let self = self else {
                return
            }
            self.takeQrPhoto(info[UIImagePickerControllerOriginalImage] as? UIImage,
                             file: info[UIImagePickerControllerImageURL] as? URL)
        }
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        picker.dismiss(animated: true, completion: nil)
    }
}

// MARK: - Command line row

/// Over the Air list while the command line holds the start of an ID: "New contact with this ID" and
/// what is wrong with it so far, as a row of the list (the dashed tile of a pending contact).
final class AirCommandIdRow: UIControl {
    /// A person's ID, or a group's key (64 characters are both a whole key and the start of an ID), or a member of
    /// one of our groups whose key there the line holds (DESIGN-group-contacts-private-mentions.md).
    enum Kind {
        case contact
        case group
        case member
    }

    private let kind: Kind
    private let tile = AirTileView(side: KQSize.tilePhone)
    private let titleLabel = AirKit.label(.body, weight: 500, color: KQColor.ink, lines: 0)
    // As many lines as the words take: at the largest text sizes two lines cut the note mid-word.
    private let noteLabel = AirKit.label(.caption, color: KQColor.ink3, lines: 0)

    init(kind: Kind = .contact) {
        self.kind = kind
        super.init(frame: .zero)
        backgroundColor = KQColor.surface
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        switch kind {
            case .contact:
                accessibilityIdentifier = "air.command.newContact"
                tile.configure(style: .pending, photo: nil)
            case .group:
                accessibilityIdentifier = "air.command.joinGroup"
                tile.configure(style: .pendingGroup, photo: nil)
            case .member:
                accessibilityIdentifier = "air.command.memberContact"
                tile.configure(style: .pending, photo: nil)
        }
        titleLabel.text = title
        let texts = AirKit.column([titleLabel, noteLabel], spacing: KQSpace.x2)
        texts.isUserInteractionEnabled = false
        addSubview(tile)
        addSubview(texts)
        tile.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x16)
            $0.centerY.equalToSuperview()
            $0.size.equalTo(KQSize.tilePhone)
        }
        texts.snp.makeConstraints {
            $0.leading.equalTo(tile.snp.trailing).offset(KQSpace.x12)
            $0.trailing.equalToSuperview().offset(-KQSpace.x16)
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x8)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x8)
            $0.centerY.equalToSuperview()
        }
        // The table header keeps the frame it is given (ChatListController.setCommandIdRow): a
        // constraint on the row itself would let its words widen it past the screen.
    }

    private var title: String {
        switch kind {
            case .contact:
                return String(localized: "air_cmd_new_contact")
            case .group:
                return String(localized: "air_cmd_join_group")
            case .member:
                return titleLabel.text ?? ""
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func configure(note: String) {
        noteLabel.text = note
        accessibilityLabel = title
        accessibilityValue = note
    }

    /// The member the line holds the key of: "«B» in the group «G»", and "Send a contact request".
    func configure(member: AirGroupMemberMatch) {
        tile.configure(style: .person(initials: AirInitials.from(member.name), tone: AirTone.index(for: member.memberKey)), photo: nil)
        titleLabel.text = member.title
        configure(note: String(localized: "air_cmd_member_note"))
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : KQColor.surface
        }
    }

    /// The note for what the command line holds so far, in the words of the new contact screen.
    static func note(hex: String, ownAddress: String, isContact: (String) -> Bool) -> String {
        switch AirIdVerdict.of(hex: hex, ownAddress: ownAddress, isContact: isContact, hasRequest: { _ in false }, isBlocked: { _ in false }) {
            case .empty, .partial:
                return String(localized: "air_cmd_id_left", max(0, AirToxId.length - hex.count))
            case .badCheck:
                return String(localized: "air_cmd_id_bad")
            // The check holds: it is the key toxcore refuses (CNT-13), so the note says the ID is not valid, not that
            // the check fails.
            case .badKey:
                return String(localized: "air_cmd_id_not_valid")
            case .own:
                return String(localized: "air_cmd_id_own")
            case .contact:
                return String(localized: "air_cmd_id_contact")
            case .theyAsked, .blocked, .ok:
                return String(localized: "air_cmd_id_ok")
        }
    }
}

/// KHANDAQ (redesign v2, C08 requestSent): the dot of someone online on the corner of a tile, ringed in the ground so it
/// stands off the tile in both themes. `ring` is the ground the tile stands on: the page's by default, the surface of a
/// row of the chat list and of its top bar (C02). `dot` is the dot's own side: the presence dot of a row by default, a
/// smaller one on a smaller photo. KHANDAQ (task 56, APP-15 level 2b): `fill` is the colour of the dot, its own by
/// default, the bar's live colour where the dot stands on a person's bars.
final class AirOnlineDot: UIView {
    static let side: CGFloat = KQSize.presenceDot + 2 * KQStroke.focus

    /// KHANDAQ (PRS-01, design/DESIGN.md, "The online dot where people are listed or chosen"): the side of the dot on a
    /// tile `side` wide: the presence dot, and a quarter of the side where the tile is smaller (11 on 44, 10 on 40).
    static func side(onTile side: CGFloat) -> CGFloat {
        return min(KQSize.presenceDot, side / 4)
    }

    /// The side of the dot with its ring.
    let outerSide: CGFloat
    private let ring: UIColor
    /// Counts the calls of show(_:animated:): a fade that another one overtook ends nothing.
    private var fades = 0
    private var isLeaving = false

    init(ring: UIColor = KQColor.bg, dot: CGFloat = KQSize.presenceDot, fill: UIColor = KQColor.liveDot) {
        self.ring = ring
        self.outerSide = dot + 2 * KQStroke.focus
        super.init(frame: .zero)
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        backgroundColor = fill
        layer.cornerRadius = outerSide / 2
        // Circular, not the continuous corners a view's layer has: layer.render(in:), which draws the snapshots,
        // draws a border on continuous corners of half the side with straight ends past its circle.
        layer.cornerCurve = .circular
        layer.borderWidth = KQStroke.focus
        layer.borderColor = airCGColor(ring)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        layer.borderColor = airCGColor(ring)
    }

    /// Whether the dot shows: one that comes in does, one that fades away does not.
    var isShown: Bool {
        return !isHidden && !isLeaving
    }

    /// KHANDAQ (PRS-01, docs/DESIGN-online-badge.md section 3): the dot comes or goes: with a fade of the `tap` time
    /// where the row or the bar showed the person already (`animated`), at once elsewhere, with reduced motion and out
    /// of a window. The last call holds, whatever fades still.
    func show(_ shown: Bool, animated: Bool) {
        guard shown != isShown || !animated else {
            return
        }
        fades += 1
        guard animated, window != nil, !UIAccessibilityIsReduceMotionEnabled() else {
            layer.removeAllAnimations()
            isLeaving = false
            alpha = 1
            isHidden = !shown
            return
        }
        if isHidden {
            alpha = 0
            isHidden = false
        }
        isLeaving = !shown
        let fade = fades
        UIView.animate(withDuration: KQMotion.tap, delay: 0, options: [.beginFromCurrentState, .allowUserInteraction],
                       animations: {
                           self.alpha = shown ? 1 : 0
                       },
                       completion: { _ in
                           guard fade == self.fades, self.isLeaving else {
                               return
                           }
                           self.isLeaving = false
                           self.isHidden = true
                           self.alpha = 1
                       })
    }
}

// MARK: - Contacts, the page of its tab

/// KHANDAQ (redesign v2, C08 `contacts`, COORDINATION 13a; on Android AirContactsPage): a person on the Contacts page,
/// as the Air list knows them: the name it shows, the reach in its words, the photo or the initials in their tone.
struct AirContactPerson: Equatable {
    let publicKey: String
    let name: String
    let reach: AirReach
    let avatarData: Data?
    let tone: Int

    /// The people by their names in the order of the app's language; with `query`, those whose name holds it, matched
    /// as the Air list's search matches a title.
    static func listed(_ people: [AirContactPerson], query: String, language: String = AppLanguage.current) -> [AirContactPerson] {
        let needle = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let kept = needle.isEmpty ? people : people.filter {
            $0.name.range(of: needle, options: [.caseInsensitive, .diacriticInsensitive]) != nil
        }
        let locale = Locale(identifier: language)
        return kept.sorted { precedes($0, $1, locale: locale) }
    }

    /// The order of two people by their names in the language of `locale`; of one name, by their keys.
    static func precedes(_ first: AirContactPerson, _ second: AirContactPerson, locale: Locale) -> Bool {
        let order = first.name.compare(second.name, options: [.caseInsensitive], range: nil, locale: locale)
        return order == .orderedSame ? first.publicKey < second.publicKey : order == .orderedAscending
    }

    /// The people of the profile, from its contacts: with a conversation or without one, never a group or Saved
    /// messages. `ownNode`: while our node is not online nothing of presence is known (NET-01), as in the Air list.
    static func people(friends: Results<OCTFriend>, ownNode: AirNetworkState, now: TimeInterval) -> [AirContactPerson] {
        let linkSettling = SelfConnectionTracker.friendLinksMayStillBeConnecting
        var names: [String: String] = [:]
        for index in 0..<friends.count {
            let friend = friends[index]
            let name = friend.cleanName
            if !name.isEmpty {
                names[friend.publicKey] = name
            }
        }
        let shown = NameDisplay.disambiguated(names)
        var people: [AirContactPerson] = []
        for index in 0..<friends.count {
            let friend = friends[index]
            // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): approximate when they or we ask.
            let reach = AirReach.friend(connection: friend.connectionStatus,
                                        lastSeenOnlineInterval: friend.lastSeenOnlineInterval,
                                        now: now,
                                        selfLinkSettling: linkSettling,
                                        askedAt: AirLocalStore.shared.askedAt(publicKey: friend.publicKey),
                                        approximate: OnlineSeenNow.contact(friend),
                                        checkingAfterReturn: ReturnCheck.shared.friendChecking(friend.friendNumber))
                .known(ownNode: ownNode)
            people.append(AirContactPerson(publicKey: friend.publicKey,
                                           name: shown[friend.publicKey] ?? friend.displayName,
                                           reach: reach,
                                           avatarData: friend.avatarData,
                                           tone: AirTone.index(for: friend.publicKey)))
        }
        return people
    }
}

/// KHANDAQ (redesign v2, C08 `contacts`): a person's row of the Contacts page (.km-row): the tile of a row with the dot of
/// someone online, the name, the reach in the Air list's words (online in the live colour). One button for VoiceOver:
/// the name, then the words.
final class AirContactRow: UIControl {
    let person: AirContactPerson
    private let tile = AirTileView(side: KQSize.tileRow, initialsFont: KQFont.font(.label, weight: 600),
                                   cornerRadius: KQSize.tileRow * KQRatio.avatarCorner)
    private let dot = AirOnlineDot(ring: KQColor.surface, dot: AirOnlineDot.side(onTile: KQSize.tileRow))
    private let nameLabel = AirKit.label(.body, weight: 600, color: KQColor.ink, lines: 0)
    private let reachView = AirReachView()

    init(person: AirContactPerson, photo: UIImage?) {
        self.person = person
        super.init(frame: .zero)
        let style: AirTileView.Style = person.reach == .pending ? .pending
            : .person(initials: AirInitials.from(person.name), tone: person.tone)
        tile.configure(style: style, photo: photo)
        nameLabel.text = person.name
        let words = AirContactRow.words(for: person.reach)
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): somebody whose presence shows approximately has no dot and
        // the approximate words in the second ink.
        reachView.configure(text: words, isLive: person.reach.showsOnline)
        reachView.wraps = true
        dot.isHidden = !person.reach.showsOnline
        let texts = AirKit.column([nameLabel, reachView], spacing: KQSpace.x2)
        texts.alignment = .leading
        texts.isUserInteractionEnabled = false
        let row = UIStackView(arrangedSubviews: [tile, texts])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpace.x12
        row.isUserInteractionEnabled = false
        addSubview(row)
        addSubview(dot)
        tile.setContentHuggingPriority(.required, for: .horizontal)
        tile.setContentCompressionResistancePriority(.required, for: .horizontal)
        row.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpacing.rowBlock)
            $0.leading.trailing.equalToSuperview().inset(KQSpacing.rowInline)
        }
        dot.snp.makeConstraints {
            $0.size.equalTo(dot.outerSide)
            $0.trailing.bottom.equalTo(tile).offset(KQStroke.focus)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(AirSettingRow.minHeight)
        }
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = words.isEmpty ? NameDisplay.isolate(person.name)
            : NameDisplay.isolate(person.name) + SpokenJoin.current.parts + words
        accessibilityIdentifier = "air.contacts.person"
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    /// The words under the name: Online, after the live dot, for a person online by either link, as the kit's
    /// contacts and Android's page (AirContactsPage.reachWords) say it; else the reach as the chat list says it.
    static func words(for reach: AirReach) -> String {
        return reach.showsOnline ? String(localized: "air_you_presence_online") : AirRowCell.reachText(reach)
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : UIColor.clear
        }
    }
}

/// KHANDAQ (redesign v2, C08 `contacts`, COORDINATION 13a; on Android AirContactsPage): the root of the Contacts tab.
/// The bar has the title at its leading side and New contact. Under it: the search of the names on this device,
/// Requests with their count and New contact on a card, then the people by name on their own card, a hairline between
/// two rows. A tap on a person opens their conversation. Nothing is stored for the page: it reads the profile's
/// contacts and requests as the Air list does and follows them; the words of the reach are brought up to date every
/// half minute while the page is shown. The tab shell (dsg-ios-base) gives the page its stack.
/// KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): a long press on a person opens the menu of their row in the chat list
/// (ChatRowMenu), its items, questions and doings the chat list's, without Select: this page chooses no chats. Info and
/// To new group go on Chats, as Requests does. While the menu is open the people are not drawn again under it.
final class AirContactsPage: AirScrollController {
    var onNewContact: (() -> Void)?
    var onRequests: (() -> Void)?
    var onOpenPerson: ((String) -> Void)?
    /// Info of a person's menu: their conversation, its dossier open.
    var onPersonInfo: ((OCTChat) -> Void)?
    /// To new group of a person's menu: New group with them chosen on it.
    var onNewGroup: ((OCTFriend) -> Void)?

    private weak var objects: OCTSubmanagerObjects?
    /// What the menu of a person removes and changes with: without them a long press opens no menu.
    private weak var submanagerChats: OCTSubmanagerChats?
    private weak var submanagerFriends: OCTSubmanagerFriends?
    private weak var submanagerGroups: OCTSubmanagerGroups?
    private let theme: Theme?
    private var friends: Results<OCTFriend>?
    private var requests: Results<OCTFriendRequest>?
    private var tokens: [RLMNotificationToken] = []
    private var networkObserver: NSObjectProtocol?
    private var refreshTimer: Timer?
    private var query = ""
    /// The menus of people open now; the people changed meanwhile are drawn once they went.
    private var openMenus = 0
    private var pendingPeople = false

    let search = AirSearchField(placeholder: String(localized: "air_contacts_search"))
    let requestsRow = AirSettingRow(title: String(localized: "air_filter_requests"), icon: "user-plus")
    let newContactRow = AirSettingRow(title: String(localized: "air_new_contact"), icon: "scan")
    private var actionsSection: UIStackView?
    private let peopleCard = AirKit.card()
    private let peopleList = AirKit.column([], spacing: 0)
    private let nothingFound = AirKit.note(String(localized: "global_search_no_results"))
    /// The people on the page now, in their order.
    private(set) var shown: [AirContactPerson] = []

    init(objects: OCTSubmanagerObjects?, chats: OCTSubmanagerChats? = nil, friends: OCTSubmanagerFriends? = nil,
         groups: OCTSubmanagerGroups? = nil, theme: Theme? = nil) {
        self.objects = objects
        submanagerChats = chats
        submanagerFriends = friends
        submanagerGroups = groups
        self.theme = theme
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "contacts_title")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        tokens.forEach { $0.invalidate() }
        refreshTimer?.invalidate()
        if let observer = networkObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.contacts.screen"
        let add = UIBarButtonItem(image: AirIcon.image("user-plus"), style: .plain, target: self, action: #selector(newContactTapped))
        add.accessibilityLabel = String(localized: "air_new_contact")
        add.accessibilityIdentifier = "air.contacts.new"
        navigationItem.rightBarButtonItem = add

        search.accessibilityIdentifier = "air.contacts.search"
        search.onChange = { [weak self] words in
            self?.query = words
            self?.showPeople()
        }
        addSection(nil, views: [search])
        requestsRow.accessibilityIdentifier = "air.contacts.requests"
        requestsRow.addTarget(self, action: #selector(requestsTapped), for: .touchUpInside)
        newContactRow.accessibilityIdentifier = "air.contacts.newContact"
        newContactRow.addTarget(self, action: #selector(newContactTapped), for: .touchUpInside)
        actionsSection = addSection(nil, rows: [requestsRow, newContactRow])

        peopleCard.addSubview(peopleList)
        peopleList.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        peopleCard.accessibilityIdentifier = "air.contacts.people"
        nothingFound.isHidden = true
        nothingFound.accessibilityIdentifier = "air.contacts.nothing"
        addSection(nil, views: [peopleCard, nothingFound])

        if let objects = objects {
            let friends = objects.friends()
            let requests = objects.friendRequests()
            self.friends = friends
            self.requests = requests
            tokens.append(friends.addNotificationBlock { [weak self] _ in
                self?.showPeople()
            })
            tokens.append(requests.addNotificationBlock { [weak self] _ in
                self?.showRequests()
            })
        }
        networkObserver = NotificationCenter.default.addObserver(forName: AirSelfNetwork.didChange, object: nil,
                                                                 queue: .main) { [weak self] _ in
            self?.showPeople()
        }
        showRequests()
        showPeople()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        showPeople()
        refreshTimer?.invalidate()
        // "Seen 5 minutes ago" grows older while the page is shown; nothing runs while it is hidden.
        refreshTimer = Timer.scheduledTimer(withTimeInterval: AirContactsPage.refreshInterval, repeats: true) { [weak self] _ in
            self?.showPeople()
        }
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        refreshTimer?.invalidate()
        refreshTimer = nil
    }

    static let refreshInterval: TimeInterval = 30

    /// Requests with their count, hidden at zero; a blocked key is not counted, as the Air list never shows it.
    func showRequests() {
        var count = 0
        if let requests = requests {
            for index in 0..<requests.count where !AirLocalStore.shared.isBlocked(publicKey: requests[index].publicKey) {
                count += 1
            }
        }
        // The kit's counter on the accent, as Android's (contacts.png: Requests "2").
        requestsRow.setCount(count)
    }

    /// The people, by name, as the search keeps them.
    func showPeople() {
        guard isViewLoaded else {
            return
        }
        // A person's menu stands on their row: the people are drawn once it went.
        guard openMenus == 0 else {
            pendingPeople = true
            return
        }
        pendingPeople = false
        let everyone = friends.map {
            AirContactPerson.people(friends: $0, ownNode: AirSelfNetwork.state, now: Date().timeIntervalSince1970)
        } ?? []
        let next = AirContactPerson.listed(everyone, query: query)
        let searching = !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        // While the words are typed the actions give way to what they find.
        actionsSection?.isHidden = searching
        nothingFound.isHidden = !(searching && next.isEmpty)
        peopleCard.isHidden = next.isEmpty
        guard next != shown || peopleList.arrangedSubviews.count != next.count else {
            return
        }
        shown = next
        peopleList.arrangedSubviews.forEach { $0.removeFromSuperview() }
        let menus = objects != nil && submanagerChats != nil && submanagerFriends != nil
        let rows = next.map { person -> AirContactRow in
            let photo = person.avatarData.flatMap { UIImage(data: $0) }
            let row = AirContactRow(person: person, photo: photo)
            row.addTarget(self, action: #selector(personTapped(_:)), for: .touchUpInside)
            if menus {
                row.addInteraction(UIContextMenuInteraction(delegate: self))
            }
            return row
        }
        rows.forEach { peopleList.addArrangedSubview($0) }
        AirKit.addRowHairlines(rows)
    }

    @objc private func newContactTapped() {
        onNewContact?()
    }

    @objc private func requestsTapped() {
        onRequests?()
    }

    @objc private func personTapped(_ row: AirContactRow) {
        onOpenPerson?(row.person.publicKey)
    }
}

// MARK: - The menu of a person

/// KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): on a person's row, the menu of their row in the chat list.
extension AirContactsPage: UIContextMenuInteractionDelegate {
    /// The menu of the person of `publicKey` as their row in the chat list has it (ChatRowMenu): with their conversation,
    /// or a contact's with none yet; nil once they or the managers went. `row`: where its questions point on an iPad.
    func personMenu(for publicKey: String, row: UIView? = nil) -> UIMenu? {
        guard let objects = objects, let friend = menuFriend(publicKey) else {
            return nil
        }
        let chat = ChatRowMenu.personChat(of: friend, in: objects)
        let facts = ChatRowMenu.facts(for: chat, pinned: chat.map { ChatPinsStore.isPinned(chat: $0) } ?? false,
                                      favorite: chat.map { ChatFavoritesStore.isFavorite(chat: $0) } ?? false,
                                      groups: submanagerGroups)
        return ChatRowMenu.menu(for: facts, entryId: chat?.uniqueIdentifier ?? friend.publicKey, chat: chat,
                                friend: friend, host: self) { [weak row] in
            return row
        }
    }

    /// The contact of `publicKey` while their menu can act: nil once they or the managers went.
    private func menuFriend(_ publicKey: String) -> OCTFriend? {
        guard let objects = objects, submanagerChats != nil, submanagerFriends != nil else {
            return nil
        }
        let found = objects.friends(predicate: NSPredicate(format: "publicKey == %@", publicKey))
        guard found.count > 0, !found.firstObject.isInvalidated else {
            return nil
        }
        return found.firstObject
    }

    func contextMenuInteraction(_ interaction: UIContextMenuInteraction,
                                configurationForMenuAtLocation location: CGPoint) -> UIContextMenuConfiguration? {
        guard let row = interaction.view as? AirContactRow, menuFriend(row.person.publicKey) != nil else {
            return nil
        }
        let key = row.person.publicKey
        return UIContextMenuConfiguration(identifier: key as NSString, previewProvider: nil) { [weak self, weak row] _ in
            return self?.personMenu(for: key, row: row)
        }
    }

    func contextMenuInteraction(_ interaction: UIContextMenuInteraction,
                                willDisplayMenuFor configuration: UIContextMenuConfiguration,
                                animator: UIContextMenuInteractionAnimating?) {
        openMenus += 1
    }

    func contextMenuInteraction(_ interaction: UIContextMenuInteraction,
                                willEndFor configuration: UIContextMenuConfiguration,
                                animator: UIContextMenuInteractionAnimating?) {
        openMenus = max(0, openMenus - 1)
        let resume = { [weak self] in
            guard let self = self, self.pendingPeople else {
                return
            }
            self.showPeople()
        }
        if let animator = animator {
            animator.addCompletion(resume)
        }
        else {
            resume()
        }
    }
}

/// KHANDAQ (inbox #242): what the page gives the menu of a person: the chat list's doings, without Select.
extension AirContactsPage: ChatRowMenuHost {
    var rowMenuTheme: Theme {
        return theme ?? ThemeAppearance.resolvedTheme()
    }

    var rowMenuGroups: OCTSubmanagerGroups? {
        return submanagerGroups
    }

    var rowMenuObjects: OCTSubmanagerObjects? {
        return objects
    }

    /// The page's scroll: a wallpaper's screen is pushed over the page, a toast stands in the page's view.
    var rowMenuView: UIView {
        return scroll
    }

    var rowMenuSelects: Bool {
        return false
    }

    var rowMenuRemovesContacts: Bool {
        return true
    }

    func rowMenuPresent(_ controller: UIViewController) {
        // KHANDAQ (task 23): a question about a row that has gone from the screen meanwhile.
        AirConfirm.placeIfLoose(controller, at: view)
        present(controller, animated: true, completion: nil)
    }

    /// Pin or Unpin, as from the chat list (AirListDataSource.togglePin): a chat over the limit is not pinned, and a
    /// toast says why. The chat list shows it (.chatPinsDidChange).
    func rowMenuTogglePin(_ chat: OCTChat) {
        guard !chat.isInvalidated, ChatPinsStore.canToggle(chat: chat), let objects = objects else {
            return
        }
        let chats = objects.chats()
        var liveChatKeys = Set<String>()
        for index in 0..<chats.count where !chats[index].isInvalidated {
            liveChatKeys.insert(ChatFavoritesStore.favoriteKey(for: chats[index]))
        }
        if ChatPinsStore.toggle(chat: chat, liveChatKeys: liveChatKeys) == .limitReached {
            AirToast.show(ChatPinsStore.limitText, in: view)
        }
    }

    func rowMenuToggleFavorite(_ chat: OCTChat) {
        guard !chat.isInvalidated else {
            return
        }
        ChatFavoritesStore.toggle(chat: chat)
    }

    func rowMenuShowInfo(_ chat: OCTChat) {
        onPersonInfo?(chat)
    }

    func rowMenuSelect(entryId: String) {
        // No Select here (rowMenuSelects).
    }

    func rowMenuNewGroup(with friend: OCTFriend) {
        onNewGroup?(friend)
    }

    func rowMenuDelete(_ chat: OCTChat, from source: UIView?) {
        if let question = ChatRowMenu.deleteQuestion(for: chat, submanagerChats: submanagerChats,
                                                     submanagerGroups: submanagerGroups, source: source) {
            rowMenuPresent(question)
        }
    }

    func rowMenuRemoveContact(_ friend: OCTFriend, from source: UIView?) {
        if let question = ChatRowMenu.removeContactQuestion(for: friend, submanagerChats: submanagerChats,
                                                            submanagerFriends: submanagerFriends, source: source) {
            rowMenuPresent(question)
        }
    }
}
