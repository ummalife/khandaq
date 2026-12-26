// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit
import UIKit.UIGestureRecognizerSubclass

/// KHANDAQ (02.12.2026, inbox #104): the conversation in front was left (the app in the background, the screen off,
/// another screen over it) and is back: "Unread messages" (AirUnreadBand) stands over the first, as the log shows them,
/// of the entries that came meanwhile, count as unread and are not dated before the leaving. The log goes there when it
/// stood at its end; of a person who reads further up it stays. The rule of every client (design/DESIGN.md, "Unread
/// messages."), with its cases in tools/absence/absence_vectors.json; AirAbsenceMark does the rest round it.
///
/// A client that was cut off gets what it missed after the return: for a while, and until the person is at work in the
/// conversation, that is of the absence as well.
struct AirAbsence {
    /// How long before the leaving an entry that came after it may be dated.
    static let slackMs: Int64 = 2_000
    /// How long after the return a client that was cut off gets what it missed.
    static let catchUpMs: Int64 = 30_000

    /// An entry of the log, as `line` weighs it.
    struct Row<Entry: Hashable> {
        /// When it came: it grows as entries come, and those of the log as it was left are under `nextArrival`.
        let arrival: Int
        /// The date unread entries are counted by.
        let dateMs: Int64
        /// Whether it counts as unread: of someone else, and no notice of the app.
        let counts: Bool
        /// What it counts as: itself, or the album it is an item of.
        let entry: Entry
    }

    /// Where "Unread messages" goes.
    struct Line<Entry: Hashable>: Equatable {
        /// The entries that came; with none the line and the view stay as they are.
        let count: Int
        /// The entry it stands over, with any.
        let entry: Entry?
        /// Whether the view goes to it.
        let moves: Bool
    }

    /// The first arrival after the leaving.
    let nextArrival: Int
    let leftMs: Int64
    /// Whether the view stood at the end of the log.
    let atEnd: Bool
    /// When the conversation was on the screen again; nil before.
    private(set) var backMs: Int64?
    /// Whether what was missed may still come.
    private(set) var catchesUp = false
    /// Whether the person was at work in the conversation since it is back.
    var touched = false

    init(nextArrival: Int, leftMs: Int64, atEnd: Bool) {
        self.nextArrival = nextArrival
        self.leftMs = leftMs
        self.atEnd = atEnd
    }

    var isBack: Bool {
        return backMs != nil
    }

    /// The conversation is on the screen again at `nowMs`; `cutOff`: the client was cut off meanwhile or is now.
    mutating func back(atMs nowMs: Int64, cutOff: Bool) {
        backMs = nowMs
        catchesUp = cutOff
        touched = false
    }

    /// Whether what comes at `nowMs`, after the return, is still of the absence.
    func goesOn(_ nowMs: Int64) -> Bool {
        guard let backMs = backMs else {
            return false
        }
        return catchesUp && !touched && nowMs >= backMs && nowMs - backMs <= AirAbsence.catchUpMs
    }

    /// Where "Unread messages" goes: told at the return, and as an entry comes while the absence goes on. `shown`: the
    /// entries of the log in the order it shows them; those from before the leaving may be among them.
    func line<Entry: Hashable>(_ shown: [Row<Entry>], nowMs: Int64) -> Line<Entry> {
        var counted = Set<Entry>()
        var first: Entry?
        if nowMs == backMs || goesOn(nowMs) {
            for came in shown where came.arrival >= nextArrival && came.counts
                && came.dateMs >= leftMs - AirAbsence.slackMs {
                if first == nil {
                    first = came.entry
                }
                counted.insert(came.entry)
            }
        }
        return Line(count: counted.count, entry: first, moves: atEnd && !counted.isEmpty)
    }
}

