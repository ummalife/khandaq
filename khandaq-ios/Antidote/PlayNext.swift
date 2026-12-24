// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import AVFoundation
import UIKit

/// KHANDAQ (task 29, the owner 10.12.2026, docs/PLAY-NEXT.md): voice notes and circles play one after another. When a
/// voice note or a circle a person started plays to the end of its file by itself, the next voice note or circle below
/// it in the same conversation starts by itself, as a tap would start it.
///
/// The port of tools/play-next/build_play_next_vectors.py; PlayNextVectorsTests run every vector of
/// play_next_vectors.json against it. PlayNextChain is what a conversation does round it.
enum PlayNext {
    /// The longest the chain waits for the bytes of a next one that come by themselves.
    static let waitMs = 30_000
    /// An end reached when less than this was left after a seek by hand is the hand's end, not the file's own.
    static let handSeekTailMs = 400
    /// The speed a circle plays at: a circle has no speed of its own (docs/VIDEO-MESSAGES.md section 5).
    static let circleSpeed: Float = 1

    /// How the one that played stopped.
    enum How: String {
        /// The player reached the end of its file by playing.
        case end
        case pause, stop, error, call, audio, output, left, background, record, deleted, filtered
    }

    /// What a message of the log is, as the rule reads it.
    enum Kind: String {
        case voice, circle, video, audio, photo, file, text, service
    }

    /// Where the bytes of a message are: whole here, coming by themselves, waiting for a tap, or stopped after a download
    /// that stopped or failed.
    enum Bytes: String {
        case here, coming, tap, stopped
    }

    /// A message of the log in its order.
    struct Row: Equatable {
        let id: String
        let kind: Kind
        let ours: Bool
        let bytes: Bytes
        /// A message of a member hidden in a group: not in the log.
        var hidden = false
        /// Deleted since.
        var deleted = false
    }

    /// What follows the message that ended.
    enum Step: Equatable {
        case play(String)
        /// Wait for the next one's bytes.
        case wait(String)
        /// The chain ends, at the message named (one it does not play) or below the last.
        case end(String?)
    }

    /// The next one is looked for only when the one that played reached the end of its file by playing, the last seek by
    /// hand (if any) left at least handSeekTailMs to play, and the conversation stayed open all the while it played.
    static func goesOn(how: How, seekLeftMs: Int?, stayedOpen: Bool) -> Bool {
        guard how == .end else {
            return false
        }
        if let left = seekLeftMs, left < handSeekTailMs {
            return false
        }
        return stayedOpen
    }

    /// The first voice note or circle below `ended` in `log`, passing over every other kind, a message of a hidden member
    /// and one deleted since. Its bytes here: play it; coming by themselves: wait for them; waiting for a tap or stopped:
    /// the chain ends there. Nothing below, or `ended` not in the log: the chain ends.
    static func nextStep(log: [Row], ended: String) -> Step {
        guard let index = log.firstIndex(where: { $0.id == ended }) else {
            return .end(nil)
        }
        for row in log[(index + 1)...] {
            if row.hidden || row.deleted || (row.kind != .voice && row.kind != .circle) {
                continue
            }
            switch row.bytes {
                case .here:
                    return .play(row.id)
                case .coming:
                    return .wait(row.id)
                case .tap, .stopped:
                    return .end(row.id)
            }
        }
        return .end(nil)
    }

    /// The wait for a next one whose bytes come by themselves, in ms from the end of the one before: it plays when they are
    /// whole within waitMs, unless the download stopped or something that ends the chain came first (at the same moment,
    /// the end wins). Whether it plays, and when that is decided.
    static func afterWait(wholeAtMs: Int?, stoppedAtMs: Int?, eventAtMs: Int?) -> (plays: Bool, atMs: Int) {
        let cuts = [stoppedAtMs, eventAtMs].compactMap { $0 }
        if let whole = wholeAtMs, whole <= waitMs, cuts.allSatisfy({ whole < $0 }) {
            return (true, whole)
        }
        return (false, ([waitMs] + cuts).min() ?? waitMs)
    }

