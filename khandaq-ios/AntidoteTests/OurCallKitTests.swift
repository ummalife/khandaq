// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CallKit
import XCTest
@testable import Antidote

/**
 KHANDAQ (CALL-04, docs/CALL-ON-TOP.md 8.1): our call carried by CallKit as theirs are, with stand-ins for the system's
 CXCallController and CXProvider, for the call coordinator and for the clock: its start under an opaque handle, what the
 system's call bar is told, its ringback in the session CallKit activates, that session ours or the answer of theirs
 (also from the lock screen), the system's End and microphone, the second space kept out of Recents with the name its
 level allows; and the call never lost to CallKit: one that CallKit does not take, or does not start in time, goes on
 without it, and where CallKit activates no session in time the ringback plays in the app's own.
 */
final class OurCallKitTests: XCTestCase {
    private var controller: StandInCallController!
    private var provider: StandInCallKitProvider!
    private var sessionCalls: StandInSessionCalls!
    private var clock: StandInClock!
    private var callManager: CallManager!
    private var providerDelegate: ProviderDelegate!
    private var sessionsSet: [Bool] = []
    /// How many times the ringback was sent to a session of the app.
    private var ownSessions = 0

    override func setUp() {
        super.setUp()
        controller = StandInCallController()
        provider = StandInCallKitProvider()
        sessionCalls = StandInSessionCalls()
        clock = StandInClock()
        callManager = CallManager(callController: controller)
        providerDelegate = ProviderDelegate(callManager: callManager, provider: provider)
        let calls = sessionCalls
        providerDelegate.sessionCalls = { calls }
        sessionsSet = []
        ownSessions = 0
        providerDelegate.setSessionForOurCall = { [unowned self] video in
            self.sessionsSet.append(video)
        }
        controller.recents = { [unowned self] in
            self.provider.configuration.includesCallsInRecents
        }
    }

    override func tearDown() {
        providerDelegate = nil
        callManager = nil
        clock = nil
        sessionCalls = nil
        provider = nil
        controller = nil
        super.tearDown()
    }

    // MARK: - Our call

    /// Our call goes to CallKit under the opaque key of the person, as theirs comes (docs/NAMES.md 6.1): never their
    /// name, their key in the clear or a phone number; with video as it started.
    func testOurCallGoesToCallKitUnderTheOpaqueKeyOfThePerson() throws {
        let key = String(repeating: "AB", count: 32)
        let ours = makeOurCall()
        ours.start(calleeKey: key, name: "Amina", video: true, inRecents: true) {}

        XCTAssertEqual(controller.actions.count, 1)
        let start = try XCTUnwrap(controller.actions.first as? CXStartCallAction)
        XCTAssertEqual(start.callUUID, ours.uuid)
        XCTAssertEqual(start.handle.type, .generic)
        XCTAssertEqual(start.handle.value, ProviderDelegate.opaqueHandle(forKey: key))
        XCTAssertFalse(start.handle.value.contains("Amina"))
        XCTAssertFalse(start.handle.value.uppercased().contains(key), "the person's key went to CallKit in the clear")
        XCTAssertTrue(start.isVideo)
    }

    /// Once CallKit takes it, its call bar is told the name and whether it has video, then that the call rings on the
    /// other side and that it connected, each once, also where the call got there before CallKit answered.
    func testTheCallBarIsToldTheNameAndWhereTheCallIsOnceEach() {
        let ours = makeOurCall()
        ours.start(calleeKey: nil, name: "Amina", video: false, inRecents: true) { self.ownSessions += 1 }
        ours.progress(.dialing)
        XCTAssertEqual(provider.reports, [], "told before CallKit took the call")

        drainMain()
        XCTAssertEqual(ours.state, .carried)
        XCTAssertEqual(provider.reports, ["updated Amina video 0", "rings"])

        ours.progress(.dialing)
        ours.progress(.connected)
        ours.progress(.connected)
        ours.progress(nil)
        XCTAssertEqual(provider.reports, ["updated Amina video 0", "rings", "connected"])
        XCTAssertEqual(ownSessions, 0)
    }

