// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

/**
 * Copyright (c) 2017 Razeware LLC
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

import Foundation
import CallKit

/// KHANDAQ (CALL-04): what asks the system for an action of CallKit: CXCallController, or a stand-in in the tests.
protocol CallKitRequesting: AnyObject {
    func request(_ transaction: CXTransaction, completion: @escaping (Error?) -> Void)
}

extension CXCallController: CallKitRequesting {}

class CallManager {

    var callsChangedHandler: (() -> Void)?

    private(set) var calls = [Call]()

    private let callController: CallKitRequesting

    init(callController: CallKitRequesting = CXCallController()) {
        self.callController = callController
    }

    func callWithUUID(uuid: UUID) -> Call? {
        guard let index = calls.index(where: { $0.uuid == uuid }) else {
            return nil
        }
        return calls[index]
    }

    func add(call: Call) {
        calls.append(call)
        call.stateChanged = { [weak self] in
            guard let strongSelf = self else { return }
            strongSelf.callsChangedHandler?()
        }
        callsChangedHandler?()
    }

    /// KHANDAQ (CALL-04, docs/CALL-ON-TOP.md 8.1): our call to a person, which the app started, given to CallKit as the
    /// calls that come to us are. Its handle is the opaque key of the person, as an incoming call's (docs/NAMES.md
    /// 6.1), never a name or a phone number; `completion` on the main queue with CallKit's answer.
    func startCall(uuid: UUID, calleeKey: String?, video: Bool, completion: @escaping (Error?) -> Void) {
        let handle = CXHandle(type: .generic, value: ProviderDelegate.opaqueHandle(forKey: calleeKey))
        let startCallAction = CXStartCallAction(call: uuid, handle: handle)
        startCallAction.isVideo = video

        callController.request(CXTransaction(action: startCallAction)) { error in
            if let error = error {
                log("Error requesting the start of our call: \(error)")
            }
            DispatchQueue.main.async {
                completion(error)
            }
        }
    }

    /// KHANDAQ (CALL-04): the microphone of the call screen told to CallKit, so its call bar shows it.
    func setMuted(uuid: UUID, muted: Bool) {
        requestTransaction(CXTransaction(action: CXSetMutedCallAction(call: uuid, muted: muted)))
    }

    func answerViaCallKit(uuid: UUID) {
        let answerAction = CXAnswerCallAction(call: uuid)
        requestTransaction(CXTransaction(action: answerAction))
    }

    func end(call: Call) {
        let endCallAction = CXEndCallAction(call: call.uuid)
        // wrap action in a transaction
        let transaction = CXTransaction(action: endCallAction)
        // send transaction to system
        requestTransaction(transaction)
    }

    func setHeld(call: Call, onHold: Bool) {
        let setHeldCallAction = CXSetHeldCallAction(call: call.uuid, onHold: onHold)
        let transaction = CXTransaction()
        transaction.addAction(setHeldCallAction)

        requestTransaction(transaction)
    }

    private func requestTransaction(_ transaction: CXTransaction) {
        callController.request(transaction) { error in
            if let error = error {
                log("Error requesting transaction: \(error)")
            } else {
                log("Requested transaction successfully")
            }
        }
    }

    func remove(call: Call) {
        guard let index = calls.index(where: { $0 === call }) else { return }
        calls.remove(at: index)
        callsChangedHandler?()
    }

    func removeAllCalls() {
        calls.removeAll()
        callsChangedHandler?()
    }
}

/**
 KHANDAQ (CALL-04, docs/CALL-ON-TOP.md 8.1): our call to a person as CallKit carries it, as it carries the calls that
 come to us, so the system's call bar carries a call of ours with sound alone too. The app starts the call in toxav as
 before and gives it to CallKit, set for the space open now; CallKit is told that it rings on the other side and that
 it connected, once each, and the microphone of the call screen. Its ringback waits for the audio session CallKit
 activates for it, the session the call goes on in (docs/SOUNDS.md rules 5 and 6). The call is never lost to
 CallKit: one that CallKit does not take, or whose start it does not perform in `startTimeout`, goes on without it,
 as every call of ours did before; where CallKit activates no session in `sessionTimeout`, the call stays in it and
 the ringback plays in a session of the app.
 */
final class OurCallKitCall {
    enum State {
        /// Given to CallKit, which has not answered yet.
        case asked
        /// CallKit took it.
        case carried
        /// It goes on without CallKit: CallKit did not take it, or not in time.
        case without
    }

    /// How long CallKit has to perform the start of the call.
    static let startTimeout: TimeInterval = 3
    /// How long CallKit has to activate the audio session of the call.
    static let sessionTimeout: TimeInterval = 5

    let uuid = UUID()
    private(set) var state = State.asked
    /// CallKit performed the start of the call (ProviderDelegate.startedOurCall).
    private(set) var performed = false
    /// CallKit activated the audio session of the call.
    private(set) var sessionActive = false
    /// The ringback plays in a session of the app.
    private(set) var inOwnSession = false
    /// The call ended here.
    private(set) var over = false

