// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
import os

/**
 KHANDAQ (task 15): the update check of the phone (docs/UPDATES.md sections 6 and 7), as the desktop's UpdateCheck and
 Android's.

 When: 60 to 180 s after the app first comes to the front in a run, and 3 to 10 s after it comes back from the
 background, each only when a day has passed since the last check that went through, or 6 h give or take 30 % since
 one that failed; and at once when the person presses Check for updates, whatever the switch. Never in the
 background: no BGTask, no push, and a check that comes due while the app is away waits for its return. Offline,
 nothing is sent, and that is neither a success nor a failure. Through the own proxy of Settings > Network as the core
 goes; with that proxy switched on but unusable nothing is sent at all (UpdateFetch.Route). One check at a time.

 What: UpdateFetch's GET of the signed manifest, If-Modified-Since the serial of the file held, and with 200 its
 signature; the signature is verified before one byte is read as JSON, and a serial below the highest verified before
 is refused. The verified file is kept (UpdateState) and verified again at the next start. Nothing that fails here
 ever blocks the app: with no verified manifest, decide says none.

 The state lives on the main thread; the request, the files and the verification go to the work queue. Setup holds
 everything a check depends on, so UpdateCheckTests runs it headless with a stub, a throwaway key and a clock.
 */
final class UpdateCheck {
    /// The release key, the one that signs every update manifest and every desktop download
    /// (web/downloads/KHANDAQ-RELEASE-SIGNING.pub): the only key the app trusts.
    static let releaseKey = "AAAAC3NzaC1lZDI1NTE5AAAAIDheQRznnRA4AQiY08DM/G90vhYEIC82Nfdwig4S4aGk"
    static let daySeconds: Int64 = 24 * 3600
    static let retrySeconds: Int64 = 6 * 3600
    /// What Update opens (docs/UPDATES.md section 9), compiled in, never taken from the manifest: the App Store page
    /// of Khandaq on the appstore channel; on the testflight channel the TestFlight app, else the App Store page. The
    /// page is the https form without a country (UIApplication.open hands it to the App Store app, which picks the
    /// person's own store); since 07.12.2026 Khandaq is on the App Store, so the public TestFlight invitation is no
    /// longer offered anywhere.
    static let appStoreURL = URL(string: "https://apps.apple.com/app/id6778094710")!
    static let testFlightURL = URL(string: "itms-beta://beta.itunes.apple.com/v1/app/6778094710")!

    /// What About says of the last check.
    enum Status {
        case idle
        case checking
        case latest
        case available
        case failed
        /// Check for updates was pressed with no network: nothing was sent, and it is not a failure.
        case offline
    }

    struct Setup {
        var manifestURL = URL(string: UpdatePolicy.manifestURL)!
        var signatureURL = URL(string: UpdatePolicy.signatureURL)!
        /// The keys a manifest may be signed by, 32 bytes each: the release key only in the app.
        var keys: [[UInt8]] = []
        /// appstore or testflight; nil when this copy has no channel (a debug, simulator or Xcode build): it never
        /// checks.
        var channel: String?
        /// The running CFBundleVersion.
        var running = ""
        /// The system version, "N.N.N".
        var os: String?
        var timeout = UpdateFetch.timeout
        var configuration: () -> URLSessionConfiguration = { UpdateFetch.configuration() }
        /// KHANDAQ (NET-02, docs/NETWORK.md rule 49): the way of the requests, asked as a check starts.
        var route: () -> UpdateFetch.Route = { .direct }
        var clock: () -> Int64 = { Int64(Date().timeIntervalSince1970) }
        /// Runs a block off the main thread (the request, the files, the verification).
        var work: (@escaping () -> Void) -> Void = { block in
            DispatchQueue.global(qos: .utility).async(execute: block)
        }
        /// Runs a block on the main thread, where the state lives.
        var main: (@escaping () -> Void) -> Void = { block in
            DispatchQueue.main.async(execute: block)
        }
        /// Runs a block on the main thread after a delay in seconds; what it gives back cancels it.
        var schedule: (TimeInterval, @escaping () -> Void) -> (() -> Void) = { delay, block in
            let item = DispatchWorkItem(block: block)
            DispatchQueue.main.asyncAfter(deadline: .now() + delay, execute: item)
            return {
                item.cancel()
            }
        }
        /// False when the system says there is no network: the check is skipped, neither a success nor a failure.
        var online: () -> Bool = { true }
        /// The app is in front: a scheduled check that finds it away waits for its return.
        var inFront: () -> Bool = { true }
        /// A number in [0, 1).
        var random: () -> Double = { Double.random(in: 0..<1) }
        var startEarliest: TimeInterval = 60
        var startLatest: TimeInterval = 180
        var foregroundEarliest: TimeInterval = 3
        var foregroundLatest: TimeInterval = 10
    }