    /// The ringback waits for the session CallKit activates for the call, the session the call goes on in
    /// (docs/SOUNDS.md rules 5 and 6); only the ringback waits.
    func testTheRingbackWaitsForTheSessionCallKitActivates() {
        let ours = carriedCall()
        XCTAssertTrue(ours.ringbackWaits)
        ours.sessionActivated()
        XCTAssertFalse(ours.ringbackWaits)

        XCTAssertFalse(CallTonePolicy.mayStart(.callOutgoing, ringbackWaits: true))
        XCTAssertTrue(CallTonePolicy.mayStart(.callOutgoing, ringbackWaits: false))
        for loop in [KhandaqSound.callIncoming, .callWaiting] {
            XCTAssertTrue(CallTonePolicy.mayStart(loop, ringbackWaits: true), "\(loop)")
        }
        // The system lists our call among its calls now (CXCallObserver): the ringback stays the ringback, never the
        // tone of a call waiting.
        let dialing = CallTonePolicy.tones(for: .dialing, hasConnected: false, isOutgoing: true, appRings: false,
                                           anotherCallActive: true)
        XCTAssertEqual(dialing.loop, .callOutgoing)
    }

    /// The microphone of the call screen is told to CallKit while it carries the call, so its call bar shows it; one
    /// turned off before CallKit took the call is told as it takes it.
    func testTheCallScreensMicrophoneIsToldToCallKit() throws {
        let ours = makeOurCall()
        ours.start(calleeKey: nil, name: "Amina", video: false, inRecents: true) {}
        ours.microphone(muted: true)
        XCTAssertEqual(controller.actions.count, 1, "told before CallKit took the call")

        drainMain()
        let told = try XCTUnwrap(controller.actions.last as? CXSetMutedCallAction)
        XCTAssertEqual(told.callUUID, ours.uuid)
        XCTAssertTrue(told.isMuted)

        ours.microphone(muted: false)
        let back = try XCTUnwrap(controller.actions.last as? CXSetMutedCallAction)
        XCTAssertFalse(back.isMuted)
        XCTAssertEqual(controller.actions.count, 3)
    }

    // MARK: - The call is never lost to CallKit

    /// Where CallKit does not take our call, it goes on without it, as every call of ours did before: the ringback
    /// plays in a session of the app at once, CallKit is told nothing more, and a start it performs later is refused.
    func testACallCallKitDoesNotTakeGoesOnWithoutIt() {
        controller.answer = NSError(domain: "CallKitStandIn", code: 1, userInfo: nil)
        let ours = makeOurCall()
        ours.start(calleeKey: nil, name: "Amina", video: false, inRecents: true) { self.ownSessions += 1 }
        drainMain()

        XCTAssertEqual(ownSessions, 1)
        XCTAssertEqual(ours.state, .without)
        XCTAssertFalse(ours.ringbackWaits)
        ours.progress(.dialing)
        ours.progress(.connected)
        ours.microphone(muted: true)
        XCTAssertEqual(provider.reports, ["ended"])
        XCTAssertEqual(controller.actions.count, 1, "CallKit was asked more than the start")

        XCTAssertFalse(providerDelegate.startedOurCall(uuid: ours.uuid, handle: "H", video: false))
        XCTAssertTrue(callManager.calls.isEmpty)
        clock.fireAll()
        XCTAssertEqual(ownSessions, 1)
    }

