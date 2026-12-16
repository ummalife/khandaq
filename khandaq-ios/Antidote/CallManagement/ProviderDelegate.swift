// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

//
//  ProviderDelegate.swift
//  Hotline
//
//  Created by Steve Baker on 10/27/17.
//  Copyright © 2017 Razeware LLC. All rights reserved.
//

import AVFoundation
import CallKit
import os

/// KHANDAQ (CALL-04): what the app reports to CallKit and how CallKit is set: CXProvider, or a stand-in in the tests.
protocol CallKitProviding: AnyObject {
    var configuration: CXProviderConfiguration { get set }
    func setDelegate(_ delegate: CXProviderDelegate?, queue: DispatchQueue?)
    func reportNewIncomingCall(with uuid: UUID, update: CXCallUpdate, completion: @escaping (Error?) -> Void)
    func reportCall(with uuid: UUID, updated update: CXCallUpdate)
    func reportCall(with uuid: UUID, endedAt dateEnded: Date?, reason endedReason: CXCallEndedReason)
    func reportOutgoingCall(with uuid: UUID, startedConnectingAt dateStartedConnecting: Date?)
    func reportOutgoingCall(with uuid: UUID, connectedAt dateConnected: Date?)
}

extension CXProvider: CallKitProviding {}

/// KHANDAQ (CALL-04): what CallKit's actions and the audio session it activates do to the call of the session open
/// now (CallCoordinator), or a stand-in in the tests.
protocol CallKitSessionCalls: AnyObject {
    /// CallKit activated the session for their call, answered in CallKit (on the lock screen too): it is answered.
    func callKitActivatedSession(forAnswerWithVideo video: Bool)
    /// CallKit activated the session of our call: its ringback and its sound go on in it.
    func callKitActivatedSessionForOurCall()
    /// The system's End: the call ends as the End of the call screen ends it.
    func callKitEnded()
    /// The system's microphone switch.
    func callKitMuted(_ muted: Bool)
}

class ProviderDelegate: NSObject {

    fileprivate let callManager: CallManager
    fileprivate let provider: CallKitProviding
    /// KHANDAQ (CALL-04): the calls of the session open now, nil without one; a stand-in in the tests.
    var sessionCalls: () -> CallKitSessionCalls? = { ProviderDelegate.runningSessionCalls() }
    /// KHANDAQ (CALL-04): sets the audio session for a call of ours (configureAudioSession); a stand-in in the tests,
    /// which leave the session alone.
    lazy var setSessionForOurCall: (Bool) -> Void = { [unowned self] video in
        self.configureAudioSession(forVideo: video)
    }
    /// KHANDAQ (CALL-04): our call given to CallKit now, whose start CallKit performs; held by the call.
    weak var ourCall: OurCallKitCall?

    init(callManager: CallManager,
         provider: CallKitProviding = CXProvider(configuration: ProviderDelegate.providerConfiguration)) {
        os_log("ProviderDelegate:init")
        self.callManager = callManager
        self.provider = provider

        super.init()

        provider.setDelegate(self, queue: nil)
    }

    // static var belongs to the type
    // subclasses can't override static
    static var providerConfiguration: CXProviderConfiguration {
        return providerConfiguration(inRecents: true)
    }

    /// KHANDAQ (task 18, I10; DESIGN-spaces.md 9.4): `inRecents` false keeps the calls out of the phone's Recents: the
    /// second space's.
    static func providerConfiguration(inRecents: Bool) -> CXProviderConfiguration {
        // initialize
        let providerConfiguration = CXProviderConfiguration(localizedName: "Khandaq")

        // set call capabilities
        providerConfiguration.supportsVideo = true
        providerConfiguration.maximumCallsPerCallGroup = 2 // Signal Messenger seems to think 2 is needed
        providerConfiguration.supportedHandleTypes = [.generic]
        providerConfiguration.includesCallsInRecents = inRecents

        return providerConfiguration
    }

    /// KHANDAQ (task 18, I10): CallKit set for the space open now (SpaceCalls).
    func configure(inRecents: Bool) {
        guard provider.configuration.includesCallsInRecents != inRecents else {
            return
        }
        provider.configuration = ProviderDelegate.providerConfiguration(inRecents: inRecents)
    }
    
    func endIncomingCalls() {
        
        os_log("ProviderDelegate:endIncomingCalls")
        
        for call in callManager.calls {
            os_log("ProviderDelegate:endcall")
            provider.reportCall(with: call.uuid, endedAt: Date(), reason: .remoteEnded)
            call.end()
        }

        callManager.removeAllCalls()
    }

    /// KHANDAQ (names, docs/NAMES.md §6.1, finding I-1): what CallKit shows of a call and keeps in Recents. The name is
    /// the caller's cleaned local name (OCTFriend.displayName), as `localizedCallerName`; the handle, which CallKit
    /// shows when there is no name and keeps with the call, is an opaque key of the caller (the hash ChatNotifications
    /// files a chat under), never a name the caller chose: that name went to Recents as the handle.
    static func incomingCallUpdate(callerKey: String?, callerName: String, hasVideo: Bool) -> CXCallUpdate {
        let update = CXCallUpdate()
        update.remoteHandle = CXHandle(type: .generic, value: opaqueHandle(forKey: callerKey))
        update.localizedCallerName = callerName.isEmpty ? nil : callerName
        update.hasVideo = hasVideo
        return update
    }

