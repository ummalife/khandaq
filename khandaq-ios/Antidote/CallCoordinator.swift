// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import Foundation
import CallKit

protocol CallCoordinatorDelegate: class {
    /// `ringtone`: the sound the notification of the call rings with, nil where CallKit rings the call.
    func callCoordinator(_ coordinator: CallCoordinator, notifyAboutBackgroundCallFrom caller: String, userInfo: String,
                         ringtone: KhandaqSound?)
    func callCoordinatorDidStartCall(_ coordinator: CallCoordinator)
    func callCoordinatorDidFinishCall(_ coordinator: CallCoordinator)
}

private struct Constants {
    static let DeclineAfterInterval = 1.5
    // KHANDAQ: number of consecutive call-update ticks (~1s each) with NO new video frames before we
    // detach the remote feed. The cumulative frame count never decreases, so we detect a stopped
    // stream by frames no longer arriving — a short grace avoids flicker on a brief network stall.
    static let NoVideoFrameTicksToDetach = 2
}

/// KHANDAQ (APP-13 i25, docs/SPOKEN.md section 5): the call's screen coming over the app.
enum CallScreen {
    /// Told as the call's screen comes over the app, before it shows (CallScreenNavigationController): every live
    /// recording of the field, a circle's or a voice note's, held or hands-free, is dropped with nothing said and
    /// nothing sent, so that the finger lifted to answer sends nothing (ChatInputView); a circle's preview pauses with
    /// no sound and stays (VideoMessageSession).
    static let willShow = Notification.Name("KhandaqCallScreenWillShow")
}

/// KHANDAQ (APP-13 i25, docs/SPOKEN.md section 5): the navigation of the call's screen, over the app as CallCoordinator
/// shows it, at the call's start and again from picture in picture. As it comes it tells the app (CallScreen.willShow).
/// While it stands, VoiceOver reads the call alone: its screens are modal for it (CallBaseController), and the screens
/// under it are out of the reading, each view's own value given back as the screen goes, at the call's end or made
/// small, as VoiceOver leaves only the views beside a modal one and the call's screen stands in a container of its own.
final class CallScreenNavigationController: KhandaqNavigationController {
    /// The views of the screens under the call's screen, out of the reading while it stands, each with the value it
    /// had.
    private var hiddenUnder: [(view: UIView, wasHidden: Bool)] = []

    convenience init(callScreen: CallBaseController) {
        self.init(rootViewController: callScreen)
        modalPresentationStyle = .overCurrentContext
        isNavigationBarHidden = true
        modalTransitionStyle = .crossDissolve
        // KHANDAQ (redesign stage 3, E9): the call screens are dark in both themes, alerts over them too,
        // and the status bar is light over them.
        overrideUserInterfaceStyle = .dark
        modalPresentationCapturesStatusBarAppearance = true
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        NotificationCenter.default.post(name: CallScreen.willShow, object: self)
        hideUnder()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        // A screen under it that holds the call's screen after all, as it stands now, is read again: the call stays
        // read whatever container UIKit gave it.
        for entry in hiddenUnder where view.isDescendant(of: entry.view) {
            entry.view.accessibilityElementsHidden = entry.wasHidden
        }
        hiddenUnder = hiddenUnder.filter { !view.isDescendant(of: $0.view) }
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        showUnder()
    }

    deinit {
        showUnder()
    }

    /// Each screen under this one, the one it is shown over and those under that, out of the reading; a view that holds
    /// the call's screen itself stays read.
    private func hideUnder() {
        guard hiddenUnder.isEmpty else {
            return
        }
        var under = presentingViewController
        while let screen = under {
            if let view = screen.viewIfLoaded, viewIfLoaded?.isDescendant(of: view) != true {
                hiddenUnder.append((view: view, wasHidden: view.accessibilityElementsHidden))
                view.accessibilityElementsHidden = true
            }
            under = screen.presentingViewController
        }
    }

    /// The screens under it read again, each view with the value it had.
    private func showUnder() {
        hiddenUnder.forEach { $0.view.accessibilityElementsHidden = $0.wasHidden }
        hiddenUnder.removeAll()
    }
}

private class ActiveCall {
    var callToken: RLMNotificationToken?

    fileprivate let call: OCTCall
    fileprivate let navigation: UINavigationController

    fileprivate var usingFrontCamera: Bool = true

    // KHANDAQ (sounds, 29.11.2026): what the tones of the call go by (CallTonePolicy), kept here: the row of
    // the call may be gone by the time it ends.
    fileprivate let isOutgoing: Bool
    fileprivate var hasConnected = false
    /// CallKit does not ring this incoming call: the app rings it (CallCoordinator.incomingCallReported).
    fileprivate var appRings = false
    /// The call ended here and played its last tone.
    fileprivate var ended = false
    /// The app rang the call in a session of its own (configureAudioSessionForRinging).
    fileprivate var ringHeldSession = false
    /// KHANDAQ (CALL-04): our call as CallKit carries it; nil for theirs, and where ours do not go through CallKit.
    fileprivate var ourCallKit: OurCallKitCall?
    /// KHANDAQ (redesign v2, C07; W6): the screen of the call hidden behind picture in picture, and back.
    fileprivate var minimiser = AirCallMinimiser(hideScreen: {}, showScreen: {})
    /// KHANDAQ (SEC-05; DESIGN-spaces.md 9.4): the person the call is with, as the screen names them where nothing is
    /// kept, and where the call keeps who calls to itself (CallCoordinator.showCaller).
    fileprivate var callerName = ""
    fileprivate var callerFriend: OCTFriend?
    fileprivate var kept = CallerKept.nowhere

    init(call: OCTCall, navigation: UINavigationController) {
        self.call = call
        self.navigation = navigation
        self.isOutgoing = call.isOutgoing()
    }

