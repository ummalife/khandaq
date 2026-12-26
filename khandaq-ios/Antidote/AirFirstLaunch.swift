// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit

// First launch (redesign stage 4, E19): one path of three pages, each at the full height of the phone.
// The name; the password, each choice with what it means; then the ID. The pages live in the login
// navigation stack, so they slide in the direction of travel (a cross-fade with reduced motion), and
// the main button waits above the keyboard with the reason it waits. KHANDAQ (redesign v2, C01): the
// kit counts two steps, the name and the password, at the top of their pages; the ID page has no count.

// MARK: - The page

extension AirHeroTile {
    /// KHANDAQ (redesign v2): the kit's small tile over the title of a page that asks for a secret (.id-lock): heroTile
    /// with the corners of a face, the glyph a little larger than a row's. The disc of 88 stays for the pages and
    /// questions that show one (.id-disc).
    static func small(icon: String) -> AirHeroTile {
        let tile = AirHeroTile(icon: icon)
        tile.snp.remakeConstraints {
            $0.size.equalTo(KQSize.heroTile)
        }
        tile.layer.cornerRadius = KQSize.heroTile * KQRatio.avatarCorner
        tile.iconView.snp.remakeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(KQSize.icon + KQSpace.x4)
        }
        return tile
    }
}

extension AirKit {
    /// KHANDAQ (redesign v2, C01): a link or a button of the kit in the middle of a column at its own width, with
    /// a target 44 high (.id-link): Forgot the password, Choose another file.
    static func centred(_ view: UIView) -> UIView {
        let holder = UIView()
        holder.addSubview(view)
        view.snp.makeConstraints {
            $0.top.bottom.centerX.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
            $0.height.greaterThanOrEqualTo(KQSize.targetIos)
        }
        return holder
    }
}

extension UIView {
    /// One sideways shake: a wrong password or PIN. Nothing moves with reduced motion.
    func airShakeOnce() {
        guard !UIAccessibilityIsReduceMotionEnabled() else {
            return
        }
        let shake = CAKeyframeAnimation(keyPath: "transform.translation.x")
        shake.values = [0, -KQSpace.x6, KQSpace.x6, -KQSpace.x4, KQSpace.x2, 0]
        shake.keyTimes = [0, 0.2, 0.45, 0.65, 0.85, 1]
        shake.duration = KQMotion.duration(KQMotion.reveal)
        shake.timingFunction = CAMediaTimingFunction(name: kCAMediaTimingFunctionEaseOut)
        layer.add(shake, forKey: "shake")
    }
}

/// A page of first launch, sign-in and import: its title and words at the top of a scrolling column,
/// the main action on a bar above the keyboard, and the step of first launch at the top of the column.
///
/// KHANDAQ (redesign v2, C01): the page of the kit (.id-wrap): the step as two short bars and "Step N of 2" in the
/// middle, then the hero (.id-hero): what stands over the title (a photo, a tile, a code), the title and the line
/// under it, centred; the blocks of the page 14 apart.
class AirStepController: AirScrollController {
    /// KHANDAQ (APP-13 i12, docs/SPOKEN.md sections 4 and 5): what a step's own answers tell a screen reader, a focus
    /// moved and words after it, goes through here; the tests listen.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }

