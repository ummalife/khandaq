// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): puts the previews the push extension kept
/// (PushRowStore) in their chats as rows from a push, so that a text a push showed stands in its chat at once, before it
/// comes over Tox: at the start of a session, whenever the app comes to the front, as a push comes with the app in front
/// and as a push wakes it. The main space only: the previews open with its key, and the second space puts none in. The
/// row of a push that comes with the app in front is heard as it goes in, as a message that comes is (PushRowRings).
final class PushRowImport {
    static let shared = PushRowImport()

    /// The mark of this install in the app's own defaults, which go with the app while the keychain stays: without it
    /// the kept previews that came before the app was installed (installedAt) are of an install before, and go.
    static let installedKey = "khandaq-push-rows/installed"
    /// What importKept says of a kept preview the main space's key does not open; it goes all the same.
    static let unopened = "unopened"
    /// UIApplication's will-enter-foreground notification, by its name.
    private static let willEnterForeground = Notification.Name("UIApplicationWillEnterForegroundNotification")

    private var chats: OCTSubmanagerChats?
    private var foregroundObserver: NSObjectProtocol?

    private init() {}

    /// At the start of a session: the kept previews too old or of an install before go, the others go in, and the rows
    /// whose text will not come go. Main thread.
    func start(chats: OCTSubmanagerChats) {
        stop()
        PushRowImport.purgeAtStart()
        guard !SpaceDefaults.inSecondSpace else {
            return
        }
        self.chats = chats
        foregroundObserver = NotificationCenter.default.addObserver(forName: PushRowImport.willEnterForeground,
                                                                    object: nil,
                                                                    queue: .main) { [weak self] _ in
            self?.importNow()
        }
        importNow()
        chats.sweepPushRows?()
    }

    func stop() {
        if let observer = foregroundObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        foregroundObserver = nil
        chats = nil
    }

    /// A push came, with the app in front or waking it: its preview is kept, where the extension did not keep it, and
    /// every kept preview goes in. `front`: the app is active, where the system shows no notification of the push
    /// (AppDelegate.willPresent): the row of this push is heard once as it goes in (PushRowRings). Main thread.
    func take(userInfo: [AnyHashable: Any], front: Bool) {
        guard let chats = chats, !SpaceDefaults.inSecondSpace else {
            PushRowStore.keep(userInfo: userInfo)
            return
        }
        PushRowImport.take(userInfo: userInfo, front: front, into: chats)
    }

    /// take(userInfo:front:) with the main space's chats open: the push's preview is kept and every kept preview goes
    /// in through `chats`; with `front`, the row of this push is heard as it goes in (`rings`). Both ways a push
    /// reaches the app in front come here (AppDelegate): the first puts the row and is heard, the other finds it and
    /// is not. Returns what came of each kept preview, as importKept does.
    @discardableResult
    static func take(userInfo: [AnyHashable: Any],
                     front: Bool,
                     into chats: OCTSubmanagerChats,
                     masterKey: Data? = PushPreviewStore.masterKey(),
                     allowedSenders: Data? = PushPreviewStore.allowedSenders(),
                     rings: PushRowRings = .shared) -> [String] {
        PushRowStore.keep(userInfo: userInfo, masterKey: masterKey, allowedSenders: allowedSenders)
        return importKept(into: chats, masterKey: masterKey, allowedSenders: allowedSenders,
                          ringing: front ? PushRowStore.pid(of: userInfo) : nil, rings: rings)
    }

    private func importNow() {
        guard let chats = chats, !SpaceDefaults.inSecondSpace else {
            return
        }
        PushRowImport.importKept(into: chats)
    }

    /// At the start of a session the kept previews of PushRowStore.maxAgeMs ago go. At the first start without the mark
    /// in `defaults`, after an install or after the update that brings the mark, those that came before the app was
    /// installed (`installedAt`) go too, and those the push extension kept since stay; all go when that date is not
    /// known.
    static func purgeAtStart(defaults: UserDefaults = .standard, now: Date = Date(),
                             installedAt: Date? = PushRowImport.installedAt()) {
        if !defaults.bool(forKey: installedKey) {
            if let installedAt = installedAt {
                PushRowStore.removeCame(before: installedAt)
            } else {
                PushRowStore.removeAll()
            }
            defaults.set(true, forKey: installedKey)
        }
        PushRowStore.removeExpired(now: now)
    }

    /// When the app was installed: the creation date of its Documents, which an install makes anew and an update keeps;
    /// nil when it cannot be read.
    static func installedAt(fileManager: FileManager = .default) -> Date? {
        guard let documents = fileManager.urls(for: .documentDirectory, in: .userDomainMask).first,
              let attributes = try? fileManager.attributesOfItem(atPath: documents.path) else {
            return nil
        }
        return attributes[.creationDate] as? Date
    }