    deinit {
        callToken?.invalidate()
    }
}

class CallCoordinator: NSObject {
    weak var delegate: CallCoordinatorDelegate?

    fileprivate let theme: Theme
    fileprivate weak var presentingController: UIViewController!
    fileprivate weak var submanagerCalls: OCTSubmanagerCalls!
    /// KHANDAQ (NOT-03, docs/WAKE.md W10): our call to the chat started; the session wakes their phone once.
    var callStarted: ((OCTChat) -> Void)?
    fileprivate weak var submanagerObjects: OCTSubmanagerObjects!
    fileprivate var providerdelegate: ProviderDelegate!

    fileprivate let audioPlayer = AudioPlayer()
    /// The calls of the phone, and ours that CallKit has.
    fileprivate let callObserver = CXCallObserver()

    fileprivate var incomingCallKitUUID: UUID?
    fileprivate var preferredAnswerVideo: Bool?
    fileprivate var toxAnswerInProgress = false
    fileprivate var toxAnswerCompleted = false
    /// KHANDAQ (task 10, power P9): configureAudioSessionForAnswer took the session up, and it has not gone since.
    fileprivate var callSessionTakenUp = false

    // KHANDAQ: track remote-video liveness by frame-count delta (see activeCallWasUpdated).
    fileprivate var lastReceivedVideoFrameCount = 0
    fileprivate var noNewVideoFrameTicks = Constants.NoVideoFrameTicksToDetach

    // KHANDAQ: the speaker default (on for video, earpiece for audio) is applied ONCE per call, not on
    // every update tick — otherwise the user's manual speaker toggle was clobbered ~1s later.
    fileprivate var appliedInitialSpeakerRoute = false

    fileprivate var activeCall: ActiveCall? {
        didSet {
            switch (oldValue, activeCall) {
                case (.none, .some):
                    // KHANDAQ: fresh call — reset remote-video frame tracking so a previous call's
                    // cumulative count doesn't leave the feed attached (last frame frozen) on this one.
                    lastReceivedVideoFrameCount = 0
                    noNewVideoFrameTicks = Constants.NoVideoFrameTicksToDetach
                    appliedInitialSpeakerRoute = false
                    // KHANDAQ (sounds, 29.11.2026): during a call no chat sound plays (docs/SOUNDS.md, rule 6).
                    AlertAudioPlayer.shared.isKhandaqCallActive = true
                    delegate?.callCoordinatorDidStartCall(self)
                case (.some, .none):
                    AlertAudioPlayer.shared.isKhandaqCallActive = false
                    delegate?.callCoordinatorDidFinishCall(self)
                default:
                    break
            }
        }
    }

