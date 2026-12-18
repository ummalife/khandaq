// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rules 11 and 34): what the screens show of a group's photo, from the chat
/// objcTox keeps it on (OCTChat.groupPhotoData): the picture of the group's tile. The same as Android's AirGroupPhoto.
/// objcTox takes, keeps and drops the photo: nothing of the rules is written here. Main thread.
enum AirGroupPhoto {
    /// The pictures decoded, by the SHA-256 of their JPEG: one picture for one photo, whichever screen draws it.
    private static let pictures: NSCache<NSData, UIImage> = {
        let cache = NSCache<NSData, UIImage>()
        cache.countLimit = 64
        return cache
    }()

    /// The picture of a group's tile, which the tile crops to its middle (rule 34); nil for its initials: a group that
    /// holds no JPEG, or one that does not decode (rule 11), Khandaq Community (its logo), and a chat that is no group.
    static func image(of chat: OCTChat?) -> UIImage? {
        guard let chat = chat, !chat.isInvalidated, chat.isGroup, !KhandaqCommunity.isCommunity(chat),
              let jpeg = chat.groupPhotoData, !jpeg.isEmpty else {
            return nil
        }
        return image(jpeg: jpeg, digest: chat.groupPhotoHash)
    }

    /// The picture of a JPEG, decoded once for its `digest` (the chat's groupPhotoHash; taken from the bytes when it is
    /// not 32 bytes long).
    static func image(jpeg: Data, digest: Data?) -> UIImage? {
        let key: Data
        if let digest = digest, digest.count == 32 {
            key = digest
        }
        else {
            key = OCTGroupPhoto.sha256(jpeg)
        }
        if let picture = pictures.object(forKey: key as NSData) {
            return picture
        }
        guard let picture = UIImage(data: jpeg) else {
            return nil
        }
        pictures.setObject(picture, forKey: key as NSData)
        return picture
    }
}

/// KHANDAQ (GRP-25, rules 11 and 34): a watch on the photo of one group's chat: `changed` on the main thread whenever
/// objcTox writes it (a state or a JPEG taken, a change made here, a removal, the group gone). The answer waits for the
/// next turn of the main loop: Realm may call the block inside objcTox's next write, and a screen that reads through
/// the queue of the realm manager there would wait on the queue its thread holds
/// (AirGroupDossierController.observePrivacy). It ends with its owner, or with stop.
final class AirGroupPhotoWatch {
    private var token: RLMNotificationToken?

    deinit {
        token?.invalidate()
    }

    func watch(_ chat: OCTChat, changed: @escaping () -> Void) {
        guard token == nil, !chat.isInvalidated, chat.realm != nil else {
            return
        }
        token = chat.addNotificationBlock({ deleted, _, _ in
            guard !deleted else {
                return
            }
            DispatchQueue.main.async(execute: changed)
        }, keyPaths: ["groupPhotoData"])
    }

    func stop() {
        token?.invalidate()
        token = nil
    }
}
