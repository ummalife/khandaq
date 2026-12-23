// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import SnapKit

/// The window of the in-app band (redesign stage 3, E22), above the app's windows and under the PIN
/// lock. Since the app adopted scenes a window made from a frame belongs to no scene, so nothing in
/// this one ever showed (neither the connection pill nor the banners); it joins the app's scene and
/// takes the app's theme. It is up only while a band shows, so that it never decides the look of the
/// status bar over the screen under it, and touches outside the band go to the app.
final class NotificationWindow: UIWindow {
    /// How long a band stays when nobody touches it.
    static let bandSeconds: TimeInterval = 4.5

    /// The states the session reports for the connection pill, which E4 retired: our node is told by
    /// the line under the name on the Air screen and by the hint under the message field.
    enum ConnectionPillState {
        case connecting
        case connected
        case offline
        case degraded
        case stable
    }

    private var bannerView: NotificationBannerView?
    private var bannerDismissTimer: Timer?
    /// KHANDAQ (APP-13, DESIGN-spaces.md 7.1): the band that came down while a lock was up, whose words wait for the
    /// last lock to go.
    private weak var heldBanner: NotificationBannerView?
    private var lockWatch: NSObjectProtocol?

    /// KHANDAQ (APP-13, docs/SPOKEN.md section 5): what the band tells a screen reader goes through here; the tests
    /// listen.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }

    init() {
        super.init(frame: UIScreen.main.bounds)

        windowLevel = UIWindowLevelStatusBar + 500
        backgroundColor = .clear
        windowScene = AppDelegate.shared.window?.windowScene
            ?? UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        // The band resolves the design tokens in the app's theme, not only the system's.
        overrideUserInterfaceStyle = ThemeAppearance.windowInterfaceStyle
        AppLanguage.applyDirection(to: self)
        isHidden = true

        let root = UIViewController()
        root.view = ViewPassingGestures()
        root.view.backgroundColor = .clear
        rootViewController = root

        lockWatch = NotificationCenter.default.addObserver(forName: .khandaqLockCoverDidChange, object: nil,
                                                           queue: nil) { [weak self] _ in
            self?.sayHeldWords()
        }
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    deinit {
        if let watch = lockWatch {
            NotificationCenter.default.removeObserver(watch)
        }
    }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        for subview in subviews {
            let converted = convert(point, to: subview)

            if subview.hitTest(converted, with: event) != nil {
                return true
            }
        }

        return false
    }

    // MARK: - In-app band

    /// Shows a band in place of the one up now. `tile` nil shows the words alone; `hint` says what a tap
    /// opens. It leaves by itself after `seconds` (a test holds one up longer, as AirToast.show).
    func showBanner(title: String, body: String, tile: AirTileView.Style?, photo: UIImage?, hint: String,
                    seconds: TimeInterval = NotificationWindow.bandSeconds, onTap: @escaping () -> Void) {
        dismissBanner(animated: false)
        // KHANDAQ (DESIGN-spaces.md 7.1): a band that comes while a lock is up stays under it for a screen reader too,
        // until the lock goes (PinAuthorizationCoordinator.windowsUnderLock).
        accessibilityElementsHidden = PinAuthorizationCoordinator.isLockScreenShown
        isHidden = false

        let banner = NotificationBannerView(title: title, body: body, tile: tile, photo: photo, hint: hint)
        banner.onTap = { [weak self] in
            self?.dismissBanner(animated: true)
            onTap()
        }
        banner.onDismiss = { [weak self] in
            self?.dismissBanner(animated: true)
        }
        addSubview(banner)

        // KHANDAQ (redesign v2, C12; main, 17.12.2026): under the screen's top bar, which stays in sight, and never
        // above the safe area, which this window learns once it is up: the higher of the two places that clear both.
        let barBottom = lowestBarBottom(over: appWindows())
        banner.snp.makeConstraints {
            $0.top.greaterThanOrEqualTo(self.safeAreaLayoutGuide.snp.top).offset(KQSpace.x8)
            $0.top.greaterThanOrEqualTo(self).offset(barBottom + KQSpace.x8)
            $0.top.equalTo(self).priority(.low)
            $0.leading.equalTo(self.safeAreaLayoutGuide).offset(KQSpace.x12)
            $0.trailing.equalTo(self.safeAreaLayoutGuide).offset(-KQSpace.x12)
        }

        bannerView = banner

        // It comes down from above the top of the screen.
        layoutIfNeeded()
        banner.transform = CGAffineTransform(translationX: 0, y: -(banner.frame.maxY + KQSpace.x20))
        UIView.animate(withDuration: KQMotion.duration(KQMotion.layout), delay: 0, options: .curveEaseOut, animations: {
            banner.transform = .identity
        }, completion: { [weak self] _ in
            self?.sayCame(banner)
        })

        bannerDismissTimer?.invalidate()
        bannerDismissTimer = Timer.scheduledTimer(withTimeInterval: seconds, repeats: false) { [weak self] _ in
            self?.dismissBanner(animated: true)
        }
    }