    private let state: UpdateState
    private let setup: Setup
    private var listeners: [Int: (Bool) -> Void] = [:]
    private var nextListener = 0
    private var cancelScheduled: (() -> Void)?
    private var seed: [UInt8]?
    /// The last verified manifest, or nil.
    private var latest: UpdateManifest?
    /// When it was last fetched and verified; nil for never.
    private var fetchedAt: Int64?
    private(set) var isChecking = false
    private var restored = false
    private var shown = false
    /// The app has been in front in this run: the next return is not the start.
    private var started = false
    private(set) var status: Status = .idle

    init(state: UpdateState, setup: Setup) {
        self.state = state
        self.setup = setup
    }

    /// This copy checks at all: it has a channel.
    var supported: Bool {
        return setup.channel != nil
    }

    var channel: String? {
        return setup.channel
    }

    var running: String {
        return setup.running
    }

    /// Something decide depends on changed; the flag is true when a check the person asked for went through.
    @discardableResult
    func addListener(_ listener: @escaping (Bool) -> Void) -> Int {
        nextListener += 1
        listeners[nextListener] = listener
        return nextListener
    }

    func removeListener(_ token: Int) {
        listeners[token] = nil
    }

    private func notify(_ manualConcluded: Bool) {
        for (_, listener) in listeners.sorted(by: { $0.key < $1.key }) {
            listener(manualConcluded)
        }
    }

    private func now() -> Int64 {
        return setup.clock()
    }

    /**
     Reads the kept manifest on the work queue, verified again: a file changed on the disk is dropped, as is one older
     than the serial verified before. Once, before anything else is asked of the check.
     */
    func restore() {
        guard !restored, supported else {
            return
        }
        restored = true
        let state = self.state
        setup.work { [weak self] in
            guard let self = self else {
                return
            }
            let madeSeed = state.seed()
            let kept = state.hasCache() ? state.readCache() : nil
            var verified = kept.flatMap { self.verify($0.manifest, $0.signature) }
            let seenSerial = state.serial()
            let refused = verified.map { !UpdatePolicy.serialOk($0.serial, seenSerial) } ?? true
            if state.hasCache() && refused {
                os_log("UpdateCheck: the kept manifest does not verify, it is dropped")
                state.dropCache()
                verified = nil
            }
            let read = verified
            // The time of a fetch belongs to the file it fetched.
            let keptAt = read != nil && read?.serial == seenSerial ? state.fetchedAt() : nil
            self.setup.main { [weak self] in
                guard let self = self else {
                    return
                }
                self.seed = madeSeed
                guard let read = read else {
                    return
                }
                if let current = self.latest, current.serial >= read.serial {
                    // A check of this run went through first.
                    return
                }
                self.latest = read
                self.fetchedAt = keptAt
                os_log("UpdateCheck: the kept manifest %lld verifies", read.serial)
                if self.hasOffer {
                    self.status = .available
                }
                self.notify(false)
            }
        }
    }