/// KHANDAQ (02.12.2026, inbox #104): what a conversation tells AirAbsenceMark, and what it does with the line.
protocol AirAbsenceHost: AnyObject {
    /// The messages of the log, newest first, in its order.
    var absenceMessages: Results<OCTMessageAbstract> { get }
    /// Whether the conversation is in front: from viewDidAppear to viewWillDisappear.
    var absenceOnScreen: Bool { get }
    /// Whether another screen stands over it while it is in front (AirAbsenceMark.isCovered).
    var absenceCovered: Bool { get }
    /// Whether the log shows the conversation, and not what a search found.
    var absenceLogTakesLine: Bool { get }
    /// Whether the view stands at the end of the log.
    var absenceAtEnd: Bool { get }
    /// The message whose row draws `message`: the anchor of its album, the file it is the caption of, or itself.
    func absenceEntry(of message: OCTMessageAbstract) -> OCTMessageAbstract
    /// "Unread messages" goes over `entry`. When `moves`, the view goes to it: at the return (`returning`) as a
    /// conversation with unread messages opens there, and while what was missed comes no further than to keep the line
    /// at the top of the view.
    func absencePut(over entry: OCTMessageAbstract, moves: Bool, returning: Bool)
}

/// KHANDAQ (02.12.2026, inbox #104): AirAbsence for a conversation of the app (ChatPrivateController,
/// ChatGroupController): when it is left and back, what came meanwhile, whether the app was cut off, and the person's
/// first touch.
///
/// Left: the conversation in front goes off the screen (viewWillDisappear), another screen comes over it (isCovered),
/// or the app goes to the background while it is in front; inactive alone (the notification centre, a call over it), or
/// with a part over it, it stays on the screen. Two of these at once are one absence. A log that shows what a search
/// found takes no line.
/// Back: it is in front again with no other screen over it, the app out of the background and no PIN lock over it.
/// What came: the entries dated no earlier than two seconds before the leaving that were not in the log then; the log
/// sorts by when they were sent, so what came is found by its date, which iOS counts unread by: the receipt, and for a
/// row of a group's history the time it was sent.
/// Cut off: the node is not online at the return, or the app was stopped since the leaving (AirAppRun): iOS stops an
/// app in the background once its time there is up, and a phone whose screen is off sleeps.
final class AirAbsenceMark {
    private weak var host: AirAbsenceHost?
    private let run: AirAppRun
    private let shown: () -> Bool
    private let online: () -> Bool
    private let clock: () -> Int64
    private let center: NotificationCenter
    private var observers: [NSObjectProtocol] = []

    /// The absence of now, or the last one while what was missed may still come.
    private(set) var absence: AirAbsence?
    /// The ids of the entries dated near the leaving or after it that were in the log then.
    private var inTheLogThen: Set<String> = []
    /// The stops of the app as the conversation was left.
    private var stopsThen = 0
    /// Whether another screen stood over the conversation when that was last looked at.
    private var covered = false

    init(host: AirAbsenceHost,
         run: AirAppRun = .shared,
         center: NotificationCenter = .default,
         shown: @escaping () -> Bool = AirAbsenceMark.appShown,
         online: @escaping () -> Bool = { AirSelfNetwork.state == .direct || AirSelfNetwork.state == .relay },
         clock: @escaping () -> Int64 = { Int64((Date().timeIntervalSince1970 * 1000).rounded()) }) {
        self.host = host
        self.run = run
        self.shown = shown
        self.online = online
        self.clock = clock
        self.center = center
        observers.append(center.addObserver(forName: .UIApplicationDidEnterBackground, object: nil, queue: .main) {
            [weak self] _ in
            self?.left()
        })
        observers.append(center.addObserver(forName: .UIApplicationDidBecomeActive, object: nil, queue: .main) {
            [weak self] _ in
            self?.backIfShown()
        })
        observers.append(center.addObserver(forName: .khandaqLockScreenDidHide, object: nil, queue: .main) {
            [weak self] _ in
            self?.backIfShown()
        })
        // What is presented is settled a turn of the main queue after the window tells of it: a presentation is still
        // the presented view controller as its view goes.
        observers.append(center.addObserver(forName: .airWindowPresentationsChanged, object: nil, queue: .main) {
            [weak self] _ in
            DispatchQueue.main.async {
                self?.coverChanged()
            }
        })
    }