    /**
     KHANDAQ (APP-13, docs/SPOKEN.md sections 4 and 5; Android AirBandView.sayCome): the band came down and stands in
     sight, and a screen reader hears its words once: the sender and then the text, with the comma of the language, as
     the band is read. After what it is saying, never over it, as a polite live region on Android: the band is a change
     of the other side. A band that another took the place of on its way down, or that was put away on its way, says
     nothing; the same words in a band of their own are said again. Under a lock the words wait for the last lock to go
     (DESIGN-spaces.md 7.1), and are said then if the band still shows.
     */
    private func sayCame(_ banner: NotificationBannerView) {
        guard bannerView === banner else {
            return
        }
        if PinAuthorizationCoordinator.isUnderLock(self) {
            heldBanner = banner
            return
        }
        say(banner)
    }

    /// The band that came down under a lock says its words once the last lock goes, if it still shows.
    private func sayHeldWords() {
        guard !PinAuthorizationCoordinator.isLockScreenShown, let banner = heldBanner else {
            return
        }
        heldBanner = nil
        guard bannerView === banner, !isHidden else {
            return
        }
        say(banner)
    }

    /// The one place the band speaks: its words, queued after what VoiceOver is saying.
    private func say(_ banner: NotificationBannerView) {
        guard let words = banner.accessibilityLabel, !words.isEmpty else {
            return
        }
        NotificationWindow.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(words))
    }

    /// KHANDAQ (redesign v2, C12; main, 17.12.2026; Android AirBand.underTopBar): where the band's top may start in
    /// this window: under the lowest navigation bar the app shows in the upper third of the screen, as the kit's banner
    /// stands under the conversation's bar, so the bar stays in sight; never above the safe area, and under it where
    /// no bar shows. A bar that is hidden (a search folded it, a screen without one) counts for nothing.
    func bandTop(over windows: [UIWindow]) -> CGFloat {
        return max(safeAreaInsets.top, lowestBarBottom(over: windows))
    }

    /// The bottom, in this window, of the lowest navigation bar shown in `windows` in the upper third of the screen;
    /// 0 if none.
    private func lowestBarBottom(over windows: [UIWindow]) -> CGFloat {
        let reach = bounds.height / 3
        return windows.filter { !$0.isHidden }.reduce(0) { max($0, lowestBarBottom(in: $1, reach: reach)) }
    }

    /// The app's windows under this one, whose bars the band stands under.
    private func appWindows() -> [UIWindow] {
        let windows = windowScene?.windows ?? AppDelegate.shared.window.map { [$0] } ?? []
        return windows.filter { $0 !== self && $0.windowLevel < windowLevel }
    }

    /// The bottom, in this window, of the lowest navigation bar shown in `view` whose top is above `reach`; 0 if none.
    private func lowestBarBottom(in view: UIView, reach: CGFloat) -> CGFloat {
        guard !view.isHidden, view.alpha > 0.01 else {
            return 0
        }
        if let bar = view as? UINavigationBar {
            guard let screen = bar.window?.screen, bar.bounds.width > 0, bar.bounds.height > 0 else {
                return 0
            }
            // Across windows through the screen's space: the bar is in the app's window, the band in this one.
            let frame = convert(bar.convert(bar.bounds, to: screen.coordinateSpace), from: screen.coordinateSpace)
            return frame.minY < reach ? frame.maxY : 0
        }
        return view.subviews.reduce(0) { max($0, lowestBarBottom(in: $1, reach: reach)) }
    }

    func dismissBanner(animated: Bool) {
        bannerDismissTimer?.invalidate()
        bannerDismissTimer = nil

        guard let banner = bannerView else {
            return
        }
        bannerView = nil

        let removal = { [weak self] in
            banner.removeFromSuperview()
            // Hidden again unless the next band already took its place.
            if let self = self, self.bannerView == nil {
                self.isHidden = true
            }
        }

        guard animated else {
            removal()
            return
        }

        UIView.animate(withDuration: KQMotion.duration(KQMotion.state), delay: 0, options: .curveEaseIn, animations: {
            banner.transform = CGAffineTransform(translationX: 0, y: -(banner.frame.maxY + KQSpace.x20))
            banner.alpha = 0.0
        }, completion: { _ in
            removal()
        })
    }
}