    /// CallKit took the call but did not perform its start in time: the call goes on without CallKit, which lets it go;
    /// a start it performs later is refused.
    func testACallWhoseStartCallKitDoesNotPerformInTimeGoesOnWithoutIt() {
        let ours = makeOurCall()
        ours.start(calleeKey: nil, name: "Amina", video: false, inRecents: true) { self.ownSessions += 1 }
        drainMain()
        XCTAssertEqual(ours.state, .carried)
        XCTAssertEqual(ownSessions, 0)

        clock.fire(OurCallKitCall.startTimeout)
        XCTAssertEqual(ours.state, .without)
        XCTAssertEqual(ownSessions, 1)
        XCTAssertFalse(ours.ringbackWaits)
        XCTAssertEqual(provider.reports, ["updated Amina video 0", "ended"])

        XCTAssertFalse(providerDelegate.startedOurCall(uuid: ours.uuid, handle: "H", video: false))
        XCTAssertTrue(callManager.calls.isEmpty)
        ours.progress(.connected)
        clock.fire(OurCallKitCall.sessionTimeout)
        XCTAssertEqual(provider.reports, ["updated Amina video 0", "ended"])
        XCTAssertEqual(ownSessions, 1)
    }

    /// CallKit did not answer the start in time: the call goes on without it, and its late answer changes nothing.
    func testACallCallKitDoesNotAnswerInTimeGoesOnWithoutIt() {
        controller.holdsAnswers = true
        let ours = makeOurCall()
        ours.start(calleeKey: nil, name: "Amina", video: false, inRecents: true) { self.ownSessions += 1 }

        clock.fire(OurCallKitCall.startTimeout)
        XCTAssertEqual(ours.state, .without)
        XCTAssertEqual(ownSessions, 1)

        controller.answerHeld(nil)
        drainMain()
        XCTAssertEqual(ours.state, .without)
        XCTAssertEqual(provider.reports, ["ended"])
        XCTAssertEqual(ownSessions, 1)
    }

    /// A start CallKit performs in time keeps the call in CallKit.
    func testACallWhoseStartCallKitPerformsInTimeStaysInIt() {
        let ours = carriedCall()
        clock.fire(OurCallKitCall.startTimeout)
        XCTAssertEqual(ours.state, .carried)
        XCTAssertEqual(ownSessions, 0)
        XCTAssertFalse(provider.reports.contains("ended"))
        XCTAssertNotNil(callManager.callWithUUID(uuid: ours.uuid))
    }

    /// CallKit activated no session in time: the call stays in CallKit, and the ringback plays in a session of the
    /// app, once.
    func testWhereCallKitActivatesNoSessionInTimeTheRingbackPlaysInOurs() {
        let ours = carriedCall()
        clock.fire(OurCallKitCall.startTimeout)
        clock.fire(OurCallKitCall.sessionTimeout)

        XCTAssertEqual(ownSessions, 1)
        XCTAssertFalse(ours.ringbackWaits)
        XCTAssertEqual(ours.state, .carried)
        XCTAssertFalse(provider.reports.contains("ended"))

        ours.sessionActivated()
        clock.fireAll()
        XCTAssertEqual(ownSessions, 1)
    }

    /// The ringback goes to a session of the app once, whatever times come after.
    func testTheRingbackGoesToASessionOfTheAppOnce() {
        let ours = makeOurCall()
        ours.start(calleeKey: nil, name: "Amina", video: false, inRecents: true) { self.ownSessions += 1 }
        drainMain()

        clock.fire(OurCallKitCall.sessionTimeout)
        XCTAssertEqual(ownSessions, 1)
        clock.fire(OurCallKitCall.startTimeout)
        XCTAssertEqual(ours.state, .without)
        XCTAssertEqual(ownSessions, 1)
    }

    /// A session CallKit activates in time keeps the ringback in it.
    func testASessionInTimeKeepsTheRingbackInIt() {
        let ours = carriedCall()
        ours.sessionActivated()
        clock.fireAll()
        XCTAssertEqual(ownSessions, 0)
        XCTAssertFalse(ours.ringbackWaits)
        XCTAssertEqual(ours.state, .carried)
    }

