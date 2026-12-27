// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVKit
import UIKit

/**
 KHANDAQ (CALL-04, docs/CALL-ON-TOP.md section 2): when a call stays on the screen over other programs. On iOS a video
 call shrinks into the system's picture in picture when Khandaq leaves the screen; an audio call in the background is
 the system's call bar (CallKit), not a window of ours. The cases are tools/call-on-top/call_on_top_vectors.json, which
 the desktop's small window shares (Air::CallOnTop::shows).
 */
enum AirCallOnTop {
    /// The call the picture follows.
    enum Call: String {
        case none
        /// Theirs rings for us.
        case theirs
        /// Ours rings on their side.
        case ours
        /// It is on.
        case on
        /// We wait for them to come online, to call (CALL-02).
        case waiting
    }

    /// What section 2 of the contract reads on iOS.
    struct Scene: Equatable {
        var call: Call = .none
        /// Their video comes or our camera is on; for ours that rings, it started with video.
        var video = false
        /// Khandaq is on the screen.
        var appInFront = true
        /// The lock is up.
        var locked = false
        /// Settings > Calls > Keep the call on top.
        var enabled = true
        /// The device has picture in picture (AVPictureInPictureController.isPictureInPictureSupported).
        var systemCan = true
    }

    /// Whether the call stands in picture in picture in `scene`.
    static func pictureInPicture(_ scene: Scene) -> Bool {
        let callOn = scene.call == .on || scene.call == .ours
        return callOn && scene.video && !scene.appInFront && !scene.locked && scene.enabled && scene.systemCan
    }
}

extension AirCallOnTop {
    /// Settings > Calls > Keep the call on top, on by default: a setting of the device, as the desktop keeps it in the
    /// computer's khandaq.ini.
    static let enabledKey = "KhandaqKeepCallOnTop"

    /// Where the setting is kept: the app's defaults, or a test's.
    static var defaults = UserDefaults.standard

    static func enabled(_ defaults: UserDefaults = AirCallOnTop.defaults) -> Bool {
        return defaults.object(forKey: enabledKey) as? Bool ?? true
    }

    /// What the tests say of the lock, in place of the lock screen.
    static var lockedForTests: Bool?

    /// The lock is up: it asks for the PIN or reads biometrics (PinAuthorizationCoordinator.isLockUp; during a call the
    /// lock waits for the call's end, DESIGN-spaces.md 13.1). The cover of a call is not the lock up (task 53, I1;
    /// CALL-ON-TOP.md 8.1): the call stays in picture in picture under it.
    static var locked: Bool {
        return lockedForTests ?? PinAuthorizationCoordinator.isLockUp
    }

    /// What the tests say of the device, in place of the system (the simulator has no picture in picture).
    static var systemCanForTests: Bool?

    /// The process hosts the unit tests (SessionAutoLogin.isTestHost).
    static let isTestHost = SessionAutoLogin.isTestHost(arguments: ProcessInfo.processInfo.arguments,
                                                        environment: ProcessInfo.processInfo.environment)

    /// How the device is asked whether it has picture in picture: AVKit, or a test that counts the questions.
    static var askSystem: () -> Bool = AVPictureInPictureController.isPictureInPictureSupported

    /// The device has picture in picture: as a test says; else none on the test host, where AVKit is not asked; else
    /// as AVKit says. Asked on the test host (each call screen asks as it loads), it left the preview of
    /// CallSelfViewScreenTest on its side after the test's made-up return from the background, in every full run of
    /// the call and settings classes; without the question those runs pass.
    static var systemCan: Bool {
        if let said = systemCanForTests {
            return said
        }
        return !isTestHost && askSystem()
    }
}