    /// A part of the log, in its own units growing downwards.
    struct Span: Equatable {
        var top: CGFloat
        var bottom: CGFloat
    }

    /// What the log does when the next one starts.
    struct Follow: Equatable {
        let move: Bool
        /// The top of the visible part the log moves to; nil when it stays.
        let top: CGFloat?
        let animate: Bool
        /// A circle plays only when at least half of it is on the screen; a voice note always.
        let plays: Bool
    }

    /// At least half of the row, or of the visible part when the row is taller, inside the visible part
    /// (docs/DESIGN-chatlist-badges.md section 1).
    static func isSeen(_ row: Span, in view: Span) -> Bool {
        guard row.bottom > row.top, view.bottom > view.top else {
            return false
        }
        let inside = min(row.bottom, view.bottom) - max(row.top, view.top)
        return inside * 2 >= min(row.bottom - row.top, view.bottom - view.top)
    }

    /// The row stands whole in the visible part, or covers it when it is taller.
    static func isWholeInView(_ row: Span, in view: Span) -> Bool {
        if row.bottom - row.top >= view.bottom - view.top {
            return row.top <= view.top && row.bottom >= view.bottom
        }
        return row.top >= view.top && row.bottom <= view.bottom
    }

    /// The log at the moment the next one starts. It follows only when the one that ended was seen when it ended and the
    /// person is not scrolling it: then it moves the least that puts the next one whole in the visible part (its top at the
    /// top when it is taller); animated unless the system asks for reduced motion. A circle's row is taken at the size it
    /// plays at.
    static func follow(view: Span, ended: Span, next: Span, kind: Kind, byHand: Bool, reduceMotion: Bool) -> Follow {
        let height = view.bottom - view.top
        var top = view.top
        var move = false
        if isSeen(ended, in: view) && !byHand, let wanted = topShowing(next, in: view) {
            move = true
            top = wanted
        }
        let plays = kind == .voice || isSeen(next, in: Span(top: top, bottom: top + height))
        return Follow(move: move, top: move ? top : nil, animate: move && !reduceMotion, plays: plays)
    }

    /// The top of the visible part that shows `next` whole by the least move: its top at the top when it is taller than
    /// the visible part or above it, its bottom at the bottom when below; nil when it stands whole in view already.
    static func topShowing(_ next: Span, in view: Span) -> CGFloat? {
        guard !isWholeInView(next, in: view) else {
            return nil
        }
        let height = view.bottom - view.top
        let wanted = next.bottom - next.top >= height || next.top < view.top ? next.top : next.bottom - height
        return wanted == view.top ? nil : wanted
    }

    /// The speed each message of a chain plays at: a voice note at the speed the voice note before it ended at (the first
    /// at the speed it was started at, a change by the person on the way kept), a circle at circleSpeed.
    /// `changes`: the index of the message during which the speed was set, and the new speed.
    static func speeds(kinds: [Kind], first: Float, changes: [(index: Int, speed: Float)]) -> [Float] {
        var speed = first
        var out: [Float] = []
        for (index, kind) in kinds.enumerated() {
            if kind == .circle {
                out.append(circleSpeed)
                continue
            }
            out.append(speed)
            if let change = changes.last(where: { $0.index == index }) {
                speed = change.speed
            }
        }
        return out
    }

    // MARK: - The audio taken away