    init(theme: Theme, presentingController: UIViewController, submanagerCalls: OCTSubmanagerCalls, submanagerObjects: OCTSubmanagerObjects) {
        self.theme = theme
        self.presentingController = presentingController
        self.submanagerCalls = submanagerCalls
        self.submanagerObjects = submanagerObjects

        super.init()

        // CALL:
        print("cc:controler:init:01")

        submanagerCalls.delegate = self

        NotificationCenter.default.addObserver(self, selector: #selector(CallCoordinator.applicationDidBecomeActive), name: NSNotification.Name.UIApplicationDidBecomeActive, object: nil)
        // KHANDAQ (SEC-05; DESIGN-spaces.md 9.4): the call screen names who calls again as the app's lock comes or
        // goes.
        NotificationCenter.default.addObserver(self, selector: #selector(CallCoordinator.lockCoverDidChange),
                                               name: .khandaqLockCoverDidChange, object: nil)
    }

    deinit {
        // A call that was on when the session went no longer keeps the chat sounds quiet.
        AlertAudioPlayer.shared.isKhandaqCallActive = false
    }

    func callToChat(_ chat: OCTChat, enableVideo: Bool) {

        // CALL:
        print("cc:controler:callToChat:01")

        ensureMicrophonePermission { [weak self] granted in
            guard let self = self else { return }
            guard granted else {
                // KHANDAQ (redesign stage 3, E9): without the microphone the call is not started, and
                // the reason is said with the way to the settings. This used to call
                // handleErrorWithType(.callToChat) without an error, whose force unwrap crashed the app.
                AirCallAccess.explain(.microphone, from: self.presentingController)
                return
            }
            // KHANDAQ (#112): a video call also needs camera access. Without this gate the camera was
            // opened blind and AVCaptureDeviceInput failed with a generic "Внутренняя ошибка" when
            // access was denied/not-yet-granted. Request it up front, then start the video call.
            guard enableVideo else {
                self.startCallToChat(chat, enableVideo: false)
                return
            }
            AirCallAccess.requestCamera { [weak self] cameraGranted in
                guard let self = self else { return }
                guard cameraGranted else {
                    // The call can still go with sound alone.
                    AirCallAccess.explain(.camera, from: self.presentingController,
                                          alternative: (String(localized: "air_call_audio_only"), { [weak self] in
                                              self?.startCallToChat(chat, enableVideo: false)
                                          }))
                    return
                }
                self.startCallToChat(chat, enableVideo: true)
            }
        }
    }

    private func startCallToChat(_ chat: OCTChat, enableVideo: Bool) {
        do {
            let call = try submanagerCalls.call(to: chat, enableAudio: true, enableVideo: enableVideo)
            callStarted?(chat)
            // KHANDAQ (CALL-04, docs/CALL-ON-TOP.md 8.1): CallKit carries our call as it carries theirs, and the
            // ringback plays in the session CallKit activates for it (OurCallKitCall).
            let ourCallKit = OurCallKitCall.carriesOurCalls
                ? OurCallKitCall(callManager: AppDelegate.shared.callManager,
                                 providerDelegate: AppDelegate.shared.providerDelegate)
                : nil
            if ourCallKit == nil {
                // KHANDAQ (sounds, 29.11.2026): the ringback plays in the session the call goes on in, to the
                // earpiece or the speaker as the call will, and keeps playing in the background (docs/SOUNDS.md,
                // rules 5 and 6). It used to play in the app's default session, only in front.
                configureAudioSessionForAnswer(enableVideo: enableVideo)
            }
            var nickname = String(localized: "contact_deleted")
            let friend = chat.friends.lastObject() as? OCTFriend

            if let friend = friend {
                nickname = friend.displayName
            }

            let controller = CallActiveController(theme: theme, callerName: nickname)
            controller.delegate = self
            controller.link = AirLinkState(friend: chat.friends.lastObject() as? OCTFriend)
            // KHANDAQ (calls stage, 26.11): their photo or initials on a call without video (R9).
            controller.person = AirCallPerson(name: nickname, friend: chat.friends.lastObject() as? OCTFriend)

            // CALL:
            print("cc:controler:callToChat:02")

            startActiveCallWithCall(call, controller: controller, ourCallKit: ourCallKit)
            let secondSpaceLevel = OpenSpace.current != nil ? UserDefaultsManager().notificationLevel : nil
            let shownName = SpaceCalls.calleeShown(name: nickname, secondSpaceLevel: secondSpaceLevel)
            ourCallKit?.start(calleeKey: friend?.publicKey, name: shownName, video: enableVideo,
                              inRecents: OpenSpace.current == nil) { [weak self, weak ourCallKit] in
                // The call goes on without CallKit, or CallKit activated no session: the ringback plays in a session
                // of the app, as before.
                guard let self = self, let ourCallKit = ourCallKit, self.activeCall?.ourCallKit === ourCallKit else {
                    return
                }
                self.configureAudioSessionForAnswer(enableVideo: enableVideo)
                self.updateCallTones()
            }
        }
        catch let error as NSError {
            handleErrorWithType(.callToChat, error: error)
        }
    }

    func answerIncomingCallWithUserInfo(_ userInfo: String) {

        // CALL:
        print("cc:controler:answerIncomingCallWithUserInfo:01")

        guard let activeCall = activeCall else { return }
        guard activeCall.call.uniqueIdentifier == userInfo else { return }
        guard activeCall.call.status == .ringing else { return }

        answerCall(enableVideo: false)
    }
}

extension CallCoordinator: CoordinatorProtocol {
    func startWithOptions(_ options: CoordinatorOptions?) {
    }
}

extension CallCoordinator: OCTSubmanagerCallDelegate {
    func callSubmanager(_ callSubmanager: OCTSubmanagerCalls!, receive call: OCTCall!, audioEnabled: Bool, videoEnabled: Bool) {
        guard activeCall == nil else {
            // Currently we support only one call at a time
            _ = try? submanagerCalls.send(.cancel, to: call)
            return
        }

        let name = call.caller?.displayName ?? ""
        let callerKey = call.caller?.publicKey

        // KHANDAQ (task 18, I10; SEC-05; DESIGN-spaces.md 9.4): what CallKit and the call screen show of who calls
        // follows the level of the space the call comes to (CallerKept). The main space rings at every level; a call
        // of the open second space at Off does not ring and stays a missed call in its log.
        guard let kept = SpaceCalls.kept(level: UserDefaultsManager().notificationLevel,
                                         secondSpace: OpenSpace.current != nil) else {
            return
        }
        let nickname = kept.callKitNames ? name : String(localized: "air_call_incoming")

        // CALL: start incoming call
        print("cc:controler:incoming_call:01")

        resetCallAnswerState()
        let callKitUUID = UUID()
        incomingCallKitUUID = callKitUUID

        // KHANDAQ (sounds, 29.11.2026): the notification of a call in the background waits for CallKit's
        // answer, which says whether the app rings the call itself (incomingCallReported).
        let callIdentifier: String = call.uniqueIdentifier
        let backgroundTaskIdentifier = UIApplication.shared.beginBackgroundTask(expirationHandler: nil)
        DispatchQueue.main.asyncAfter(wallDeadline: DispatchWallTime.now() + 0.1) {
            // KHANDAQ (names, docs/NAMES.md §6.1, finding I-1): the cleaned local name as the caller's name, an opaque key as
            // the handle.
            AppDelegate.shared.displayIncomingCall(uuid: callKitUUID, callerKey: callerKey, callerName: nickname,
                                                   hasVideo: videoEnabled) { [weak self] error in
                DispatchQueue.main.async {
                    self?.incomingCallReported(callIdentifier, caller: nickname, callKitError: error)
                    UIApplication.shared.endBackgroundTask(backgroundTaskIdentifier)
                }
            }
        }

        // KHANDAQ (SEC-05): the screen is given the person; it shows them as the call keeps them (showCaller).
        let controller = CallIncomingController(theme: theme, callerName: name)
        controller.delegate = self
        controller.link = AirLinkState(friend: call.caller)
        // KHANDAQ (redesign v2, C07): their photo or initials in the middle, as the call shows them once answered.
        controller.person = AirCallPerson(name: name, friend: call.caller)

        startActiveCallWithCall(call, controller: controller, kept: kept)

        print("cc:controler:incoming_call:99")
    }
}

extension CallCoordinator: CallIncomingControllerDelegate {
    func callIncomingControllerDecline(_ controller: CallIncomingController) {
        // CALL:
        print("cc:controler:callIncomingControllerDecline:01")
        declineCall(callWasRemoved: false)
    }