    let titleLabel = AirKit.label(.display, color: KQColor.ink, lines: 0)
    /// KHANDAQ (redesign v2): the line under the title of the kit's hero: label size, regular, ink-2.
    let bodyLabel = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 0)
    let mainButton: AirButton
    let whyLabel = AirKit.note("")
    let bar = UIView()
    /// The title and the words under it, the first thing in the column after the step.
    private(set) var header: UIStackView!
    /// The step of first launch, 1 or 2; nil shows no progress.
    let step: Int?
    private let progress: AirStepProgressView?
    /// The field being typed into, kept in sight with the note under it when the keyboard raises the bar.
    private weak var focusedField: UIView?
    private var revealPending = false
    private var lastVisibleHeight: CGFloat = 0
    private var contentSizeObservation: NSKeyValueObservation?
    /// The least height of the column when views keep to the bottom of the page (addBottomViews), and the room it
    /// leaves out of the scroll's frame for the bars over the column and its margins.
    private var bottomRoom: Constraint?
    private var bottomRoomLeftOut: CGFloat = 0

    /// `mainIcon`: the kit's glyph beside the words of the main action (Add the first person).
    init(title: String, body: String?, mainTitle: String, step: Int? = nil, mainIcon: String? = nil) {
        mainButton = AirButton(style: .ink, title: mainTitle, icon: mainIcon)
        self.step = step
        progress = step.map { AirStepProgressView(step: $0) }
        super.init(nibName: nil, bundle: nil)
        titleLabel.text = title
        bodyLabel.text = body
        bodyLabel.isHidden = (body ?? "").isEmpty
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        adjustsForKeyboard = false
        super.viewDidLoad()
        titleLabel.accessibilityTraits = UIAccessibilityTraitHeader
        titleLabel.accessibilityIdentifier = "air.step.title"
        titleLabel.textAlignment = .center
        bodyLabel.textAlignment = .center
        column.spacing = KQSpace.x14
        if let progress = progress {
            column.addArrangedSubview(progress)
        }
        header = AirKit.column([titleLabel, bodyLabel], spacing: KQSpace.x8)
        header.isLayoutMarginsRelativeArrangement = true
        header.layoutMargins = UIEdgeInsets(top: KQSpace.x20, left: 0, bottom: KQSpace.x8, right: 0)
        column.addArrangedSubview(header)
        installBar()
        setWaiting(nil)
        NotificationCenter.default.addObserver(self,
                                               selector: #selector(fieldBeganEditing(_:)),
                                               name: .UITextFieldTextDidBeginEditing,
                                               object: nil)
        // Once the keyboard has settled, what the bar covers is final, also in a sheet.
        NotificationCenter.default.addObserver(self,
                                               selector: #selector(keyboardSettled),
                                               name: .UIKeyboardDidShow,
                                               object: nil)
        // An error under the field can take more lines than the room kept for it at large text sizes.
        contentSizeObservation = scroll.observe(\.contentSize, options: [.old, .new]) { [weak self] _, change in
            guard change.oldValue?.height != change.newValue?.height else {
                return
            }
            DispatchQueue.main.async {
                self?.revealFocusedField()
            }
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        progress?.fillCurrent(animated: animated)
        LaunchRecovery.markLaunchCompleted()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        fitBottomRoom()
        let height = scroll.bounds.height
        if height != lastVisibleHeight {
            lastVisibleHeight = height
            revealPending = true
        }
        guard revealPending, let field = focusedField, field.isFirstResponder else {
            return
        }
        revealPending = false
        // After this pass, when the column has its final frames.
        DispatchQueue.main.async { [weak self] in
            self?.revealFocusedField()
        }
    }

    @objc private func fieldBeganEditing(_ note: Notification) {
        guard let field = note.object as? UIView, field.isDescendant(of: scroll) else {
            return
        }
        focusedField = field
        revealPending = true
        view.setNeedsLayout()
    }

    @objc private func keyboardSettled() {
        revealFocusedField()
    }

    /// The bar follows the keyboard and the column scrolls above it: the field being typed into and
    /// the note under it come into sight with a little room around them, also at the largest text sizes.
    private func revealFocusedField() {
        guard let field = focusedField, field.isFirstResponder, field.window != nil else {
            return
        }
        var rect = field.convert(field.bounds, to: scroll)
        if let note = noteUnder(field) {
            rect = rect.union(note.convert(note.bounds, to: scroll))
        }
        let target = rect.insetBy(dx: 0, dy: -KQSpace.x16)
        // The offset is worked out here, not left to scrollRectToVisible: a target taller than the room
        // above the bar has to keep its top, the field, in sight.
        let inset = scroll.adjustedContentInset
        let visibleHeight = scroll.bounds.height - inset.top - inset.bottom
        var offset = scroll.contentOffset.y
        if target.maxY > offset + inset.top + visibleHeight {
            offset = target.maxY - inset.top - visibleHeight
        }
        // A target taller than what the bar leaves keeps its top, the field, in sight.
        if target.minY < offset + inset.top {
            offset = target.minY - inset.top
        }
        let lowest = -inset.top
        let highest = max(lowest, scroll.contentSize.height + inset.bottom - scroll.bounds.height)
        offset = min(max(offset, lowest), highest)
        guard abs(offset - scroll.contentOffset.y) > 0.5 else {
            return
        }
        scroll.setContentOffset(CGPoint(x: scroll.contentOffset.x, y: offset), animated: !UIAccessibilityIsReduceMotionEnabled())
    }

    /// The note under the field in its column: right under it, or under the fields that follow it there
    /// (a new password and its repeat share the rule under them).
    private func noteUnder(_ field: UIView) -> AirFieldNote? {
        var current = field
        while let parent = current.superview, parent !== scroll {
            // KHANDAQ (redesign v2): a field under its label counts as the labelled field in the column.
            if let labelled = parent.superview as? AirLabelledField, parent is UIStackView {
                current = labelled
                continue
            }
            if let stack = parent as? UIStackView, let index = stack.arrangedSubviews.firstIndex(of: current) {
                for next in stack.arrangedSubviews.dropFirst(index + 1) where !next.isHidden {
                    if let note = next as? AirFieldNote {
                        return note
                    }
                    if !(next is AirLineField || next is AirLabelledField) {
                        return nil
                    }
                }
                return nil
            }
            current = parent
        }
        return nil
    }

    /// KHANDAQ (redesign v2): what stands over the title in the kit's hero (a photo, a tile, a code), in the middle of
    /// the column at its own size.
    func setHeroTop(_ top: UIView) {
        let holder = UIView()
        holder.addSubview(top)
        top.snp.makeConstraints {
            $0.top.bottom.centerX.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
        }
        header.insertArrangedSubview(holder, at: 0)
        header.setCustomSpacing(KQSpace.x8 + KQSpace.x10, after: holder)
    }

    /// KHANDAQ (redesign v2): views that keep to the bottom of the page (.id-grow), under the room left over when the
    /// page is shorter than the screen; on a longer page they simply follow.
    func addBottomViews(_ views: [UIView]) {
        let spacer = UIView()
        spacer.isAccessibilityElement = false
        spacer.setContentHuggingPriority(UILayoutPriority(rawValue: 1), for: .vertical)
        spacer.setContentCompressionResistancePriority(UILayoutPriority(rawValue: 1), for: .vertical)
        column.addArrangedSubview(spacer)
        for view in views {
            column.addArrangedSubview(view)
        }
        // The column's margins in the scroll (16 over it, 32 under it) are left out of the screen's height, and so are
        // the status bar and the navigation bar over the column (fitBottomRoom).
        column.snp.makeConstraints {
            bottomRoom = $0.height.greaterThanOrEqualTo(scroll.frameLayoutGuide).offset(-(KQSpace.x16 + KQSpace.x32))
                .priority(.high).constraint
        }
        bottomRoomLeftOut = KQSpace.x16 + KQSpace.x32
    }

    /// KHANDAQ (18.12.2026, first launch on iOS 27): the bottom of the page in sight above the bar with Next. The
    /// column filled the scroll's whole frame, the status bar and the navigation bar over it included, so the page was
    /// taller than what shows by them, and Move a profile stood half under the bar on a page that had room for it.
    private func fitBottomRoom() {
        guard let bottomRoom = bottomRoom else {
            return
        }
        let inset = scroll.adjustedContentInset
        let leftOut = KQSpace.x16 + KQSpace.x32 + inset.top + inset.bottom
        guard abs(leftOut - bottomRoomLeftOut) > 0.5 else {
            return
        }
        bottomRoomLeftOut = leftOut
        bottomRoom.update(offset: -leftOut)
    }

    /// The main action waits while `reason` is set, and the line under it says why.
    func setWaiting(_ reason: String?) {
        mainButton.isEnabled = reason == nil
        whyLabel.text = reason
        whyLabel.isHidden = reason == nil
    }

    /// The main action; pages override it.
    @objc func mainTapped() {
    }

    private func installBar() {
        bar.backgroundColor = KQColor.bg
        let rule = UIView()
        rule.backgroundColor = KQColor.line
        bar.addSubview(rule)
        mainButton.accessibilityIdentifier = "air.step.main"
        mainButton.addTarget(self, action: #selector(mainTapped), for: .touchUpInside)
        whyLabel.accessibilityIdentifier = "air.step.why"
        let barColumn = AirKit.column([mainButton, whyLabel], spacing: KQSpace.x6)
        bar.addSubview(barColumn)
        view.addSubview(bar)
        rule.snp.makeConstraints {
            $0.leading.trailing.top.equalToSuperview()
            $0.height.equalTo(KQStroke.hairline)
        }
        barColumn.snp.makeConstraints {
            $0.top.equalToSuperview().offset(KQSpace.x8)
            $0.bottom.equalToSuperview().offset(-KQSpace.x8)
            $0.leading.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.trailing.equalTo(view.safeAreaLayoutGuide).offset(-KQSpace.x16)
        }
        mainButton.snp.makeConstraints {
            $0.height.equalTo(AirButton.height).priority(.medium)
        }
        bar.snp.makeConstraints {
            $0.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(view.keyboardLayoutGuide.snp.top)
        }
        scroll.snp.remakeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.bottom.equalTo(bar.snp.top)
        }
    }
}

// MARK: - Progress

/// The two steps of first launch, the name and the password, as the kit draws them (.id-stage): two short bars and
/// "Step N of 2" in the action colour, in the middle of the page. The steps behind are filled, the current one fills
/// from its leading end when its page has come in. The ID page that follows has no count. VoiceOver reads the words.
final class AirStepProgressView: UIView {
    static let stepCount = 2
    /// The bars of the kit's step (.id-step i).
    static let trackSize = CGSize(width: KQSpace.x24, height: KQSpace.x4)

    private let step: Int
    private var tracks: [AirProgressTrack] = []
    let label = AirKit.label(.label, weight: 500, color: KQColor.accent, lines: 0)