    /// The times of a call that ended do nothing, and a start CallKit performs after its end is refused.
    func testTheTimesOfACallThatEndedDoNothing() {
        controller.holdsAnswers = true
        let ours = makeOurCall()
        ours.start(calleeKey: nil, name: "Amina", video: false, inRecents: true) { self.ownSessions += 1 }
        ours.progress(nil)

        clock.fireAll()
        XCTAssertEqual(ownSessions, 0)
        XCTAssertEqual(ours.state, .asked)
        XCTAssertFalse(providerDelegate.startedOurCall(uuid: ours.uuid, handle: "H", video: false))
        XCTAssertTrue(callManager.calls.isEmpty)
    }

    // MARK: - The second space

    /// In the second space CallKit keeps our call out of the phone's Recents, set before the call is given to it; in
    /// the main space in Recents as before (DESIGN-spaces.md 9.4).
    func testTheSecondSpaceKeepsOurCallOutOfRecents() {
        let first = makeOurCall()
        first.start(calleeKey: nil, name: "Khandaq", video: false, inRecents: false) {}
        XCTAssertEqual(controller.recentsAtRequest, [false])
        XCTAssertFalse(provider.configuration.includesCallsInRecents)

        let second = makeOurCall()
        second.start(calleeKey: nil, name: "Amina", video: false, inRecents: true) {}
        XCTAssertEqual(controller.recentsAtRequest, [false, true])
        XCTAssertTrue(provider.configuration.includesCallsInRecents)
    }

    /// What CallKit shows of the person our call goes to: their name, but in the second space only where its level
    /// shows a caller's name, else the app's name.
    func testTheNameOfOurCallFollowsTheLevelOfTheSecondSpace() {
        XCTAssertEqual(SpaceCalls.calleeShown(name: "Amina", secondSpaceLevel: nil), "Amina")
        XCTAssertEqual(SpaceCalls.calleeShown(name: "Amina", secondSpaceLevel: .normal), "Amina")
        XCTAssertEqual(SpaceCalls.calleeShown(name: "Amina", secondSpaceLevel: .noText), "Amina")
        XCTAssertEqual(SpaceCalls.calleeShown(name: "Amina", secondSpaceLevel: .noSender), "Khandaq")
        XCTAssertEqual(SpaceCalls.calleeShown(name: "Amina", secondSpaceLevel: .off), "Khandaq")
    }

    // MARK: - CallKit's actions

    /// CallKit's start of our call keeps it, with the session set for it and not activated: CallKit activates it. A
    /// start of a call that is not ours given to CallKit is refused.
    func testCallKitsStartKeepsOurCall() {
        let ours = carriedCall(video: true)

        let call = callManager.callWithUUID(uuid: ours.uuid)
        XCTAssertEqual(call?.outgoing, true)
        XCTAssertEqual(call?.hasVideo, true)
        XCTAssertEqual(sessionsSet, [true])
        XCTAssertTrue(ours.performed)

        XCTAssertFalse(providerDelegate.startedOurCall(uuid: UUID(), handle: "H", video: false))
        XCTAssertEqual(callManager.calls.count, 1)
        XCTAssertEqual(sessionsSet, [true])
    }

    /// The session CallKit activates while it has our call is our call's: its ringback and its sound go on in it, and
    /// it answers nothing. It was the answer of every session before.
    func testTheSessionCallKitActivatesForOurCallIsNotAnAnswer() {
        let ours = carriedCall(video: true)
        providerDelegate.sessionActivated()

        XCTAssertEqual(sessionCalls.said, ["our session"])
        XCTAssertEqual(ProviderDelegate.activation(of: callManager.calls), .ourCall)
        XCTAssertEqual(callManager.calls.first?.uuid, ours.uuid)
    }