    /// Calls `taken` on the main queue when another sound takes the audio (an interruption begins: a call of the phone,
    /// another app, the system) or the output the sound went to is gone (the headphones). KHANDAQ (task 49,
    /// docs/DESIGN-ear-playback.md): or the phone left the ear the sound went to. The observers to keep.
    static func observeAudioTakenAway(_ taken: @escaping () -> Void) -> [NSObjectProtocol] {
        let center = NotificationCenter.default
        let interruption = center.addObserver(forName: .AVAudioSessionInterruption, object: nil, queue: .main) { notification in
            let type = (notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? NSNumber)?.uintValue
            if type == AVAudioSessionInterruptionType.began.rawValue {
                taken()
            }
        }
        let route = center.addObserver(forName: .AVAudioSessionRouteChange, object: nil, queue: .main) { notification in
            let reason = (notification.userInfo?[AVAudioSessionRouteChangeReasonKey] as? NSNumber)?.uintValue
            if reason == AVAudioSessionRouteChangeReason.oldDeviceUnavailable.rawValue {
                taken()
            }
        }
        let ear = center.addObserver(forName: EarPlayback.leftTheEar, object: nil, queue: .main) { _ in
            taken()
        }
        return [interruption, route, ear]
    }

    /// A recording of a voice note or a circle starts: the voice note that plays pauses where it is, a circle that plays
    /// with sound pauses, and nothing follows them.
    static func recordingStarts() {
        ChatVoiceMessagePlayer.shared.pauseActive()
        let circles = VideoCirclePlayer.shared
        if circles.withSound && !circles.isPaused {
            circles.togglePause()
        }
        // KHANDAQ (task 49, docs/DESIGN-ear-playback.md): the session of the ear goes now, before the recording sets up
        // its own.
        EarPlayback.shared.recordingStarts()
    }

    // MARK: - The players say an end

    /// What played to the end of its file by itself.
    enum Played: String {
        case voice
        /// An audio file (MED-06): it ends a play, and starts no chain.
        case audioFile
        case circle
    }

    /// Posted by the players when what they played reached the end of its file by playing; userInfo "messageId",
    /// "played" (Played), "since" (Date: when it last started or went on after a pause), "seekLeftMs" (Int, only when a
    /// seek by hand came before).
    static let playedToItsEnd = Notification.Name("khandaq.playNext.playedToItsEnd")

    static func tellPlayedToItsEnd(messageId: String, played: Played, since: Date?, seekLeftMs: Int?) {
        var info: [String: Any] = ["messageId": messageId, "played": played.rawValue]
        if let since = since {
            info["since"] = since
        }
        if let left = seekLeftMs {
            info["seekLeftMs"] = left
        }
        NotificationCenter.default.post(name: playedToItsEnd, object: nil, userInfo: info)
    }
}

/// What a conversation gives its chain (PlayNextChain): its log as the search reads it (the messages, the newest first,
/// and the row of each), its table, and what holds it now.
protocol PlayNextScreen: ChatSearchStepperHost {
    var playNextTable: UITableView? { get }
    /// The conversation stands on the screen, in front, and the app is not in the background.
    var playNextShown: Bool { get }
    /// What holds the log beside the playing: a search or Select (`filtered`), a recording (`record`); nil for nothing.
    var playNextHeld: PlayNext.How? { get }
    /// A group's log: its circles are read from the group file's id.
    var playNextIsGroup: Bool { get }
    /// A file of another member that waits for a tap before anything of it comes (Khandaq Community).
    func playNextWaitsForTap(_ message: OCTMessageAbstract) -> Bool
    /// The next one the chain waits for the bytes of; read by the tests.
    var playNextWaits: String? { get }
}

/// KHANDAQ (task 29, docs/PLAY-NEXT.md): the chain of one conversation. When a voice note or a circle of its log plays to
/// the end of its file by itself (PlayNext.playedToItsEnd) while the conversation is on the screen, the next one below
/// starts as a tap starts it: a voice note by the voice notes' player at their speed, a circle by the circles' player
/// with sound, round and grown. The log follows it when the person was near; a screen reader hears that it starts. A
/// next one whose bytes are coming by themselves is waited for; one that waits for a tap, or stopped, ends the chain.
final class PlayNextChain {
    /// The screen reader hears a next one start; the tests listen here.
    static var announce: (String) -> Void = { words in
        guard UIAccessibilityIsVoiceOverRunning() else {
            return
        }
        UIAccessibilityPostNotification(UIAccessibilityAnnouncementNotification, words)
    }