    /// The handle of the caller with `key`: the first 16 bytes of SHA-256 of the key in upper case, in hex.
    static func opaqueHandle(forKey key: String?) -> String {
        guard let key = key, !key.isEmpty else {
            return "khandaq"
        }
        return PushNotifyRecord.key(of: key)
    }

    func reportIncomingCall(uuid: UUID, callerKey: String?, callerName: String, hasVideo: Bool = false,
                            completion: ((NSError?) -> Void)?) {

        os_log("ProviderDelegate:reportIncomingCall")
        #if DEBUG
        // KHANDAQ (task 33): a walk with KHANDAQ_QA_CALL_MEDIA rings through no CallKit, whose ring and audio session
        // would be the computer's: the call rings in the app, as when CallKit cannot report it (CallQAMedia).
        if CallQAMedia.isOn {
            completion?(NSError(domain: "KhandaqQACallMedia", code: 1, userInfo: nil))
            return
        }
        #endif

        // prepare update to send to system
        let update = ProviderDelegate.incomingCallUpdate(callerKey: callerKey, callerName: callerName, hasVideo: hasVideo)
        let handle = update.remoteHandle?.value ?? ProviderDelegate.opaqueHandle(forKey: callerKey)

        // use provider to notify system
        provider.reportNewIncomingCall(with: uuid, update: update) { error in

            // now we are inside reportNewIncomingCall's final argument, a completion block
            if error == nil {
                // no error, so add call
                let call = Call(uuid: uuid, handle: handle, hasVideo: hasVideo)
                self.callManager.add(call: call)
            }

            // execute "completion", the final argument that was passed to outer method reportIncomingCall
            // execute if it isn't nil
            completion?(error as NSError?)
        }
    }

    /// KHANDAQ (CALL-04): the call coordinator of the session open now, which CallKit's actions reach.
    static func runningSessionCalls() -> CallKitSessionCalls? {
        guard let runcoord = AppDelegate.shared.coordinator?.activeCoordinator as? RunningCoordinator else {
            return nil
        }
        return runcoord.activeSessionCoordinator?.callCoordinator
    }

    /// KHANDAQ (CALL-04): whom the session CallKit activates is for. While CallKit has our call, ours: its ringback and
    /// its sound go on in it. Else their call, answered in CallKit, which it answers, with video as the call came. It
    /// answered whatever call there was before, as only theirs went through CallKit.
    enum Activation: Equatable {
        case ourCall
        case answer(video: Bool)
    }

    static func activation(of calls: [Call]) -> Activation {
        if calls.contains(where: { $0.outgoing }) {
            return .ourCall
        }
        return .answer(video: calls.first?.hasVideo ?? false)
    }

    /// KHANDAQ (CALL-04): CallKit activated the audio session (provider(_:didActivate:)).
    func sessionActivated() {
        guard let calls = sessionCalls() else {
            os_log("ProviderDelegate:didActivate:skip:not_running")
            return
        }
        switch ProviderDelegate.activation(of: callManager.calls) {
            case .ourCall:
                calls.callKitActivatedSessionForOurCall()
            case .answer(let video):
                calls.callKitActivatedSession(forAnswerWithVideo: video)
        }
    }

    /// KHANDAQ (CALL-04): our call, which the app started, kept as CallKit performs its start, with the audio session
    /// set for it and not activated: CallKit activates it (sessionActivated). False for a start that is not of our call
    /// given to CallKit now, or comes after it went on without CallKit or ended: CallKit lets it go.
    func startedOurCall(uuid: UUID, handle: String, video: Bool) -> Bool {
        guard let ours = ourCall, ours.uuid == uuid, ours.startPerformed() else {
            return false
        }
        setSessionForOurCall(video)
        callManager.add(call: Call(uuid: uuid, outgoing: true, handle: handle, hasVideo: video))
        return true
    }

    /// KHANDAQ (CALL-04): our call goes on without CallKit, which lets it go if it has it, so the system shows no call
    /// that is not there.
    func ourCallWithoutCallKit(uuid: UUID) {
        provider.reportCall(with: uuid, endedAt: nil, reason: .failed)
    }

    /// KHANDAQ (CALL-04): what the system's call bar shows of our call, `name` (SpaceCalls.calleeShown), with video or
    /// not.
    func reportOurCall(uuid: UUID, name: String, video: Bool) {
        let update = CXCallUpdate()
        update.localizedCallerName = name
        update.hasVideo = video
        provider.reportCall(with: uuid, updated: update)
    }

    /// KHANDAQ (CALL-04): our call rings on the other side.
    func reportOurCallRings(uuid: UUID) {
        provider.reportOutgoingCall(with: uuid, startedConnectingAt: nil)
    }