    /// Their call answered in CallKit, on the lock screen too (the app's lock waits for the call's end,
    /// DESIGN-spaces.md 13.1): the session CallKit activates answers it, with video as it came.
    func testTheSessionCallKitActivatesForTheirCallAnswersIt() {
        let expected = expectation(description: "reported")
        let uuid = UUID()
        providerDelegate.reportIncomingCall(uuid: uuid, callerKey: nil, callerName: "Amina", hasVideo: true) { error in
            XCTAssertNil(error)
            expected.fulfill()
        }
        wait(for: [expected], timeout: 2)
        XCTAssertEqual(provider.reports, ["incoming"])
        XCTAssertEqual(callManager.callWithUUID(uuid: uuid)?.outgoing, false)

        providerDelegate.sessionActivated()
        XCTAssertEqual(sessionCalls.said, ["answer video 1"])
        XCTAssertEqual(ProviderDelegate.activation(of: []), .answer(video: false))
    }

    /// Without a session open, the session CallKit activates reaches nothing.
    func testWithoutASessionTheActivationReachesNothing() {
        let ours = carriedCall()
        providerDelegate.sessionCalls = { nil }
        providerDelegate.sessionActivated()
        XCTAssertEqual(sessionCalls.said, [])
        XCTAssertNotNil(callManager.callWithUUID(uuid: ours.uuid))
    }

    /// The system's End (its call bar, the lock screen, a headset) ends a call it has as the End of the call screen
    /// does, ours and theirs, and CallKit lets it go; one it does not have is refused.
    func testTheSystemsEndEndsTheCallAsTheCallScreensEndDoes() {
        let ours = carriedCall()
        XCTAssertTrue(providerDelegate.endedFromSystem(callUUID: ours.uuid))
        XCTAssertNil(callManager.callWithUUID(uuid: ours.uuid))
        XCTAssertEqual(sessionCalls.said, ["ended"])

        let theirs = UUID()
        callManager.add(call: Call(uuid: theirs, handle: "H"))
        XCTAssertTrue(providerDelegate.endedFromSystem(callUUID: theirs))
        XCTAssertTrue(callManager.calls.isEmpty)
        XCTAssertEqual(sessionCalls.said, ["ended", "ended"])

        XCTAssertFalse(providerDelegate.endedFromSystem(callUUID: UUID()))
        XCTAssertEqual(sessionCalls.said, ["ended", "ended"])
    }

    /// The system's microphone switch reaches the microphone of a call it has, ours and theirs; one it does not have is
    /// refused.
    func testTheSystemsMicrophoneReachesTheCall() {
        let ours = carriedCall()
        XCTAssertTrue(providerDelegate.mutedFromSystem(callUUID: ours.uuid, muted: true))
        XCTAssertTrue(providerDelegate.mutedFromSystem(callUUID: ours.uuid, muted: false))

        let theirs = UUID()
        callManager.add(call: Call(uuid: theirs, handle: "H"))
        XCTAssertTrue(providerDelegate.mutedFromSystem(callUUID: theirs, muted: true))

        XCTAssertFalse(providerDelegate.mutedFromSystem(callUUID: UUID(), muted: true))
        XCTAssertEqual(sessionCalls.said, ["muted 1", "muted 0", "muted 1"])
    }

    /// The end of a call tells CallKit that every call it has ended, ours as theirs.
    func testTheEndOfACallTellsCallKitOfOurCallToo() {
        let ours = carriedCall()
        providerDelegate.endIncomingCalls()
        XCTAssertEqual(provider.reports.filter { $0 == "ended" }.count, 1)
        XCTAssertNil(callManager.callWithUUID(uuid: ours.uuid))
    }

    // MARK: - Helpers

    private func makeOurCall() -> OurCallKitCall {
        let clock = self.clock!
        return OurCallKitCall(callManager: callManager, providerDelegate: providerDelegate,
                              after: { delay, work in clock.add(delay, work) })
    }