/**
 KHANDAQ (CALL-04, docs/CALL-ON-TOP.md section 8): what the system's picture in picture shows of a video call: their
 video, filling it; until it comes and while they send none, their tile on the ground of the call screens with their
 name, and "Calling" under it while ours rings. It takes no touches: the system draws its own buttons over it.
 KHANDAQ (redesign v2, C07): on call-ground, the tile with the corners and the letters of the call screen's (shares
 of its side), the name in the label size at 600 in call-ink, "Calling" in call-ink-2.
 */
@available(iOS 15.0, *)
final class AirCallPictureContent: AVPictureInPictureVideoCallViewController {
    static let tileSide: CGFloat = 64

    private let tile: AirTileView = {
        let tile = AirTileView(side: AirCallPictureContent.tileSide, initialsFont: KQFont.font(.heading),
                               cornerRadius: KQRadius.control)
        tile.sideShares = (corner: AirCallStage.avatarCornerShare, initials: AirCallStage.avatarInitialsShare)
        return tile
    }()
    private let nameLabel = UILabel()
    private let stateLabel = UILabel()
    private let person = UIStackView()
    /// Their video while picture in picture shows it: the call screen's feed, lent until it ends.
    private(set) var feed: UIView?

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.callGround
        for label in [nameLabel, stateLabel] {
            label.textAlignment = .center
            label.numberOfLines = 1
            label.lineBreakMode = .byTruncatingTail
        }
        nameLabel.textColor = KQColor.callInk
        nameLabel.font = KQFont.font(.label, weight: 600)
        stateLabel.textColor = KQColor.callInk2
        stateLabel.font = KQFont.font(.caption)
        person.axis = .vertical
        person.alignment = .center
        person.spacing = KQSpace.x8
        person.addArrangedSubview(tile)
        person.addArrangedSubview(nameLabel)
        person.addArrangedSubview(stateLabel)
        view.addSubview(person)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        feed?.frame = view.bounds
        let width = max(0, view.bounds.width - 2 * KQSpace.x8)
        let size = person.systemLayoutSizeFitting(CGSize(width: width, height: UILayoutFittingCompressedSize.height))
        person.frame = CGRect(x: (view.bounds.width - width) / 2, y: (view.bounds.height - size.height) / 2,
                              width: width, height: size.height)
    }

    /// Their video, or none: the person shows while there is none.
    func show(feed newFeed: UIView?) {
        guard newFeed !== feed else {
            return
        }
        if let old = feed, old.superview === view {
            old.removeFromSuperview()
        }
        feed = newFeed
        if let newFeed = newFeed {
            view.insertSubview(newFeed, at: 0)
            newFeed.frame = view.bounds
        }
        person.isHidden = newFeed != nil
        view.setNeedsLayout()
    }

    /// The person and what the call is doing, as the call screen shows them.
    func show(person callPerson: AirCallPerson?, name: String, calling: Bool) {
        _ = view
        let style = callPerson?.tile ?? .person(initials: AirInitials.from(name), tone: AirTone.index(for: name))
        tile.configure(style: style, photo: callPerson?.photo)
        nameLabel.text = name
        stateLabel.text = calling ? String(localized: "air_call_calling") : nil
        stateLabel.isHidden = !calling
        view.setNeedsLayout()
    }
}

/// KHANDAQ (CALL-04): what AirCallPicture asks of the system's picture in picture (AVPictureInPictureController), so
/// that a test can give a made-up one: the simulator has none (isPictureInPictureSupported is false there).
protocol AirCallPictureController: AnyObject {
    /// It starts by itself as Khandaq leaves the screen (canStartPictureInPictureAutomaticallyFromInline).
    var startsAutomatically: Bool { get set }
    /// It shows the call now.
    var isActive: Bool { get }
    /// It may start now, from the screen (isPictureInPicturePossible): the minimise of the call screen asks it.
    var canStart: Bool { get }
    /// It starts now (the minimise of the call screen, W6).
    func start()
    /// It goes.
    func stop()
    /// The content of the call goes with the call (contentSource set to nil).
    func dropContent()
}