    deinit {
        stop()
    }

    /// The app is out of the background and no PIN lock covers it.
    static func appShown() -> Bool {
        return UIApplication.shared.applicationState != .background && !PinAuthorizationCoordinator.isLockScreenShown
    }

    /// The conversation hears no more: its chat goes.
    func stop() {
        observers.forEach { center.removeObserver($0) }
        observers = []
        absence = nil
        inTheLogThen = []
    }

    /// The conversation in front goes off the screen; called before it stops counting itself in front.
    func left() {
        guard let host = host, host.absenceOnScreen, absence.map({ $0.isBack }) ?? true else {
            return
        }
        absence = nil
        inTheLogThen = []
        guard host.absenceLogTakesLine else {
            return
        }
        let nowMs = clock()
        let left = AirAbsence(nextArrival: 1, leftMs: nowMs, atEnd: host.absenceAtEnd)
        inTheLogThen = Set(near(left, in: host.absenceMessages).compactMap { $0.uniqueIdentifier })
        stopsThen = run.stops
        absence = left
    }

    /// The conversation may be on the screen again: when it is, what came meanwhile takes the line.
    func backIfShown() {
        guard var away = absence, !away.isBack, let host = host, host.absenceOnScreen, !host.absenceCovered,
              shown() else {
            return
        }
        let nowMs = clock()
        away.back(atMs: nowMs, cutOff: run.stops != stopsThen || !online())
        absence = away
        place(nowMs: nowMs, returning: true)
    }

    /// What stands over the conversation may have changed: another screen that comes over it leaves it, and once that
    /// goes it is back.
    func coverChanged() {
        guard let host = host else {
            return
        }
        let now = host.absenceCovered
        guard now != covered else {
            return
        }
        covered = now
        if now {
            left()
        }
        else {
            backIfShown()
        }
    }

    /// Whether another screen stands over `conversation`: one presented over it that covers it (`covers`).
    static func isCovered(_ conversation: UIViewController) -> Bool {
        let regularWidth = conversation.traitCollection.horizontalSizeClass == .regular
        // What its ancestors present is presented over it too.
        var next = conversation.presentedViewController
        while let presented = next {
            if !presented.isBeingDismissed && covers(presented, regularWidth: regularWidth) {
                return true
            }
            next = presented.presentedViewController
        }
        return false
    }

