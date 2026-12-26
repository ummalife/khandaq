// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/**
 KHANDAQ (APP-13 i14, docs/SPOKEN.md sections 6 and 7; Android's AirChatSpeech, accessibility A-10, WCAG 4.1.3): what
 VoiceOver is told of the conversation in front by itself, by an announcement after what it says, as Android tells
 TalkBack. Before, a message that came while the conversation was open changed its log in silence.

 A message of theirs that comes while the conversation is in front is told once: who wrote it and the start of its
 words, or what it brings, as its row in the list of chats says them (`words`). Ours are not, nor a service line, a
 call, a note of Saved Messages or a row a group synced from before (`speaks`); nor what comes under "Unread messages"
 while what was missed comes (AirAbsenceMark.holdsWhatComes), or what came while the conversation was away: its
 conversation asks before it reads the words, and only while VoiceOver runs (`listening`). Messages that come close
 together are told as one: each waits `settle` for the next, which takes its place, so a burst tells its newest,
 `longestWait` after its first at the latest.

 Nothing is told while the conversation is not in front: away from the screen, another screen or its dossier over it,
 under a lock, the app not active, in another space than the one it came in (`isOpen`). What waits as it goes out of
 front is not told, now or once it is back: the app leaving the screen, a lock that comes or goes, another screen that
 comes over it, and its conversation going (`stop`). A lock holds nothing for later, as Android's does not. Main
 thread.
 */
final class AirChatSpeech {
    /// How long a message waits for the next one before it is told (Android's SETTLE_MS).
    static let settle: TimeInterval = 0.6
    /// The longest a burst keeps VoiceOver waiting: its newest is told this long after its first at the latest
    /// (Android's LONGEST_WAIT_MS).
    static let longestWait: TimeInterval = 2

    /// What tells VoiceOver; the tests listen here.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }
    /// Whether VoiceOver runs, which alone hears the words; the tests say whether it does.
    static var listening: () -> Bool = {
        return UIAccessibilityIsVoiceOverRunning()
    }
    /// Whether the app is active; the tests say whether it is.
    static var appActive: () -> Bool = {
        return UIApplication.isActive
    }
    /// The space open now, by the tag of its opening (DESIGN-spaces.md 3.3), nil for the main space; the tests put
    /// their own.
    static var space: () -> String? = {
        return OpenSpace.current?.tag
    }
    /// The clock of the wait, in seconds; the tests put their own.
    static var now: () -> TimeInterval = {
        return ProcessInfo.processInfo.systemUptime
    }
    /// Runs a block on the main queue after a time in seconds; the tests run it when they choose.
    static var runAfter: (TimeInterval, @escaping () -> Void) -> Void = { seconds, block in
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds, execute: block)
    }

    private let inFront: () -> Bool
    private let center: NotificationCenter
    private var observers: [NSObjectProtocol] = []
    private weak var source: UIView?
    private var words: String?
    /// The space the words came in.
    private var spaceThen: String?
    /// When the first message not told yet came, for the longest wait.
    private var waitingSince: TimeInterval = 0
    /// Counts what came and what stopped: a wait of an earlier count tells nothing.
    private var turn = 0

    /// `inFront`: whether the conversation is in front, on the screen with no other screen or its dossier over it.
    init(center: NotificationCenter = .default, inFront: @escaping () -> Bool) {
        self.center = center
        self.inFront = inFront
        observers.append(center.addObserver(forName: .UIApplicationWillResignActive, object: nil, queue: .main) {
            [weak self] _ in
            self?.stop()
        })
        observers.append(center.addObserver(forName: .khandaqLockCoverDidChange, object: nil, queue: .main) {
            [weak self] _ in
            self?.stop()
        })
        // What is presented is settled a turn of the main queue after the window tells of it (AirAbsenceMark).
        observers.append(center.addObserver(forName: .airWindowPresentationsChanged, object: nil, queue: .main) {
            [weak self] _ in
            DispatchQueue.main.async {
                guard let self = self, !self.inFront() else {
                    return
                }
                self.stop()
            }
        })
    }

    deinit {
        observers.forEach { center.removeObserver($0) }
    }

    /// One of theirs came into the conversation in front, whose log is `source`: `said` is told once no other comes for
    /// `settle`, unless one comes meanwhile and takes its place.
    func came(_ said: String?, from source: UIView) {
        guard let said = said, !said.isEmpty else {
            return
        }
        let at = AirChatSpeech.now()
        if words == nil {
            waitingSince = at
        }
        self.source = source
        words = said
        spaceThen = AirChatSpeech.space()
        turn += 1
        let mine = turn
        let due = min(at + AirChatSpeech.settle, waitingSince + AirChatSpeech.longestWait)
        AirChatSpeech.runAfter(max(0, due - at)) { [weak self] in
            guard let self = self, self.turn == mine else {
                return
            }
            self.tellNow()
        }
    }

    /// The conversation went out of front: what waits is not told, now or once it is back.
    func stop() {
        turn += 1
        source = nil
        words = nil
        spaceThen = nil
    }

    /// Whether the conversation whose log is `source` may tell anything now: in front, its log on the screen, under no
    /// lock, the app active (Android's AirChatSpeech.open).
    func isOpen(_ source: UIView) -> Bool {
        return inFront() && SpokenGate.shows(source) && !PinAuthorizationCoordinator.isUnderLock(source)
            && AirChatSpeech.appActive()
    }

    private func tellNow() {
        let view = source
        let said = words
        let space = spaceThen
        stop()
        guard let source = view, let words = said, AirChatSpeech.space() == space, isOpen(source) else {
            return
        }
        AirChatSpeech.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(words))
    }

    // MARK: - What is told

    /// Whether `message`, come into the log of `chat`, is told: one of theirs, no service line, no call, no row a group
    /// synced from before, nothing of Saved Messages (Android's AirChatSpeech.speaks).
    static func speaks(_ message: OCTMessageAbstract, in chat: OCTChat) -> Bool {
        guard !message.isInvalidated, !chat.isInvalidated, !chat.isSavedMessages else {
            return false
        }
        return !message.isOutgoing() && !message.groupSystemMessage && !message.groupHistorySync
            && message.messageCall == nil
    }

    /// What is told of a message: who wrote it, as its conversation names them (`author`, "" for nobody to name), and
    /// the start of `line`, its words as its row in the list of chats says them (ChatListContent.line); nil when it
    /// has no words.
    static func words(author: String, line: String, join: SpokenJoin = .current) -> String? {
        let start = ChatListContent.spokenStart(line)
        guard !start.isEmpty else {
            return nil
        }
        let name = NameDisplay.spokenName(author)
        return name.isEmpty ? start : name + join.afterLabel + start
    }
}