    func callIncomingControllerAnswerAudio(_ controller: CallIncomingController) {
        // CALL:
        print("cc:controler:callIncomingControllerAnswerAudio:01")
        answerCall(enableVideo: false)
    }

    func callIncomingControllerAnswerVideo(_ controller: CallIncomingController) {
        // CALL:
        print("cc:controler:callIncomingControllerAnswerVideo:01")
        answerCall(enableVideo: true)
    }
}

extension CallCoordinator: CallActiveControllerDelegate {
    /// KHANDAQ (redesign v2, C07; W6, parity with Android): the minimise of the call screen: picture in picture shows
    /// the call and the screen goes, the app under it; a tap on the picture or its close brings it back.
    func callActiveControllerMinimise(_ controller: CallActiveController) {
        guard #available(iOS 15.0, *), let activeCall = activeCall, let picture = controller.callPicture else {
            return
        }
        activeCall.minimiser.minimise(picture)
    }

    func callActiveController(_ controller: CallActiveController, mute: Bool) {
        submanagerCalls.enableMicrophone = !mute
        // KHANDAQ (CALL-04): the system's call bar shows the microphone of a call CallKit has, ours or theirs.
        activeCall?.ourCallKit?.microphone(muted: mute)
        if let uuid = incomingCallKitUUID, AppDelegate.shared.callManager.callWithUUID(uuid: uuid) != nil {
            AppDelegate.shared.callManager.setMuted(uuid: uuid, muted: mute)
        }
    }

    func callActiveController(_ controller: CallActiveController, speaker: Bool) {
        do {
            try submanagerCalls.routeAudio(toSpeaker: speaker)
        }
        catch {
            handleErrorWithType(.routeAudioToSpeaker)
            controller.speaker = !speaker
        }
    }

    func callActiveController(_ controller: CallActiveController, outgoingVideo: Bool) {
        guard let activeCall = activeCall else {
            assert(false, "This method should be called only if active call is non-nil")
            return
        }

        // KHANDAQ (#112): turning the camera ON mid-call needs camera access first — the video engine
        // otherwise fails and surfaces a generic "Внутренняя ошибка". Turning it OFF needs no permission.
        if outgoingVideo {
            AirCallAccess.requestCamera { [weak self] granted in
                guard let self = self else { return }
                guard granted else {
                    controller.outgoingVideo = false
                    AirCallAccess.explain(.camera, from: controller)
                    return
                }
                do {
                    try submanagerCalls.enableVideoSending(true, for: activeCall.call)
                }
                catch {
                    handleErrorWithType(.enableVideoSending)
                    controller.outgoingVideo = false
                }
            }
            return
        }

        do {
            try submanagerCalls.enableVideoSending(false, for: activeCall.call)
        }
        catch {
            handleErrorWithType(.enableVideoSending)
            controller.outgoingVideo = true
        }
    }

    func callActiveControllerDecline(_ controller: CallActiveController) {
        // CALL:
        print("cc:controler:callActiveControllerDecline:02")
        declineCall(callWasRemoved: false)
    }

    func callActiveControllerSwitchCamera(_ controller: CallActiveController) {
        guard let activeCall = activeCall else {
            assert(false, "This method should be called only if active call is non-nil")
            return
        }

        do {
            let front = !activeCall.usingFrontCamera
            try submanagerCalls.switch(toCameraFront: front)

            self.activeCall?.usingFrontCamera = front
        }
        catch {
            handleErrorWithType(.callSwitchCamera)
        }
    }
}

extension CallCoordinator {
    /// `then` runs once the call screen has gone, for what has to be said over the conversation.
    func declineCall(callWasRemoved wasRemoved: Bool, then: (() -> Void)? = nil) {
        // CALL:
        print("cc:controler:declineCall:01")

        guard let activeCall = activeCall else {
            // assert(false, "This method should be called only if active call is non-nil")
            return
        }

        if !wasRemoved {
            _ = try? submanagerCalls.send(.cancel, to: activeCall.call)
        }

        // KHANDAQ (sounds, 29.11.2026): the loops stop, and the end plays its tone once (updateCallTones).
        let tonesHeldSession = updateCallTones(ended: true)

        // KHANDAQ (W6): a call minimised to picture in picture ends: its picture goes (prepareForRemoval) and its
        // screen does not come back.
        activeCall.minimiser.callEnded()
        if let controller = activeCall.navigation.topViewController as? CallBaseController {
            controller.prepareForRemoval()
        }

        let backgroundTaskIdentifier = UIApplication.shared.beginBackgroundTask(expirationHandler: nil)
        DispatchQueue.main.asyncAfter(wallDeadline: DispatchWallTime.now() + 0.1) {
            AppDelegate.shared.endIncomingCalls()
            UIApplication.shared.endBackgroundTask(backgroundTaskIdentifier)
        }
        // self.providerdelegate.endIncomingCall()

        resetCallAnswerState()

        let delayTime = DispatchTime.now() + Double(Int64(Constants.DeclineAfterInterval * Double(NSEC_PER_SEC))) / Double(NSEC_PER_SEC)
        DispatchQueue.main.asyncAfter(deadline: delayTime) { [weak self] in
            // KHANDAQ (W6): a minimised call has no screen up: nothing else of the app is dismissed for it.
            if let presenting = activeCall.navigation.presentingViewController {
                presenting.dismiss(animated: true, completion: then)
            }
            else {
                then?()
            }
            self?.activeCall = nil
            // The end tone took the session up again after the call let it go, or the ring or the ringback held
            // it: other audio goes on now.
            if tonesHeldSession {
                try? AVAudioSession.sharedInstance().setActive(false, with: .notifyOthersOnDeactivation)
            }
            self?.releaseCallSessionIfNoCall()
        }
    }