/**
 KHANDAQ (CALL-04, docs/CALL-ON-TOP.md sections 2 and 8): the system's picture in picture of the call screen. It starts
 by itself as Khandaq leaves the screen while the rule (AirCallOnTop.pictureInPicture) holds for the scene, stops when
 it no longer holds (the setting turned off, the lock up), goes with its content when the call ends, and a tap on it
 brings the call screen back (the system). Their video is lent to it while it shows and given back after.
 */
@available(iOS 15.0, *)
final class AirCallPicture {
    let content = AirCallPictureContent()
    private(set) var controller: AirCallPictureController?
    /// The call screen's feed, taken from its stage as picture in picture starts.
    var takeFeed: (() -> UIView?)?
    /// The feed back to the call screen's stage as picture in picture stops.
    var giveFeedBack: ((UIView?) -> Void)?

    /// What the rule reads. As picture in picture only starts from the background, Khandaq is out of the screen in it.
    var scene = AirCallOnTop.Scene() {
        didSet {
            apply()
        }
    }

    var isActive: Bool {
        return controller?.isActive ?? false
    }

    /// KHANDAQ (redesign v2, C07; W6, parity with Android): told as picture in picture shows the call (the minimise of
    /// the call screen hides the screen then), and as it goes, by a tap on it or its close (the screen comes back).
    var onStarted: (() -> Void)?
    var onStopped: (() -> Void)?

    /// Whether the call screen's minimise may start it now: the rule as Khandaq would leave the screen, and the
    /// system's word that it may start.
    var canMinimise: Bool {
        guard let controller = controller else {
            return false
        }
        return shownWhenLeaving && controller.canStart
    }

    /// The minimise of the call screen: picture in picture now, as leaving the screen would start it.
    func minimise() {
        guard canMinimise, let controller = controller, !controller.isActive else {
            return
        }
        controller.start()
    }

    /// The controller a call screen's picture takes for its view: the system's, or a test's made-up one.
    static var makeController: (UIView, AirCallPicture) -> AirCallPictureController? = { source, picture in
        return AirCallSystemPicture.make(source: source, for: picture)
    }

    /// `makeController` gives the controller of the system (AirCallSystemPicture), or a made-up one in a test.
    init(makeController: (AirCallPicture) -> AirCallPictureController?) {
        controller = makeController(self)
        apply()
    }

    /// The scene as Khandaq leaves the screen.
    var shownWhenLeaving: Bool {
        var leaving = scene
        leaving.appInFront = false
        return AirCallOnTop.pictureInPicture(leaving)
    }

    private func apply() {
        guard let controller = controller else {
            return
        }
        let shown = shownWhenLeaving
        controller.startsAutomatically = shown
        if controller.isActive && !shown {
            controller.stop()
        }
    }

    /// The call ended: picture in picture goes, and the call's content with it (AVPictureInPictureController
    /// _VideoCallSupport.h: the content source of a video call only while the call is on).
    func end() {
        // The call goes: nothing brings its screen back.
        onStarted = nil
        onStopped = nil
        guard let controller = controller else {
            return
        }
        controller.startsAutomatically = false
        if controller.isActive {
            controller.stop()
        }
        else {
            content.show(feed: nil)
        }
        controller.dropContent()
        self.controller = nil
    }

    /// Picture in picture starts: their video goes into it.
    func willStart() {
        content.show(feed: takeFeed?())
    }

    /// Picture in picture shows the call.
    func didStart() {
        onStarted?()
    }

    /// Picture in picture stopped, or did not start: their video back to the call screen, and the screen back.
    func didStop() {
        let feed = content.feed
        content.show(feed: nil)
        giveFeedBack?(feed)
        onStopped?()
    }
}

/// KHANDAQ (CALL-04): the system's picture in picture of a video call (AVPictureInPictureVideoCallViewController,
/// iOS 15), its events told to AirCallPicture.
@available(iOS 15.0, *)
final class AirCallSystemPicture: NSObject, AirCallPictureController, AVPictureInPictureControllerDelegate {
    private let controller: AVPictureInPictureController
    private weak var picture: AirCallPicture?