    /// The system asks for reduced motion; the tests put their own answer.
    static var reduceMotion: () -> Bool = { UIAccessibilityIsReduceMotionEnabled() }

    /// A call is on: ours, ringing or connected, or one of the phone (as the chat sounds see it); the tests put their own.
    static var callIsOn: () -> Bool = { InlineVideoPlayer.isCallActive() }

    /// How often a wait looks at the bytes of the next one.
    static let waitTick: TimeInterval = 0.25

    /// KHANDAQ (task 49, docs/DESIGN-ear-playback.md): the chains that wait for a next one now. The ear stays while one
    /// waits, as while something plays.
    private(set) static var waitingChains = 0

    private weak var screen: PlayNextScreen?
    private var observer: NSObjectProtocol?
    private var audioObservers: [NSObjectProtocol] = []
    private var waiting: (id: String, after: String, since: Date, timer: Timer)?
    /// When the conversation last stopped being open (left, or the app in the background): what played since before
    /// then did not play with it open all the while.
    private var closedAt: Date?
    /// KHANDAQ (redesign v2, MED-29; docs/CHAT-GALLERY.md section 6, item 3): when the conversation last came on the
    /// screen (shown): what started before then started away from it (in the chat's gallery, with the one player), and
    /// nothing follows it, though the conversation is back before its end.
    private var shownAt: Date?

    init(screen: PlayNextScreen) {
        self.screen = screen
        observer = NotificationCenter.default.addObserver(forName: PlayNext.playedToItsEnd, object: nil,
                                                          queue: .main) { [weak self] notification in
            self?.heard(notification)
        }
        // Another sound or the headphones gone end a wait for the next one too (section 4).
        audioObservers = PlayNext.observeAudioTakenAway { [weak self] in
            self?.endWait()
        }
        audioObservers.append(NotificationCenter.default.addObserver(forName: .UIApplicationDidEnterBackground, object: nil,
                                                                     queue: .main) { [weak self] _ in
            self?.closed()
        })
    }

    deinit {
        if let observer = observer {
            NotificationCenter.default.removeObserver(observer)
        }
        audioObservers.forEach { NotificationCenter.default.removeObserver($0) }
        if let wait = waiting {
            wait.timer.invalidate()
            PlayNextChain.waitingChains -= 1
            EarPlayback.shared.soundMayHaveChanged()
        }
    }

    /// The id of the next one the chain waits for, while it waits.
    var waitsFor: String? {
        return waiting?.id
    }

    /// The conversation left the screen: a wait for the next one ends, and what plays on behind it starts nothing.
    func stop() {
        closed()
    }

    /// The conversation came on the screen (viewDidAppear): only what starts from now on plays with it open.
    func shown() {
        shownAt = Date()
    }

    private func closed() {
        closedAt = Date()
        endWait()
    }

    private func heard(_ notification: Notification) {
        guard let info = notification.userInfo, let id = info["messageId"] as? String,
              let played = (info["played"] as? String).flatMap(PlayNext.Played.init(rawValue:)),
              played != .audioFile, let screen = screen, let log = log(from: id, in: screen) else {
            return
        }
        endWait()
        let how = screen.playNextHeld ?? (PlayNextChain.callIsOn() ? .call : .end)
        let since = info["since"] as? Date ?? .distantPast
        let stayedOpen = screen.playNextShown && (closedAt.map { $0 < since } ?? true)
            && (shownAt.map { $0 <= since } ?? true)
        guard PlayNext.goesOn(how: how, seekLeftMs: info["seekLeftMs"] as? Int, stayedOpen: stayedOpen) else {
            return
        }
        switch PlayNext.nextStep(log: log, ended: id) {
            case .play(let next):
                start(next, after: id)
            case .wait(let next):
                wait(for: next, after: id)
            case .end:
                break
        }
    }

    // MARK: - The log

