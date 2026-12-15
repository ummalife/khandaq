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

class ProviderDelegate: NSObject {

    fileprivate let callManager: CallManager
    fileprivate let provider: CXProvider

    init(callManager: CallManager) {
        os_log("ProviderDelegate:init")
        self.callManager = callManager
        provider = CXProvider(configuration: type(of: self).providerConfiguration)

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

        guard let runcoord = AppDelegate.shared.coordinator?.activeCoordinator as? RunningCoordinator,
              let sessionCoord = runcoord.activeSessionCoordinator else {
            os_log("ProviderDelegate:didActivate:skip:not_running")
            return
        }

        // CallKit already activated the session — tell objcTox not to reconfigure it.
        sessionCoord.toxManager.calls.callKitAudioSessionIsActive = true

        let enableVideo = sessionCoord.callCoordinator.consumePreferredAnswerVideo()
            ?? (callManager.calls.first?.hasVideo ?? false)
        sessionCoord.callCoordinator.performAnswerCall(enableVideo: enableVideo)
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

        guard let call = callManager.callWithUUID(uuid: action.callUUID) else {
            action.fail()
            return
        }

        // also decline Tox Call -------------
        // -- HaXX0r --
        // -- HaXX0r --
        // -- HaXX0r --
        guard let runcoord = AppDelegate.shared.coordinator?.activeCoordinator as? RunningCoordinator else {
            os_log("ProviderDelegate:call-end:skip:not_running")
            action.fulfill()
            call.end()
            callManager.remove(call: call)
            return
        }
        runcoord.activeSessionCoordinator?.callCoordinator.declineCall(callWasRemoved: false)
        // -- HaXX0r --
        // -- HaXX0r --
        // -- HaXX0r --
        // also decline Tox Call -------------

        // stopAudio()
        // call.end changes the call's status, allows other classes to react to new state
        call.end()
        action.fulfill()
        callManager.remove(call: call)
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

    func provider(_ provider: CXProvider, perform action: CXStartCallAction) {
        let call = Call(uuid: action.callUUID, outgoing: true, handle: action.handle.value, hasVideo: action.isVideo)
        configureAudioSession(forVideo: action.isVideo)
        
        os_log("cc:ProviderDelegate:call-start %s", action.handle.value)

        // set connectedStateChanged as a closure to monitor call lifecycle
        call.connectedStateChanged = { [weak self, weak call] in
            guard let strongSelf = self, let call = call else { return }

            if call.connectedState == .pending {
                strongSelf.provider.reportOutgoingCall(with: call.uuid, startedConnectingAt: nil)
            } else if call.connectedState == .complete {
                strongSelf.provider.reportOutgoingCall(with: call.uuid, connectedAt: nil)
            }
        }

        call.start { [weak self, weak call] success in
            guard let strongSelf = self, let call = call else { return }

            if success {
                action.fulfill()
                strongSelf.callManager.add(call: call)
            } else {
                action.fail()
            }
        }
    }

}