/// The band an incoming message, request or invitation comes as while the app is open (E22): under the
/// screen's top bar (redesign v2, C12; under the safe area where none shows), the tile the Air screen shows for the
/// chat, the sender and then the text. A tap opens what it tells of;
/// the close at its end, a swipe up (or the VoiceOver escape and its action Close) put it away, and it leaves by itself.
/// KHANDAQ (redesign v2, C12, the kit's .km-banner; Android AirBandView): a card of the surface at the phone card's
/// radius with the kit's hairline, still lifted by its shadow, the tile of a row (44) with its corners at 34 % of its
/// side, the words at the label's size (the chat at 600, then "sender: text" in the second ink), the close (44) at the
/// end. One element for VoiceOver, as before: a button named by its words, with the close as an action of it.
final class NotificationBannerView: UIView, UIGestureRecognizerDelegate {
    var onTap: (() -> Void)?
    var onDismiss: (() -> Void)?

    /// The close at the end of the band.
    let closeButton = AirIconButton(icon: "x", label: String(localized: "own_name_banner_close"))

    init(title: String, body: String, tile: AirTileView.Style?, photo: UIImage?, hint: String) {
        super.init(frame: .zero)
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityIdentifier = "air.banner"
        accessibilityLabel = [title, body].filter { !$0.isEmpty }.joined(separator: SpokenJoin.current.parts)
        accessibilityHint = hint
        accessibilityCustomActions = [UIAccessibilityCustomAction(name: String(localized: "own_name_banner_close")) { [weak self] _ in
            self?.onDismiss?()
            return true
        }]

        let backdrop = UIView()
        backdrop.backgroundColor = KQColor.surface
        backdrop.layer.cornerRadius = KQRadius.cardPhone
        backdrop.layer.cornerCurve = .continuous
        backdrop.layer.borderWidth = KQStroke.hairline
        backdrop.layer.masksToBounds = true
        backdrop.isUserInteractionEnabled = false
        self.backdrop = backdrop
        addSubview(backdrop)

        // Lifted off the screen under it by a shadow, and drawn round by the kit's hairline.
        layer.cornerRadius = KQRadius.cardPhone
        layer.shadowColor = UIColor.black.cgColor
        layer.shadowOpacity = 0.18
        layer.shadowRadius = KQSpace.x12
        layer.shadowOffset = CGSize(width: 0, height: KQSpace.x4)

        let tileView = AirTileView(side: KQSize.tileRow, initialsFont: KQFont.font(.label, weight: 600),
                                   cornerRadius: KQSize.tileRow * KQRatio.avatarCorner)
        if let tile = tile {
            tileView.configure(style: tile, photo: photo)
        }
        tileView.isHidden = tile == nil
        addSubview(tileView)

        let titleLabel = UILabel()
        titleLabel.text = title
        titleLabel.font = KQFont.font(.label, weight: 600)
        titleLabel.adjustsFontForContentSizeCategory = true
        titleLabel.textColor = KQColor.ink
        titleLabel.numberOfLines = 1
        addSubview(titleLabel)

        let bodyLabel = UILabel()
        bodyLabel.text = body
        bodyLabel.font = KQFont.font(.label, weight: 400)
        bodyLabel.adjustsFontForContentSizeCategory = true
        bodyLabel.textColor = KQColor.ink2
        bodyLabel.numberOfLines = 2
        bodyLabel.isHidden = body.isEmpty
        addSubview(bodyLabel)

        // Not read on its own: the band is one element, and Close is its action (accessibilityCustomActions).
        closeButton.isAccessibilityElement = false
        closeButton.accessibilityIdentifier = "air.banner.close"
        closeButton.addTarget(self, action: #selector(closeTapped), for: .touchUpInside)
        addSubview(closeButton)

        backdrop.snp.makeConstraints {
            $0.edges.equalToSuperview()
        }

        tileView.snp.makeConstraints {
            $0.leading.equalToSuperview().offset(KQSpace.x12)
            $0.centerY.equalToSuperview()
            $0.size.equalTo(KQSize.tileRow)
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x12)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x12)
        }