    /// The message `id` and every one the log shows below it, in the order of the log; nil when the log does not show it.
    private func log(from id: String, in screen: PlayNextScreen) -> [PlayNext.Row]? {
        guard let storage = storageIndex(of: id, in: screen), screen.displayIndex(forStorageIndex: storage) != nil else {
            return nil
        }
        var rows: [PlayNext.Row] = []
        // The messages are the newest first: below a message are the ones before it.
        for index in stride(from: storage, through: 0, by: -1) {
            // A message deleted since is gone from the log.
            guard let message = screen.searchMessages.object(at: index), !message.isInvalidated else {
                continue
            }
            // A message the log leaves out (one in the tray on its way) is not in the log.
            guard screen.displayIndex(forStorageIndex: index) != nil else {
                continue
            }
            rows.append(row(of: message, in: screen))
        }
        return rows
    }

    private func storageIndex(of id: String, in screen: PlayNextScreen) -> Int? {
        let messages = screen.searchMessages
        for index in 0..<min(screen.searchLoadedCount, messages.count) {
            if let message = messages.object(at: index), !message.isInvalidated, message.uniqueIdentifier == id {
                return index
            }
        }
        return nil
    }

    private func row(of message: OCTMessageAbstract, in screen: PlayNextScreen) -> PlayNext.Row {
        return PlayNext.Row(id: message.uniqueIdentifier, kind: kind(of: message, in: screen), ours: message.isOutgoing(),
                            bytes: bytes(of: message, in: screen))
    }

    /// A voice note by the rule of docs/PLAY-NEXT.md section 1, its name ending in `.file.m4a` (VideoMessage.kindOfName),
    /// not by what the voice notes' player plays; a circle by its id (VideoMessage.isCircle).
    private func kind(of message: OCTMessageAbstract, in screen: PlayNextScreen) -> PlayNext.Kind {
        guard let file = message.messageFile else {
            return message.groupSystemMessage ? .service : .text
        }
        if VideoMessage.isCircle(message, isGroup: screen.playNextIsGroup) {
            return .circle
        }
        switch VideoMessage.kindOfName(file.fileName ?? "") {
            case .voice:
                return .voice
            case .video, .circle:
                return .video
            case .photo:
                return .photo
            case .file:
                return VoiceMessageHelper.isInlineAudioFile(fileName: file.fileName, filePath: file.filePath()) ? .audio : .file
        }
    }

    /// Ours are here from the start; theirs once they came whole. Theirs coming by themselves are `coming`; one that waits
    /// for Accept or Show is `tap`; one whose download stopped, failed or went is `stopped`.
    private func bytes(of message: OCTMessageAbstract, in screen: PlayNextScreen) -> PlayNext.Bytes {
        guard let file = message.messageFile else {
            return .here
        }
        let isHere = file.filePath().map { FileManager.default.fileExists(atPath: $0) } ?? false
        if message.isOutgoing() {
            return isHere ? .here : .stopped
        }
        if screen.playNextWaitsForTap(message) {
            return .tap
        }
        switch file.fileType {
            case .ready:
                return isHere ? .here : .stopped
            case .loading:
                return .coming
            case .waitingConfirmation:
                return .tap
            default:
                return .stopped
        }
    }

    // MARK: - Playing the next one