    func consumePreferredAnswerVideo() -> Bool? {
        defer { preferredAnswerVideo = nil }
        return preferredAnswerVideo
    }

    /// `ourCallKit`: our call as CallKit carries it (CALL-04). `kept`: where a call that came in keeps who calls to
    /// itself (SEC-05); our own call keeps nobody.
    func startActiveCallWithCall(_ call: OCTCall, controller: CallBaseController, ourCallKit: OurCallKitCall? = nil,
                                 kept: CallerKept = .nowhere) {
        guard activeCall == nil else {
            assert(false, "This method should be called only if there is no active call")
            return
        }

        // CALL:
        print("cc:controler:startActiveCallWithCall:01")

        // KHANDAQ (APP-13 i25): as it comes it drops a live recording and pauses a circle's preview, and VoiceOver
        // reads the call alone while it stands (CallScreenNavigationController).
        let navigation = CallScreenNavigationController(callScreen: controller)

        activeCall = ActiveCall(call: call, navigation: navigation)
        activeCall!.ourCallKit = ourCallKit
        // KHANDAQ (SEC-05; DESIGN-spaces.md 9.4): the person the screen was given, and where the call keeps them.
        activeCall!.callerName = controller.callerName
        activeCall!.callerFriend = call.caller ?? call.chat.friends.firstObject() as? OCTFriend
        activeCall!.kept = kept
        showCaller(on: controller, of: activeCall!)
        // KHANDAQ (redesign v2, C07; W6): minimised, the screen goes from over the app and comes back over whatever
        // the app shows then.
        activeCall!.minimiser = AirCallMinimiser(hideScreen: { [weak navigation] in
            navigation?.presentingViewController?.dismiss(animated: true)
        }, showScreen: { [weak self, weak navigation] in
            guard let self = self, let navigation = navigation, navigation.presentingViewController == nil,
                  var top = self.presentingController else {
                return
            }
            while let shown = top.presentedViewController {
                top = shown
            }
            top.present(navigation, animated: true)
        })

        let predicate = NSPredicate(format: "uniqueIdentifier == %@", call.uniqueIdentifier)
        let results = submanagerObjects.calls(predicate: predicate)
        activeCall!.callToken = results.addNotificationBlock { [unowned self] change in
            switch change {
                case .initial:
                    break
                case .update(_, let deletions, _, let modifications):
                    if deletions.count > 0 {
                        self.declineCall(callWasRemoved: true)
                    }
                    else if modifications.count > 0 {
                        self.activeCallWasUpdated()
                    }
                case .error(let error):
                    fatalError("\(error)")
            }
        }

        presentingController.present(navigation, animated: true, completion: nil)
        activeCallWasUpdated()
    }

    func answerCall(enableVideo: Bool) {

        // CALL:
        print("cc:controler:answerCall:01")

        // KHANDAQ (sounds, 29.11.2026): an answered call rings no more.
        activeCall?.appRings = false
        updateCallTones()

        preferredAnswerVideo = enableVideo

        ensureMicrophonePermission { [weak self] granted in
            guard let self = self else { return }
            guard granted else {
                // KHANDAQ (redesign stage 3, E9): the person would hear nothing; the call is declined
                // and the reason said over the conversation, with the way to the settings.
                self.declineCall(callWasRemoved: false, then: { [weak self] in
                    AirCallAccess.explain(.microphone, from: self?.presentingController)
                })
                return
            }
            guard enableVideo else {
                self.continueAnswer(enableVideo: false)
                return
            }
            // Answering with video needs the camera; without it the call is answered with sound and
            // the reason is said over the call.
            AirCallAccess.requestCamera { [weak self] cameraGranted in
                guard let self = self else { return }
                self.preferredAnswerVideo = cameraGranted
                self.continueAnswer(enableVideo: cameraGranted)
                if !cameraGranted {
                    AirCallAccess.explain(.camera, from: self.presentingController)
                }
            }
        }
    }

    private func continueAnswer(enableVideo: Bool) {
        if let callKitUUID = incomingCallKitUUID,
           AppDelegate.shared.callManager.callWithUUID(uuid: callKitUUID) != nil {
            AppDelegate.shared.callManager.answerViaCallKit(uuid: callKitUUID)
            return
        }

        configureAudioSessionForAnswer(enableVideo: enableVideo)
        performAnswerCall(enableVideo: enableVideo)
    }

    func performAnswerCall(enableVideo: Bool) {
        guard !toxAnswerInProgress && !toxAnswerCompleted else {
            print("cc:controler:performAnswerCall:skip:already_answered")
            return
        }

        guard let activeCall = activeCall else {
            releaseCallSessionIfNoCall()
            return
        }

        // KHANDAQ (crash fix): CallKit's didActivate(audioSession:) can fire LATE — after the call has
        // already ended and its OCTCall Realm row was deleted. Reading ANY property of an invalidated
        // Realm object throws RLMException → SIGABRT (reported on a real device from the call path).
        // Bail out if the call object is no longer attached to Realm.
        guard !activeCall.call.isInvalidated else {
            print("cc:controler:performAnswerCall:skip:call_invalidated")
            releaseCallSessionIfNoCall()
            return
        }

        guard activeCall.call.status == .ringing else {
            print("cc:controler:performAnswerCall:skip:status=\(activeCall.call.status.rawValue)")
            return
        }

        toxAnswerInProgress = true

        // KHANDAQ (redesign stage 3, E9): CallKit answers from the lock screen without asking the app,
        // and objcTox then starts the call with no audio at all when the microphone is not allowed: the
        // person would hear nothing. Such a call is declined and the reason said, with the way to the
        // settings. The check answers at once unless the system has never asked.
        ensureMicrophonePermission { [weak self] granted in
            guard let self = self else { return }
            guard granted else {
                self.toxAnswerInProgress = false
                self.declineCall(callWasRemoved: false, then: { [weak self] in
                    AirCallAccess.explain(.microphone, from: self?.presentingController)
                })
                return
            }
            guard let activeCall = self.activeCall, !activeCall.call.isInvalidated, activeCall.call.status == .ringing else {
                self.toxAnswerInProgress = false
                self.releaseCallSessionIfNoCall()
                return
            }
            do {
                try self.submanagerCalls.answer(activeCall.call, enableAudio: true, enableVideo: enableVideo)
                self.toxAnswerCompleted = true
            }
            catch let error as NSError {
                self.toxAnswerInProgress = false
                handleErrorWithType(.answerCall, error: error)
                self.declineCall(callWasRemoved: false)
            }
        }
    }

