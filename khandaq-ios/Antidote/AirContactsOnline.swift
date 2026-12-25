// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (PRS-01, docs/DESIGN-online-badge.md sections 3 and 4; on Android AirContactReach): who of the contacts is
/// online now, for a list to choose from that stands open: Forward, Invite, New group. One query of the contacts,
/// followed only while the list is on the screen (start, stop), and our own node with it: while that is not online
/// nobody is, as nothing of the others is known then. It says whose presence changed, so the list draws their rows
/// again and no other. KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6): a contact whose presence shows approximately
/// (OnlineSeenNow.contact) is not among them; a request of theirs or your setting that changes it is followed too.
final class AirContactsOnline {
    /// Contacts came online or went: their keys, in upper case. Every `start` is told, whoever came or went, as the
    /// list was made before it: who was online then may have gone since.
    var onChange: ((Set<String>) -> Void)?
    /// The contacts online now, by key in upper case.
    private(set) var keys = Set<String>()
    /// KHANDAQ (PRS-02): the contacts whose presence shows approximately, with its words, by key in upper case; none
    /// while our own node is not online (OnlineSeenNow.words).
    private(set) var approximate: [String: OnlineSeenWords] = [:]

    private weak var submanagerObjects: OCTSubmanagerObjects?
    private var contacts: Results<OCTFriend>?
    private var contactsToken: RLMNotificationToken?
    private var nodeObserver: NSObjectProtocol?
    private var settingObserver: NSObjectProtocol?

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
        }, keyPaths: ["connectionStatus", "hidesOnline"])
        nodeObserver = NotificationCenter.default.addObserver(forName: AirSelfNetwork.didChange, object: nil,
                                                              queue: .main) { [weak self] _ in
            self?.follow()
        }
        settingObserver = NotificationCenter.default.addObserver(forName: OnlineSeenNow.didChange, object: nil,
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
        if let observer = settingObserver {
            NotificationCenter.default.removeObserver(observer)
        }
        settingObserver = nil
    }

    private func follow(opening: Bool = false) {
        guard contactsToken != nil else {
            return
        }
        let (online, words) = read()
        var changed = keys.symmetricDifference(online)
        for key in Set(approximate.keys).union(words.keys) where approximate[key] != words[key] {
            changed.insert(key)
        }
        guard opening || !changed.isEmpty else {
            return
        }
        keys = online
        approximate = words
        onChange?(changed)
    }

    /// Nobody of a profile that was closed under the list.
    private func read() -> (online: Set<String>, approximate: [String: OnlineSeenWords]) {
        guard submanagerObjects != nil, let contacts = contacts else {
            return ([], [:])
        }
        let ownNode = AirSelfNetwork.state
        let now = Date().timeIntervalSince1970
        var online = Set<String>()
        var words: [String: OnlineSeenWords] = [:]
        for friend in contacts.allObjects() {
            let key = friend.publicKey.uppercased()
            // KHANDAQ (iOS return to the network, docs/NETWORK.md rule 69): nothing of them heard since a return.
            let checking = ReturnCheck.shared.friendChecking(friend.friendNumber)
            if let approximate = OnlineSeenNow.words(of: friend, ownNode: ownNode, now: now) {
                words[key] = approximate
            }
            else if !OnlineSeenNow.contact(friend),
                    AirReach.isOnline(connection: friend.connectionStatus, ownNode: ownNode,
                                      checkingAfterReturn: checking) {
                online.insert(key)
            }
        }
        return (online, words)
    }
}