    /// Whether `presented` covers what it is presented over: a screen over the whole of it, or on a phone (the width
    /// compact) a sheet at its full height. A sheet at a smaller height, a sheet in a regular width (an iPad), a
    /// popover, an alert, an action sheet, and a screen that says it is a part (AirPartCover), as a menu, cover a part.
    static func covers(_ presented: UIViewController, regularWidth: Bool) -> Bool {
        if presented is AirPartCover {
            return false
        }
        switch presented.modalPresentationStyle {
        case .fullScreen, .overFullScreen, .currentContext, .overCurrentContext:
            return true
        case .pageSheet, .formSheet, .automatic:
            guard !regularWidth else {
                return false
            }
            guard let sheet = presented.sheetPresentationController else {
                return true
            }
            // A sheet stands at its selected height, or at the smallest of its heights with none of them selected.
            if #available(iOS 16.0, *) {
                let heights = sheet.detents.map { $0.identifier }
                if let selected = sheet.selectedDetentIdentifier, heights.contains(selected) {
                    return selected == .large
                }
                return heights.allSatisfy { $0 == .large }
            }
            // iOS 15 tells no height of a sheet but the selected one; one height is taken for the full one, which a
            // sheet has unless told otherwise.
            if let selected = sheet.selectedDetentIdentifier {
                return selected == .large
            }
            return sheet.detents.count == 1
        default:
            return false
        }
    }

    /// The messages of the log changed: while what was missed comes, it is of the absence.
    func messagesChanged() {
        guard let back = absence, back.isBack else {
            return
        }
        let nowMs = clock()
        guard back.goesOn(nowMs) else {
            absence = nil
            inTheLogThen = []
            return
        }
        place(nowMs: nowMs, returning: false)
    }

    /// The person is at work in the conversation: what comes from here on is seen as it comes.
    func touched() {
        absence?.touched = true
    }

    /// KHANDAQ (APP-13 i14; Android's AirUnreadMark.follow): whether what comes now is of the absence, which the line
    /// tells of: the conversation is away, or back while what was missed may come. VoiceOver is told nothing of it by
    /// itself (AirChatSpeech).
    var holdsWhatComes: Bool {
        guard let absence = absence else {
            return false
        }
        return !absence.isBack || absence.goesOn(clock())
    }

    private func place(nowMs: Int64, returning: Bool) {
        guard let absence = absence, let host = host else {
            return
        }
        var entries: [String: OCTMessageAbstract] = [:]
        // The log keeps its newest first; it shows them oldest first.
        let rows: [AirAbsence.Row<String>] = near(absence, in: host.absenceMessages).reversed().compactMap { message in
            guard !message.isInvalidated, let id = message.uniqueIdentifier else {
                return nil
            }
            let entry = host.absenceEntry(of: message)
            guard !entry.isInvalidated, let entryId = entry.uniqueIdentifier else {
                return nil
            }
            entries[entryId] = entry
            return AirAbsence.Row(arrival: inTheLogThen.contains(id) ? 0 : absence.nextArrival,
                                  dateMs: Int64((message.dateInterval * 1000).rounded()),
                                  counts: ChatListContent.countsAsUnread(message),
                                  entry: entryId)
        }
        let line = absence.line(rows, nowMs: nowMs)
        guard line.count > 0, let entryId = line.entry, let entry = entries[entryId] else {
            return
        }
        // Touched since the return, the view stays where the person has it.
        host.absencePut(over: entry, moves: line.moves && !absence.touched, returning: returning)
    }

    /// The messages of `messages` dated no earlier than two seconds before the leaving of `absence`, newest first. The
    /// moment goes as an NSNumber: with %f NSPredicate takes a float, which holds today's dates only to 128 s.
    private func near(_ absence: AirAbsence, in messages: Results<OCTMessageAbstract>) -> [OCTMessageAbstract] {
        let fromSeconds = Double(absence.leftMs - AirAbsence.slackMs - 1) / 1000
        let predicate = NSPredicate(format: "dateInterval >= %@", NSNumber(value: fromSeconds))
        return messages.objects(with: predicate).allObjects()
    }
}

/// KHANDAQ (02.12.2026, inbox #104): a screen presented over a conversation that covers only a part of it, as a menu
/// does: the conversation stays in front (AirAbsenceMark.covers).
protocol AirPartCover: AnyObject {}

extension Notification.Name {
    /// AirWindow took in a view or lets one go.
    static let airWindowPresentationsChanged = Notification.Name("AirWindowPresentationsChanged")
}

/// KHANDAQ (02.12.2026, inbox #104): the window of the app. UIKit puts each presentation in it (a screen, a sheet, an
/// alert) in a view of its own, and takes that out once the presentation is dismissed; the window tells of both, for
/// AirAbsenceMark.
final class AirWindow: UIWindow {
    /// KHANDAQ (launch, 18.12.2026): the first screen after the placeholder of the start comes under its fade
    /// (LaunchCurtain), whichever way it comes (the start, the restart of the network, a switch of space).
    override var rootViewController: UIViewController? {
        didSet {
            if oldValue is LaunchPlaceholderController, let root = rootViewController, !(root is LaunchPlaceholderController) {
                LaunchCurtain.lift(over: self)
            }
        }
    }

    override func didAddSubview(_ subview: UIView) {
        super.didAddSubview(subview)
        NotificationCenter.default.post(name: .airWindowPresentationsChanged, object: self)
    }

    override func willRemoveSubview(_ subview: UIView) {
        super.willRemoveSubview(subview)
        NotificationCenter.default.post(name: .airWindowPresentationsChanged, object: self)
    }
}