    /// Our call as CallKit takes it and performs its start.
    private func carriedCall(video: Bool = false) -> OurCallKitCall {
        let ours = makeOurCall()
        ours.start(calleeKey: nil, name: "Amina", video: video, inRecents: true) { self.ownSessions += 1 }
        drainMain()
        XCTAssertTrue(providerDelegate.startedOurCall(uuid: ours.uuid, handle: "H", video: video))
        return ours
    }

    /// CallManager answers on the main queue: what it queued runs before this returns.
    private func drainMain() {
        let drained = expectation(description: "main queue")
        DispatchQueue.main.async {
            drained.fulfill()
        }
        wait(for: [drained], timeout: 2)
    }
}

/// Stands in for CXCallController: keeps the actions asked and answers each with `answer`, or holds the answers.
private final class StandInCallController: CallKitRequesting {
    var answer: Error?
    var holdsAnswers = false
    /// What CallKit is set to keep in Recents as each request is made.
    var recents: () -> Bool? = { nil }
    private(set) var actions: [CXAction] = []
    private(set) var recentsAtRequest: [Bool] = []
    private var held: [(Error?) -> Void] = []

    func request(_ transaction: CXTransaction, completion: @escaping (Error?) -> Void) {
        actions += transaction.actions
        if transaction.actions.contains(where: { $0 is CXStartCallAction }), let inRecents = recents() {
            recentsAtRequest.append(inRecents)
        }
        if holdsAnswers {
            held.append(completion)
        } else {
            completion(answer)
        }
    }

    func answerHeld(_ error: Error?) {
        let answers = held
        held = []
        answers.forEach { $0(error) }
    }
}

/// Stands in for CXProvider: keeps what it is told, in words.
private final class StandInCallKitProvider: CallKitProviding {
    var configuration = ProviderDelegate.providerConfiguration
    private(set) var reports: [String] = []

    func setDelegate(_ delegate: CXProviderDelegate?, queue: DispatchQueue?) {
    }

    func reportNewIncomingCall(with uuid: UUID, update: CXCallUpdate, completion: @escaping (Error?) -> Void) {
        reports.append("incoming")
        completion(nil)
    }

    func reportCall(with uuid: UUID, updated update: CXCallUpdate) {
        reports.append("updated \(update.localizedCallerName ?? "-") video \(update.hasVideo ? 1 : 0)")
    }

    func reportCall(with uuid: UUID, endedAt dateEnded: Date?, reason endedReason: CXCallEndedReason) {
        reports.append("ended")
    }

    func reportOutgoingCall(with uuid: UUID, startedConnectingAt dateStartedConnecting: Date?) {
        reports.append("rings")
    }

    func reportOutgoingCall(with uuid: UUID, connectedAt dateConnected: Date?) {
        reports.append("connected")
    }
}

/// Stands in for the call coordinator: keeps what CallKit's actions do to it, in words.
private final class StandInSessionCalls: CallKitSessionCalls {
    private(set) var said: [String] = []

    func callKitActivatedSession(forAnswerWithVideo video: Bool) {
        said.append("answer video \(video ? 1 : 0)")
    }

    func callKitActivatedSessionForOurCall() {
        said.append("our session")
    }

    func callKitEnded() {
        said.append("ended")
    }

    func callKitMuted(_ muted: Bool) {
        said.append("muted \(muted ? 1 : 0)")
    }
}

/// Stands in for the clock: keeps the work set for later, run only when the test says its time is up, once.
private final class StandInClock {
    private var pending: [(delay: TimeInterval, work: () -> Void)] = []

    func add(_ delay: TimeInterval, _ work: @escaping () -> Void) {
        pending.append((delay, work))
    }

    func fire(_ delay: TimeInterval) {
        let due = pending.filter { $0.delay == delay }
        pending = pending.filter { $0.delay != delay }
        due.forEach { $0.work() }
    }

    func fireAll() {
        let due = pending
        pending = []
        due.forEach { $0.work() }
    }
}