    private func start(_ id: String, after ended: String) {
        guard let screen = screen, let table = screen.playNextTable, let storage = storageIndex(of: id, in: screen),
              let row = screen.displayIndex(forStorageIndex: storage),
              let message = screen.searchMessages.object(at: storage) else {
            return
        }
        let kind = self.kind(of: message, in: screen)
        let place = PlayNextPlace(table: table)
        let endedRect = storageIndex(of: ended, in: screen).flatMap(screen.displayIndex(forStorageIndex:))
            .map { table.rectForRow(at: IndexPath(row: $0, section: 0)) }
        // A circle is taken at the size it plays at (section 6): grown from 200 to 280.
        let growth = kind == .circle && !VideoCirclePlayer.shared.playsWithSound(id: id)
            ? ChatCircleCell.grownSide - ChatCircleCell.side : 0
        let next = place.grown(place.span(of: table.rectForRow(at: IndexPath(row: row, section: 0))), by: growth)
        let follow = PlayNext.follow(view: place.view,
                                     ended: endedRect.map(place.span(of:)) ?? PlayNext.Span(top: 0, bottom: 0),
                                     next: next,
                                     kind: kind,
                                     byHand: table.isTracking || table.isDragging || table.isDecelerating,
                                     reduceMotion: PlayNextChain.reduceMotion())
        let path = IndexPath(row: row, section: 0)
        var plays = follow.plays
        if let top = follow.top {
            PlayNextPlace.bring(table, row: path, grownBy: growth, toTop: top, animated: follow.animate)
            // Measured again where the log now stands, the rows it brought in at their real heights.
            let now = PlayNextPlace(table: table)
            plays = kind == .voice || PlayNext.isSeen(now.grown(now.span(of: table.rectForRow(at: path)), by: growth),
                                                      in: now.view)
        }
        guard plays else {
            return
        }
        switch kind {
            case .voice:
                guard let path = message.messageFile?.filePath(),
                      ChatVoiceMessagePlayer.shared.togglePlayback(messageId: id, filePath: path) else {
                    return
                }
                // KHANDAQ (APP-13 i3, DESIGN-spaces.md 7.1): under a lock the words wait for it to go, and are said
                // then only while the next one still plays (SpokenGate).
                let words = String(localized: "play_next_voice_spoken")
                SpokenGate.later(words, from: table, still: {
                    ChatVoiceMessagePlayer.shared.activeMessageId == id && ChatVoiceMessagePlayer.shared.isPlaying
                }, said: { _ in
                    PlayNextChain.announce(words)
                })
            case .circle:
                guard let cell = table.cellForRow(at: path) as? ChatCircleCell,
                      cell.messageId == id, let path = cell.playablePath else {
                    return
                }
                VideoCirclePlayer.shared.playWithSound(id: id, path: path, in: cell.circleView, theirs: cell.isIncoming)
                let words = String(localized: "play_next_circle_spoken")
                SpokenGate.later(words, from: table, still: {
                    VideoCirclePlayer.shared.currentId == id && !VideoCirclePlayer.shared.isPaused
                }, said: { _ in
                    PlayNextChain.announce(words)
                })
            default:
                return
        }
    }

    // MARK: - Waiting for its bytes

    private func wait(for id: String, after ended: String) {
        let timer = Timer.scheduledTimer(withTimeInterval: PlayNextChain.waitTick, repeats: true) { [weak self] _ in
            self?.lookAgain()
        }
        if waiting == nil {
            PlayNextChain.waitingChains += 1
        }
        waiting = (id: id, after: ended, since: Date(), timer: timer)
        EarPlayback.shared.soundMayHaveChanged()
    }

    private func endWait() {
        guard let wait = waiting else {
            return
        }
        wait.timer.invalidate()
        waiting = nil
        PlayNextChain.waitingChains -= 1
        EarPlayback.shared.soundMayHaveChanged()
    }

    /// The next one's bytes came whole: it plays; its download stopped, or something ended the chain (the conversation
    /// left, a search, Select or a recording, another one played by the person): the wait ends; past waitMs, too.
    private func lookAgain() {
        guard let wait = waiting, let screen = screen else {
            endWait()
            return
        }
        let elapsed = Int(Date().timeIntervalSince(wait.since) * 1_000)
        let message = storageIndex(of: wait.id, in: screen).flatMap { screen.searchMessages.object(at: $0) }
        let bytes = message.map { self.bytes(of: $0, in: screen) } ?? .stopped
        let somethingPlays = ChatVoiceMessagePlayer.shared.isPlaying || VideoCirclePlayer.shared.withSound
        let event = !screen.playNextShown || screen.playNextHeld != nil || somethingPlays || PlayNextChain.callIsOn()
            ? elapsed : nil
        let whole = bytes == .here ? elapsed : nil
        let stopped = bytes == .tap || bytes == .stopped ? elapsed : nil
        guard whole != nil || stopped != nil || event != nil || elapsed >= PlayNext.waitMs else {
            return
        }
        endWait()
        if PlayNext.afterWait(wholeAtMs: whole, stoppedAtMs: stopped, eventAtMs: event).plays {
            start(wait.id, after: wait.after)
        }
    }
}