    private func resetCallAnswerState() {
        toxAnswerInProgress = false
        toxAnswerCompleted = false
        preferredAnswerVideo = nil
        incomingCallKitUUID = nil
        submanagerCalls?.callKitAudioSessionIsActive = false
    }

    /// KHANDAQ (task 10, power P9): the session configureAudioSessionForAnswer took up goes once no call is left. A
    /// call whose engines ran lets it go itself (OCTAudioEngine), but a call answered from a notification that never
    /// went ahead (it ended meanwhile, or toxav refused the answer) left it active, and the `audio` background mode
    /// kept the app running. A session CallKit holds is CallKit's.
    private func releaseCallSessionIfNoCall() {
        guard callSessionTakenUp, submanagerCalls?.callKitAudioSessionIsActive != true,
              submanagerObjects?.calls().count == 0 else {
            return
        }
        callSessionTakenUp = false
        let session = AVAudioSession.sharedInstance()
        guard session.category == AVAudioSessionCategoryPlayAndRecord else {
            return
        }
        try? session.setActive(false, with: .notifyOthersOnDeactivation)
    }

    private func configureAudioSessionForAnswer(enableVideo: Bool) {
        callSessionTakenUp = true
        #if DEBUG
        // KHANDAQ (task 33): a walk with KHANDAQ_QA_CALL_MEDIA sets up no audio session (CallQAMedia).
        if CallQAMedia.isOn {
            return
        }
        #endif
        let session = AVAudioSession.sharedInstance()
        let mode = enableVideo ? AVAudioSessionModeVideoChat : AVAudioSessionModeVoiceChat
        var options: AVAudioSessionCategoryOptions = [.allowBluetooth]
        if enableVideo {
            options.insert(.defaultToSpeaker)
        }
        do {
            try session.setCategory(
                AVAudioSessionCategoryPlayAndRecord,
                with: options
            )
            try session.setMode(mode)
            try session.setPreferredSampleRate(48000)
            try session.setPreferredIOBufferDuration(0.005)
            try session.overrideOutputAudioPort(enableVideo ? .speaker : .none)
            try session.setActive(true)
        } catch {
            print("cc:controler:configureAudioSessionForAnswer:error \(error)")
        }
    }

