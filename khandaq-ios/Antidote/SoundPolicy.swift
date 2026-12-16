// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CallKit
import Foundation

/// KHANDAQ (sounds, 29.11.2026): the sounds of docs/SOUNDS.md, by the names of their files in Sounds/
/// (`python3 scripts/build-sounds.py export ios`). The push extension compiles this file too.
enum KhandaqSound: String, CaseIterable {
    case messageIn = "khandaq_message_in"
    case messageOut = "khandaq_message_out"
    case notification = "khandaq_notification"
    case callIncoming = "khandaq_call_incoming"
    case callWaiting = "khandaq_call_waiting"
    case callOutgoing = "khandaq_call_outgoing"
    case callConnected = "khandaq_call_connected"
    case callEnded = "khandaq_call_ended"

    static let fileExtension = "caf"

    /// The name a notification gives its sound by: the file in the app's main bundle.
    var fileName: String {
        return rawValue + "." + KhandaqSound.fileExtension
    }

    /// The sounds a set gives (docs/SOUNDS.md, "Sound sets"); the call sounds are the same in every set.
    var isChatSound: Bool {
        switch self {
            case .messageIn, .messageOut, .notification:
                return true
            case .callIncoming, .callWaiting, .callOutgoing, .callConnected, .callEnded:
                return false
        }
    }

    /// KHANDAQ (sound sets, 30.11.2026): the name of this sound's file in `set`, without its extension. Drops and the
    /// calls keep the names version 1 shipped (khandaq_<sound>); another set's chat sounds are khandaq_<set>_<sound>.
    func resourceName(in set: SoundSet) -> String {
        guard isChatSound, set != .drops else {
            return rawValue
        }
        return KhandaqSound.prefix + set.rawValue + "_" + String(rawValue.dropFirst(KhandaqSound.prefix.count))
    }

    func fileName(in set: SoundSet) -> String {
        return resourceName(in: set) + "." + KhandaqSound.fileExtension
    }

    private static let prefix = "khandaq_"
}

/// KHANDAQ (sound sets, 30.11.2026): the sets of chat sounds the person picks from (docs/SOUNDS.md, rule 9), in the
/// order the settings list them. The id is what is stored; an id this version does not know (a set a newer version
/// added) counts as Drops.
enum SoundSet: String, CaseIterable {
    case drops
    case clicks
    case wood
    case paper
    case bubbles

    init(id: String?) {
        self = id.flatMap { SoundSet(rawValue: $0) } ?? .drops
    }
}

/// What happened, for the chat sounds (docs/SOUNDS.md, rules 1 to 3).
enum ChatSoundEvent {
    /// A text or a file came into a chat.
    case message
    /// A line of the chat itself: joined, left, renamed, a call.
    case systemLine
    case edit
    case reaction
    case deletion
    /// A contact request or an invitation to a group: not a message, it notifies as one does.
    case request
    /// One send action on this device: a text, a photo or file, a voice message, a location, a forward.
    case sent
    /// A retry or a resend of a message that went once already.
    case resent

    /// The event a push stands for, by the key its preview names in `khq_ev` (docs/PUSH_PREVIEWS.md): a
    /// reaction by `r:`; anything else, and a push whose preview did not open, as a message.
    init(pushEventKey key: String?) {
        self = key?.hasPrefix("r:") == true ? .reaction : .message
    }
}

