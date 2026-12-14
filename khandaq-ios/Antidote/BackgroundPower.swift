// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (task 10, power): what must not slow down or end while the app is in the background, read from the
/// database. Main thread.
enum BackgroundActivity {
    /// A call exists: being dialled, ringing or under way.
    static func callActive(_ manager: OCTManager) -> Bool {
        return manager.objects.calls().count > 0
    }

    /// A file goes either way now: one loading in a group, or in a 1:1 chat whose contact is online. A file that waits
    /// for Accept, or for its contact to come online, is not under way.
    static func fileTransferActive(_ manager: OCTManager) -> Bool {
        let loading = manager.objects.messages(predicate: NSPredicate(
            format: "messageFile != nil AND messageFile.fileType == %d", OCTMessageFileType.loading.rawValue))
        for index in 0..<loading.count {
            guard let message = loading.object(at: index), !message.isInvalidated else {
                continue
            }
            let chats = manager.objects.chats(predicate: NSPredicate(format: "uniqueIdentifier == %@",
                                                                     message.chatUniqueIdentifier))
            guard let chat = chats.object(at: 0), !chat.isInvalidated else {
                continue
            }
            if chat.isGroup {
                return true
            }
            if let friend = chat.friends.firstObject() as? OCTFriend, friend.isConnected {
                return true
            }
        }
        return false
    }
}

/// KHANDAQ (task 10, power P5): the pace of tox_iterate. In front it is toxcore's own (tox_iteration_interval). In the
/// background with no call and no file transfer it is the idle one, 200 ms (OCTTox idleIterationAllowed), until the
/// core reports any event: from then on toxcore's own again, until the end of the wake.
enum IdleIterationPolicy {
    static func allowed(inBackground: Bool, callActive: Bool, fileTransferActive: Bool) -> Bool {
        return inBackground && !callActive && !fileTransferActive
    }

    /// An app that is inactive (the notification list over it, an alert of the system) is still on screen.
    static func inBackground(_ state: UIApplicationState) -> Bool {
        return state == .background
    }

    /// Sets the pace of `manager` for the app now: as it goes to the background, wakes there or comes to the front.
    /// Main thread.
    static func apply(to manager: OCTManager, inBackground: Bool) {
        let allowed = inBackground && self.allowed(inBackground: true,
                                                   callActive: BackgroundActivity.callActive(manager),
                                                   fileTransferActive: BackgroundActivity.fileTransferActive(manager))
        manager.setIdleIteration(allowed: allowed)
    }
}

/// KHANDAQ (task 10, power P3): a repeating timer of the main run loop that runs only while the app is not in the
/// background, for what only the screen shows. It stops as the app goes to the background and starts again as the app
/// comes back, firing at once then if a fire fell due meanwhile.
final class ForegroundTimer {
    private let interval: TimeInterval
    private let commonModes: Bool
    private let block: () -> Void
    private var timer: Timer?
    private var lastFire = Date()
    private var observers = [NSObjectProtocol]()
    /// Until invalidate: paused in the background it is still valid, and goes on in front.
    private(set) var isValid = true

    /// `commonModes`: fires while a scroll view tracks a touch too.
    init(interval: TimeInterval, commonModes: Bool = false, block: @escaping () -> Void) {
        self.interval = interval
        self.commonModes = commonModes
        self.block = block
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: .UIApplicationDidEnterBackground, object: nil, queue: .main) { [weak self] _ in
            self?.pause()
        })
        observers.append(center.addObserver(forName: .UIApplicationWillEnterForeground, object: nil, queue: .main) { [weak self] _ in
            self?.resume()
        })
        if UIApplication.shared.applicationState != .background {
            schedule()
        }
    }

    deinit {
        invalidate()
    }

    /// Stops it for good.
    func invalidate() {
        isValid = false
        timer?.invalidate()
        timer = nil
        observers.forEach { NotificationCenter.default.removeObserver($0) }
        observers.removeAll()
    }

    private func schedule() {
        let timer = Timer.scheduledTimer(withTimeInterval: interval, repeats: true) { [weak self] _ in
            self?.fire()
        }
        timer.tolerance = interval / 10
        if commonModes {
            RunLoop.main.add(timer, forMode: .commonModes)
        }
        self.timer = timer
    }

    private func fire() {
        lastFire = Date()
        block()
    }

    private func pause() {
        timer?.invalidate()
        timer = nil
    }

    private func resume() {
        guard timer == nil, isValid else {
            return
        }
        schedule()
        if Date().timeIntervalSince(lastFire) >= interval {
            fire()
        }
    }
}