/// KHANDAQ (02.12.2026, inbox #104): whether the app was stopped since a moment, for AirAbsenceMark. iOS stops an app
/// in the background once its time there is up, and a phone whose screen is off sleeps: either way its node heard
/// nothing meanwhile, and what it missed comes after the return. In the background the app beats once a second while it
/// runs; a beat, or the return to the foreground, long after the one before tells of a stop. In the foreground it does
/// not beat.
final class AirAppRun {
    static let shared = AirAppRun()

    static let beatMs: Int64 = 1_000
    /// A gap this much longer than a beat was a stop.
    static let stoppedMs: Int64 = 1_000

    /// How many stops there were since the app started.
    private(set) var stops = 0
    private let clock: () -> Int64
    private var lastBeatMs: Int64?
    private var timer: Timer?
    private let center: NotificationCenter?
    private var observers: [NSObjectProtocol] = []

    /// `center` nil: told nothing, only what it is called for.
    init(clock: @escaping () -> Int64 = AirAppRun.monotonicMs, center: NotificationCenter? = .default) {
        self.clock = clock
        self.center = center
        guard let center = center else {
            return
        }
        observers.append(center.addObserver(forName: .UIApplicationDidEnterBackground, object: nil, queue: .main) {
            [weak self] _ in
            self?.wentToTheBackground()
        })
        observers.append(center.addObserver(forName: .UIApplicationWillEnterForeground, object: nil, queue: .main) {
            [weak self] _ in
            self?.cameToTheForeground()
        })
    }

    deinit {
        timer?.invalidate()
        observers.forEach { center?.removeObserver($0) }
    }

    /// The time since the phone started, its sleep included, in milliseconds.
    static func monotonicMs() -> Int64 {
        return Int64(clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW) / 1_000_000)
    }

    func wentToTheBackground() {
        beat()
        guard timer == nil else {
            return
        }
        let timer = Timer(timeInterval: Double(AirAppRun.beatMs) / 1000, repeats: true) { [weak self] _ in
            self?.beat()
        }
        timer.tolerance = 0.25
        RunLoop.main.add(timer, forMode: .commonModes)
        self.timer = timer
    }

    func cameToTheForeground() {
        beat()
        timer?.invalidate()
        timer = nil
        lastBeatMs = nil
    }

    func beat() {
        let nowMs = clock()
        if let lastBeatMs = lastBeatMs, nowMs - lastBeatMs > AirAppRun.beatMs + AirAppRun.stoppedMs {
            stops += 1
        }
        lastBeatMs = nowMs
    }
}

/// KHANDAQ (02.12.2026, inbox #104): tells of every touch that begins in its view, and lets it go on: it never
/// recognizes, and holds back no touch and no other recognizer.
final class AirTouchWatch: UIGestureRecognizer {
    private let began: () -> Void

    init(_ began: @escaping () -> Void) {
        self.began = began
        super.init(target: nil, action: nil)
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        began()
        state = .failed
    }

    override func canPrevent(_ preventedGestureRecognizer: UIGestureRecognizer) -> Bool {
        return false
    }

    override func canBePrevented(by preventingGestureRecognizer: UIGestureRecognizer) -> Bool {
        return false
    }
}

extension UITableView {
    /// KHANDAQ (02.12.2026, inbox #104): the flipped log of a conversation (newest at row 0, at the foot) moves down so
    /// far that the top of `row` is in view, and no further.
    func keepTopInView(row: Int) {
        guard numberOfSections > 0, row >= 0, row < numberOfRows(inSection: 0) else {
            return
        }
        let path = IndexPath(row: row, section: 0)
        // The top of the row on the screen is the end of its frame in the flipped table.
        let visibleTop = contentOffset.y + bounds.height - adjustedContentInset.bottom
        guard rectForRow(at: path).maxY > visibleTop + 0.5 else {
            return
        }
        scrollToRow(at: path, at: .bottom, animated: false)
    }
}