    /**
     The app came to the front: a check that is due runs later, 60 to 180 s after the first time in this run, 3 to 10 s
     after a return from the background. Due is the same rule at the start as on a return (docs/UPDATES.md section 6):
     iOS ends the process of an app in the background often.
     */
    func foreground() {
        guard supported else {
            return
        }
        restore()
        let first = !started
        started = true
        guard !isChecking, state.auto, due() else {
            return
        }
        cancelScheduled?()
        let delay = first ? between(setup.startEarliest, setup.startLatest)
            : between(setup.foregroundEarliest, setup.foregroundLatest)
        cancelScheduled = setup.schedule(delay) { [weak self] in
            self?.scheduledCheck()
        }
    }

    private func between(_ earliest: TimeInterval, _ latest: TimeInterval) -> TimeInterval {
        return earliest + setup.random() * (latest - earliest)
    }

    private func scheduledCheck() {
        cancelScheduled = nil
        if setup.inFront() && state.auto && due() {
            check(manual: false)
        }
    }

    /// Check for updates in About: at once, with the switch off too.
    func checkNow() {
        check(manual: true)
    }

    /// A day since the last check that went through, and the wait after a failed one is over.
    func due() -> Bool {
        let at = now()
        // A clock set back puts the last check in the future: that is a day gone as well.
        if let last = state.lastCheck(), at - last >= 0, at - last < UpdateCheck.daySeconds {
            return false
        }
        // The wait after a failure is kept: the process of a phone starts again often.
        guard let failed = state.failedAt() else {
            return true
        }
        let sinceFailure = at - failed
        return sinceFailure < 0 || sinceFailure >= state.retryAfter()
    }

    var auto: Bool {
        get {
            return state.auto
        }
        set {
            state.auto = newValue
            if !newValue {
                cancelScheduled?()
                cancelScheduled = nil
            }
        }
    }

    private func check(manual: Bool) {
        guard supported, !isChecking else {
            return
        }
        restore()
        if !setup.online() {
            os_log("UpdateCheck: skipped, no network")
            // An automatic check changes nothing; the button says there is no network.
            if manual {
                status = .offline
                notify(false)
            }
            return
        }
        // KHANDAQ (NET-02, docs/NETWORK.md rule 49): a proxy switched on that cannot be used holds every request, and
        // nothing goes around it. Nothing was sent, so there is no wait of a failure either; About says it failed, as
        // the desktop and Android do.
        let route = setup.route()
        if route == .held {
            os_log("UpdateCheck: skipped, the proxy in the settings cannot be used")
            status = .failed
            notify(false)
            return
        }
        isChecking = true
        status = .checking
        notify(false)
        // Only the file this copy verified is asked about, by its own signed serial: every copy that holds it asks
        // alike.
        let cached = latest?.serial ?? 0
        let highest = state.serial()
        let setup = self.setup
        let state = self.state
        setup.work { [weak self] in
            let outcome = UpdateFetch.fetch(manifestURL: setup.manifestURL, signatureURL: setup.signatureURL,
                                            cachedSerial: cached, configuration: setup.configuration(),
                                            timeout: setup.timeout, route: route)
            var read: UpdateManifest?
            var why = outcome.why
            if outcome.kind == .fetched, let manifest = outcome.manifest, let signature = outcome.signature {
                read = self?.verify(manifest, signature)
                if let verified = read {
                    if !UpdatePolicy.serialOk(verified.serial, highest) {
                        // Signed all the same: served again by a stale cache, or by whoever would keep the app from
                        // hearing of a newer release. Nothing of it is kept.
                        why = "the signed manifest \(verified.serial) is older than \(highest), verified before"
                        read = nil
                    }
                    else if !state.writeCache(manifest: manifest, signature: signature) {
                        os_log("UpdateCheck: cannot keep the manifest")
                    }
                }
                else {
                    why = "the manifest is not signed by the release key, or not one the app reads"
                }
            }
            let verified = read
            let failure = why
            setup.main { [weak self] in
                self?.concluded(outcome.kind, verified, failure, manual: manual)
            }
        }
    }

    /// The signature first, by one of the keys: not one byte of an unsigned file is read as JSON.
    func verify(_ manifest: Data, _ signature: Data) -> UpdateManifest? {
        for key in setup.keys where SshSig.verify(manifest, armoured: signature, publicKey: key,
                                                    namespace: UpdatePolicy.namespace) {
            return UpdatePolicy.read(manifest)
        }
        return nil
    }