/// Everything the chat sound depends on (docs/SOUNDS.md, "Tests"). The Ring/Silent switch is not here: a
/// system sound and a notification sound keep it by themselves.
struct ChatSoundFacts {
    var event: ChatSoundEvent
    /// Ours: sent from this device or another of ours, or come back from a relay or a history sync.
    var isOwn = false
    /// History or backlog: a group's history sync, a relay's backlog, what a contact queued while we were away.
    var isBacklog = false
    /// The chat is open on screen.
    var chatIsOpen = false
    var appIsActive = true
    /// Muted in a way other than muted_until: a member muted in a group (OCTGroupPeer.peerNotificationsSilent), for
    /// good; a mention of us breaks it as it breaks muted_until.
    var chatIsMuted = false
    /// A call is on: ours, or one of the phone.
    var inCall = false
    /// Settings > Notifications > Sounds in chat.
    var chatSoundsEnabled = true
    /// KHANDAQ (task 19C, NOT-09): our status is Busy and Settings > Notifications > Sound while Busy is off.
    var busyQuiet = false
    /// When message_in or notification last played.
    var lastChatSoundAt: Date?
    var now = Date()
    /// Settings > Notifications > Sound set (rule 9).
    var soundSet = SoundSet.drops
    /// KHANDAQ (mute for a time, 30.11.2026): the chat's muted_until (rule 11, ChatMute), read against `now`.
    var mutedUntil: Int64 = 0
    /// The message mentions us (a group's message).
    var mentionsMe = false
    /// The chat is Khandaq Community, where a mention does not break a mute.
    var isCommunity = false
    /// KHANDAQ (a chat's own sound, 30.11.2026): the chat's sound (rule 10).
    var chatSound = ChatSound.standard
    /// KHANDAQ (push sounds, 30.11.2026): the decision is made in the push extension (rule 14), which cannot withdraw a
    /// notification: a muted chat's push is made passive there.
    var inPushExtension = false
    /// KHANDAQ (GRP-08): a group's message that Only when someone mentions you holds back (GroupMentionsOnly): it shows
    /// no notification or band and plays no notification sound; in the chat open on screen it still plays message_in.
    var heldByMentionsOnly = false

    init(event: ChatSoundEvent) {
        self.event = event
    }
}

/// KHANDAQ (GRP-08): Settings > Notifications > Groups > Only when someone mentions you, as the desktop has it. On, a
/// message of a group tells of itself (a sound, a band, a notification) only when it mentions us, Khandaq Community
/// included, or is a private message to us; any other still counts as unread on the group's row. A reaction to our
/// message is not a message of the group and is not held back. A message of a contact never is.
enum GroupMentionsOnly {
    static func holds(mentionsOnly: Bool, isGroup: Bool, mentionsMe: Bool, isPrivate: Bool) -> Bool {
        return mentionsOnly && isGroup && !mentionsMe && !isPrivate
    }
}

/// KHANDAQ (a chat's own sound, 30.11.2026): what a chat rings with (docs/SOUNDS.md, rule 10), stored with the chat
/// on this device as a string: "" for Default (the global set), a set id, "none" for No sound.
enum ChatSound: Equatable {
    /// Default: the global set.
    case standard
    /// A set of its own, for the chat's notification only.
    case set(SoundSet)
    /// No sound: the chat's notifications show without a sound, and message_in does not play in it.
    case noSound

    static let noSoundId = "none"

    /// A value this version does not know (a set a newer version added) counts as Default.
    init(stored: String?) {
        guard let stored = stored, !stored.isEmpty else {
            self = .standard
            return
        }
        if stored == ChatSound.noSoundId {
            self = .noSound
        }
        else if let set = SoundSet(rawValue: stored) {
            self = .set(set)
        }
        else {
            self = .standard
        }
    }

    var stored: String {
        switch self {
            case .standard:
                return ""
            case .set(let set):
                return set.rawValue
            case .noSound:
                return ChatSound.noSoundId
        }
    }
}

/// KHANDAQ (mute for a time, 30.11.2026): a chat's muted_until (docs/SOUNDS.md, rule 11), a Unix time in seconds: 0
/// is not muted, `forever` and anything above it is muted for good. Nothing runs when a time runs out: every decision
/// reads the field with the clock of its moment.
enum ChatMute {
    /// The largest 32-bit value.
    static let forever: Int64 = 2_147_483_647
    /// A time picked further ahead than this counts as Forever: a year of 365 days.
    static let longest: Int64 = 365 * 86_400

    /// The fixed times of the menu.
    enum Duration: CaseIterable {
        case hour
        case eightHours
        case twelveHours
        case day
        case threeDays

        var seconds: Int64 {
            switch self {
                case .hour:
                    return 3_600
                case .eightHours:
                    return 28_800
                case .twelveHours:
                    return 43_200
                case .day:
                    return 86_400
                case .threeDays:
                    return 259_200
            }
        }
    }

    /// Muted at `now`: `now < mutedUntil`, or muted for good.
    static func isMuted(_ mutedUntil: Int64, at now: Date) -> Bool {
        return isForever(mutedUntil) || now.timeIntervalSince1970 < Double(mutedUntil)
    }

    static func isForever(_ mutedUntil: Int64) -> Bool {
        return mutedUntil >= forever
    }

    /// muted_until for one of the fixed times, from `now`.
    static func until(_ duration: Duration, now: Date) -> Int64 {
        return seconds(of: now) + duration.seconds
    }