    /// KHANDAQ (sounds, 29.11.2026): where the app rings an incoming call itself, the ring plays in a session that
    /// the background does not stop while the call rings (docs/SOUNDS.md, rule 5): to the speaker or the
    /// headphones, as a ringtone does, and without the microphone until the call is answered
    /// (configureAudioSessionForAnswer). The waiting tone mixes with the call that is on.
    private func configureAudioSessionForRinging(waiting: Bool) {
        #if DEBUG
        // KHANDAQ (task 33): a walk with KHANDAQ_QA_CALL_MEDIA sets up no audio session (CallQAMedia).
        if CallQAMedia.isOn {
            return
        }
        #endif
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(AVAudioSessionCategoryPlayback, with: waiting ? [.mixWithOthers] : [])
            try session.setMode(AVAudioSessionModeDefault)
            try session.setActive(true)
        } catch {
            print("cc:controler:configureAudioSessionForRinging:error \(error)")
        }
    }

    private func ensureMicrophonePermission(_ completion: @escaping (Bool) -> Void) {
        #if DEBUG
        // KHANDAQ (task 33): a walk with KHANDAQ_QA_CALL_MEDIA opens no microphone, so it asks for none (CallQAMedia).
        if CallQAMedia.isOn {
            completion(true)
            return
        }
        #endif
        let session = AVAudioSession.sharedInstance()
        let permission = session.recordPermission()

        if permission == .granted {
            completion(true)
            return
        }
        if permission == .denied {
            completion(false)
            return
        }

        session.requestRecordPermission { granted in
            DispatchQueue.main.async {
                completion(granted)
            }
        }
    }

    func activeCallWasUpdated() {

        // CALL:
        print("cc:controler:activeCallWasUpdated:01")

        guard let activeCall = activeCall else {
            assert(false, "This method should be called only if active call is non-nil")
            return
        }

        updateCallTones()
        if activeCall.call.status == .ringing {
            // no update for ringing status
            return
        }

        var activeController = activeCall.navigation.topViewController as? CallActiveController

        if (activeController == nil) {
            let nickname = activeCall.call.caller?.displayName ?? ""
            activeController = CallActiveController(theme: theme, callerName: nickname)
            activeController!.delegate = self
            // KHANDAQ (accessibility A-16, docs/CALL-SPEECH.md): in the place of the screen that said "Incoming call",
            // the call coming up is said, "Connected".
            activeController!.takeThePlace(of: activeCall.navigation.topViewController)
            // KHANDAQ (calls stage, 26.11): once per screen; the photo is not decoded again each update.
            activeController!.person = AirCallPerson(name: nickname,
                                                     friend: activeCall.call.caller ?? activeCall.call.chat.friends.firstObject() as? OCTFriend)
            // KHANDAQ (SEC-05): who calls kept to the call once answered, as on the screen that rang.
            showCaller(on: activeController!, of: activeCall)

            activeCall.navigation.setViewControllers([activeController!], animated: false)
        }

        switch activeCall.call.status {
            case .ringing:
                break
            case .dialing:
                activeController!.state = .reaching
            case .active:
                activeController!.state = .active(duration: activeCall.call.callDuration)
        }
        // KHANDAQ (redesign stage 3, E9): the line under the state says how the link goes right now.
        activeController!.link = AirLinkState(friend: activeCall.call.caller ?? activeCall.call.chat.friends.firstObject() as? OCTFriend)

        activeController!.outgoingVideo = activeCall.call.videoIsEnabled
        // KHANDAQ: apply the speaker default (on for video, earpiece for audio) only ONCE, when the call
        // first goes active. Re-applying it on every update tick reset the user's manual speaker toggle
        // about a second after they pressed it ("кнопка сбрасывается автоматически").
        if activeCall.call.status == .active && !appliedInitialSpeakerRoute {
            appliedInitialSpeakerRoute = true
            activeController!.speaker = activeCall.call.videoIsEnabled
            try? submanagerCalls.routeAudio(toSpeaker: activeCall.call.videoIsEnabled)
        }
        if activeCall.call.videoIsEnabled {
            if activeController!.videoPreviewLayer == nil {
                submanagerCalls.getVideoCallPreview { [weak activeController] layer in
                    activeController?.videoPreviewLayer = layer
                }
            }
        }
        else {
            if activeController!.videoPreviewLayer != nil {
                activeController!.videoPreviewLayer = nil
            }
        }

        // KHANDAQ: decide remote-feed attachment by whether frames are ACTUALLY still arriving, using
        // the frame-count delta between ticks. The earlier `frameCount > 0` test was wrong: the count
        // is cumulative and never decreases, so once a single frame arrived the feed stayed attached
        // forever — the last frame froze on screen after the peer turned their camera off or the call
        // went audio-only. friendSendingVideo can attach a touch sooner but must NOT keep the feed
        // alive on its own (toxav's SENDING_V flag lags / can stay stale).
        let frameCount = Int(submanagerCalls.receivedVideoFrameCount())
        if frameCount > lastReceivedVideoFrameCount {
            noNewVideoFrameTicks = 0
        }
        else {
            noNewVideoFrameTicks += 1
        }
        lastReceivedVideoFrameCount = frameCount

        let videoLive = noNewVideoFrameTicks < Constants.NoVideoFrameTicksToDetach
        if videoLive {
            if activeController!.videoFeed == nil {
                activeController!.videoFeed = submanagerCalls.videoFeed()
            }
        }
        else {
            if activeController!.videoFeed != nil {
                activeController!.videoFeed = nil
            }
        }

        // KHANDAQ (remote-video diagnostic): surface the incoming-frame count + flags on the call
        // screen during a video call so a screenshot pinpoints the break (rx:0 = peer not transmitting).
        // Shown only with the Debug Mode setting on — regular users get a clean call screen.
        if UserDefaultsManager().DebugMode
            && (activeCall.call.videoIsEnabled || activeCall.call.friendSendingVideo || frameCount > 0) {
            activeController!.debugVideoInfo = "rx:\(frameCount) sendV:\(activeCall.call.friendSendingVideo ? 1 : 0) feed:\(activeController!.videoFeed != nil ? 1 : 0)"
        }
        else {
            activeController!.debugVideoInfo = ""
        }
    }
}

// KHANDAQ (SEC-05; DESIGN-spaces.md 9.4): who calls, as the call screen shows them.
extension CallCoordinator {
    /// KHANDAQ (SEC-05; DESIGN-spaces.md 9.4): the person on the call screen as the call allows now: their name and
    /// photo, or "Incoming call" without either where the call keeps who calls to itself (CallerKept), in the main
    /// space while the app's lock is up. The same person again changes nothing.
    fileprivate func showCaller(on controller: CallBaseController, of activeCall: ActiveCall) {
        let named = activeCall.kept.screenNames(lockUp: PinAuthorizationCoordinator.isLockScreenShown)
        let name = named ? activeCall.callerName : String(localized: "air_call_incoming")
        guard controller.callerName != name else {
            return
        }
        controller.callerName = name
        controller.person = named ? AirCallPerson(name: name, friend: activeCall.callerFriend)
                                  : AirCallPerson(name: "", friend: nil)
    }

    /// KHANDAQ (SEC-05): the app's lock came up or went: the call screen names who calls as the call allows now.
    @objc func lockCoverDidChange() {
        guard let activeCall = activeCall,
              let controller = activeCall.navigation.topViewController as? CallBaseController else {
            return
        }
        showCaller(on: controller, of: activeCall)
    }
}

// KHANDAQ (sounds, 29.11.2026): the call tones of docs/SOUNDS.md, rule 5.
extension CallCoordinator {
    @objc func applicationDidBecomeActive() {
        // A call that CallKit does not ring rings in the app while the app is in front.
        if activeCall?.appRings == true {
            updateCallTones()
        }
    }

