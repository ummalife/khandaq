// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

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