        closeButton.snp.makeConstraints {
            $0.trailing.equalToSuperview().offset(-KQSpace.x4)
            $0.centerY.equalToSuperview()
            $0.top.greaterThanOrEqualToSuperview().offset(KQSpace.x4)
            $0.bottom.lessThanOrEqualToSuperview().offset(-KQSpace.x4)
        }

        titleLabel.snp.makeConstraints {
            if tile == nil {
                $0.leading.equalToSuperview().offset(KQSpace.x16)
            }
            else {
                $0.leading.equalTo(tileView.snp.trailing).offset(KQSpace.x12)
            }
            $0.trailing.equalTo(closeButton.snp.leading).offset(-KQSpace.x4)
            $0.top.equalToSuperview().offset(KQSpace.x12)
        }

        bodyLabel.snp.makeConstraints {
            $0.leading.equalTo(titleLabel)
            $0.trailing.equalTo(titleLabel)
            $0.top.equalTo(titleLabel.snp.bottom).offset(KQSpace.x2)
        }
        // The band ends under the last line it shows.
        let last: UIView = body.isEmpty ? titleLabel : bodyLabel
        last.snp.makeConstraints {
            $0.bottom.equalToSuperview().offset(-KQSpace.x12)
        }

        let tap = UITapGestureRecognizer(target: self, action: #selector(tapped))
        tap.delegate = self
        addGestureRecognizer(tap)

        let pan = UIPanGestureRecognizer(target: self, action: #selector(panned(_:)))
        pan.delegate = self
        addGestureRecognizer(pan)
        applyLine()
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    private weak var backdrop: UIView?

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        applyLine()
    }

    /// The hairline in the line colour of the side in force (a layer takes a colour as it is, not by the traits).
    private func applyLine() {
        backdrop?.layer.borderColor = airCGColor(KQColor.line)
    }

    /// Whether a touch at `point` (in the band) opens what the band tells of: everywhere but on the close.
    func opens(at point: CGPoint) -> Bool {
        return !closeButton.frame.insetBy(dx: -KQSpace.x4, dy: -KQSpace.x4).contains(point)
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        return opens(at: touch.location(in: self))
    }

    override func accessibilityActivate() -> Bool {
        onTap?()
        return true
    }

    override func accessibilityPerformEscape() -> Bool {
        onDismiss?()
        return true
    }

    @objc private func closeTapped() {
        onDismiss?()
    }

    @objc private func tapped() {
        onTap?()
    }

    @objc private func panned(_ gesture: UIPanGestureRecognizer) {
        let translationY = gesture.translation(in: self).y
        switch gesture.state {
            case .changed:
                // Up only.
                transform = CGAffineTransform(translationX: 0, y: min(0, translationY))
            case .ended, .cancelled:
                if translationY < -KQSpace.x20 {
                    onDismiss?()
                }
                else {
                    UIView.animate(withDuration: KQMotion.duration(KQMotion.state)) {
                        self.transform = .identity
                    }
                }
            default:
                break
        }
    }
}
