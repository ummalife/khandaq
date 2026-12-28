// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// The ground and the head of the call screens (redesign stage 3, E9): dark in both themes; at the top
/// the person, the state of the call (a word, or the timer in tabular figures) and the link; the
/// controls of the subclasses sit at the bottom, in the thumb zone. KHANDAQ (redesign v2, C07): on
/// call-ground, under a top bar with the Khandaq mark; the name in the call's name style, the state in
/// its state style, the link bare in the middle of a call without video.
class CallBaseController: UIViewController {
    let theme: Theme

    /// The person's name on the screen. KHANDAQ (SEC-05; DESIGN-spaces.md 9.4): "Incoming call" while the call keeps
    /// who calls to itself (CallCoordinator.showCaller).
    var callerName: String {
        didSet {
            guard isViewLoaded, callerName != oldValue else {
                return
            }
            callerLabel.text = callerName
            applyPerson()
        }
    }

    /// The head: the name, the state and the link; on a call without video the person's tile too.
    var topContainer: UIView!
    var callerLabel: UILabel!
    /// The state of the call: "Calling", "Incoming call", the timer, "Call ended".
    var infoLabel: UILabel!

    /// The link to the person right now, under the state; nil hides the line.
    var link: AirLinkState? {
        didSet {
            guard isViewLoaded, link != oldValue else {
                return
            }
            applyLink()
        }
    }

    /// KHANDAQ (calls stage, 26.11): the person on a call without video (R9): their photo, else their
    /// initials in their tone. Nil shows the initials of the name on the screen.
    var person: AirCallPerson? {
        didSet {
            guard isViewLoaded else {
                return
            }
            applyPerson()
        }
    }

    /// KHANDAQ (calls stage, 26.11): a call without video either way gathers the person's tile, the
    /// name, the state and the link in the middle of `headArea` (R9); otherwise the head stands at the
    /// top without the tile.
    var centresHead = false {
        didSet {
            guard isViewLoaded, centresHead != oldValue else {
                return
            }
            applyHeadPlacement()
        }
    }

    /// KHANDAQ (calls stage, 26.11): over video the name and the state get a soft shadow so they read
    /// on any picture (R8); no band of gradient behind them.
    var headOverVideo = false {
        didSet {
            guard isViewLoaded, headOverVideo != oldValue else {
                return
            }
            applyHeadShadow()
        }
    }

    /// Where a centred head stands: from the safe top down to the controls, which a subclass pins its
    /// bottom to with `pinHeadArea(above:)` (the safe bottom until it does).
    let headArea = UILayoutGuide()

    /// The link under the state: a chip over video (R8), bare in the middle.
    let linkChip = AirCallLinkChip()

    /// KHANDAQ (redesign v2, C07): the bar at the top with the Khandaq mark, hidden with the head.
    let topBar = AirCallTopBar()

    fileprivate var topContainerTopConstraint: Constraint!
    fileprivate var topBarTopConstraint: Constraint!
    fileprivate var appliedPersonTileSide: CGFloat = 0
    fileprivate var headCentreConstraints: [Constraint] = []
    fileprivate var headAreaBottomConstraint: Constraint!
    fileprivate var personTile: AirTileView!
    /// The name and the state: two lines in the middle, one at the start of the video card (C07).
    fileprivate var titleLine: UIStackView!
    fileprivate var personTileSideConstraint: Constraint!
    fileprivate var infoIsTimer = false
    fileprivate var infoFontCategory = UIApplication.shared.preferredContentSizeCategory

    init(theme: Theme, callerName: String) {
        self.theme = theme
        self.callerName = callerName

        super.init(nibName: nil, bundle: nil)

        overrideUserInterfaceStyle = .dark
    }

    required convenience init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override var preferredStatusBarStyle: UIStatusBarStyle {
        return .lightContent
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        // HINT: turn on ProximitySensor to blank screen when near the ear
        UIDevice.current.isProximityMonitoringEnabled = true
    }