    /// Puts every kept preview in through `chats`, the oldest first, and deletes it, whatever came of it; the row of
    /// the preview of the push `ringing` (its id) is heard as it goes in (`rings`). Returns what came of each: one of
    /// kOCTPushRowPut..., or `unopened`.
    @discardableResult
    static func importKept(into chats: OCTSubmanagerChats,
                           masterKey: Data? = PushPreviewStore.masterKey(),
                           allowedSenders: Data? = PushPreviewStore.allowedSenders(),
                           ringing: String? = nil,
                           rings: PushRowRings = .shared) -> [String] {
        var outcomes: [String] = []
        for item in PushRowStore.items() {
            outcomes.append(put(item, into: chats, masterKey: masterKey, allowedSenders: allowedSenders,
                                rings: item.pid == ringing ? rings : nil))
            PushRowStore.remove(pid: item.pid)
        }
        if !outcomes.isEmpty {
            chats.sweepPushRows?()
        }
        return outcomes
    }

    private static func put(_ item: PushRowStore.Item,
                            into chats: OCTSubmanagerChats,
                            masterKey: Data?,
                            allowedSenders: Data?,
                            rings: PushRowRings?) -> String {
        guard let opened = PushRowStore.open(item, masterKey: masterKey, allowedSenders: allowedSenders),
              let body = opened.preview.body else {
            return unopened
        }
        // A time that is no second of these years is stale to the rule.
        let sentAt = opened.preview.sentAt
        let ts: Int64 = sentAt.isFinite && sentAt > 0 && sentAt < 100_000_000_000 ? Int64(sentAt) : 0
        // The row that rings is known before it goes in: Realm may tell of it inside the call that puts it.
        let ring = PushRowRings.Row(sender: item.sender, timeMs: OCTPushRows.rowTimeMs(ts: ts, cameMs: item.cameMs),
                                    words: body)
        rings?.expect(ring)
        let outcome = chats.putPushRow?(friendPublicKey: item.sender,
                                        pid: item.pid,
                                        eventKey: opened.preview.eventKey,
                                        body: body,
                                        ts: ts,
                                        plaintextBytes: UInt(opened.plaintextBytes),
                                        cameMs: item.cameMs) ?? kOCTPushRowPutNobody
        if outcome != kOCTPushRowPutRow {
            rings?.forget(ring)
        }
        return outcome
    }
}

/// KHANDAQ (task 57, docs/SOUNDS.md rules 1 and 3): the rows a push puts in with the app in front, where the system
/// shows no notification of the push (AppDelegate.willPresent): each is heard once as it goes in, as a message that
/// comes is, by the rules of NotificationCoordinator (a chat muted, the level, the chat open on screen); the text that
/// takes it later is heard for nothing. A row is known by its sender's key, its time and its words, as objcTox writes
/// them, from before it goes in. One waits `wait` at most. Main thread.
final class PushRowRings {
    static let shared = PushRowRings()
    /// How long a row put in waits to be heard.
    static let wait: TimeInterval = 60
    /// At most this many wait; the oldest goes first.
    static let capacity = 16

    struct Row: Equatable {
        /// The sender's public key, upper case.
        let sender: String
        /// The row's time (OCTPushRows.rowTimeMs), in ms.
        let timeMs: Int64
        /// Its words, as the row holds them.
        let words: String
    }

    private var waiting: [(row: Row, until: TimeInterval)] = []

    var isEmpty: Bool {
        return waiting.isEmpty
    }

    /// `row` goes in now and is heard as it does.
    func expect(_ row: Row, now: TimeInterval = ProcessInfo.processInfo.systemUptime) {
        waiting.removeAll { $0.until <= now }
        if waiting.count >= PushRowRings.capacity {
            waiting.removeFirst(waiting.count - PushRowRings.capacity + 1)
        }
        waiting.append((row: row, until: now + PushRowRings.wait))
    }

    /// `row` did not go in.
    func forget(_ row: Row) {
        if let index = waiting.firstIndex(where: { $0.row == row }) {
            waiting.remove(at: index)
        }
    }

    /// Whether `row`, going in, is heard: once, the first time it is asked, within `wait`.
    func take(_ row: Row, now: TimeInterval = ProcessInfo.processInfo.systemUptime) -> Bool {
        waiting.removeAll { $0.until <= now }
        guard let index = waiting.firstIndex(where: { $0.row == row }) else {
            return false
        }
        waiting.remove(at: index)
        return true
    }
}