    init(step: Int) {
        self.step = step
        super.init(frame: .zero)
        let words = String(localized: "air_first_step_format", step, AirStepProgressView.stepCount)
        isAccessibilityElement = true
        accessibilityLabel = words
        accessibilityIdentifier = "air.step.progress"
        label.text = words
        label.textAlignment = .center
        let bars = UIStackView()
        bars.axis = .horizontal
        bars.spacing = KQSpace.x4
        for index in 1...AirStepProgressView.stepCount {
            let track = AirProgressTrack()
            track.isFilled = index < step
            tracks.append(track)
            bars.addArrangedSubview(track)
            track.snp.makeConstraints {
                $0.size.equalTo(AirStepProgressView.trackSize)
            }
        }
        let row = UIStackView(arrangedSubviews: [bars, label])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = KQSpace.x8
        addSubview(row)
        row.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(KQSpace.x8)
            $0.centerX.equalToSuperview()
            $0.leading.greaterThanOrEqualToSuperview()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func fillCurrent(animated: Bool) {
        guard tracks.indices.contains(step - 1) else {
            return
        }
        tracks[step - 1].setFilled(true, animated: animated)
    }
}

/// One bar of the progress: a sunken track and a fill in the action colour that slides in from the leading end
/// (transform only; the track clips it).
final class AirProgressTrack: UIView {
    private let fill = UIView()
    var isFilled = false {
        didSet {
            setNeedsLayout()
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = KQColor.sunken
        layer.cornerRadius = AirStepProgressView.trackSize.height / 2
        clipsToBounds = true
        fill.backgroundColor = KQColor.accent
        fill.layer.cornerRadius = AirStepProgressView.trackSize.height / 2
        addSubview(fill)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        fill.transform = .identity
        fill.frame = bounds
        fill.transform = restingTransform
    }

    func setFilled(_ filled: Bool, animated: Bool) {
        guard filled != isFilled else {
            return
        }
        isFilled = filled
        layoutIfNeeded()
        guard animated, !UIAccessibilityIsReduceMotionEnabled() else {
            fill.transform = restingTransform
            return
        }
        fill.transform = filled ? emptyTransform : .identity
        UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), delay: 0, options: [.curveEaseOut], animations: {
            self.fill.transform = self.restingTransform
        }, completion: nil)
    }

    private var restingTransform: CGAffineTransform {
        return isFilled ? .identity : emptyTransform
    }

    /// The fill pushed out past the leading end.
    private var emptyTransform: CGAffineTransform {
        let leftToRight = effectiveUserInterfaceLayoutDirection == .leftToRight
        return CGAffineTransform(translationX: leftToRight ? -bounds.width : bounds.width, y: 0)
    }
}

// MARK: - Fields

/// A one-line field (.kq-input): the surface with a strong hairline, ink while it has focus, red while
/// an error stands under it. A secret field has the eye that shows what was typed.
final class AirLineField: UIView, UITextFieldDelegate {
    let field = UITextField()
    var onChange: (() -> Void)?
    var onReturn: (() -> Void)?
    /// Tox carries names in bytes of UTF-8: a name field stops there.
    var maxBytes: Int?

    var hasError = false {
        didSet {
            applyColors()
        }
    }

    var text: String {
        get {
            return field.text ?? ""
        }
        set {
            field.text = newValue
        }
    }

    private var eye: AirIconButton?