    private func concluded(_ kind: UpdateFetch.Kind, _ read: UpdateManifest?, _ why: String?, manual: Bool) {
        isChecking = false
        if kind == .unchanged && latest == nil {
            fail("304 to a file this copy does not hold")
            return
        }
        if kind == .failed || (kind == .fetched && read == nil) {
            fail(why ?? "no answer")
            return
        }
        if let read = read {
            for dropped in read.dropped {
                os_log("UpdateCheck: passed over %{public}@", dropped)
            }
            latest = read
        }
        keep(now())
        status = hasOffer ? .available : .latest
        os_log("UpdateCheck: checked, %{public}@", decide(busy: false, manual: true).why)
        notify(manual)
    }

    private func keep(_ when: Int64) {
        fetchedAt = when
        guard let manifest = latest else {
            return
        }
        // The highest build of this channel a verified manifest has shown: an old signed file served again never takes
        // anyone back.
        var seen: String?
        if let entry = entry() {
            var highest = entry.axis
            if let channel = setup.channel, let kept = UpdatePolicy.parseBuild(state.seen(channel)),
               UpdatePolicy.compare(kept, highest) > 0 {
                highest = kept
            }
            seen = UpdatePolicy.axisText(UpdatePolicy.ios, highest)
        }
        state.kept(serial: manifest.serial, when: when, channel: setup.channel, seen: seen)
    }

    private func fail(_ why: String) {
        isChecking = false
        // 6 h give or take 30 %: phones that went offline together do not come back together.
        let spread = UpdateCheck.retrySeconds * 3 / 10
        state.failed(when: now(), wait: UpdateCheck.retrySeconds - spread + Int64(setup.random() * Double(2 * spread + 1)))
        status = .failed
        os_log("UpdateCheck: failed, %{public}@", why)
        notify(false)
    }

    /// The entry of this copy's channel in the last verified manifest; nil for none.
    func entry() -> UpdateEntry? {
        guard let manifest = latest, let channel = setup.channel else {
            return nil
        }
        return manifest.platforms[UpdatePolicy.ios]?.channels[channel]
    }

    private func situation(busy: Bool, manual: Bool) -> UpdateSituation {
        var made = UpdateSituation()
        made.manifest = latest
        made.fetchedAt = fetchedAt
        made.now = now()
        made.platform = UpdatePolicy.ios
        made.channel = setup.channel
        made.running = setup.running
        made.os = setup.os
        made.seed = seed
        if let channel = setup.channel {
            made.highestSeen = state.seen(channel)
            // "build until", for the one version Later was last pressed for.
            if let put = state.later(channel) {
                let parts = put.split(separator: " ", omittingEmptySubsequences: false)
                if parts.count == 2, !parts[0].isEmpty, let until = Int64(parts[1]) {
                    made.laterUntil[String(parts[0])] = until
                }
            }
        }
        made.shownThisSession = shown
        made.busy = busy
        made.manual = manual
        made.store = .unknown
        return made
    }

    /// What the app does now, with the last verified manifest.
    func decide(busy: Bool, manual: Bool) -> UpdateDecision {
        return UpdatePolicy.decide(situation(busy: busy, manual: manual))
    }

    /// A version the person can update to now when they ask: decide(busy: false, manual: true) offers one.
    var hasOffer: Bool {
        let action = decide(busy: false, manual: true).action
        return action == .prompt || action == .required
    }

    /// Later for the version on offer: no window for it until the interval of its kind is over.
    func later(kind: String) {
        guard let entry = entry(), let channel = setup.channel else {
            return
        }
        let until = UpdatePolicy.laterUntil(kind, Int64(entry.remindHours), now())
        state.setLater(channel, axis: UpdatePolicy.axisText(UpdatePolicy.ios, entry.axis), until: until)
        os_log("UpdateCheck: Later for %{public}@ until %lld", entry.version, until)
        notify(false)
    }

    /// The window showed in this run.
    func markShown() {
        shown = true
    }
}
