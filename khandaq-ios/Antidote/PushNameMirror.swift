// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/**
 KHANDAQ (names, docs/NAMES.md §9, finding X-2): keeps the names this device gives its contacts and groups where the push
 extension reads them (PushPreviewStore.mirror(names:)), so a preview is titled with them and not with the names the
 sender put in it: a contact by their displayName, a group by the title the list shows. Written at the start of a
 session and whenever a contact or a group changes, when the record changed.
 */
final class PushNameMirror {
    static let shared = PushNameMirror()

    private var tokens: [RLMNotificationToken] = []
    private var friends: Results<OCTFriend>?
    private var groups: Results<OCTChat>?
    private var written: PushNamesRecord?

    func start(objects: OCTSubmanagerObjects) {
        stop()
        let friends = objects.friends()
        let groups = objects.chats(predicate: NSPredicate(format: "isGroup == YES"))
        self.friends = friends
        self.groups = groups
        tokens.append(friends.addNotificationBlock { [weak self] _ in
            self?.write()
        })
        tokens.append(groups.addNotificationBlock { [weak self] _ in
            self?.write()
        })
        write()
    }

    func stop() {
        tokens.forEach { $0.invalidate() }
        tokens = []
        friends = nil
        groups = nil
        written = nil
    }

    private func write() {
        guard let friends = friends, let groups = groups else {
            return
        }
        let record = PushNameMirror.record(friends: (0..<friends.count).map { friends[$0] },
                                           groups: (0..<groups.count).map { groups[$0] })
        guard record != written else {
            return
        }
        written = record
        PushPreviewStore.mirror(names: record)
    }

    /// Each contact by the hash of their key, each group by the hash of its chat id, with the name the app shows.
    static func record(friends: [OCTFriend], groups: [OCTChat]) -> PushNamesRecord {
        var contacts: [String: String] = [:]
        for friend in friends where !friend.isInvalidated && friend.publicKey.count == 64 {
            contacts[PushNotifyRecord.key(of: friend.publicKey)] = friend.displayName
        }
        var names: [String: String] = [:]
        for chat in groups where !chat.isInvalidated && chat.isGroup {
            guard let chatId = chat.groupChatIdHex, chatId.count == 64 else {
                continue
            }
            names[PushNotifyRecord.key(of: chatId)] = ChatListContent.groupTitle(for: chat)
        }
        return PushNamesRecord(contacts: contacts, groups: names)
    }
}