    /// KHANDAQ (redesign v2): the kit's field: paper with the iOS field corners, 52 high, words 14 in from its sides;
    /// no line at rest, the action colour while typing in it, red on an error.
    init(placeholder: String, secret: Bool) {
        super.init(frame: .zero)
        layer.cornerRadius = KQRadius.fieldIos
        layer.cornerCurve = .continuous
        layer.borderWidth = KQStroke.strong

        field.font = KQFont.font(.body)
        field.adjustsFontForContentSizeCategory = true
        // "Natural" follows the script of the text, and a secure field stays left to right: the field
        // keeps to the page's leading edge instead, as the labels around it do.
        field.textAlignment = AppLanguage.isRightToLeft ? .right : .left
        field.textColor = KQColor.ink
        field.tintColor = KQColor.accent
        field.attributedPlaceholder = NSAttributedString(string: placeholder,
                                                         attributes: [NSAttributedStringKey.foregroundColor: KQColor.ink3])
        field.accessibilityLabel = placeholder
        field.delegate = self
        field.addTarget(self, action: #selector(changed), for: .editingChanged)
        addSubview(field)

        if secret {
            field.isSecureTextEntry = true
            field.autocorrectionType = .no
            field.autocapitalizationType = .none
            field.spellCheckingType = .no
            field.smartQuotesType = .no
            field.smartDashesType = .no
            let eye = AirIconButton(icon: "eye", label: String(localized: "air_field_show_password"))
            eye.addTarget(self, action: #selector(toggleSecret), for: .touchUpInside)
            addSubview(eye)
            eye.snp.makeConstraints {
                $0.centerY.equalToSuperview()
                $0.trailing.equalToSuperview().offset(-KQSpace.x4)
            }
            self.eye = eye
        }
        field.snp.makeConstraints {
            $0.top.bottom.equalToSuperview()
            $0.leading.equalToSuperview().offset(KQSpace.x14)
            if let eye = eye {
                $0.trailing.equalTo(eye.snp.leading)
            }
            else {
                $0.trailing.equalToSuperview().offset(-KQSpace.x14)
            }
            $0.height.greaterThanOrEqualTo(AirLineField.height)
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

    /// Shakes once sideways (a wrong password); nothing moves with reduced motion.
    func shake() {
        airShakeOnce()
    }

    /// KHANDAQ (redesign v2, C01): the kit's glyph at the trailing end of a field that is not secret (.id-field
    /// .with-icon: the pencil of the name), in ink-2 and silent for VoiceOver: the field says what it is.
    func setTrailingGlyph(_ icon: String) {
        guard eye == nil else {
            return
        }
        let glyph = UIImageView(image: AirIcon.image(icon))
        glyph.tintColor = KQColor.ink2
        glyph.contentMode = .scaleAspectFit
        glyph.isAccessibilityElement = false
        glyph.isUserInteractionEnabled = false
        addSubview(glyph)
        glyph.snp.makeConstraints {
            $0.centerY.equalToSuperview()
            $0.trailing.equalToSuperview().offset(-KQSpace.x14)
            $0.size.equalTo(KQSize.icon)
        }
        field.snp.remakeConstraints {
            $0.top.bottom.equalToSuperview()
            $0.leading.equalToSuperview().offset(KQSpace.x14)
            $0.trailing.equalTo(glyph.snp.leading).offset(-KQSpace.x10)
            $0.height.greaterThanOrEqualTo(AirLineField.height)
        }
    }

    func textField(_ textField: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
        guard let maxBytes = maxBytes else {
            return true
        }
        let current = textField.text ?? ""
        guard let swiftRange = Range(range, in: current) else {
            return false
        }
        let next = current.replacingCharacters(in: swiftRange, with: string)
        return next.utf8.count <= maxBytes
    }

    func textFieldDidBeginEditing(_ textField: UITextField) {
        applyColors()
    }

    func textFieldDidEndEditing(_ textField: UITextField) {
        applyColors()
    }

    func textFieldShouldReturn(_ textField: UITextField) -> Bool {
        onReturn?()
        return false
    }

    @objc private func changed() {
        if hasError {
            hasError = false
        }
        onChange?()
    }

    @objc private func toggleSecret() {
        let typed = field.text
        field.isSecureTextEntry.toggle()
        // Switching the secrecy while typing drops the text on the next key; it is put back.
        if field.isFirstResponder {
            field.text = nil
            field.text = typed
        }
        let shown = !field.isSecureTextEntry
        eye?.restingTint = shown ? KQColor.ink : KQColor.ink2
        eye?.accessibilityLabel = String(localized: shown ? "air_field_hide_password" : "air_field_show_password")
    }

    /// The height of the kit's field on a page (.id-field, min-block-size 52).
    static let height: CGFloat = KQSize.pageField

    private func applyColors() {
        let focused = field.isEditing
        backgroundColor = KQColor.surface
        let line = hasError ? KQColor.danger : (focused ? KQColor.accent : UIColor.clear)
        layer.borderColor = airCGColor(line)
    }
}

/// The line under a field: a quiet hint, a refusal of a rule in the ordinary colour, or an error in red
/// with "Details" when it has a code (E21). Room for two lines is kept, so a message coming does not
/// push what is below; it fades in from 4 points lower.
///
/// KHANDAQ (APP-13 i1, docs/SPOKEN.md sections 4 and 5; Android AirStepKit.fieldNote): a refusal or an error says its
/// words itself, once, as its fade ends, after what VoiceOver is saying, and "Details" after them while it shows; at
/// once with Reduce Motion. iOS has no live region: the note announces the words it shows by then. The same error
/// coming again is said again, and so is a refusal that answers a tap; a refusal the next key leaves as it is says
/// nothing again; a fade cut short by other words or by the note's clearing says nothing. Under a lock the words wait
/// for the last lock to go (DESIGN-spaces.md 7.1), and are said then if the note still shows them. A hint is not said:
/// its field reads it. Where no field reads it and a tap asks for it again, it is said each time (sayHint: the line
/// under the invitation's Paste, CNT-01).
final class AirFieldNote: UIView {
    /// What the notes tell a screen reader goes through here; the tests listen.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }

    /// Whether Reduce Motion is on, as the notes read it; the tests set it.
    static var reduceMotion: () -> Bool = { UIAccessibilityIsReduceMotionEnabled() }

    /// The notes whose words a lock held back: each says them once the last lock goes, if it still shows them.
    private static let waiting = NSHashTable<AirFieldNote>.weakObjects()

    private static let lockWatch: NSObjectProtocol = NotificationCenter.default.addObserver(
        forName: .khandaqLockCoverDidChange, object: nil, queue: nil) { _ in
        AirFieldNote.sayHeldWords()
    }

    var onDetails: (() -> Void)?
    /// Whether the note says its refusals and errors. False where the field takes the words as its hint and VoiceOver's
    /// focus goes to the field (AirOwnNodesScreen.show): said by the note too, they would be heard twice.
    var speaks = true

    private let label = AirKit.label(.caption, color: KQColor.ink3, lines: 0)
    private let detailsButton = AirQuietButton(title: String(localized: "error_details"))
    private var hint: String?
    /// One more at each change of what the note shows: the end of a fade says its words only if none came since.
    private var change = 0
    /// The words a lock held back, said once the last lock goes while the note still shows them.
    private var heldWords: String?
    /// Whether the fade under way ends with the note's words.
    private var owed = false

    init(hint: String?) {
        self.hint = hint
        super.init(frame: .zero)
        label.accessibilityIdentifier = "air.field.note"
        detailsButton.accessibilityIdentifier = "air.field.details"
        detailsButton.isHidden = true
        detailsButton.addTarget(self, action: #selector(detailsTapped), for: .touchUpInside)
        let stack = AirKit.column([label, AirKit.leading(detailsButton)], spacing: KQSpace.x2)
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.leading.trailing.equalToSuperview()
            $0.bottom.lessThanOrEqualToSuperview()
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(2 * ceil(KQFont.lineHeight(.caption)) + KQSpace.x2)
        }
        showHint(hint)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func showHint(_ text: String?) {
        hint = text
        set(text, color: KQColor.ink3, details: false, animated: false, spoken: .never)
    }

    /// A rule the input does not meet yet: what is wrong and what to do, in the ordinary colour. Said once as it comes;
    /// the same refusal again, as the next key leaves it, is not said again. `again`: the refusal answers a tap (Save),
    /// and the same refusal at the next tap is said again, as an error is.
    func showRefusal(_ text: String, again: Bool = false) {
        set(text, color: KQColor.ink2, details: false, animated: true, spoken: again ? .always : .new)
    }

    /// Something failed: in red, with "Details" when there is a code for support. Said each time it comes, the same
    /// error again too. `said`: what a screen reader hears of the words where it is not what the note shows, as the
    /// title and the message of a failure shown glued by a space and heard as two sentences (APP-12; docs/SPOKEN.md,
    /// rule 5).
    func showError(_ text: String, details: Bool, said: String? = nil) {
        set(text, color: KQColor.danger, details: details, animated: true, spoken: .always, said: said)
    }

    func clear() {
        set(hint, color: KQColor.ink3, details: false, animated: false, spoken: .never)
    }

    /// KHANDAQ (CNT-01, 26.12.2026): the hint again as the answer to a tap that is no failure, in the ordinary colour,
    /// said each time it comes, as Android's AirUi.sayOnLine says a line with no failure: the line under the
    /// invitation's Paste after a link found or with nothing to paste, which no field reads.
    func sayHint() {
        set(hint, color: KQColor.ink2, details: false, animated: true, spoken: .always)
    }

    /// What a screen reader hears of the note: its words, then "Details" while it shows, as two sentences with the
    /// stop of the language (SpokenJoin, APP-12); after words that end with a stop of their own, a space (SPOKEN.md,
    /// rule 1).
    static func words(_ text: String, details: Bool, join: SpokenJoin) -> String {
        guard details else {
            return text
        }
        return sentences(text, String(localized: "error_details"), join: join)
    }

    /// Two sentences as a screen reader hears them: `first`, the full stop of the language, `second`; after a `first`
    /// that ends with a stop of its own, a space, and nothing after a full-width one, as Japanese and Chinese write
    /// (SpokenJoin, APP-12; docs/SPOKEN.md, rule 1). An empty one leaves the other alone.
    static func sentences(_ first: String, _ second: String, join: SpokenJoin) -> String {
        return sentences(first, second, stop: join.sentences)
    }

    /// Two sentences with `stop` between them, by the same rules: also as a line shows them, with the full stop of
    /// a format of its own (ErrorAlert.line; docs/SPOKEN.md, rule 4).
    static func sentences(_ first: String, _ second: String, stop: String) -> String {
        guard let last = first.last else {
            return second
        }
        guard !second.isEmpty else {
            return first
        }
        let stops = ".!?\u{2026}\u{3002}\u{FF01}\u{FF1F}\u{061F}\u{06D4}\u{0964}\u{1362}"
        guard stops.contains(last) else {
            return first + stop + second
        }
        return first + ("\u{3002}\u{FF01}\u{FF1F}".contains(last) ? "" : " ") + second
    }

    /// When the note says what it shows: never (a hint, a clearing), as it comes (a refusal), or each time (an error).
    private enum Spoken {
        case never, new, always
    }

    private func set(_ text: String?, color: UIColor, details: Bool, animated: Bool, spoken: Spoken,
                     said: String? = nil) {
        let changed = label.text != text || label.textColor != color
        label.text = text
        // What VoiceOver reads of the note when its focus comes to it, where that is not what it shows.
        label.accessibilityLabel = said
        label.textColor = color
        label.isHidden = (text ?? "").isEmpty
        detailsButton.isHidden = !details
        if changed {
            // Other words, or none: what the note held or owed of the words before goes with them.
            change += 1
            heldWords = nil
            owed = false
        }
        let words = (spoken == .never || !speaks || (text ?? "").isEmpty) ? nil
            : AirFieldNote.words(said ?? text ?? "", details: details, join: SpokenJoin.current)
        guard animated, changed else {
            // The same error again: the note shows it already, and says it again, or at the end of its fade.
            if let words = words, spoken == .always, !owed {
                say(words)
            }
            return
        }
        alpha = 0
        let reduce = AirFieldNote.reduceMotion()
        transform = reduce ? .identity : CGAffineTransform(translationX: 0, y: KQSpace.x4)
        let at = change
        owed = !reduce && words != nil
        UIView.animate(withDuration: KQMotion.duration(KQMotion.state), delay: 0, options: [.curveEaseOut], animations: {
            self.alpha = 1
            self.transform = .identity
        }, completion: { [weak self] _ in
            // Its words once the fade ends, unless other words or a clearing came on its way.
            guard let self = self, self.change == at, self.owed, let words = words else {
                return
            }
            self.owed = false
            self.say(words)
        })
        if reduce, let words = words {
            say(words)
        }
    }

    /// Whether the note is on the screen: in a window, neither it nor what holds it hidden.
    private var shows: Bool {
        guard window != nil else {
            return false
        }
        var view: UIView? = self
        while let next = view {
            if next.isHidden {
                return false
            }
            view = next.superview
        }
        return true
    }

    /// The one place the note speaks: its words, after what VoiceOver is saying; under a lock, once the last lock goes.
    private func say(_ words: String) {
        guard shows else {
            return
        }
        if PinAuthorizationCoordinator.isUnderLock(self) {
            _ = AirFieldNote.lockWatch
            heldWords = words
            AirFieldNote.waiting.add(self)
            return
        }
        AirFieldNote.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(words))
    }

    /// The words the notes held under a lock, each said once when no lock is up any more, by a note on the screen
    /// that still shows them.
    private static func sayHeldWords() {
        guard !PinAuthorizationCoordinator.isLockScreenShown else {
            return
        }
        let notes = waiting.allObjects
        waiting.removeAllObjects()
        for note in notes {
            guard let words = note.heldWords else {
                continue
            }
            note.heldWords = nil
            if note.shows {
                post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(words))
            }
        }
    }

    @objc private func detailsTapped() {
        onDetails?()
    }
}

// MARK: - Step 1: the name

/// "What should we call you": one field, who sees the name, and the quieter way in for a profile that
/// already exists on another device.
///
/// KHANDAQ (ideas 1): the person's own tile as You shows it, with the initials of the name being typed,
/// and "Add a photo" under it: a tap on either opens the photo library with the square crop of You, and
/// the photo becomes the avatar once the profile exists. It is optional: Next waits only for the name.
/// The library asks for no permission; the camera, which would ask during first launch, stays on You.
///
/// KHANDAQ (redesign v2, C01 `start`): the kit's page: the step, the photo large in the middle with the camera
/// badge, the title and who sees the name, the field under its label with the pencil, and Move a profile as a row
/// of a card at the bottom.
final class AirFirstNameController: AirStepController, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    /// The name, and the photo chosen for the profile (nil when none was).
    var onNext: ((String, Data?) -> Void)?
    var onMoveProfile: (() -> Void)?
    /// KHANDAQ (redesign v2, C01 `start`; main 17.12): an invitation link pasted on the first page, canonical. It waits in
    /// the router until the profile is made and open (KhandaqLinkRouter), as it did from the ID page.
    var onInvitation: ((String) -> Void)?
    /// "Have an invitation link?" as the kit's link under Move a profile.
    let invitePaste = AirInvitePasteView(collapsed: true)

    let nameField = AirLineField(placeholder: String(localized: "air_first_name_placeholder"), secret: false)
    /// KHANDAQ (names, docs/NAMES.md §3): what is wrong with the name, under the row of the field.
    private let nameNote = AirFieldNote(hint: nil)
    private let nameCheck = OwnNameCheck()
    /// The photo chosen for the profile, already the avatar Tox carries (AirAvatarImage); nil skips it.
    private(set) var photo: Data?
    /// The same photo as the tile shows it: what the people added will see.
    private var photoImage: UIImage?
    /// KHANDAQ (redesign v2): the photo as large as on My profile (.id-photo .face-s).
    let photoButton = AirYouPhotoButton(side: KQSize.avatarLarge, cornerRadius: KQSize.avatarLarge * KQRatio.avatarCorner,
                                        initialsFont: KQFont.font(.display))
    /// The kit's camera badge on the photo (.id-camera): the same library, for the eye; VoiceOver has the photo.
    let cameraBadge = AirPhotoBadge()
    private let photoAction = AirQuietButton(title: String(localized: "air_first_photo_add"))
    private let moveRow = AirSettingRow(title: String(localized: "air_first_move_profile"), icon: "arrow-left-right")

    init(name: String? = nil) {
        super.init(title: String(localized: "air_first_name_title"),
                   body: String(localized: "air_first_name_body"),
                   mainTitle: String(localized: "air_first_next"),
                   step: 1)
        nameField.text = name ?? ""
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.first.name.screen"
        nameField.field.accessibilityIdentifier = "air.first.name"
        nameField.field.textContentType = .nickname
        nameField.field.autocapitalizationType = .words
        nameField.field.autocorrectionType = .no
        nameField.field.returnKeyType = .next
        nameField.maxBytes = Int(kOCTToxMaxNameLength)
        nameField.onChange = { [weak self] in
            self?.update()
        }
        nameField.onReturn = { [weak self] in
            self?.mainTapped()
        }
        nameField.setTrailingGlyph("pencil")
        photoButton.accessibilityIdentifier = "air.first.photo"
        photoButton.accessibilityHint = String(localized: "air_first_photo_hint")
        photoButton.addTarget(self, action: #selector(choosePhoto), for: .touchUpInside)
        cameraBadge.accessibilityIdentifier = "air.first.photo.badge"
        cameraBadge.addTarget(self, action: #selector(choosePhoto), for: .touchUpInside)
        photoAction.accessibilityIdentifier = "air.first.photo.action"
        photoAction.addTarget(self, action: #selector(photoActionTapped), for: .touchUpInside)
        moveRow.accessibilityIdentifier = "air.first.move"
        moveRow.addTarget(self, action: #selector(moveTapped), for: .touchUpInside)

        // The photo in the middle over the title, the badge on its bottom trailing corner reaching a little out
        // of it, as the kit draws it; Add or Remove the photo right under it.
        let photo = UIView()
        photo.addSubview(photoButton)
        photo.addSubview(cameraBadge)
        photoButton.snp.makeConstraints {
            $0.top.leading.equalToSuperview()
            $0.bottom.trailing.equalToSuperview().offset(-KQSpace.x10)
        }
        cameraBadge.snp.makeConstraints {
            $0.centerX.equalTo(photoButton.snp.trailing).offset(-KQSpace.x12)
            $0.centerY.equalTo(photoButton.snp.bottom).offset(-KQSpace.x12)
        }
        let photoColumn = AirKit.column([photo, photoAction], spacing: KQSpace.x4)
        photoColumn.alignment = .center
        setHeroTop(photoColumn)

        let nameGroup = AirLabelledField(label: String(localized: "air_you_name"), field: nameField)
        column.addArrangedSubview(nameGroup)
        // Hidden while it says nothing, so the page keeps its layout (the stack gives a hidden view no spacing).
        nameNote.isHidden = true
        column.addArrangedSubview(nameNote)
        column.setCustomSpacing(KQSpace.x8, after: nameGroup)
        nameCheck.onWords = { [weak self] words in
            self?.showNameWords(words)
        }
        // Move a profile as a row of a card at the bottom of the page (.id-grow).
        let moveCard = AirKit.card()
        moveCard.addSubview(moveRow)
        moveRow.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
        invitePaste.onLink = { [weak self] link in
            self?.onInvitation?(link)
        }
        let bottom = AirKit.column([moveCard, invitePaste], spacing: KQSpace.x8)
        addBottomViews([bottom])
        update()
    }

    // KHANDAQ (redesign v2, W1; as Android's 754a1a744): the page raises no keyboard by itself, so the links under the
    // form stay in view (the kit's start); a tap on the name field brings it.

    var cleanName: String {
        return nameField.text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// KHANDAQ (names, docs/NAMES.md §3): Next waits for a name that breaks no rule; the words of the broken one show
    /// under the field once typing pauses.
    private func update() {
        let name = cleanName
        let verdict = name.isEmpty ? OwnNameCheck.verdict(name) : nameCheck.textChanged(nameField.text)
        setWaiting(name.isEmpty ? String(localized: "air_first_name_first") : nil)
        mainButton.isEnabled = verdict.isValid
        photoButton.configure(initials: AirInitials.from(name.isEmpty ? String(localized: "air_you") : name), photo: photoImage)
        photoAction.setTitle(String(localized: photo == nil ? "air_first_photo_add" : "air_first_photo_remove"))
    }

    override func mainTapped() {
        let name = cleanName
        guard !name.isEmpty else {
            update()
            return
        }
        // KHANDAQ (names, docs/NAMES.md §3.1): the normalized name goes on; one that breaks a rule stays here.
        guard let valid = nameCheck.settle(nameField.text).normalized else {
            nameField.shake()
            return
        }
        onNext?(valid, photo)
    }

    private func showNameWords(_ words: String?) {
        nameField.hasError = words != nil && !cleanName.isEmpty
        nameNote.isHidden = words == nil || cleanName.isEmpty
        if let words = words, !cleanName.isEmpty {
            nameNote.showRefusal(words)
        }
        else {
            nameNote.clear()
        }
    }

    @objc private func moveTapped() {
        view.endEditing(true)
        onMoveProfile?()
    }

    // MARK: The photo

    @objc private func choosePhoto() {
        guard let picker = AirAvatarImage.libraryPicker(delegate: self) else {
            return
        }
        view.endEditing(true)
        present(picker, animated: true, completion: nil)
    }

    /// "Add a photo" opens the library; once there is a photo, "Remove the photo" takes it away.
    @objc private func photoActionTapped() {
        guard photo != nil else {
            choosePhoto()
            return
        }
        photo = nil
        photoImage = nil
        update()
    }

    /// Made into the avatar here, so a photo that cannot be one is known on this page: false then.
    @discardableResult
    func takePhoto(_ image: UIImage) -> Bool {
        guard let data = try? AirAvatarImage.pngData(AirAvatarImage.square(image)) else {
            return false
        }
        photo = data
        photoImage = UIImage(data: data)
        update()
        return true
    }

    func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [String : Any]) {
        let taken = AirAvatarImage.picked(info).map { takePhoto($0) } ?? true
        // A photo that cannot be the avatar is said once the library has gone: an alert does not come up
        // over a screen on its way out.
        dismiss(animated: true) { [weak self] in
            if !taken {
                handleErrorWithType(.convertImageToPNG, error: nil)
            }
        }
    }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
        dismiss(animated: true)
    }

    /// What this page asked for, kept in the profile made from it: the name, and the photo as the avatar
    /// when one was chosen.
    static func keep(name: String, photo: Data?, in user: OCTSubmanagerUser) {
        _ = try? user.setUserName(name)
        guard let photo = photo else {
            return
        }
        do {
            try user.setUserAvatar(photo)
        }
        catch {
            NSLog("Khandaq: the photo chosen on first launch was not kept as the avatar: %@", "\(error)")
        }
    }
}

/// KHANDAQ (redesign v2, C01 `start`): the camera badge on the photo of the first page (.id-camera): a disc of 36 in
/// the action colour with the camera in its label colour, ringed in the page's colour, in a target of 44. It opens
/// what a tap on the photo opens, so VoiceOver keeps to the photo and passes it by. The disc and its ring are one
/// circle, filled and stroked (Android's oval with its stroke, the kit's 50 % corner): as a layer's border on its
/// rounded corners, the ring came out of layer.render(in:), which draws the snapshots, with straight ends past the
/// circle on its four sides, a light notch on the photo (window badgediag, 18.12.2026).
final class AirPhotoBadge: UIControl {
    static let disc: CGFloat = KQSpace.x32 + KQSpace.x4
    /// The ring of the page's colour around the disc, inside its 36.
    static let ring: CGFloat = KQSpace.x2 + 1
    private let ground = UIView()
    private let circle = CAShapeLayer()
    private let glyph = UIImageView(image: AirIcon.image("camera"))

    override init(frame: CGRect) {
        super.init(frame: frame)
        isAccessibilityElement = false
        ground.isUserInteractionEnabled = false
        let side = AirPhotoBadge.disc
        circle.frame = CGRect(x: 0, y: 0, width: side, height: side)
        circle.path = UIBezierPath(ovalIn: circle.bounds.insetBy(dx: AirPhotoBadge.ring / 2,
                                                                 dy: AirPhotoBadge.ring / 2)).cgPath
        circle.lineWidth = AirPhotoBadge.ring
        ground.layer.addSublayer(circle)
        addSubview(ground)
        glyph.tintColor = KQColor.onAccent
        glyph.contentMode = .scaleAspectFit
        ground.addSubview(glyph)
        ground.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(AirPhotoBadge.disc)
        }
        glyph.snp.makeConstraints {
            $0.center.equalToSuperview()
            $0.size.equalTo(KQSize.iconSmall + 1)
        }
        snp.makeConstraints {
            $0.size.equalTo(KQSize.targetIos)
        }
        applyColors()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? AirButton.pressedAlpha : 1
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyColors()
    }

    private func applyColors() {
        circle.fillColor = airCGColor(KQColor.accent)
        circle.strokeColor = airCGColor(KQColor.bg)
    }
}

// MARK: - Step 2: the password

/// A new password, here and where the password of an open profile is set or changed.
enum AirNewPassword {
    /// Why the password cannot be taken yet, in the words under the field; nil when it can.
    static func reason(_ first: String, repeated second: String) -> String? {
        if first.isEmpty {
            return String(localized: "air_first_password_empty")
        }
        if let failure = PasswordPolicy.validate(first) {
            switch failure {
                case .empty:
                    return String(localized: "air_first_password_empty")
                case .tooShort:
                    return String(localized: "air_first_password_short")
                case .missingLetter, .missingDigit:
                    return String(localized: "air_first_password_weak")
            }
        }
        if second.isEmpty {
            return String(localized: "air_first_password_repeat_first")
        }
        if first != second {
            return String(localized: "air_first_password_mismatch")
        }
        return nil
    }

    /// A password manager offers a strong password that already meets the rule.
    static func prepare(_ field: AirLineField) {
        field.field.textContentType = .newPassword
        field.field.passwordRules = UITextInputPasswordRules(descriptor: "minlength: \(PasswordPolicy.minimumLength); required: lower, upper; required: digit;")
    }
}

/// "Profile password": that a password cannot be recovered, then the two choices, each with what it
/// means for the profile on this iPhone, said before choosing. Also opens a profile file without a
/// password (an import, or an old profile) before it is moved in or opened, without the step.
///
/// KHANDAQ (redesign v2, C01 `createPassword`): the kit's page: the lock over the title, the two fields under their
/// labels, the rule, and a link to the other way: "Continue without a password" takes the fields away and
/// "Set a password" brings them back. What the way taken means stays in sight over the link, so it is read before
/// the main action (DESIGN.md; as on Android).
final class AirPasswordChoiceController: AirStepController {
    enum Choice: Equatable {
        case password(String)
        case deviceKey
    }

    var onChoose: ((Choice) -> Void)?

    private var withPassword = true
    private let setLink = AirQuietButton(title: String(localized: "air_first_password_set"))
    private let skipLink = AirQuietButton(title: String(localized: "air_first_password_skip"))
    /// What the way taken means for the profile on this device.
    private let modeNote = AirKit.note("")
    private let passwordField = AirLineField(placeholder: String(localized: "air_first_password_placeholder"), secret: true)
    private let repeatField = AirLineField(placeholder: String(localized: "air_first_repeat_placeholder"), secret: true)
    private let note = AirFieldNote(hint: String(localized: "air_first_password_rule"))
    private var fields: UIStackView!

    init(step: Int?, mainTitle: String) {
        super.init(title: String(localized: "air_first_password_title"),
                   body: String(localized: "air_first_password_body"),
                   mainTitle: mainTitle,
                   step: step)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.first.password.screen"
        setHeroTop(AirHeroTile.small(icon: "lock"))

        passwordField.field.accessibilityIdentifier = "air.first.password"
        repeatField.field.accessibilityIdentifier = "air.first.password.repeat"
        for field in [passwordField, repeatField] {
            AirNewPassword.prepare(field)
            field.onChange = { [weak self] in
                self?.update()
            }
        }
        passwordField.field.returnKeyType = .next
        repeatField.field.returnKeyType = .done
        passwordField.onReturn = { [weak self] in
            self?.repeatField.field.becomeFirstResponder()
        }
        repeatField.onReturn = { [weak self] in
            self?.mainTapped()
        }
        let passwordGroup = AirLabelledField(label: String(localized: "air_first_password_placeholder"), field: passwordField)
        let repeatGroup = AirLabelledField(label: String(localized: "air_first_repeat_placeholder"), field: repeatField)
        fields = AirKit.column([passwordGroup, repeatGroup, note], spacing: KQSpace.x14)
        fields.setCustomSpacing(KQSpace.x6, after: repeatGroup)
        column.addArrangedSubview(fields)

        modeNote.accessibilityIdentifier = "air.first.password.mode"
        modeNote.textAlignment = .center
        column.addArrangedSubview(modeNote)
        setLink.accessibilityIdentifier = "air.first.password.set"
        skipLink.accessibilityIdentifier = "air.first.password.skip"
        let links = UIView()
        for link in [setLink, skipLink] {
            link.addTarget(self, action: #selector(choiceTapped(_:)), for: .touchUpInside)
            links.addSubview(link)
            link.snp.makeConstraints {
                $0.top.bottom.centerX.equalToSuperview()
                $0.leading.greaterThanOrEqualToSuperview()
                $0.height.greaterThanOrEqualTo(KQSize.targetIos)
            }
        }
        column.addArrangedSubview(links)
        column.setCustomSpacing(KQSpace.x4, after: modeNote)
        updateChoice(announce: false)
    }

    /// Creating or opening the profile: the button says so and nothing takes taps.
    func setBusy(_ words: String?) {
        mainButton.setBusy(words)
        for link in [setLink, skipLink] {
            link.isEnabled = words == nil
        }
        fields.isUserInteractionEnabled = words == nil
        navigationItem.hidesStackBack = words != nil
    }

    /// The profile was not made: what happened, under the fields; `said` as AirFieldNote.showError takes it.
    func showFailure(_ text: String, details: String?, said: String? = nil) {
        setBusy(nil)
        note.onDetails = details.map { code in
            { UIAlertController.showDetails(code) }
        }
        if !withPassword {
            // The key needs the keychain; with a password nothing does.
            withPassword = true
            updateChoice(announce: false)
        }
        note.showError(text, details: details != nil, said: said)
    }

    private var reason: String? {
        guard withPassword else {
            return nil
        }
        return AirNewPassword.reason(passwordField.text, repeated: repeatField.text)
    }

    private func update() {
        setWaiting(reason)
        note.clear()
    }

    /// The fields come and go with the way chosen; the link offers the other way, and the note says what the way
    /// taken means (read out when it changes).
    private func updateChoice(announce: Bool) {
        let show = withPassword
        setLink.isHidden = show
        skipLink.isHidden = !show
        modeNote.text = String(localized: show ? "air_first_password_set_detail" : "air_first_password_skip_detail")
        if show {
            fields.isHidden = false
        }
        UIView.animate(withDuration: KQMotion.duration(KQMotion.state), animations: {
            self.fields.alpha = show ? 1 : 0
        }, completion: { _ in
            self.fields.isHidden = !self.withPassword
        })
        update()
        // KHANDAQ (APP-13 i12, docs/SPOKEN.md sections 4 and 5): the link tapped goes, and the one in its place takes
        // VoiceOver's focus, as a control that goes gives its focus to the one that takes its place; the note says what
        // the way taken means after what VoiceOver says of it. The focus stayed on the link that went.
        if announce, let words = modeNote.text {
            AirStepController.post(UIAccessibilityLayoutChangedNotification, show ? skipLink : setLink)
            AirStepController.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(words))
        }
    }

    @objc private func choiceTapped(_ link: AirQuietButton) {
        withPassword = link === setLink
        if !withPassword {
            view.endEditing(true)
        }
        // KHANDAQ (redesign v2, W1): the fields come without the keyboard; a tap on one brings it.
        updateChoice(announce: true)
    }

    override func mainTapped() {
        guard reason == nil else {
            update()
            return
        }
        view.endEditing(true)
        if !withPassword {
            // Nothing half-typed stays behind for the system to offer to save.
            passwordField.text = ""
            repeatField.text = ""
        }
        onChoose?(withPassword ? .password(passwordField.text) : .deviceKey)
    }
}

// MARK: - Step 3: the ID

/// "Your ID is ready": the QR code and the ID, whose groups come in one after another when the page
/// has come in (at once with reduced motion or VoiceOver), Share, and the way into the app: adding the
/// first person in the command line.
///
/// KHANDAQ (redesign v2, C01 `idReady`): the kit's page: "Your ID is ready" in the bar with Done (into the app without
/// the command line, as an invitation goes), the code on its white card, the name under it, the ID card in groups of
/// four, Share and Copy ID side by side, and Add the first person on the bar with its glyph. No step count.
final class AirIdReadyController: AirStepController {
    var onAddFirstPerson: (() -> Void)?
    /// KHANDAQ (redesign v2): Done in the bar: into the app, without the keyboard of the command line.
    var onDone: (() -> Void)?
    /// Where Copy ID puts the ID: the clipboard; the tests give their own.
    var copyText: (String) -> Void = { AppPasteboard.current.string = $0 }

    private let address: String
    private let link: String
    /// KHANDAQ (task 46): the name the profile was made with, for the preview of Share.
    private let name: String?
    private let qr = AirQRView()
    let idView = AirIdAssemblyView()
    private let shareButton = AirButton(style: .normal, title: String(localized: "air_first_share"), icon: "share")
    private let copyButton = AirButton(style: .normal, title: String(localized: "air_you_copy"), icon: "copy")
    private var buttons: UIStackView!
    private var assembled = false

    /// `link`: the profile's own link (KhandaqLink.ownLink), what the QR code and Share hold; `name`: the name the
    /// profile was made with, under the code.
    init(address: String, link: String, name: String? = nil) {
        self.address = address
        self.link = link
        self.name = name
        super.init(title: name ?? "",
                   body: String(localized: "air_first_id_body"),
                   mainTitle: String(localized: "air_first_add_person"),
                   step: nil,
                   mainIcon: "user-plus")
        title = String(localized: "air_first_id_title")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.accessibilityIdentifier = "air.first.id.screen"
        navigationItem.hidesStackBack = true
        let done = UIBarButtonItem(title: String(localized: "change_password_done"), style: .done, target: self, action: #selector(doneTapped))
        done.accessibilityIdentifier = "air.first.done"
        navigationItem.rightBarButtonItem = done
        titleLabel.isHidden = (titleLabel.text ?? "").isEmpty

        qr.text = link
        let qrBox = UIView()
        qrBox.addSubview(qr)
        qr.snp.makeConstraints {
            $0.edges.equalToSuperview()
            $0.width.lessThanOrEqualTo(AirQRView.maxSide)
        }
        setHeroTop(qrBox)
        // Once the code stands in the column: a constraint across views needs their common ancestor.
        qr.snp.makeConstraints {
            $0.width.equalTo(column).multipliedBy(0.62).priority(.high)
        }

        idView.configure(address: address)
        idView.prepareToAssemble()
        column.addArrangedSubview(idView)
        shareButton.accessibilityIdentifier = "air.first.share"
        shareButton.addTarget(self, action: #selector(shareTapped), for: .touchUpInside)
        copyButton.accessibilityIdentifier = "air.first.copy"
        copyButton.addTarget(self, action: #selector(copyTapped), for: .touchUpInside)
        buttons = AirKit.buttonRow([shareButton, copyButton], traits: traitCollection)
        buttons.spacing = KQSpace.x10
        column.addArrangedSubview(buttons)

    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // Share and Copy ID one over the other at the accessibility text sizes, so no word is cut.
        buttons?.axis = traitCollection.preferredContentSizeCategory.isAccessibilityCategory ? .vertical : .horizontal
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        guard !assembled else {
            return
        }
        assembled = true
        idView.assemble(animated: !UIAccessibilityIsReduceMotionEnabled() && !UIAccessibilityIsVoiceOverRunning())
    }

    override func mainTapped() {
        onAddFirstPerson?()
    }

    @objc private func doneTapped() {
        onDone?()
    }

    @objc private func shareTapped() {
        // KHANDAQ (task 46): with the preview of the name and the tile (KhandaqLinkShare).
        let item = KhandaqLinkShare.own(link: link, name: name, traits: traitCollection)
        present(KhandaqLinkShare.sheet(item, from: shareButton), animated: true, completion: nil)
    }

    /// The ID itself, as Copy ID on My profile copies it.
    @objc private func copyTapped() {
        copyText(address)
        AirToast.show(String(localized: "air_you_copied"), in: view, above: bar)
    }
}

/// The ID in the kit's ID card (AirIdCard): its title, then the key in groups of four, left to right in every
/// language. The groups come in one after another, each faded in, when the page has come in; VoiceOver reads the
/// card's title and the whole ID.
final class AirIdAssemblyView: UIView {
    let card = AirIdCard(title: String(localized: "my_tox_id"), key: "")

    private var address = ""
    private var groups: [String] = []
    private var timer: Timer?

    override init(frame: CGRect) {
        super.init(frame: frame)
        accessibilityIdentifier = "air.first.id"
        addSubview(card)
        card.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        timer?.invalidate()
    }

    /// The groups shown now: all of them at rest.
    private(set) var shownGroups = 0

    func configure(address: String) {
        timer?.invalidate()
        self.address = address
        groups = AirKeyFormat.groups(address)
        card.setKey(address)
        shownGroups = groups.count
    }

    /// Every group out of sight before the page comes in; the card keeps its size.
    func prepareToAssemble() {
        show(0)
    }

    /// The groups come in one after another (stagger), or all at once.
    func assemble(animated: Bool) {
        timer?.invalidate()
        guard animated, shownGroups < groups.count else {
            settle()
            return
        }
        timer = Timer.scheduledTimer(withTimeInterval: KQMotion.stagger, repeats: true) { [weak self] timer in
            guard let self = self else {
                timer.invalidate()
                return
            }
            let next = self.shownGroups + 1
            UIView.transition(with: self.card.keyLabel,
                              duration: KQMotion.duration(KQMotion.state),
                              options: [.transitionCrossDissolve, .allowUserInteraction],
                              animations: {
                self.show(next)
            }, completion: nil)
            if next >= self.groups.count {
                timer.invalidate()
                self.timer = nil
            }
        }
    }

    /// The plain text of the card again, which follows the text size as it changes.
    private func settle() {
        timer?.invalidate()
        timer = nil
        card.setKey(address)
        shownGroups = groups.count
    }

    /// The first `count` groups in ink, the rest clear in their places, so the lines never move.
    private func show(_ count: Int) {
        shownGroups = min(count, groups.count)
        guard shownGroups < groups.count else {
            card.setKey(address)
            return
        }
        let font = card.keyLabel.font ?? KQFont.font(.monoEntry)
        let text = NSMutableAttributedString()
        for (index, group) in groups.enumerated() {
            if index > 0 {
                text.append(NSAttributedString(string: " ", attributes: [NSAttributedStringKey.font: font]))
            }
            let color = index < shownGroups ? KQColor.ink : UIColor.clear
            text.append(NSAttributedString(string: group, attributes: [NSAttributedStringKey.font: font,
                                                                        NSAttributedStringKey.foregroundColor: color]))
        }
        card.keyLabel.attributedText = text
        card.keyLabel.accessibilityLabel = groups.joined(separator: " ")
    }
}

// MARK: - Transitions

/// With reduced motion the pages of first launch and sign-in cross-fade instead of sliding.
final class AirFadeTransition: NSObject, UIViewControllerAnimatedTransitioning {
    func transitionDuration(using transitionContext: UIViewControllerContextTransitioning?) -> TimeInterval {
        return KQMotion.duration(KQMotion.state)
    }

    func animateTransition(using transitionContext: UIViewControllerContextTransitioning) {
        guard let to = transitionContext.view(forKey: .to),
              let toController = transitionContext.viewController(forKey: .to) else {
            transitionContext.completeTransition(false)
            return
        }
        to.frame = transitionContext.finalFrame(for: toController)
        to.alpha = 0
        transitionContext.containerView.addSubview(to)
        UIView.animate(withDuration: transitionDuration(using: transitionContext), animations: {
            to.alpha = 1
        }, completion: { _ in
            transitionContext.completeTransition(!transitionContext.transitionWasCancelled)
        })
    }
}