    deinit {
        // HINT: reset ProximitySensor when calling screen is closed
        UIDevice.current.isProximityMonitoringEnabled = false
    }

    override func loadView() {
        view = AirCallBackdropView(ground: KQColor.callGround)
        // KHANDAQ (APP-13 i25, docs/SPOKEN.md section 5): VoiceOver keeps to the call, as on the screen of a call that
        // waits (AirCallWaitingController); what stands under it is out of the reading
        // (CallScreenNavigationController).
        view.accessibilityViewIsModal = true

        createTopViews()
        installConstraints()
        applyLink()
        applyPerson()
        applyHeadPlacement()
        applyHeadShadow()
        infoFontCategory = UIApplication.shared.preferredContentSizeCategory
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        // KHANDAQ (calls stage, 26.11): the traits can change while loadView is still building the head
        // (the dark override reaching the new view); loadView applies them itself then.
        guard personTileSideConstraint != nil else {
            return
        }
        let category = UIApplication.shared.preferredContentSizeCategory
        if category != infoFontCategory {
            infoFontCategory = category
            applyInfoFont()
        }
        if traitCollection.preferredContentSizeCategory != previousTraitCollection?.preferredContentSizeCategory {
            view.setNeedsLayout()
        }
        applyHeadShadow()
    }

    override func viewWillLayoutSubviews() {
        super.viewWillLayoutSubviews()
        applyPersonTileSide()
    }

    /**
        Prepare for removal by disabling all active views.
     */
    func prepareForRemoval() {
        setInfo(String(localized: "air_call_ended"), isTimer: false)
        UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, infoLabel.text)
    }

    func toggleTopContainer(hidden: Bool) {
        // KHANDAQ (calls stage, 26.11): hidden, the head goes above the screen whole; moved up by its own
        // height only, the chip stayed in sight under the status bar. KHANDAQ (redesign v2, C07): the top
        // bar goes with it.
        let headTop = CallBaseController.headTopOffset
        let offset = hidden ? -(topContainer.frame.size.height + headTop + view.safeAreaInsets.top) : 0.0
        topContainerTopConstraint.update(offset: headTop + offset)
        topBarTopConstraint.update(offset: hidden ? -(KQSize.callTop + view.safeAreaInsets.top) : 0.0)
    }

    /// KHANDAQ (calls stage, 26.11): the bottom of `headArea` at the top of the controls. A required pin,
    /// not one above a fallback of low priority: the solver stretched the row of controls up to the
    /// safe bottom to keep such a fallback once the row went down out of sight.
    func pinHeadArea(above item: ConstraintItem) {
        headAreaBottomConstraint.deactivate()
        headArea.snp.makeConstraints {
            headAreaBottomConstraint = $0.bottom.equalTo(item).constraint
        }
    }

    /// KHANDAQ (calls stage, 26.11): what of the head is on the screen, in the coordinates of `view`,
    /// for the picture in picture to keep clear of (R5); empty while the head is hidden or empty.
    func headContentFrame() -> CGRect {
        topContainer.layoutIfNeeded()
        var frame = CGRect.null
        for part in (topContainer as? UIStackView)?.arrangedSubviews ?? [] where !part.isHidden {
            frame = frame.union(part.convert(part.bounds, to: view))
        }
        return frame.isNull ? .zero : frame
    }

    /// KHANDAQ (redesign v2, C07): what of the top bar is on the screen, in the coordinates of `view`, for
    /// the picture in picture to keep clear of as it does the head.
    func topBarContentFrame() -> CGRect {
        topBar.layoutIfNeeded()
        return topBar.brand.convert(topBar.brand.bounds, to: view)
    }

    /// The state of the call: a word, or the timer in tabular figures so its width does not jump.
    func setInfo(_ text: String?, isTimer: Bool) {
        if isTimer != infoIsTimer {
            infoIsTimer = isTimer
            applyInfoFont()
        }
        infoLabel.text = text
    }
}

