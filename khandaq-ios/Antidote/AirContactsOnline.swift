// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (PRS-01, docs/DESIGN-online-badge.md sections 3 and 4; on Android AirContactReach): who of the contacts is
/// online now, for a list to choose from that stands open: Forward, Invite, New group. One query of the contacts,
/// followed only while the list is on the screen (start, stop), and our own node with it: while that is not online
/// nobody is, as nothing of the others is known then. It says whose presence changed, so the list draws their rows
/// again and no other.
final class AirContactsOnline {
    /// Contacts came online or went: their keys, in upper case. Every `start` is told, whoever came or went, as the
    /// list was made before it: who was online then may have gone since.
    var onChange: ((Set<String>) -> Void)?
    /// The contacts online now, by key in upper case.
    private(set) var keys = Set<String>()

    private weak var submanagerObjects: OCTSubmanagerObjects?
    private var contacts: Results<OCTFriend>?
    private var contactsToken: RLMNotificationToken?
    private var nodeObserver: NSObjectProtocol?

    init(submanagerObjects: OCTSubmanagerObjects?) {
        self.submanagerObjects = submanagerObjects
    }

    deinit {
        stop()
    }

    func isOnline(_ publicKey: String) -> Bool {
        return keys.contains(publicKey.uppercased())
    }

    /// The list comes on the screen: the contacts are read, and followed until `stop`.
    func start() {
        guard contactsToken == nil, let found = submanagerObjects?.objects(for: .friend, predicate: nil) else {
            return
        }
        contacts = Results<OCTFriend>(results: found)
        contactsToken = found.addNotificationBlock({ [weak self] _, _, _ in
            // On a turn of the main loop of its own, as Results.addNotificationBlock: Realm may call this inside a write
            // of objcTox.
            DispatchQueue.main.async {
                self?.follow()
            }
        }, keyPaths: ["connectionStatus"])
        nodeObserver = NotificationCenter.default.addObserver(forName: AirSelfNetwork.didChange, object: nil,
                                                              queue: .main) { [weak self] _ in
            self?.follow()
        }
        follow(opening: true)
    }

    /// The list left the screen: nothing is read until the next `start`.
    func stop() {
        contactsToken?.invalidate()
        contactsToken = nil
        contacts = nil
        if let observer = nodeObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        nodeObserver = nil
    }

    private func follow(opening: Bool = false) {
        guard contactsToken != nil else {
            return
        }
        let now = read()
        let changed = keys.symmetricDifference(now)
        guard opening || !changed.isEmpty else {
            return
        }
        keys = now
        onChange?(changed)
    }

    /// Nobody of a profile that was closed under the list.
    private func read() -> Set<String> {
        guard submanagerObjects != nil, let contacts = contacts else {
            return []
        }
        return Set(contacts.allObjects().filter { AirReach.isOnline(connection: $0.connectionStatus) }
            .map { $0.publicKey.uppercased() })
    }
}