    /// muted_until for a time picked in "Until a date and time": nil for a time not later than now (refused), Forever
    /// for one more than a year ahead.
    static func until(picked: Date, now: Date) -> Int64? {
        guard picked.timeIntervalSince1970 > now.timeIntervalSince1970 else {
            return nil
        }
        let value = Int64(picked.timeIntervalSince1970.rounded(.up))
        if value - seconds(of: now) > longest || isForever(value) {
            return forever
        }
        return value
    }

    private static func seconds(of date: Date) -> Int64 {
        return Int64(date.timeIntervalSince1970.rounded(.down))
    }
}

/// KHANDAQ (sound sets, 30.11.2026): the whole decision of ChatSoundPolicy (docs/SOUNDS.md, "Tests"): whether the
/// notification shows as far as muting goes, the sound, if any, and the set whose file plays it.
struct ChatSoundDecision: Equatable {
    /// KHANDAQ (mute for a time, 30.11.2026): what muting leaves of a notification (rule 11). The app's other filters
    /// (our own messages, the chat open on screen, the backlog) stay where they are.
    enum Presentation: Equatable {
        case shown
        /// The chat is muted: no notification, no band, no sound.
        case hidden
        /// The chat is muted and the push extension has its notification (rule 14): delivered with no sound and
        /// interruptionLevel .passive (no banner, the screen stays dark), for the app to remove when it next runs.
        case passive
    }

    var presentation = Presentation.shown
    var sound: KhandaqSound?
    var soundSet = SoundSet.drops

    /// Whether it counts for the burst limit (rule 4): message_in or notification plays. A muted chat never does.
    var movesBurstClock: Bool {
        return sound == .messageIn || sound == .notification
    }

    /// The file without its extension, as the bundle names it; nil for no sound.
    var resourceName: String? {
        return sound?.resourceName(in: soundSet)
    }

    /// The file a notification names its sound by; nil for no sound.
    var fileName: String? {
        return sound?.fileName(in: soundSet)
    }
}

/// KHANDAQ (sounds, 29.11.2026): which chat sound plays now, if any, by the rules of docs/SOUNDS.md.
enum ChatSoundPolicy {
    /// At most one chat sound, message_in or notification, in this time across all chats (rule 4).
    static let burstInterval: TimeInterval = 1.5

    /// KHANDAQ (sound sets, 30.11.2026): the whole decision. Rules 1 to 8 decide whether a sound plays, the set
    /// (rule 9) which file; a muted chat (rule 11) shows nothing and plays nothing.
    static func decision(for facts: ChatSoundFacts) -> ChatSoundDecision {
        var decision = ChatSoundDecision(presentation: .shown, sound: nil, soundSet: facts.soundSet)
        switch facts.event {
            case .message, .request, .reaction:
                if isMuted(facts) {
                    decision.presentation = facts.inPushExtension ? .passive : .hidden
                    return decision
                }
                // KHANDAQ (GRP-08): as the desktop decides it, held back but heard in the chat open on screen.
                if facts.event == .message && facts.heldByMentionsOnly && !facts.chatIsOpen {
                    decision.presentation = facts.inPushExtension ? .passive : .hidden
                    return decision
                }
            case .sent, .resent, .systemLine, .edit, .deletion:
                break
        }
        decision.sound = ruledSound(for: facts)
        // KHANDAQ (a chat's own sound, 30.11.2026): rule 10. No sound silences the chat's notification and message_in;
        // a set of its own gives its notification only, and message_in and message_out stay with the global set.
        switch facts.chatSound {
            case .noSound where decision.sound == .notification || decision.sound == .messageIn:
                decision.sound = nil
            case .set(let set) where decision.sound == .notification:
                decision.soundSet = set
            case .standard, .set, .noSound:
                break
        }
        return decision
    }

    static func sound(for facts: ChatSoundFacts) -> KhandaqSound? {
        return decision(for: facts).sound
    }

    /// KHANDAQ (mute for a time, 30.11.2026): whether the chat is muted for this message at `facts.now` (rule 11):
    /// `now < muted_until`, or muted for good; a mention of us breaks either, except in Khandaq Community. KHANDAQ
    /// (GRP-08, docs/DESIGN-group-mentions-hidden.md, case a14): so it does a member's mute in a group, as on Android
    /// and the desktop.
    static func isMuted(_ facts: ChatSoundFacts) -> Bool {
        guard facts.chatIsMuted || ChatMute.isMuted(facts.mutedUntil, at: facts.now) else {
            return false
        }
        return !(facts.mentionsMe && !facts.isCommunity)
    }