    private let callManager: CallManager
    private let providerDelegate: ProviderDelegate
    private let after: (TimeInterval, @escaping () -> Void) -> Void
    private var ownSession: (() -> Void)?
    private var phase: CallTonePolicy.Phase?
    private var reportedRings = false
    private var reportedConnected = false
    private var muted = false

    /// Whether our calls go through CallKit: not on the simulator, whose CallKit performs the start of a call but never
    /// activates its audio session (16.12.2026); not in a walk with KHANDAQ_QA_CALL_MEDIA, which rings through no
    /// CallKit and opens nothing of the computer it runs on (CallQAMedia).
    static var carriesOurCalls: Bool {
        #if targetEnvironment(simulator)
        return false
        #else
        #if DEBUG
        if CallQAMedia.isOn {
            return false
        }
        #endif
        return true
        #endif
    }

    /// `after` runs its work on the main queue once its time is up; a stand-in in the tests.
    init(callManager: CallManager, providerDelegate: ProviderDelegate,
         after: @escaping (TimeInterval, @escaping () -> Void) -> Void = OurCallKitCall.onMainQueue) {
        self.callManager = callManager
        self.providerDelegate = providerDelegate
        self.after = after
    }

    static func onMainQueue(after delay: TimeInterval, _ work: @escaping () -> Void) {
        DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: work)
    }

    /// Gives the call to CallKit, set first for the space open now (`inRecents` false in the second space, out of the
    /// phone's Recents, DESIGN-spaces.md 9.4), its call bar showing `name`. `ownSession` runs once, if ever, when the
    /// ringback is to play in a session of the app: the call goes on without CallKit, or CallKit activated none.
    func start(calleeKey: String?, name: String, video: Bool, inRecents: Bool, ownSession: @escaping () -> Void) {
        self.ownSession = ownSession
        providerDelegate.configure(inRecents: inRecents)
        providerDelegate.ourCall = self
        after(OurCallKitCall.startTimeout) { [weak self] in
            self?.startDeadline()
        }
        after(OurCallKitCall.sessionTimeout) { [weak self] in
            self?.sessionDeadline()
        }
        callManager.startCall(uuid: uuid, calleeKey: calleeKey, video: video) { [weak self] error in
            guard let self = self, self.state == .asked, !self.over else {
                return
            }
            guard error == nil else {
                self.goOnWithout()
                return
            }
            self.state = .carried
            self.providerDelegate.reportOurCall(uuid: self.uuid, name: name, video: video)
            if self.muted {
                self.callManager.setMuted(uuid: self.uuid, muted: true)
            }
            self.reportProgress()
        }
    }

    /// CallKit performs the start of the call (ProviderDelegate.startedOurCall): false where the call no longer waits
    /// for it, as it went on without CallKit or ended.
    func startPerformed() -> Bool {
        guard state != .without, !over else {
            return false
        }
        performed = true
        return true
    }

    /// Where the call is now (CallCoordinator.updateCallTones); nil once it ended.
    func progress(_ phase: CallTonePolicy.Phase?) {
        self.phase = phase
        if phase == nil {
            over = true
        }
        reportProgress()
    }

    /// CallKit activated the audio session of the call.
    func sessionActivated() {
        sessionActive = true
    }

    /// Whether the ringback waits: for the session CallKit activates for the call, until the app's own takes its place.
    var ringbackWaits: Bool {
        return !sessionActive && !inOwnSession
    }

    /// The microphone of the call screen, told to CallKit while it carries the call, or once it takes it.
    func microphone(muted: Bool) {
        self.muted = muted
        guard state == .carried else {
            return
        }
        callManager.setMuted(uuid: uuid, muted: muted)
    }

    private func reportProgress() {
        guard state == .carried, let phase = phase else {
            return
        }
        if !reportedRings && (phase == .dialing || phase == .connected) {
            reportedRings = true
            providerDelegate.reportOurCallRings(uuid: uuid)
        }
        if !reportedConnected && phase == .connected {
            reportedConnected = true
            providerDelegate.reportOurCallConnected(uuid: uuid)
        }
    }

    /// CallKit did not perform the start in time, whatever it answered.
    private func startDeadline() {
        guard !over, state != .without, !performed else {
            return
        }
        goOnWithout()
    }

    /// CallKit activated no session in time: the ringback plays in the app's, the call stays in CallKit.
    private func sessionDeadline() {
        guard !over, state != .without, !sessionActive else {
            return
        }
        useOwnSession()
    }

    private func goOnWithout() {
        state = .without
        providerDelegate.ourCallWithoutCallKit(uuid: uuid)
        useOwnSession()
    }

    private func useOwnSession() {
        guard let ownSession = ownSession else {
            return
        }
        self.ownSession = nil
        inOwnSession = true
        ownSession()
    }
}