/// The log of a table in the units of the rule: growing downwards on the screen, 0 at the top of the oldest row loaded,
/// the visible part less what stands over it (the bars, the field). A chat's log is a table turned upside down, its
/// newest row at its top, drawn at the bottom of the screen.
struct PlayNextPlace {
    let view: PlayNext.Span
    private let inverted: Bool
    private let contentHeight: CGFloat
    private let boundsHeight: CGFloat
    private let insets: UIEdgeInsets

    init(table: UITableView) {
        inverted = table.transform.d < 0
        contentHeight = table.contentSize.height
        boundsHeight = table.bounds.height
        insets = table.adjustedContentInset
        let offset = table.contentOffset.y
        let height = max(0, boundsHeight - insets.top - insets.bottom)
        let top = inverted ? contentHeight - (offset + boundsHeight - insets.bottom) : offset + insets.top
        view = PlayNext.Span(top: top, bottom: top + height)
    }

    /// A row of the table, by its rectangle in the table's content.
    func span(of rect: CGRect) -> PlayNext.Span {
        if inverted {
            return PlayNext.Span(top: contentHeight - rect.maxY, bottom: contentHeight - rect.minY)
        }
        return PlayNext.Span(top: rect.minY, bottom: rect.maxY)
    }

    /// A row grown by `growth` as it starts to play, in the units of the log now. A table turned upside down keeps the
    /// rows below in their place on the screen: the row grows upwards. Another grows downwards.
    func grown(_ span: PlayNext.Span, by growth: CGFloat) -> PlayNext.Span {
        if inverted {
            return PlayNext.Span(top: span.top - growth, bottom: span.bottom)
        }
        return PlayNext.Span(top: span.top, bottom: span.bottom + growth)
    }

    /// The content offset that puts the top of the visible part at `top`, held where the table can scroll.
    func offset(forTop top: CGFloat) -> CGFloat {
        let wanted = inverted ? contentHeight - top - boundsHeight + insets.bottom : top - insets.top
        let lowest = -insets.top
        let highest = max(lowest, contentHeight - boundsHeight + insets.bottom)
        return min(max(wanted, lowest), highest)
    }

    /// Brings the row at `path` (grown by `growth` as it starts) whole into the visible part, starting from the top the
    /// rule chose. The table estimates the rows it has not drawn, and a row the move brings in takes its real height only
    /// once laid out: the log is placed again from what it then measures, until the row stands whole (four times at
    /// most). Animated, the log then goes back and moves there in one animation; with reduced motion it stays placed.
    static func bring(_ table: UITableView, row path: IndexPath, grownBy growth: CGFloat, toTop top: CGFloat,
                      animated: Bool) {
        let from = table.contentOffset
        var wanted: CGFloat? = top
        var placings = 0
        while let target = wanted, placings < 4 {
            let place = PlayNextPlace(table: table)
            UIView.performWithoutAnimation {
                table.setContentOffset(CGPoint(x: from.x, y: place.offset(forTop: target)), animated: false)
                table.layoutIfNeeded()
            }
            let now = PlayNextPlace(table: table)
            wanted = PlayNext.topShowing(now.grown(now.span(of: table.rectForRow(at: path)), by: growth), in: now.view)
            placings += 1
        }
        let to = table.contentOffset
        guard animated, to != from else {
            return
        }
        UIView.performWithoutAnimation {
            table.setContentOffset(from, animated: false)
            table.layoutIfNeeded()
        }
        UIView.animate(withDuration: KQMotion.duration(KQMotion.layout)) {
            table.setContentOffset(to, animated: false)
            table.layoutIfNeeded()
        }
    }
}