private extension CallBaseController {
    /// KHANDAQ (redesign v2, C07): the head over video stands at the top start of the video card, which
    /// starts under the top bar: 16 down and (the card 10 in, the head 14 in it) 24 in.
    static let headTopOffset = KQSize.callTop + KQSpace.x16

    /// R9, KHANDAQ (redesign v2, C07): the person's tile takes min(48 % of the width, 190), with large
    /// text min(36 %, 138).
    var personTileSide: CGFloat {
        let largeText = traitCollection.preferredContentSizeCategory > .large
        return AirCallStage.avatarSide(stageWidth: view.bounds.width, largeText: largeText)
    }

    func applyPersonTileSide() {
        guard personTileSideConstraint != nil else {
            return
        }
        let side = personTileSide
        if side != appliedPersonTileSide {
            appliedPersonTileSide = side
            personTileSideConstraint.update(offset: side)
        }
    }

    func createTopViews() {
        // KHANDAQ (calls stage, 26.11): one column, each part in the middle at its own width, so the
        // picture in picture can stand beside a short name (R5, R11) and the group can be centred (R9).
        let head = UIStackView()
        head.axis = .vertical
        head.alignment = .center
        topContainer = head
        view.addSubview(topContainer)
        view.addSubview(topBar)
        view.addLayoutGuide(headArea)

        // The tile of a row, at the size of the call screen: its corners and its letters as shares of the
        // side it has (C07).
        personTile = AirTileView(side: AirCallStage.avatarMax, initialsFont: KQFont.font(.display), cornerRadius: KQRadius.sheet)
        personTile.sideShares = (corner: AirCallStage.avatarCornerShare, initials: AirCallStage.avatarInitialsShare)
        head.addArrangedSubview(personTile)

        callerLabel = UILabel()
        callerLabel.text = callerName
        callerLabel.textColor = KQColor.callInk
        callerLabel.textAlignment = .center
        callerLabel.font = KQFont.font(.callName)
        callerLabel.adjustsFontForContentSizeCategory = true
        callerLabel.numberOfLines = 2
        callerLabel.accessibilityTraits = UIAccessibilityTraitHeader

        infoLabel = UILabel()
        infoLabel.textColor = KQColor.callInk2
        infoLabel.textAlignment = .center
        infoLabel.numberOfLines = 0
        applyInfoFont()

        titleLine = UIStackView(arrangedSubviews: [callerLabel, infoLabel])
        head.addArrangedSubview(titleLine)
        head.addArrangedSubview(linkChip)

        // R9, KHANDAQ (redesign v2, C07): 24 between the tile and the name, as the kit spaces them; the
        // others follow the place of the head (applyHeadStyle).
        head.setCustomSpacing(KQSpace.x24, after: personTile)
    }

