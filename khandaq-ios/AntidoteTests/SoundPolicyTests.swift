// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CallKit
import XCTest
@testable import Antidote

/**
 The sounds of docs/SOUNDS.md: which chat sound plays now (ChatSoundPolicy), the call tones (CallTonePolicy),
 a wake banner that rang for its message (WakeBanners.rang), and the files and the switch behind them. One
 test per rule, so that a rule taken out fails its own test.
 */
class SoundPolicyTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)

    /// A message from someone else, as it arrives in front, in another chat, with nothing to keep it quiet.
    private func message(_ change: (inout ChatSoundFacts) -> Void = { _ in }) -> KhandaqSound? {
        var facts = ChatSoundFacts(event: .message)
        facts.now = now
        change(&facts)
        return ChatSoundPolicy.sound(for: facts)
    }

    private func event(_ event: ChatSoundEvent, _ change: (inout ChatSoundFacts) -> Void = { _ in }) -> KhandaqSound? {
        return message {
            $0.event = event
            change(&$0)
        }
    }

    // MARK: Rule 1, message_in

    func testAMessageInTheOpenChatPlaysMessageIn() {
        XCTAssertEqual(message { $0.chatIsOpen = true }, .messageIn)
    }

    func testOurOwnMessagesAreQuiet() {
        XCTAssertNil(message { $0.isOwn = true })
        XCTAssertNil(message {
            $0.isOwn = true
            $0.chatIsOpen = true
        })
    }

    func testHistoryAndBacklogAreQuiet() {
        XCTAssertNil(message { $0.isBacklog = true })
        XCTAssertNil(message {
            $0.isBacklog = true
            $0.chatIsOpen = true
        })
    }

    func testAMutedChatIsQuiet() {
        XCTAssertNil(message { $0.chatIsMuted = true })
        XCTAssertNil(message {
            $0.chatIsMuted = true
            $0.chatIsOpen = true
        })
    }

    func testSystemLinesEditsReactionsAndDeletionsAreQuiet() {
        for quiet in [ChatSoundEvent.systemLine, .edit, .reaction, .deletion] {
            XCTAssertNil(event(quiet), "\(quiet)")
            XCTAssertNil(event(quiet) { $0.chatIsOpen = true }, "\(quiet) in the open chat")
        }
    }

    // MARK: Rule 2, message_out

    func testASendPlaysMessageOut() {
        XCTAssertEqual(event(.sent), .messageOut)
    }

    func testARetryOrAResendIsQuiet() {
        XCTAssertNil(event(.resent))
    }

    // MARK: Rule 3, notification

    func testAMessageInAnotherChatPlaysTheNotification() {
        XCTAssertEqual(message(), .notification)
    }

    func testInTheBackgroundEvenTheOpenChatNotifies() {
        XCTAssertEqual(message {
            $0.appIsActive = false
            $0.chatIsOpen = true
        }, .notification)
    }

    func testARequestNotifiesAsAMessageDoes() {
        XCTAssertEqual(event(.request), .notification)
        XCTAssertNil(event(.request) { $0.isBacklog = true })
    }

    func testAPushStandsForWhatItsEventKeySays() {
        XCTAssertEqual(ChatSoundEvent(pushEventKey: "r:0A1B2C:❤️"), .reaction)
        XCTAssertEqual(ChatSoundEvent(pushEventKey: "t:0A1B2C"), .message)
        XCTAssertEqual(ChatSoundEvent(pushEventKey: "f:0A1B2C"), .message)
        XCTAssertEqual(ChatSoundEvent(pushEventKey: nil), .message)
    }

    /// Rule 3, never twice: a local notification that takes the place of a wake banner which rang a moment ago
    /// is about the same message.
    func testAWakeBannerRingsForItsMessageForAMinute() {
        XCTAssertTrue(WakeBanners.rang(deliveredAt: [now.addingTimeInterval(-10)], now: now))
        XCTAssertTrue(WakeBanners.rang(deliveredAt: [now.addingTimeInterval(-600), now.addingTimeInterval(-59)], now: now))
        XCTAssertFalse(WakeBanners.rang(deliveredAt: [now.addingTimeInterval(-61)], now: now))
        XCTAssertFalse(WakeBanners.rang(deliveredAt: [], now: now))
    }

    // MARK: Rule 4, bursts

    func testOneChatSoundPerBurst() {
        let justNow = now.addingTimeInterval(-1)
        XCTAssertNil(message { $0.lastChatSoundAt = justNow })
        XCTAssertNil(message {
            $0.lastChatSoundAt = justNow
            $0.chatIsOpen = true
        })
        XCTAssertNil(event(.request) { $0.lastChatSoundAt = justNow })
        XCTAssertEqual(message { $0.lastChatSoundAt = self.now.addingTimeInterval(-ChatSoundPolicy.burstInterval) },
                       .notification)
    }

    func testMessageOutIsNotHeldBackByTheBurstLimit() {
        XCTAssertEqual(event(.sent) { $0.lastChatSoundAt = self.now }, .messageOut)
    }

    // MARK: Rule 6, silence

    func testDuringACallNoChatSoundPlays() {
        XCTAssertNil(message { $0.inCall = true })
        XCTAssertNil(message {
            $0.inCall = true
            $0.chatIsOpen = true
        })
        XCTAssertNil(event(.sent) { $0.inCall = true })
        XCTAssertNil(event(.request) { $0.inCall = true })
    }

    // MARK: Rule 7, Sounds in chat

    func testTheSwitchSilencesMessageInWithoutANotificationInstead() {
        XCTAssertNil(message {
            $0.chatSoundsEnabled = false
            $0.chatIsOpen = true
        })
    }

    func testTheSwitchSilencesMessageOut() {
        XCTAssertNil(event(.sent) { $0.chatSoundsEnabled = false })
    }

    func testTheSwitchLeavesTheNotificationAlone() {
        XCTAssertEqual(message { $0.chatSoundsEnabled = false }, .notification)
    }

    func testSoundsInChatAreOnByDefault() {
        let key = "user-info/chat-sounds"
        let stored = UserDefaults.standard.object(forKey: key)
        defer {
            UserDefaults.standard.set(stored, forKey: key)
        }
        UserDefaults.standard.removeObject(forKey: key)
        let defaults = UserDefaultsManager()
        XCTAssertTrue(defaults.chatSoundsEnabled)
        defaults.chatSoundsEnabled = false
        XCTAssertFalse(UserDefaultsManager().chatSoundsEnabled)
    }

    func testTheSwitchIsTranslated() {
        assertTranslated(["air_settings_chat_sounds", "air_settings_chat_sounds_note"])
    }

    // MARK: Rule 5, calls

    private func tones(_ phase: CallTonePolicy.Phase?, hasConnected: Bool = false, isOutgoing: Bool = false,
                       appRings: Bool = false, anotherCallActive: Bool = false) -> CallTonePolicy.Tones {
        return CallTonePolicy.tones(for: phase, hasConnected: hasConnected, isOutgoing: isOutgoing, appRings: appRings,
                                    anotherCallActive: anotherCallActive)
    }

    func testWhereCallKitRingsTheAppStaysQuiet() {
        XCTAssertEqual(tones(.ringing), CallTonePolicy.Tones(loop: nil, once: nil))
        XCTAssertEqual(tones(.ringing, anotherCallActive: true), CallTonePolicy.Tones(loop: nil, once: nil))
    }

    func testWithoutCallKitTheAppRings() {
        XCTAssertEqual(tones(.ringing, appRings: true), CallTonePolicy.Tones(loop: .callIncoming, once: nil))
    }

    func testDuringAnotherCallItIsCallWaiting() {
        XCTAssertEqual(tones(.ringing, appRings: true, anotherCallActive: true), CallTonePolicy.Tones(loop: .callWaiting, once: nil))
    }

    func testOurCallRingsBackUntilAnswered() {
        XCTAssertEqual(tones(.dialing, isOutgoing: true), CallTonePolicy.Tones(loop: .callOutgoing, once: nil))
    }

    func testAConnectedCallStopsTheLoopsAndPlaysOnce() {
        XCTAssertEqual(tones(.connected, isOutgoing: true), CallTonePolicy.Tones(loop: nil, once: .callConnected))
        XCTAssertEqual(tones(.connected), CallTonePolicy.Tones(loop: nil, once: .callConnected))
        XCTAssertEqual(tones(.connected, hasConnected: true), CallTonePolicy.Tones(loop: nil, once: nil))
    }

    func testAConnectedCallEndsWithCallEnded() {
        XCTAssertEqual(tones(nil, hasConnected: true), CallTonePolicy.Tones(loop: nil, once: .callEnded))
        XCTAssertEqual(tones(nil, hasConnected: true, isOutgoing: true), CallTonePolicy.Tones(loop: nil, once: .callEnded))
    }

    func testOurCallDeclinedCancelledOrFailedEndsWithCallEnded() {
        XCTAssertEqual(tones(nil, isOutgoing: true), CallTonePolicy.Tones(loop: nil, once: .callEnded))
    }

    func testAMissedOrDeclinedIncomingCallEndsQuietly() {
        XCTAssertEqual(tones(nil), CallTonePolicy.Tones(loop: nil, once: nil))
        XCTAssertEqual(tones(nil, appRings: true), CallTonePolicy.Tones(loop: nil, once: nil))
    }

    func testTheAppRingsOnlyWhereCallKitCouldNotTakeTheCall() {
        func callKit(_ code: CXErrorCodeIncomingCallError.Code) -> NSError {
            return NSError(domain: CXErrorCodeIncomingCallError.errorDomain, code: code.rawValue)
        }
        XCTAssertFalse(CallTonePolicy.appRings(callKitError: nil))
        XCTAssertTrue(CallTonePolicy.appRings(callKitError: callKit(.unknown)))
        XCTAssertTrue(CallTonePolicy.appRings(callKitError: callKit(.unentitled)))
        XCTAssertTrue(CallTonePolicy.appRings(callKitError: NSError(domain: NSCocoaErrorDomain, code: 1)))
        for heldBack in [CXErrorCodeIncomingCallError.Code.callUUIDAlreadyExists, .filteredByDoNotDisturb, .filteredByBlockList] {
            XCTAssertFalse(CallTonePolicy.appRings(callKitError: callKit(heldBack)), "\(heldBack.rawValue)")
        }
        // Restricted sharing, a protected app, Communication Safety, and what later systems add.
        for code in 5...9 {
            XCTAssertFalse(CallTonePolicy.appRings(callKitError: NSError(domain: CXErrorCodeIncomingCallError.errorDomain, code: code)),
                           "\(code)")
        }
    }

    // MARK: Files

    func testEverySoundIsInTheAppAsANotificationCanPlayIt() {
        for sound in KhandaqSound.allCases {
            XCTAssertNotNil(Bundle.main.url(forResource: sound.rawValue, withExtension: "caf"), sound.rawValue)
            XCTAssertEqual(sound.fileName, sound.rawValue + ".caf")
        }
    }
}