    /// The sound of rules 1 to 8, for a chat that is not muted.
    private static func ruledSound(for facts: ChatSoundFacts) -> KhandaqSound? {
        // Rule 6: during a call no chat sound plays.
        if facts.inCall {
            return nil
        }
        // KHANDAQ (task 19C, NOT-09): while Busy, without Sound while Busy, none either, as on the desktop: the
        // notification shows without its sound.
        if facts.busyQuiet {
            return nil
        }
        switch facts.event {
            case .sent:
                // Rules 2 and 7; message_out is never held back by the burst limit.
                return facts.chatSoundsEnabled ? .messageOut : nil
            case .resent, .systemLine, .edit, .reaction, .deletion:
                // Rules 1 and 2.
                return nil
            case .message, .request:
                break
        }
        // Rule 1.
        if facts.isOwn {
            return nil
        }
        if facts.isBacklog {
            return nil
        }
        // Rule 4.
        if let last = facts.lastChatSoundAt, facts.now.timeIntervalSince(last) < burstInterval {
            return nil
        }
        // Rules 1 and 7: the open chat rings message_in, and only that, while the switch is on.
        if facts.event == .message && facts.appIsActive && facts.chatIsOpen {
            return facts.chatSoundsEnabled ? .messageIn : nil
        }
        // Rule 3.
        return .notification
    }
}

/// KHANDAQ (sounds, 29.11.2026): the call tones of docs/SOUNDS.md, rule 5.
enum CallTonePolicy {
    enum Phase {
        /// An incoming call waits to be answered.
        case ringing
        /// Our call waits for the other side.
        case dialing
        case connected
    }

    /// What a call's tones do: the loop that plays while the call is where it is, and a tone played once on
    /// the way there.
    struct Tones: Equatable {
        var loop: KhandaqSound?
        var once: KhandaqSound?
    }

    /// The tones of a call in `phase`; nil is a call that ended. `hasConnected`: it was connected before.
    /// `appRings`: CallKit did not ring this incoming call (appRings(callKitError:)). `anotherCallActive`:
    /// another call, of the phone, is on.
    static func tones(for phase: Phase?, hasConnected: Bool, isOutgoing: Bool, appRings: Bool,
                      anotherCallActive: Bool) -> Tones {
        guard let phase = phase else {
            // A connected call that ends, and our call declined, cancelled or failed; never a missed or
            // declined incoming one.
            return Tones(loop: nil, once: hasConnected || isOutgoing ? .callEnded : nil)
        }
        switch phase {
            case .ringing:
                // CallKit rings with the system ringtone; the app rings only where it does not.
                guard appRings else {
                    return Tones(loop: nil, once: nil)
                }
                return Tones(loop: anotherCallActive ? .callWaiting : .callIncoming, once: nil)
            case .dialing:
                return Tones(loop: .callOutgoing, once: nil)
            case .connected:
                return Tones(loop: nil, once: hasConnected ? nil : .callConnected)
        }
    }

    /// Whether the app rings an incoming call itself, by CallKit's answer to its report: only where CallKit
    /// could not take the call (an error of its own, CallKit not allowed), not where it rings, has the call
    /// already, or held it back on purpose (Focus, the block list, restricted sharing, a protected app,
    /// Communication Safety, and whatever later systems add).
    static func appRings(callKitError error: NSError?) -> Bool {
        guard let error = error else {
            return false
        }
        guard error.domain == CXErrorCodeIncomingCallError.errorDomain else {
            return true
        }
        switch error.code {
            case CXErrorCodeIncomingCallError.Code.unknown.rawValue,
                 CXErrorCodeIncomingCallError.Code.unentitled.rawValue:
                return true
            default:
                return false
        }
    }

    /// KHANDAQ (CALL-04): whether `loop` may start now. The ringback of our call that CallKit carries waits for the
    /// session CallKit activates for it, the call's session (rule 6; OurCallKitCall.ringbackWaits).
    static func mayStart(_ loop: KhandaqSound, ringbackWaits: Bool) -> Bool {
        return loop != .callOutgoing || !ringbackWaits
    }
}