    func installConstraints() {
        topBar.snp.makeConstraints {
            // The stored constraint hides the bar with the head during a video call.
            topBarTopConstraint = $0.top.equalTo(view.safeAreaLayoutGuide).constraint
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide)
        }
        topContainer.snp.makeConstraints {
            // Under the top bar; the stored constraint hides the head during a video call by moving it above
            // the screen.
            topContainerTopConstraint = $0.top.equalTo(view.safeAreaLayoutGuide).offset(CallBaseController.headTopOffset).constraint
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide).inset(KQSpace.x24)
        }
        // On a phone on its side the group needs nearly all the height above the row: it may reach the
        // top bar and keeps 16 above the row. Short of room it leaves the middle first; then the tile
        // gives way, not the words.
        headCentreConstraints = topContainer.snp.prepareConstraints {
            $0.centerY.equalTo(headArea).priority(.medium)
            $0.top.greaterThanOrEqualTo(headArea)
            $0.bottom.lessThanOrEqualTo(headArea).offset(-KQSpace.x16)
        }

        headArea.snp.makeConstraints {
            $0.top.equalTo(topBar.snp.bottom)
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide)
            headAreaBottomConstraint = $0.bottom.equalTo(view.safeAreaLayoutGuide).constraint
        }

        personTile.snp.makeConstraints {
            personTileSideConstraint = $0.size.equalTo(AirCallStage.avatarMax).priority(700).constraint
            $0.width.equalTo(personTile.snp.height)
        }
        personTile.setContentCompressionResistancePriority(.defaultLow, for: .vertical)
        personTile.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)

        for part in [titleLine!, callerLabel!, infoLabel!, linkChip] as [UIView] {
            part.snp.makeConstraints {
                $0.width.lessThanOrEqualToSuperview()
            }
        }
        callerLabel.setContentCompressionResistancePriority(UILayoutPriority(rawValue: 999), for: .vertical)
        infoLabel.setContentCompressionResistancePriority(UILayoutPriority(rawValue: 999), for: .vertical)
        // On one line the name gives way first, so the timer keeps its room beside it.
        callerLabel.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        infoLabel.setContentCompressionResistancePriority(.required, for: .horizontal)
        infoLabel.setContentHuggingPriority(.required, for: .horizontal)
    }

    func applyHeadPlacement() {
        personTile.isHidden = !centresHead
        linkChip.isBare = centresHead
        if centresHead {
            topContainerTopConstraint.deactivate()
            headCentreConstraints.forEach { $0.activate() }
        }
        else {
            headCentreConstraints.forEach { $0.deactivate() }
            topContainerTopConstraint.activate()
        }
        applyHeadStyle()
    }

    /// KHANDAQ (redesign v2, C07): in the middle the name and the state on two lines in the call's own
    /// styles, centred, the link 14 under them; at the top start of the video card the name in the body
    /// size at 600 and the state in the body size, call-ink, on one line 6 apart, the link 6 under them.
    func applyHeadStyle() {
        guard let head = topContainer as? UIStackView else {
            return
        }
        let onCard = !centresHead
        head.alignment = onCard ? .leading : .center
        titleLine.axis = onCard ? .horizontal : .vertical
        titleLine.alignment = onCard ? .firstBaseline : .center
        titleLine.spacing = onCard ? KQSpace.x6 : KQSpace.x10
        head.setCustomSpacing(onCard ? KQSpace.x6 : KQSpace.x14, after: titleLine)

        callerLabel.font = onCard ? KQFont.font(.body, weight: 600) : KQFont.font(.callName)
        callerLabel.numberOfLines = onCard ? 1 : 2
        callerLabel.textAlignment = onCard ? .natural : .center
        infoLabel.numberOfLines = onCard ? 1 : 0
        infoLabel.textAlignment = onCard ? .natural : .center
        infoLabel.textColor = onCard ? KQColor.callInk : KQColor.callInk2
        applyInfoFont()
    }

    func applyPerson() {
        let tile = person?.tile ?? .person(initials: AirInitials.from(callerName), tone: AirTone.index(for: callerName))
        personTile.configure(style: tile, photo: person?.photo)
    }

    /// R8: `fixed-black` at 50 %, a blur of 4 and 1 pt down; the radius of a layer shadow is half the blur.
    func applyHeadShadow() {
        for label in [callerLabel!, infoLabel!] {
            label.layer.shadowColor = label.airCGColor(KQColor.fixedBlack)
            label.layer.shadowOpacity = headOverVideo ? 0.5 : 0
            label.layer.shadowRadius = KQSpace.x4 / 2
            label.layer.shadowOffset = CGSize(width: 0, height: 1)
        }
    }

    func applyInfoFont() {
        // KHANDAQ (redesign v2, C07): a word and the timer in the call's state style in the middle, in the
        // body size on the video card, the timer in tabular figures.
        let font = centresHead ? KQFont.font(.callState) : KQFont.font(.body)
        infoLabel.font = infoIsTimer ? KQFont.tabular(font) : font
    }

    func applyLink() {
        guard let link = link else {
            linkChip.isHidden = true
            return
        }
        linkChip.isHidden = false
        linkChip.configure(link)
    }
}
