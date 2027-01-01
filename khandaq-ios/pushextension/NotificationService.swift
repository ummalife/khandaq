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
            let previewOpened = PushPreviewPresenter.apply(to: bestAttemptContent, userInfo: request.content.userInfo)
            // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a text of a person it opens is
            // kept for the app, which puts it in its chat at once, whatever the notification shows (PushRowStore).
            PushRowStore.keep(userInfo: request.content.userInfo)

            if bestAttemptContent.title.isEmpty {
                bestAttemptContent.title = "Khandaq"
            }
            if bestAttemptContent.body.isEmpty {
                bestAttemptContent.body = "New activity"
            }
            // KHANDAQ (sounds, 29.11.2026): a push that rings rings with the notification sound of the app
            // (docs/SOUNDS.md, rule 3); the relay asks for "default". KHANDAQ (push sounds, 30.11.2026): the file of the
            // chat's own set, else the global set, and a muted chat's push is passive, with no sound (rule 14).
            PushSound.apply(to: bestAttemptContent,
                            chatKey: PushSound.chatKey(of: bestAttemptContent.userInfo, previewOpened: previewOpened),
                            record: PushPreviewStore.notifyRecord(),
                            inCall: CXCallObserver().calls.contains { !$0.hasEnded })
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