    /// Nil on a device without picture in picture.
    static func make(source: UIView, for picture: AirCallPicture) -> AirCallPictureController? {
        guard AVPictureInPictureController.isPictureInPictureSupported() else {
            return nil
        }
        return AirCallSystemPicture(source: source, picture: picture)
    }

    private init(source: UIView, picture: AirCallPicture) {
        let contentSource = AVPictureInPictureController.ContentSource(activeVideoCallSourceView: source,
                                                                       contentViewController: picture.content)
        controller = AVPictureInPictureController(contentSource: contentSource)
        self.picture = picture
        super.init()
        controller.delegate = self
    }

    var startsAutomatically: Bool {
        get {
            return controller.canStartPictureInPictureAutomaticallyFromInline
        }
        set {
            controller.canStartPictureInPictureAutomaticallyFromInline = newValue
        }
    }

    var isActive: Bool {
        return controller.isPictureInPictureActive
    }

    var canStart: Bool {
        return controller.isPictureInPicturePossible
    }

    func start() {
        controller.startPictureInPicture()
    }

    func stop() {
        controller.stopPictureInPicture()
    }

    func dropContent() {
        controller.contentSource = nil
    }

    // MARK: - AVPictureInPictureControllerDelegate

    func pictureInPictureControllerWillStartPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        picture?.willStart()
    }

    func pictureInPictureControllerDidStartPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        picture?.didStart()
    }

    func pictureInPictureControllerDidStopPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        picture?.didStop()
    }

    func picture(_ pictureInPictureController: AVPictureInPictureController,
                 failedToStartPictureInPictureWithError error: Error) {
        picture?.didStop()
    }

    func picture(_ pictureInPictureController: AVPictureInPictureController,
                 restoreUserInterfaceForPictureInPictureStopWithCompletionHandler
                 completionHandler: @escaping (Bool) -> Void) {
        completionHandler(true)
    }
}

/**
 KHANDAQ (redesign v2, C07; W6, parity with Android): the minimise of a call screen (the kit's chevron down). A tap starts
 picture in picture; once it shows the call the screen goes and the app shows under it, the call going on; a tap on
 the picture, or its close, brings the screen back while the call goes on. A call that ends meanwhile only lets its
 picture go (AirCallPicture.end): nothing comes back. A second call that comes meanwhile is the coordinator's, one call
 at a time. CallKit and the sound are not touched.
 */
final class AirCallMinimiser {
    /// The call screen is hidden behind picture in picture.
    private(set) var isMinimised = false
    /// Hides the call screen; it stays alive with its call.
    private let hideScreen: () -> Void
    /// Shows the call screen again.
    private let showScreen: () -> Void

    init(hideScreen: @escaping () -> Void, showScreen: @escaping () -> Void) {
        self.hideScreen = hideScreen
        self.showScreen = showScreen
    }

    /// A tap on the minimise: picture in picture now; the screen goes once it shows the call.
    @available(iOS 15.0, *)
    func minimise(_ picture: AirCallPicture) {
        guard !isMinimised, picture.canMinimise else {
            return
        }
        picture.onStarted = { [weak self] in
            self?.pictureShows()
        }
        picture.onStopped = { [weak self, weak picture] in
            picture?.onStarted = nil
            picture?.onStopped = nil
            self?.pictureWent()
        }
        picture.minimise()
    }

    private func pictureShows() {
        guard !isMinimised else {
            return
        }
        isMinimised = true
        hideScreen()
    }

    /// Picture in picture went: a tap on it or its close; the screen comes back.
    private func pictureWent() {
        guard isMinimised else {
            return
        }
        isMinimised = false
        showScreen()
    }

    /// The call ended: nothing comes back.
    func callEnded() {
        isMinimised = false
    }
}