    /// CallKit answered the report of an incoming call. Where it rings, the app stays quiet; where it does not
    /// (CallTonePolicy.appRings), the app rings: in the app while the app is in front, else with the
    /// notification of the call, which goes in the background either way.
    func incomingCallReported(_ callIdentifier: String, caller: String, callKitError error: NSError?) {
        guard let activeCall = activeCall, !activeCall.ended, !activeCall.call.isInvalidated,
              activeCall.call.uniqueIdentifier == callIdentifier, activeCall.call.status == .ringing else {
            return
        }
        activeCall.appRings = CallTonePolicy.appRings(callKitError: error)
        if UIApplication.isActive {
            updateCallTones()
            return
        }
        print("cc:controler:incoming_call:BG")
        let ringtone = CallTonePolicy.tones(for: .ringing, hasConnected: false, isOutgoing: false,
                                            appRings: activeCall.appRings, anotherCallActive: isAnotherCallActive).loop
        delegate?.callCoordinator(self, notifyAboutBackgroundCallFrom: caller, userInfo: callIdentifier, ringtone: ringtone)
    }

    /// The tones of the active call where it is now, or of its end (`ended`): the loop of its phase plays and
    /// any other stops, and the way to connected or to the end plays its tone once. At the end, true when the
    /// tones held the audio session: the end tone played, or the app rang the call.
    @discardableResult
    func updateCallTones(ended: Bool = false) -> Bool {
        guard let activeCall = activeCall, !activeCall.ended else {
            return false
        }
        var phase: CallTonePolicy.Phase?
        if !ended {
            guard !activeCall.call.isInvalidated else {
                return false
            }
            switch activeCall.call.status {
                case .ringing:
                    phase = .ringing
                case .dialing:
                    phase = .dialing
                case .active:
                    phase = .connected
            }
        }
        // KHANDAQ (CALL-04): CallKit is told where our call is.
        activeCall.ourCallKit?.progress(phase)
        let tones = CallTonePolicy.tones(for: phase, hasConnected: activeCall.hasConnected,
                                         isOutgoing: activeCall.isOutgoing, appRings: activeCall.appRings,
                                         anotherCallActive: isAnotherCallActive)
        for loop in [KhandaqSound.callIncoming, .callWaiting, .callOutgoing] where loop != tones.loop {
            audioPlayer.stopSound(loop)
        }
        if let loop = tones.loop, !audioPlayer.isPlayingSound(loop),
           CallTonePolicy.mayStart(loop, ringbackWaits: activeCall.ourCallKit?.ringbackWaits ?? false) {
            // The ringback plays in the session the call started in (startCallToChat), or in the one CallKit
            // activates for it (callKitActivatedSessionForOurCall); the ring in its own.
            if loop != .callOutgoing {
                configureAudioSessionForRinging(waiting: loop == .callWaiting)
                activeCall.ringHeldSession = true
            }
            audioPlayer.playSound(loop, loop: true)
        }
        if let once = tones.once {
            audioPlayer.playSound(once, loop: false)
        }
        if phase == .connected {
            activeCall.hasConnected = true
        }
        guard phase == nil else {
            return false
        }
        activeCall.ended = true
        return tones.once != nil || activeCall.ringHeldSession
    }

    /// Another call, of the phone, is on: not ours, which CallKit has while it rings.
    var isAnotherCallActive: Bool {
        return callObserver.calls.contains { !$0.hasEnded && $0.uuid != incomingCallKitUUID }
    }
}

// KHANDAQ (CALL-04): what CallKit's actions and the audio session it activates do to the call (ProviderDelegate).
extension CallCoordinator: CallKitSessionCalls {
    func callKitActivatedSession(forAnswerWithVideo video: Bool) {
        // CallKit already activated the session: objcTox does not set it up again.
        submanagerCalls.callKitAudioSessionIsActive = true
        performAnswerCall(enableVideo: consumePreferredAnswerVideo() ?? video)
    }

    func callKitActivatedSessionForOurCall() {
        guard let ourCallKit = activeCall?.ourCallKit else {
            return
        }
        // The sound of the call starts in this session, which objcTox does not set up again, and the ringback now.
        submanagerCalls.callKitAudioSessionIsActive = true
        ourCallKit.sessionActivated()
        updateCallTones()
    }

    func callKitEnded() {
        declineCall(callWasRemoved: false)
    }

    func callKitMuted(_ muted: Bool) {
        submanagerCalls.enableMicrophone = !muted
        (activeCall?.navigation.topViewController as? CallActiveController)?.mute = muted
    }
}

#if DEBUG
// KHANDAQ (task 33): what a walk reads of the call screen (QaCommandHandler, call_state).
extension CallCoordinator {
    func qaCallState() -> String {
        let framesIn = submanagerCalls?.receivedVideoFrameCount() ?? 0
        guard let activeCall = activeCall, !activeCall.call.isInvalidated else {
            return "call=none frames_in=\(framesIn)"
        }
        let call = activeCall.call
        let screen = activeCall.navigation.topViewController
        let stage = screen as? CallActiveController
        return "status=\(call.status.rawValue) video_out=\(call.videoIsEnabled ? 1 : 0)"
            + " friend_sends_video=\(call.friendSendingVideo ? 1 : 0) frames_in=\(framesIn)"
            + " feed=\(stage?.videoFeed != nil ? 1 : 0) preview=\(stage?.videoPreviewLayer != nil ? 1 : 0)"
            + " screen=\(screen.map { String(describing: type(of: $0)) } ?? "none")"
            + " picture=\(stage?.pictureShown == true ? 1 : 0)"
    }

    /// KHANDAQ (CALL-04): the drawn camera interrupted as the system interrupts a camera, or back: false without a
    /// call.
    func qaCameraPause(_ paused: Bool) -> Bool {
        guard activeCall != nil, let calls = submanagerCalls else {
            return false
        }
        calls.qaPauseCamera(paused)
        return true
    }

    /// The camera button of the call screen, pressed to `on`: false when no call screen stands.
    func qaCamera(on: Bool) -> Bool {
        guard let stage = activeCall?.navigation.topViewController as? CallActiveController else {
            return false
        }
        callActiveController(stage, outgoingVideo: on)
        return true
    }
}
#endif
