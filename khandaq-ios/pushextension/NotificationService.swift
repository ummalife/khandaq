// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CallKit
import UserNotifications

class NotificationService: UNNotificationServiceExtension {

    var contentHandler: ((UNNotificationContent) -> Void)?
    var bestAttemptContent: UNMutableNotificationContent?

    override func didReceive(_ request: UNNotificationRequest, withContentHandler contentHandler: @escaping (UNNotificationContent) -> Void) {
        self.contentHandler = contentHandler
        bestAttemptContent = (request.content.mutableCopy() as? UNMutableNotificationContent)

        if let bestAttemptContent = bestAttemptContent {
            // KHANDAQ (0.2.64): a wake from a contact on 0.2.64 or later carries what the event was, sealed
            // for this device (docs/PUSH_PREVIEWS.md); it is opened here and shown in place of the relay's
            // generic text. Anything that does not open keeps the relay's text, as before.
            PushPreviewPresenter.apply(to: bestAttemptContent, userInfo: request.content.userInfo)

            if bestAttemptContent.title.isEmpty {
                bestAttemptContent.title = "Khandaq"
            }
            if bestAttemptContent.body.isEmpty {
                bestAttemptContent.body = "New activity"
            }
            // KHANDAQ (sounds, 29.11.2026): a push that rings rings with the notification sound of the app
            // (docs/SOUNDS.md, rule 3), the file in the app's main bundle; the relay asks for "default".
            if bestAttemptContent.sound != nil {
                bestAttemptContent.sound = PushSound.sound(for: bestAttemptContent)
            }
            contentHandler(bestAttemptContent)
        } else {
            // KHANDAQ: the mutableCopy cast can fail; if it does we must STILL call the handler,
            // otherwise the notification hangs until the system timeout. Deliver the original content.
            contentHandler(request.content)
        }
    }

    override func serviceExtensionTimeWillExpire() {
        if let contentHandler = contentHandler, let bestAttemptContent = bestAttemptContent {
            contentHandler(bestAttemptContent)
        }
    }
}

/// KHANDAQ (sounds, 29.11.2026): the sound of a push, by the rules the app keeps for its own notifications
/// (ChatSoundPolicy): none for a reaction, during a call of the phone or of ours that CallKit has, nor
/// within the burst limit of the last push that rang. What the app rang itself is not known here: it keeps
/// its own notifications quiet after a push of the same message (WakeBanners.rang(deliveredAt:now:)).
enum PushSound {
    /// When a push last rang, in the extension's own defaults.
    static let lastSoundKey = "khandaq-sounds/last-push-sound"

    static func sound(for content: UNNotificationContent, now: Date = Date(),
                      defaults: UserDefaults = .standard) -> UNNotificationSound? {
        var facts = ChatSoundFacts(event: ChatSoundEvent(pushEventKey: content.userInfo["khq_ev"] as? String))
        facts.appIsActive = false
        facts.inCall = CXCallObserver().calls.contains { !$0.hasEnded }
        facts.lastChatSoundAt = defaults.object(forKey: lastSoundKey) as? Date
        facts.now = now
        guard let sound = ChatSoundPolicy.sound(for: facts) else {
            return nil
        }
        defaults.set(now, forKey: lastSoundKey)
        return UNNotificationSound(named: sound.fileName)
    }
}