    /// KHANDAQ (CALL-04): our call connected.
    func reportOurCallConnected(uuid: UUID) {
        provider.reportOutgoingCall(with: uuid, connectedAt: nil)
    }

    /// KHANDAQ (CALL-04): the system's End (its call bar, the lock screen, a headset) of a call it has, ours or theirs,
    /// ends it as the End of the call screen does; false for a call it does not have.
    func endedFromSystem(callUUID: UUID) -> Bool {
        guard let call = callManager.callWithUUID(uuid: callUUID) else {
            return false
        }
        if let calls = sessionCalls() {
            calls.callKitEnded()
        } else {
            os_log("ProviderDelegate:call-end:skip:not_running")
        }
        call.end()
        callManager.remove(call: call)
        return true
    }

    /// KHANDAQ (CALL-04): the system's microphone switch of a call it has, ours or theirs; false for a call it does not
    /// have.
    func mutedFromSystem(callUUID: UUID, muted: Bool) -> Bool {
        guard callManager.callWithUUID(uuid: callUUID) != nil else {
            return false
        }
        sessionCalls()?.callKitMuted(muted)
        return true
    }
}

extension ProviderDelegate: CXProviderDelegate {

    func providerDidReset(_ provider: CXProvider) {
        os_log("ProviderDelegate:providerDidReset")

        // stopAudio()

        for call in callManager.calls {
            call.end()
        }

        callManager.removeAllCalls()
    }

    func provider(_ provider: CXProvider, didActivate audioSession: AVAudioSession) {
        os_log("cc:ProviderDelegate:didActivate")
        log("cc:ProviderDelegate:didActivate \(audioSession)")

        sessionActivated()
    }

    func provider(_ provider: CXProvider, perform action: CXAnswerCallAction) {

        os_log("cc:ProviderDelegate:call-answer %@", action)

        guard let call = callManager.callWithUUID(uuid: action.callUUID) else {
            action.fail()
            return
        }

        configureAudioSession(forVideo: call.hasVideo)
        os_log("cc:ProviderDelegate:call-answer:answer()")
        call.answer()
        // when processing an action, app should fulfill it or fail
        os_log("cc:ProviderDelegate:call-answer:fulfill()")
        action.fulfill()
    }

    func configureAudioSession(forVideo: Bool)
    {
        os_log("cc:ProviderDelegate:configureAudioSession:start")

        let session = AVAudioSession.sharedInstance()
        let mode = forVideo ? AVAudioSessionModeVideoChat : AVAudioSessionModeVoiceChat
        var options: AVAudioSessionCategoryOptions = [.allowBluetooth]
        if forVideo {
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
            if forVideo {
                try session.overrideOutputAudioPort(.speaker)
            } else {
                try session.overrideOutputAudioPort(.none)
            }
            // Do not call setActive here — CallKit activates the session in didActivate.
        } catch (let error) {
            os_log("cc:ProviderDelegate:configureAudioSession:EE_01")
            log("cc:ProviderDelegate:configureAudioSession:Error while configuring audio session: \(error)")
        }

        os_log("ProviderDelegate:configureAudioSession:end")
    }

    func provider(_ provider: CXProvider, perform action: CXEndCallAction) {

        os_log("ProviderDelegate:call-end %@", action)

        // KHANDAQ (CALL-04): the toxav call ends too (endedFromSystem), ours as theirs.
        if endedFromSystem(callUUID: action.callUUID) {
            action.fulfill()
        } else {
            action.fail()
        }
    }

    /// KHANDAQ (CALL-04): the system's microphone switch (its call bar, the lock screen) reaches the call; it did
    /// nothing before, not even for their call.
    func provider(_ provider: CXProvider, perform action: CXSetMutedCallAction) {
        os_log("ProviderDelegate:call-muted %@", action)

        if mutedFromSystem(callUUID: action.callUUID, muted: action.isMuted) {
            action.fulfill()
        } else {
            action.fail()
        }
    }

    func provider(_ provider: CXProvider, perform action: CXSetHeldCallAction) {

        os_log("ProviderDelegate:call-held %@", action)

        guard let call = callManager.callWithUUID(uuid: action.callUUID) else {
            action.fail()
            return
        }

        call.state = action.isOnHold ? .held : .active

        if call.state == .held {
            // stopAudio()
        } else {
            // startAudio()
        }

        action.fulfill()
    }

    /// KHANDAQ (CALL-04): the start of our call, which the app started already (OurCallKitCall); where it is is told
    /// as it goes (reportOurCallRings, reportOurCallConnected). It used to stand a made-up call in, connected 4.5 s
    /// later whatever the call did, and nothing asked for it.
    func provider(_ provider: CXProvider, perform action: CXStartCallAction) {
        os_log("cc:ProviderDelegate:call-start")

        if startedOurCall(uuid: action.callUUID, handle: action.handle.value, video: action.isVideo) {
            action.fulfill()
        } else {
            action.fail()
        }
    }

}
