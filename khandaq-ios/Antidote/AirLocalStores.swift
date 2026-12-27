// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation
import UIKit

// What the conversation screen remembers that the Tox profile and its history do not: "mute" and "key verified"
// from the contact dossier, when a request came, the messages the network refused and the keys the person blocked.
// Task 19A: no hours a contact was seen online any more. All of it stays on this device and
// outside Realm, so the profile, the history and the queue of outgoing messages keep their formats, and
// nothing of it goes over the wire.

extension Notification.Name {
    static let airLocalStoreDidChange = Notification.Name("KhandaqAirLocalStoreDidChange")
    static let airFailedSendsDidChange = Notification.Name("KhandaqAirFailedSendsDidChange")
    static let airGroupInvitesDidChange = Notification.Name("KhandaqAirGroupInvitesDidChange")
    /// KHANDAQ (29.11.2026, inbox #70): a contact said which member of a group they are; userInfo "groupKey", the
    /// group's chat id in upper case.
    static let airGroupInviteMembersDidChange = Notification.Name("KhandaqAirGroupInviteMembersDidChange")
}

/// A message the network refused outright (not one waiting for the person: those are in Realm and
/// in the tray). objcTox does not store such a message, so it is kept in air-local.json until it is
/// sent again or dropped, and survives a restart.
struct AirFailedSend: Equatable {
    let id: String
    /// The text as it went to the network, with the reply header if it was a reply.
    let text: String
    let date: Date
}

/// An invitation to a group, kept as a card in Requests until it is answered (E12). toxcore hands
/// it over once, so it is kept in the sealed part of air-local.json and survives a restart.
struct AirGroupInvite: Equatable {
    let id: String
    /// The contact who sent it; their friend number is looked up again when it is accepted.
    let inviterKey: String
    let groupName: String
    /// toxcore's invite, as it came.
    let data: Data
    let date: Date
}

/// KHANDAQ (0.2.60): an invitation of ours to a group for a contact who was offline. toxcore sends one only
/// over the link with the contact, so it waits here, in the sealed part of air-local.json, and goes once both
/// are online (AirOutgoingInviteSender). It goes away once sent or refused, with the contact or the group, and
/// AirLocalStore.outgoingInviteKeepSeconds after it was asked for.
struct AirOutgoingInvite: Equatable {
    /// 64 hexadecimal characters in upper case: the contact, and the chat id of the group.
    let friendKey: String
    let groupKey: String
    /// When it was asked for.
    let date: Date
}

// MARK: - Sealing

/// The history in Realm is encrypted with the profile, air-local.json is not. So the part of the file
/// that says something about people (the text of refused messages and the blocked keys) is sealed.
protocol AirSealing {
    func seal(_ data: Data, keyId: String) -> Data?
    func open(_ data: Data, keyId: String) -> AirUnsealed
}

enum AirUnsealed: Equatable {
    case opened(Data)
    /// The key cannot be read right now (the keychain is locked): the sealed part is kept for later.
    case unavailable
    /// The key is gone (a backup restored on another device) or does not open the box: what was sealed
    /// cannot come back, so the store starts a new sealed part instead of guarding a dead one.
    case lost
}

/// AES-GCM under a 256-bit key per file, created on first use and kept in this device's keychain only
/// (no iCloud, no backups). A backup restored on another device keeps the profile and loses the
/// refused messages and the block list; nothing else in the file depends on the key.
final class AirKeychainSealing: AirSealing {
    static let service = "org.khandaq.messenger.AirLocalStore"

    func seal(_ data: Data, keyId: String) -> Data? {
        guard let key = key(keyId, create: true), let box = try? AES.GCM.seal(data, using: key) else {
            return nil
        }
        return box.combined
    }

    func open(_ data: Data, keyId: String) -> AirUnsealed {
        var missing = false
        guard let key = key(keyId, create: false, missing: &missing) else {
            return missing ? .lost : .unavailable
        }
        guard let box = try? AES.GCM.SealedBox(combined: data), let plain = try? AES.GCM.open(box, using: key) else {
            return .lost
        }
        return .opened(plain)
    }

    private func key(_ keyId: String, create: Bool) -> SymmetricKey? {
        var missing = false
        return key(keyId, create: create, missing: &missing)
    }

    /// `missing` tells a key that is not in the keychain from a keychain that cannot be read now.
    private func key(_ keyId: String, create: Bool, missing: inout Bool) -> SymmetricKey? {
        var item: [String: AnyObject] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: AirKeychainSealing.service as AnyObject,
            kSecAttrAccount as String: keyId as AnyObject,
        ]
        var query = item
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        query[kSecReturnData as String] = kCFBooleanTrue
        var result: AnyObject?
        let status = withUnsafeMutablePointer(to: &result) {
            SecItemCopyMatching(query as CFDictionary, UnsafeMutablePointer($0))
        }
        if status == errSecSuccess, let data = result as? Data, data.count == 32 {
            return SymmetricKey(data: data)
        }
        guard status == errSecItemNotFound else {
            log("AirKeychainSealing: keychain read failed, status \(status)")
            return nil
        }
        missing = true
        guard create else {
            return nil
        }
        let key = SymmetricKey(size: .bits256)
        item[kSecValueData as String] = key.withUnsafeBytes { Data($0) } as AnyObject
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let added = SecItemAdd(item as CFDictionary, nil)
        guard added == errSecSuccess else {
            log("AirKeychainSealing: keychain write failed, status \(added)")
            return nil
        }
        return key
    }
}

/// KHANDAQ (task 18, I8; DESIGN-spaces.md 3.1): the second space's sealing: AES-GCM under a key of its SK, held while it
/// is open; nothing of it in the Keychain.
final class AirSpaceSealing: AirSealing {
    private let key: SymmetricKey

    init(key: Data) {
        self.key = SymmetricKey(data: key)
    }

    func seal(_ data: Data, keyId: String) -> Data? {
        return (try? AES.GCM.seal(data, using: key))?.combined
    }

    func open(_ data: Data, keyId: String) -> AirUnsealed {
        guard let box = try? AES.GCM.SealedBox(combined: data), let plain = try? AES.GCM.open(box, using: key) else {
            return .lost
        }
        return .opened(plain)
    }
}

// MARK: - The store

/// Per-contact marks kept in a small JSON file next to the profile (air-local.json). Contacts are
/// filed under a hash of their key. Refused messages (by chat) and blocked keys sit in one sealed part of the
/// same file. Used from the main thread only; the file is written in the background.
final class AirLocalStore {
    static let shared = AirLocalStore()
    static let fileName = "air-local.json"
    /// KHANDAQ (0.2.60): thirty days: a contact away for longer is invited again by hand.
    static let outgoingInviteKeepSeconds: TimeInterval = 30 * 86400
    /// The most of our invitations kept; the oldest make room.
    static let outgoingInviteLimit = 256
    /// KHANDAQ (29.11.2026, inbox #70): the most keys of contacts in groups kept; the oldest make room.
    static let inviteMemberLimit = 1024

    private struct Contact: Codable {
        /// The switch "Mute" of version 1 (docs/SOUNDS.md, rule 11): still written, as muted for good.
        var muted: Bool = false
        var verifiedAt: Double?
        /// When the request of a contact made by accepting it came, in seconds since 1970 (askedAt).
        var askedAt: Double?

        private enum CodingKeys: String, CodingKey {
            case hours
            case muted
            case verifiedAt
            case askedAt
        }

        init() {
        }

        /// Task 19A: the hours a contact was seen online (the day strip) are read no more; a file that has them opens,
        /// and they leave it at the next write.
        init(from decoder: Decoder) throws {
            let container = try decoder.container(keyedBy: CodingKeys.self)
            muted = try container.decodeIfPresent(Bool.self, forKey: .muted) ?? false
            verifiedAt = try container.decodeIfPresent(Double.self, forKey: .verifiedAt)
            askedAt = try container.decodeIfPresent(Double.self, forKey: .askedAt)
        }

        /// "hours" stays in the file, empty: a version before task 19A needs the key to read a contact, and an app
        /// put back to it keeps the mutes, the verifications and the requests.
        func encode(to encoder: Encoder) throws {
            var container = encoder.container(keyedBy: CodingKeys.self)
            try container.encode([Int](), forKey: .hours)
            try container.encode(muted, forKey: .muted)
            try container.encodeIfPresent(verifiedAt, forKey: .verifiedAt)
            try container.encodeIfPresent(askedAt, forKey: .askedAt)
        }

        var isEmpty: Bool {
            return !muted && verifiedAt == nil && askedAt == nil
        }
    }

    /// KHANDAQ (mute for a time, 30.11.2026): a chat's notifications on this device (docs/SOUNDS.md, rules 10 and
    /// 11), filed as contacts are, under the hash of the chat's key (a contact's public key, a group's chat id). Only
    /// a chat whose marks are not the defaults has a record.
    private struct ChatMarks: Codable, Equatable {
        /// Absent: never written by this version, and the old switch says.
        var mutedUntil: Int64?
        /// "" (or absent) for Default, a set id, "none" for No sound.
        var sound: String?

        var isDefault: Bool {
            return (mutedUntil ?? 0) == 0 && (sound ?? "").isEmpty
        }
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 66 and 67): the mute of a topic of a group on this device,
    /// filed by the topic's id under the hash of the group's key, as the group's own marks are. `pushKey` is what the
    /// push extension's record files it under, the hash of "<group>#<topic>" (PushNotifyRecord.key(of:)): the file
    /// names no group, so the hash is made when the mute is set, and kept.
    private struct TopicMute: Codable, Equatable {
        var mutedUntil: Int64
        var pushKey: String
    }

    private struct FailedRecord: Codable {
        let id: String
        let text: String
        let date: Double
    }

    private struct InviteRecord: Codable {
        let id: String
        let inviterKey: String
        let groupName: String
        let data: String
        let date: Double
    }

    private struct OutgoingInviteRecord: Codable {
        let friendKey: String
        let groupKey: String
        let date: Double
    }

    /// KHANDAQ (29.11.2026, inbox #70): the key a contact said is theirs in a group (packet 162), and when.
    private struct InviteMemberRecord: Codable {
        let friendKey: String
        let groupKey: String
        let memberKey: String
        let date: Double
    }

    /// The sealed part. Blocked keys are upper-case, 64 hex characters, in the order they were blocked.
    private struct Secrets: Codable {
        var failed: [String: [FailedRecord]] = [:]
        var blocked: [String] = []
        var invites: [InviteRecord] = []
        /// KHANDAQ (0.2.60): ours, waiting for their contacts, oldest first.
        var outgoingInvites: [OutgoingInviteRecord] = []
        /// KHANDAQ (29.11.2026, inbox #70): one per contact and group, oldest first. Sealed: it says which member of a
        /// group each contact is.
        var inviteMembers: [InviteMemberRecord] = []
        /// KHANDAQ (GRP-09): the keys of the members of groups whose messages this device hides, oldest first.
        var hidden: [String] = []
        /// KHANDAQ (GRP-09): when each key was last shown again (Unix seconds): what it sent until then is read.
        var hiddenShownAt: [String: Double] = [:]

        init() {
        }

        /// A part sealed before a field existed still opens: what it lacks starts empty.
        init(from decoder: Decoder) throws {
            let container = try decoder.container(keyedBy: CodingKeys.self)
            failed = try container.decodeIfPresent([String: [FailedRecord]].self, forKey: .failed) ?? [:]
            blocked = try container.decodeIfPresent([String].self, forKey: .blocked) ?? []
            invites = try container.decodeIfPresent([InviteRecord].self, forKey: .invites) ?? []
            outgoingInvites = try container.decodeIfPresent([OutgoingInviteRecord].self, forKey: .outgoingInvites) ?? []
            inviteMembers = try container.decodeIfPresent([InviteMemberRecord].self, forKey: .inviteMembers) ?? []
            hidden = try container.decodeIfPresent([String].self, forKey: .hidden) ?? []
            hiddenShownAt = try container.decodeIfPresent([String: Double].self, forKey: .hiddenShownAt) ?? [:]
        }

        var isEmpty: Bool {
            return failed.isEmpty && blocked.isEmpty && invites.isEmpty && outgoingInvites.isEmpty && inviteMembers.isEmpty
                && hidden.isEmpty && hiddenShownAt.isEmpty
        }
    }

    /// KHANDAQ (0.2.57): Khandaq Community (SPEC-community, part B), outside the sealed part: the marks say
    /// nothing about anybody, and a moment the keychain is locked must not lose them. They only become true.
    private struct CommunityMarks: Codable {
        var autoJoinDone = false
        var left = false
        /// KHANDAQ (0.2.60): KhandaqCommunity.restoreSound is done.
        var soundRestored = false
        /// KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 7): Got it on the card of the Community.
        var hintSeen = false

        init() {
        }

        /// Marks written by a later version with fields this one lacks, or the other way round, still open; the
        /// "holdSince" of a build of 0.2.57 before its release is let go.
        init(from decoder: Decoder) throws {
            let container = try decoder.container(keyedBy: CodingKeys.self)
            autoJoinDone = try container.decodeIfPresent(Bool.self, forKey: .autoJoinDone) ?? false
            left = try container.decodeIfPresent(Bool.self, forKey: .left) ?? false
            soundRestored = try container.decodeIfPresent(Bool.self, forKey: .soundRestored) ?? false
            hintSeen = try container.decodeIfPresent(Bool.self, forKey: .hintSeen) ?? false
        }

        var isEmpty: Bool {
            return !autoJoinDone && !left && !soundRestored && !hintSeen
        }
    }

    /// The file since the second stage of the redesign: version 1 was the bare contacts dictionary.
    private struct FileContents: Codable {
        var version: Int
        var contacts: [String: Contact]
        /// Names the keychain item of the sealing key; it is not a secret.
        var keyId: String?
        /// Base64 of the sealed Secrets.
        var sealed: String?
        /// Absent in a file of 0.2.56 and older, whose profile then joins Khandaq Community once like a new one.
        var community: CommunityMarks?
        /// KHANDAQ (mute for a time, 30.11.2026): absent in a file older than the sound sets.
        var chats: [String: ChatMarks]?
        /// The old switches were turned into muted_until (convertOldMutes).
        var mutesConverted: Bool?
        /// KHANDAQ (task 14, part 2): the BEGINs of v2 that named a notice for old members, hashed, oldest first.
        var noticeBegins: [String]?
        /// KHANDAQ (task 14, part 2): the files of ours of v2 whose notice went, by id, hashed, oldest first.
        var noticesSent: [String]?
        /// KHANDAQ (decision X-5): the files of Khandaq Community a tap asked for, by message, hashed, oldest first.
        var communityAsked: [String]?
        /// KHANDAQ (GRP-16, rule 66): absent in a file older than the topics, and while no topic is muted.
        var topicMutes: [String: [String: TopicMute]]?
    }

    private var contacts: [String: Contact] = [:]
    private var chats: [String: ChatMarks] = [:]
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 66): the mutes of the topics of each group, by the hash of the
    /// group's key, then by the topic's id. A topic that went keeps its mute; leaving the group forgets them all.
    private var topicMutes: [String: [String: TopicMute]] = [:]
    private var mutesConverted = false
    /// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the BEGINs of v2 that named a notice, by
    /// LargeFileNotices.key, hashed, the newest noticeBeginLimit: a notice history sync brings after a restart is hidden
    /// too.
    static let noticeBeginLimit = 512
    private var noticeBegins: [String] = []
    /// KHANDAQ (task 14, part 2, docs/LARGE-FILES.md section 3): the files of ours of v2 whose notice for old members
    /// went, by their id, hashed, the newest noticeBeginLimit: Send again after a restart sends no second one.
    private var noticesSent: [String] = []
    /// KHANDAQ (decision X-5, 10.12.2026, docs/LARGE-FILES.md section 2): the files of another member of Khandaq Community
    /// a tap asked for (Accept, Download again), by the id of their message, hashed, the newest communityAskedLimit, until
    /// their bytes carry the mark of a file taken (KhandaqCommunityFileKeeper): one is the person's as it comes, also
    /// after a restart, and never waits for Show.
    static let communityAskedLimit = 512
    private var communityAsked: [String] = []
    private var community = CommunityMarks()
    private var secrets = Secrets()
    private var keyId: String?
    /// A sealed part this run could not open (the keychain was locked or the key is gone): written
    /// back unchanged, so a bad moment never destroys what is in it.
    private var unreadableSealed: String?
    /// KHANDAQ (29.11.2026, inbox #70): when toxcore last took our invitation of each contact to each group
    /// ("<contact>|<group>", keys in upper case), at once or once it had waited; memory only: it is about the last two
    /// minutes.
    private var invitedAt: [String: Date] = [:]
    private var fileURL: URL?
    private var isDemo = false
    /// KHANDAQ (task 18, I8): the Keychain's in the main space; the second space's own key in it (attach).
    private var sealing: AirSealing
    private let keychainSealing: AirSealing
    private let writeQueue = DispatchQueue(label: "khandaq.air.local-store", qos: .utility)

    init(sealing: AirSealing = AirKeychainSealing()) {
        self.sealing = sealing
        self.keychainSealing = sealing
    }

    /// Reads the marks of the profile in `directory`; a different profile drops what was in memory. KHANDAQ (task 18,
    /// I8; DESIGN-spaces.md 3.1, F12): `spaceSealing` is the second space's, whose file is sealed under its key and whose
    /// secrets go under a key of its SK, never into the Keychain; nil in the main space.
    func attach(directory: URL, spaceSealing: AirSealing? = nil) {
        guard !isDemo else {
            return
        }
        let url = directory.appendingPathComponent(AirLocalStore.fileName)
        guard url != fileURL else {
            return
        }
        sealing = spaceSealing ?? keychainSealing
        fileURL = url
        invitedAt = [:]
        contacts = [:]
        chats = [:]
        topicMutes = [:]
        mutesConverted = false
        noticeBegins = []
        noticesSent = []
        communityAsked = []
        community = CommunityMarks()
        secrets = Secrets()
        keyId = nil
        unreadableSealed = nil
        if let data = SpaceFiles.read(url) {
            read(data)
        }
        dropEmptyContacts()
        notify()
    }

    func detach() {
        // KHANDAQ (18.12.2026): a space that closes leaves nothing in memory, the demo of the UI tests included, and
        // the demo ends with it: the mock of the next session seeds it again (OCTManagerMock), a real profile attaches
        // its own file.
        isDemo = false
        // KHANDAQ (task 18, I9): the second space's sealing, and the key of its SK it holds, go with it.
        sealing = keychainSealing
        fileURL = nil
        contacts = [:]
        chats = [:]
        topicMutes = [:]
        mutesConverted = false
        noticeBegins = []
        noticesSent = []
        communityAsked = []
        community = CommunityMarks()
        secrets = Secrets()
        keyId = nil
        unreadableSealed = nil
        invitedAt = [:]
    }

    /// Waits for the writes already queued; for tests and for a clean shutdown.
    func flush() {
        writeQueue.sync {}
    }

    /// Demo marks for the UI tests' mock profile: held in memory, never written, and from then on an
    /// attach is ignored, so the demo cannot touch a real profile's file.
    func seedDemo(muted: Set<String>, verified: [String: Date]) {
        isDemo = true
        fileURL = nil
        contacts = [:]
        secrets = Secrets()
        invitedAt = [:]
        for publicKey in muted {
            contacts[AirLocalStore.hashedKey(publicKey), default: Contact()].muted = true
        }
        for (publicKey, date) in verified {
            contacts[AirLocalStore.hashedKey(publicKey), default: Contact()].verifiedAt = date.timeIntervalSince1970
        }
        notify()
    }

    /// The file never names a contact: 16 bytes of SHA-256 over the upper-cased key.
    static func hashedKey(_ publicKey: String) -> String {
        // KHANDAQ (push sounds, 30.11.2026): the push extension files the chats of its record by the same hash.
        return PushNotifyRecord.key(of: publicKey)
    }

    // MARK: The notices for old members (KHANDAQ task 14, part 2)

    func hasNoticeBegin(_ key: String) -> Bool {
        return noticeBegins.contains(AirLocalStore.hashedKey(key))
    }

    func markNoticeBegin(_ key: String) {
        let hashed = AirLocalStore.hashedKey(key)
        guard !noticeBegins.contains(hashed) else {
            return
        }
        noticeBegins.append(hashed)
        if noticeBegins.count > AirLocalStore.noticeBeginLimit {
            noticeBegins.removeFirst(noticeBegins.count - AirLocalStore.noticeBeginLimit)
        }
        save()
    }

    /// Whether the notice of the file of ours `msgIdHex` went, in this run or one before.
    func hasNoticeSent(_ msgIdHex: String) -> Bool {
        return noticesSent.contains(AirLocalStore.hashedKey(msgIdHex.lowercased()))
    }

    func markNoticeSent(_ msgIdHex: String) {
        let hashed = AirLocalStore.hashedKey(msgIdHex.lowercased())
        guard !noticesSent.contains(hashed) else {
            return
        }
        noticesSent.append(hashed)
        if noticesSent.count > AirLocalStore.noticeBeginLimit {
            noticesSent.removeFirst(noticesSent.count - AirLocalStore.noticeBeginLimit)
        }
        save()
    }

    // MARK: The files of Khandaq Community a tap asked for (KHANDAQ, decision X-5)

    func isCommunityAsked(_ messageId: String) -> Bool {
        return !communityAsked.isEmpty && communityAsked.contains(AirLocalStore.hashedKey(messageId))
    }

    func markCommunityAsked(_ messageId: String) {
        let hashed = AirLocalStore.hashedKey(messageId)
        guard !communityAsked.contains(hashed) else {
            return
        }
        communityAsked.append(hashed)
        if communityAsked.count > AirLocalStore.communityAskedLimit {
            communityAsked.removeFirst(communityAsked.count - AirLocalStore.communityAskedLimit)
        }
        save()
    }

    /// The files whose bytes carry the mark of a file taken now.
    func forgetCommunityAsked(_ messageIds: [String]) {
        let hashed = Set(messageIds.map { AirLocalStore.hashedKey($0) })
        let before = communityAsked.count
        communityAsked.removeAll { hashed.contains($0) }
        if communityAsked.count != before {
            save()
        }
    }

    // MARK: Marks from the dossier

    /// The old switch "Mute" of the contact: muted for good (docs/SOUNDS.md, rule 11). What is muted now is
    /// mutedUntil(contactKey:) read with the clock (ChatMute.isMuted).
    func isMuted(publicKey: String) -> Bool {
        return contacts[AirLocalStore.hashedKey(publicKey)]?.muted ?? false
    }

    /// The old switch, for good or not at all: muted_until FOREVER or 0.
    func setMuted(_ muted: Bool, publicKey: String) {
        setMutedUntil(muted ? ChatMute.forever : 0, chatKey: publicKey, isContact: true)
    }

    // MARK: Notifications of a chat

    /// KHANDAQ (mute for a time, 30.11.2026): the muted_until this version wrote for the chat of `chatKey`; nil when it
    /// wrote none, and the chat's old switch then says (mutedUntil(contactKey:), ChatNotifications.mutedUntil(of:)).
    func storedMutedUntil(chatKey: String) -> Int64? {
        return chats[AirLocalStore.hashedKey(chatKey)]?.mutedUntil
    }

    /// A contact's muted_until: as stored, else FOREVER for the old switch on and 0 for it off.
    func mutedUntil(contactKey: String) -> Int64 {
        if let stored = storedMutedUntil(chatKey: contactKey) {
            return stored
        }
        return isMuted(publicKey: contactKey) ? ChatMute.forever : 0
    }

    /// Mutes the chat of `chatKey` until `value` (0 unmutes, FOREVER mutes for good). A contact's old switch is still
    /// written, as `value >= FOREVER`, so that a downgrade keeps a mute for good; a group's is in Realm, and its caller
    /// writes it (ChatNotifications.setMutedUntil).
    func setMutedUntil(_ value: Int64, chatKey: String, isContact: Bool) {
        let key = AirLocalStore.hashedKey(chatKey)
        var marks = chats[key] ?? ChatMarks()
        marks.mutedUntil = max(0, value)
        var changed = setChatMarks(marks, key: key)
        if isContact {
            var contact = contacts[key] ?? Contact()
            let forever = ChatMute.isForever(value)
            if contact.muted != forever {
                contact.muted = forever
                contacts[key] = contact
                changed = true
            }
        }
        if changed {
            save()
            notify()
        }
    }

    /// KHANDAQ (a chat's own sound, 30.11.2026): the chat's sound as stored (docs/SOUNDS.md, rule 10): "" for Default,
    /// a set id, "none" for No sound.
    func chatSound(chatKey: String) -> String {
        return chats[AirLocalStore.hashedKey(chatKey)]?.sound ?? ""
    }

    func setChatSound(_ value: String, chatKey: String) {
        let key = AirLocalStore.hashedKey(chatKey)
        var marks = chats[key] ?? ChatMarks()
        marks.sound = value.isEmpty ? nil : value
        if setChatMarks(marks, key: key) {
            save()
            notify()
        }
    }

    /// KHANDAQ (push sounds, 30.11.2026): the chats whose sound or muted_until is not the default, by their hashed key,
    /// for the push extension's record (docs/SOUNDS.md, rule 14).
    var pushNotifyChats: [String: PushNotifyRecord.Chat] {
        var record = chats.mapValues { PushNotifyRecord.Chat(mutedUntil: $0.mutedUntil, sound: $0.sound) }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 68): and the mute of each topic, under its own key, with no
        // sound: a topic has none of its own.
        for mutes in topicMutes.values {
            for mute in mutes.values {
                record[mute.pushKey] = PushNotifyRecord.Chat(mutedUntil: mute.mutedUntil, sound: nil)
            }
        }
        return record
    }

    /// Every muted_until this version wrote, for the clock that wakes the screens when a mute runs out; a topic's too.
    var storedMutedUntils: [Int64] {
        return chats.values.compactMap { $0.mutedUntil } + topicMutes.values.flatMap { $0.values.map { $0.mutedUntil } }
    }

    /// Forgets what the chat of `chatKey` had of its own (a group left; a contact removed goes through forget).
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 66): a group's topics' mutes go with it.
    func forgetChat(chatKey: String) {
        let key = AirLocalStore.hashedKey(chatKey)
        let hadMarks = chats.removeValue(forKey: key) != nil
        let hadTopicMutes = topicMutes.removeValue(forKey: key) != nil
        if hadMarks || hadTopicMutes {
            save()
            notify()
        }
    }

    // MARK: The mute of a topic (KHANDAQ GRP-16)

    /// The key the push extension's record files the mute of `topic` of the group of `groupKey` under: the hash of
    /// "<group>#<topic>", in upper case as every key of the record.
    static func topicPushKey(groupKey: String, topic: String) -> String {
        return PushNotifyRecord.key(of: groupKey + "#" + topic)
    }

    /// The muted_until of `topic` of the group of `groupKey` on this device; 0 for none.
    func topicMutedUntil(groupKey: String, topic: String) -> Int64 {
        return topicMutes[AirLocalStore.hashedKey(groupKey)]?[topic]?.mutedUntil ?? 0
    }

    /// Mutes `topic` of the group of `groupKey` until `value` (0 unmutes, FOREVER mutes for good). 0 keeps no record,
    /// nor does a group with no topic muted.
    func setTopicMutedUntil(_ value: Int64, groupKey: String, topic: String) {
        let group = AirLocalStore.hashedKey(groupKey)
        var mutes = topicMutes[group] ?? [:]
        let before = mutes[topic]
        if value > 0 {
            mutes[topic] = TopicMute(mutedUntil: value,
                                     pushKey: AirLocalStore.topicPushKey(groupKey: groupKey, topic: topic))
        }
        else {
            mutes.removeValue(forKey: topic)
        }
        guard mutes[topic] != before else {
            return
        }
        topicMutes[group] = mutes.isEmpty ? nil : mutes
        save()
        notify()
    }

    /// Whether the old switches were turned into muted_until in this profile (convertOldMutes).
    var oldMutesConverted: Bool {
        return mutesConverted
    }

    /// KHANDAQ (mute for a time, 30.11.2026): the first start of version 2 turns the old switches into muted_until,
    /// once per profile (docs/SOUNDS.md, rule 11): a contact muted by the old switch, and each group of `silentGroups`
    /// (the chat ids of groups whose OCTChat.groupNotificationsSilent is on), are muted for good, unless this version
    /// wrote a muted_until for them already. The old switches stay as they are. True when it ran.
    @discardableResult
    func convertOldMutes(silentGroups: [String]) -> Bool {
        guard !mutesConverted else {
            return false
        }
        for (key, contact) in contacts where contact.muted && chats[key]?.mutedUntil == nil {
            var marks = chats[key] ?? ChatMarks()
            marks.mutedUntil = ChatMute.forever
            chats[key] = marks
        }
        for group in silentGroups {
            let key = AirLocalStore.hashedKey(group)
            if chats[key]?.mutedUntil == nil {
                var marks = chats[key] ?? ChatMarks()
                marks.mutedUntil = ChatMute.forever
                chats[key] = marks
            }
        }
        mutesConverted = true
        save()
        notify()
        return true
    }

    /// Keeps `marks` under `key`, and no record for the defaults. True when that changed anything.
    private func setChatMarks(_ marks: ChatMarks, key: String) -> Bool {
        let before = chats[key]
        if marks.isDefault {
            chats.removeValue(forKey: key)
        }
        else {
            chats[key] = marks
        }
        return chats[key] != before
    }

    func verifiedAt(publicKey: String) -> Date? {
        return contacts[AirLocalStore.hashedKey(publicKey)]?.verifiedAt.map { Date(timeIntervalSince1970: $0) }
    }

    func setVerified(_ date: Date?, publicKey: String) {
        let key = AirLocalStore.hashedKey(publicKey)
        var contact = contacts[key] ?? Contact()
        contact.verifiedAt = date?.timeIntervalSince1970
        contacts[key] = contact
        save()
        notify()
    }

    // MARK: Accepted requests

    /// When the request of a contact made by accepting it came: they were online then, and no request
    /// of ours waits for them. Nil for a contact made by our own request. Kept until the contact is
    /// removed.
    func askedAt(publicKey: String) -> Date? {
        return contacts[AirLocalStore.hashedKey(publicKey)]?.askedAt.map { Date(timeIntervalSince1970: $0) }
    }

    /// KHANDAQ (QA 2026-11-14, F2): the contact was made by accepting their request, which came at
    /// `date`. Until they first connect toxcore has no last-online time for them, which the list read
    /// as our own request waiting for a reply; that they asked is known only here.
    func noteAccepted(publicKey: String, askedAt date: Date) {
        let key = AirLocalStore.hashedKey(publicKey)
        var contact = contacts[key] ?? Contact()
        contact.askedAt = date.timeIntervalSince1970
        contacts[key] = contact
        save()
        notify()
    }

    /// Forgets the marks of a contact, when the contact itself is removed. A block stays: it is about
    /// the key, not the contact. KHANDAQ (0.2.60): our invitations waiting for the contact go too.
    /// KHANDAQ (29.11.2026, inbox #70): and the keys they said are theirs in groups.
    func forget(publicKey: String) {
        let key = AirLocalStore.hashedKey(publicKey)
        let friend = AirLocalStore.normalizedKey(publicKey)
        invitedAt = invitedAt.filter { !$0.key.hasPrefix(friend + "|") }
        let invitesBefore = secrets.outgoingInvites.count
        secrets.outgoingInvites.removeAll { $0.friendKey == friend }
        let droppedInvites = secrets.outgoingInvites.count != invitesBefore
        let membersBefore = secrets.inviteMembers.count
        secrets.inviteMembers.removeAll { $0.friendKey == friend }
        let droppedMembers = secrets.inviteMembers.count != membersBefore
        // KHANDAQ (mute for a time, 30.11.2026): and the notifications of their chat.
        let hadChatMarks = chats.removeValue(forKey: key) != nil
        let hadMarks = contacts.removeValue(forKey: key) != nil || hadChatMarks
        guard hadMarks || droppedInvites || droppedMembers else {
            return
        }
        save()
        if hadMarks {
            notify()
        }
    }

    // MARK: Refused messages

    func failedSends(chatId: String) -> [AirFailedSend] {
        return (secrets.failed[chatId] ?? []).map {
            AirFailedSend(id: $0.id, text: $0.text, date: Date(timeIntervalSince1970: $0.date))
        }
    }

    func addFailedSend(_ item: AirFailedSend, chatId: String) {
        secrets.failed[chatId, default: []].append(FailedRecord(id: item.id, text: item.text, date: item.date.timeIntervalSince1970))
        save()
    }

    @discardableResult
    func removeFailedSend(id: String, chatId: String) -> Bool {
        guard var list = secrets.failed[chatId], let index = list.firstIndex(where: { $0.id == id }) else {
            return false
        }
        list.remove(at: index)
        secrets.failed[chatId] = list.isEmpty ? nil : list
        save()
        return true
    }

    @discardableResult
    func removeFailedSends(chatId: String) -> Bool {
        guard secrets.failed.removeValue(forKey: chatId) != nil else {
            return false
        }
        save()
        return true
    }

    // MARK: Group invitations

    var groupInvites: [AirGroupInvite] {
        return secrets.invites.compactMap { record in
            guard let data = Data(base64Encoded: record.data) else {
                return nil
            }
            return AirGroupInvite(id: record.id, inviterKey: record.inviterKey, groupName: record.groupName,
                                  data: data, date: Date(timeIntervalSince1970: record.date))
        }
    }

    /// A second invitation from the same person to a group of the same name replaces the first.
    func addGroupInvite(_ invite: AirGroupInvite) {
        let key = AirLocalStore.normalizedKey(invite.inviterKey)
        secrets.invites.removeAll { $0.inviterKey == key && $0.groupName == invite.groupName }
        secrets.invites.append(InviteRecord(id: invite.id, inviterKey: key, groupName: invite.groupName,
                                            data: invite.data.base64EncodedString(), date: invite.date.timeIntervalSince1970))
        save()
    }

    @discardableResult
    func removeGroupInvite(id: String) -> Bool {
        guard let index = secrets.invites.firstIndex(where: { $0.id == id }) else {
            return false
        }
        secrets.invites.remove(at: index)
        save()
        return true
    }

    /// Invitations from a contact who is gone cannot be accepted: toxcore joins through that contact.
    @discardableResult
    func removeGroupInvites(inviterKey: String) -> Bool {
        let key = AirLocalStore.normalizedKey(inviterKey)
        let before = secrets.invites.count
        secrets.invites.removeAll { $0.inviterKey == key }
        guard secrets.invites.count != before else {
            return false
        }
        save()
        return true
    }

    // MARK: Our invitations waiting for a contact (KHANDAQ 0.2.60)

    /// Oldest first.
    var outgoingInvites: [AirOutgoingInvite] {
        return secrets.outgoingInvites.map {
            AirOutgoingInvite(friendKey: $0.friendKey, groupKey: $0.groupKey, date: Date(timeIntervalSince1970: $0.date))
        }
    }

    /// Keeps an invitation of ours until it can go; false for keys that are not keys, an invitation kept
    /// already (it keeps its date) or one asked for more than outgoingInviteKeepSeconds before `now`.
    @discardableResult
    func keepOutgoingInvite(friendKey: String, groupKey: String, at date: Date, now: Date = Date()) -> Bool {
        let friend = AirLocalStore.normalizedKey(friendKey)
        let group = AirLocalStore.normalizedKey(groupKey)
        guard AirLocalStore.isPublicKey(friend), AirLocalStore.isPublicKey(group),
              now.timeIntervalSince(date) <= AirLocalStore.outgoingInviteKeepSeconds,
              !secrets.outgoingInvites.contains(where: { $0.friendKey == friend && $0.groupKey == group }) else {
            return false
        }
        secrets.outgoingInvites.append(OutgoingInviteRecord(friendKey: friend, groupKey: group, date: date.timeIntervalSince1970))
        let excess = secrets.outgoingInvites.count - AirLocalStore.outgoingInviteLimit
        if excess > 0 {
            secrets.outgoingInvites.removeFirst(excess)
        }
        save()
        return true
    }

    func hasOutgoingInvite(friendKey: String, groupKey: String) -> Bool {
        let friend = AirLocalStore.normalizedKey(friendKey)
        let group = AirLocalStore.normalizedKey(groupKey)
        return secrets.outgoingInvites.contains { $0.friendKey == friend && $0.groupKey == group }
    }

    /// Sent or refused: it goes.
    @discardableResult
    func dropOutgoingInvite(friendKey: String, groupKey: String) -> Bool {
        let friend = AirLocalStore.normalizedKey(friendKey)
        let group = AirLocalStore.normalizedKey(groupKey)
        return dropOutgoingInvites { $0.friendKey == friend && $0.groupKey == group }
    }

    /// The group was left: our invitations to it go.
    @discardableResult
    func dropOutgoingInvites(groupKey: String) -> Bool {
        let group = AirLocalStore.normalizedKey(groupKey)
        return dropOutgoingInvites { $0.groupKey == group }
    }

    /// Drops the invitations asked for more than outgoingInviteKeepSeconds before `now`.
    @discardableResult
    func pruneOutgoingInvites(now: Date = Date()) -> Bool {
        let oldest = now.timeIntervalSince1970 - AirLocalStore.outgoingInviteKeepSeconds
        return dropOutgoingInvites { $0.date < oldest }
    }

    private func dropOutgoingInvites(where shouldDrop: (OutgoingInviteRecord) -> Bool) -> Bool {
        let before = secrets.outgoingInvites.count
        secrets.outgoingInvites.removeAll(where: shouldDrop)
        guard secrets.outgoingInvites.count != before else {
            return false
        }
        save()
        return true
    }

    /// Notes that toxcore took our invitation of the contact to the group just now, at once or once it had waited
    /// (AirInviteMembers).
    func noteInvited(friendKey: String, groupKey: String, at date: Date = Date()) {
        let friend = AirLocalStore.normalizedKey(friendKey)
        let group = AirLocalStore.normalizedKey(groupKey)
        guard AirLocalStore.isPublicKey(friend), AirLocalStore.isPublicKey(group) else {
            return
        }
        invitedAt[friend + "|" + group] = date
    }

    /// When toxcore last took our invitation of the contact to the group in this run, and forgets it: an answer is told
    /// once.
    func takeInvitedAt(friendKey: String, groupKey: String) -> Date? {
        let pair = AirLocalStore.normalizedKey(friendKey) + "|" + AirLocalStore.normalizedKey(groupKey)
        return invitedAt.removeValue(forKey: pair)
    }

    // MARK: Which member of a group a contact is (KHANDAQ 29.11.2026, inbox #70)

    /// The key the contact `friendKey` said is theirs in the group `groupKey` (packet 162), 64 hex characters in upper
    /// case; nil when they said none.
    func inviteMemberKey(friendKey: String, groupKey: String) -> String? {
        let friend = AirLocalStore.normalizedKey(friendKey)
        let group = AirLocalStore.normalizedKey(groupKey)
        return secrets.inviteMembers.last { $0.friendKey == friend && $0.groupKey == group }?.memberKey
    }

    /// The keys contacts said are theirs in the group `groupKey`, by the contact's key (both in upper case).
    func inviteMemberKeys(groupKey: String) -> [String: String] {
        let group = AirLocalStore.normalizedKey(groupKey)
        var keys: [String: String] = [:]
        for record in secrets.inviteMembers where record.groupKey == group {
            keys[record.friendKey] = record.memberKey
        }
        return keys
    }

    /// Keeps `memberKey` as the contact's key in the group, in place of an earlier one. False for keys that are not
    /// keys and for the same key again, which changes nothing.
    @discardableResult
    func keepInviteMember(friendKey: String, groupKey: String, memberKey: String, at date: Date = Date()) -> Bool {
        let friend = AirLocalStore.normalizedKey(friendKey)
        let group = AirLocalStore.normalizedKey(groupKey)
        let member = AirLocalStore.normalizedKey(memberKey)
        guard AirLocalStore.isPublicKey(friend), AirLocalStore.isPublicKey(group), AirLocalStore.isPublicKey(member),
              inviteMemberKey(friendKey: friend, groupKey: group) != member else {
            return false
        }
        secrets.inviteMembers.removeAll { $0.friendKey == friend && $0.groupKey == group }
        secrets.inviteMembers.append(InviteMemberRecord(friendKey: friend, groupKey: group, memberKey: member,
                                                        date: date.timeIntervalSince1970))
        let excess = secrets.inviteMembers.count - AirLocalStore.inviteMemberLimit
        if excess > 0 {
            secrets.inviteMembers.removeFirst(excess)
        }
        save()
        NotificationCenter.default.post(name: .airGroupInviteMembersDidChange, object: nil, userInfo: ["groupKey": group])
        return true
    }

    /// The group was left or deleted: the keys its members said are theirs go, with when we invited to it.
    @discardableResult
    func dropInviteMembers(groupKey: String) -> Bool {
        let group = AirLocalStore.normalizedKey(groupKey)
        invitedAt = invitedAt.filter { !$0.key.hasSuffix("|" + group) }
        let before = secrets.inviteMembers.count
        secrets.inviteMembers.removeAll { $0.groupKey == group }
        guard secrets.inviteMembers.count != before else {
            return false
        }
        save()
        return true
    }

    // MARK: Block list

    /// Blocked keys, 64 hex characters in upper case, oldest first.
    var blockedKeys: [String] {
        return secrets.blocked
    }

    func isBlocked(publicKey: String) -> Bool {
        return secrets.blocked.contains(AirLocalStore.normalizedKey(publicKey))
    }

    func block(publicKey: String) {
        let key = AirLocalStore.normalizedKey(publicKey)
        guard AirLocalStore.isPublicKey(key), !secrets.blocked.contains(key) else {
            return
        }
        secrets.blocked.append(key)
        save()
        notify()
    }

    func unblock(publicKey: String) {
        let key = AirLocalStore.normalizedKey(publicKey)
        guard let index = secrets.blocked.firstIndex(of: key) else {
            return
        }
        secrets.blocked.remove(at: index)
        save()
        notify()
    }

    // MARK: Hidden members (GRP-09)

    /// The keys of the members of groups whose messages this device hides, 64 hex characters in upper case, oldest
    /// first. A member's key is theirs in one group only, so a key hides them where they have it.
    var hiddenMemberKeys: [String] {
        return secrets.hidden
    }

    func isHidden(memberKey: String) -> Bool {
        return secrets.hidden.contains(AirLocalStore.normalizedKey(memberKey))
    }

    /// Hides the messages of the member with `memberKey`, or shows them again at `now`; anything but a key does nothing.
    /// What they sent until they are shown again stays read (docs/DESIGN-group-mentions-hidden.md 3.3 rule 2, 3.4).
    func setHidden(_ hidden: Bool, memberKey: String, now: Date = Date()) {
        let key = AirLocalStore.normalizedKey(memberKey)
        guard AirLocalStore.isPublicKey(key), secrets.hidden.contains(key) != hidden else {
            return
        }
        if hidden {
            secrets.hidden.append(key)
        }
        else {
            secrets.hidden.removeAll { $0 == key }
            secrets.hiddenShownAt[key] = now.timeIntervalSince1970
        }
        save()
        notify()
    }

    /// When the member with `memberKey` was last shown again; nil while hidden or never hidden.
    func hiddenShownAt(memberKey: String) -> TimeInterval? {
        let key = AirLocalStore.normalizedKey(memberKey)
        guard !secrets.hidden.contains(key) else {
            return nil
        }
        return secrets.hiddenShownAt[key]
    }

    /// KHANDAQ (task 48, C4): when each member who is not hidden now was last shown again, by key.
    var shownAgainMembers: [String: TimeInterval] {
        return secrets.hiddenShownAt.filter { !secrets.hidden.contains($0.key) }
    }

    static func normalizedKey(_ publicKey: String) -> String {
        return publicKey.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
    }

    static func isPublicKey(_ key: String) -> Bool {
        return key.count == 64 && key.unicodeScalars.allSatisfy { CharacterSet(charactersIn: "0123456789ABCDEF").contains($0) }
    }

    // MARK: Khandaq Community

    /// The profile joined Khandaq Community by itself once (SPEC-community, item 1).
    var communityAutoJoinDone: Bool {
        return community.autoJoinDone
    }

    /// The person left Khandaq Community: it is never joined by itself again (item 3).
    var communityLeft: Bool {
        return community.left
    }

    /// KHANDAQ (0.2.60): the sound the auto-join of 0.2.57 turned off is on again (KhandaqCommunity.restoreSound).
    var communitySoundRestored: Bool {
        return community.soundRestored
    }

    func setCommunityAutoJoinDone() {
        guard !community.autoJoinDone else {
            return
        }
        community.autoJoinDone = true
        save()
    }

    func setCommunitySoundRestored() {
        guard !community.soundRestored else {
            return
        }
        community.soundRestored = true
        save()
    }

    @discardableResult
    func setCommunityLeft() -> Bool {
        guard !community.left else {
            return false
        }
        community.left = true
        save()
        return true
    }

    /// KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 7): Got it on the card at the top of the Community's chat.
    var communityHintSeen: Bool {
        return community.hintSeen
    }

    /// Got it: the card never shows again in this profile. Written at once, as the other marks.
    func setCommunityHintSeen() {
        guard !community.hintSeen else {
            return
        }
        community.hintSeen = true
        save()
    }

    // MARK: Private

    private func read(_ data: Data) {
        let decoder = JSONDecoder()
        guard let file = try? decoder.decode(FileContents.self, from: data) else {
            // Version 1: the contacts alone.
            contacts = (try? decoder.decode([String: Contact].self, from: data)) ?? [:]
            return
        }
        contacts = file.contacts
        chats = file.chats ?? [:]
        topicMutes = file.topicMutes ?? [:]
        mutesConverted = file.mutesConverted ?? false
        noticeBegins = Array((file.noticeBegins ?? []).suffix(AirLocalStore.noticeBeginLimit))
        noticesSent = Array((file.noticesSent ?? []).suffix(AirLocalStore.noticeBeginLimit))
        communityAsked = Array((file.communityAsked ?? []).suffix(AirLocalStore.communityAskedLimit))
        community = file.community ?? CommunityMarks()
        keyId = file.keyId
        guard let sealed = file.sealed else {
            return
        }
        let unsealed: AirUnsealed
        if let keyId = file.keyId, let box = Data(base64Encoded: sealed) {
            unsealed = sealing.open(box, keyId: keyId)
        }
        else {
            unsealed = .lost
        }
        switch unsealed {
        case .opened(let plain):
            if let opened = try? decoder.decode(Secrets.self, from: plain) {
                secrets = opened
            }
            else {
                dropSealed()
            }
        case .unavailable:
            unreadableSealed = sealed
            log("AirLocalStore: the sealed part of \(AirLocalStore.fileName) cannot be opened now; it is kept as it is")
        case .lost:
            dropSealed()
        }
    }

    /// The sealed part can never be opened again: the next write starts a new one under a new key, so
    /// what is blocked or refused from now on is kept.
    private func dropSealed() {
        keyId = nil
        log("AirLocalStore: the sealed part of \(AirLocalStore.fileName) cannot be opened with this device's key; refused messages and blocked keys from before are lost")
    }

    /// A contact that kept only hours (task 19A: read no more) has nothing left to keep.
    private func dropEmptyContacts() {
        contacts = contacts.filter { !$0.value.isEmpty }
    }

    private func save() {
        guard !isDemo, let url = fileURL else {
            return
        }
        if keyId == nil && !secrets.isEmpty {
            keyId = UUID().uuidString
        }
        var file = FileContents(version: 2, contacts: contacts, keyId: keyId, sealed: nil,
                                community: community.isEmpty ? nil : community,
                                chats: chats.isEmpty ? nil : chats,
                                mutesConverted: mutesConverted ? true : nil,
                                noticeBegins: noticeBegins.isEmpty ? nil : noticeBegins,
                                noticesSent: noticesSent.isEmpty ? nil : noticesSent,
                                communityAsked: communityAsked.isEmpty ? nil : communityAsked,
                                topicMutes: topicMutes.isEmpty ? nil : topicMutes)
        let secretsSnapshot = secrets
        let keep = unreadableSealed
        let sealing = self.sealing
        writeQueue.async {
            if let keep = keep {
                file.sealed = keep
            }
            else if !secretsSnapshot.isEmpty {
                if let keyId = file.keyId,
                   let plain = try? JSONEncoder().encode(secretsSnapshot),
                   let box = sealing.seal(plain, keyId: keyId) {
                    file.sealed = box.base64EncodedString()
                }
                else {
                    // Writing without the sealed part would lose it: the file keeps the one it has, under its
                    // key, and the rest is written, the marks of Khandaq Community among them (a join or a leave
                    // not kept would be made again at the next start). What this run added to the sealed part
                    // goes with the next write that seals.
                    let onDisk = SpaceFiles.read(url).flatMap { try? JSONDecoder().decode(FileContents.self, from: $0) }
                    file.keyId = onDisk?.keyId
                    file.sealed = onDisk?.sealed
                    log("AirLocalStore: cannot seal, \(url.lastPathComponent) keeps its sealed part as it was")
                }
            }
            guard let data = try? JSONEncoder().encode(file) else {
                return
            }
            do {
                try SpaceFiles.write(data, to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            }
            catch {
                log("AirLocalStore: cannot write \(url.lastPathComponent): \(error)")
            }
        }
    }

    private func notify() {
        NotificationCenter.default.post(name: .airLocalStoreDidChange, object: self)
    }
}

extension AirLocalStore: KhandaqCommunityMarks {
}

extension AirLocalStore: CommunityHintMarks {
}

// MARK: - Accepting a request

extension OCTSubmanagerFriends {
    /// Accepts a friend request, and the new contact keeps the time it came (AirLocalStore.askedAt), so
    /// it is never shown as our own request waiting for a reply. Every Accept goes through here.
    func approveKeepingItsTime(_ request: OCTFriendRequest, store: AirLocalStore = .shared) throws {
        // Accepting deletes the request: what is needed of it is read first.
        let publicKey = request.publicKey
        let date = request.date()
        try approve(request)
        store.noteAccepted(publicKey: publicKey, askedAt: date)
    }
}

/// Requests from a blocked key are never shown. Tox has no block, so this device drops such a request
/// the moment it lands, the way "Decline" drops one (nothing is sent back), and the list, the badges
/// and the notifications skip blocked keys in the meantime.
final class AirBlockGuard {
    private let requests: Results<OCTFriendRequest>
    private let submanagerFriends: OCTSubmanagerFriends
    private let store: AirLocalStore
    private var token: RLMNotificationToken?
    private var observer: NSObjectProtocol?

    init(submanagerObjects: OCTSubmanagerObjects, submanagerFriends: OCTSubmanagerFriends, store: AirLocalStore = AirLocalStore.shared) {
        self.requests = submanagerObjects.friendRequests()
        self.submanagerFriends = submanagerFriends
        self.store = store
    }

    deinit {
        stop()
    }

    func start() {
        guard token == nil else {
            return
        }
        token = requests.addNotificationBlock { [weak self] _ in
            // Out of the notification itself: dropping a request is a Realm write.
            DispatchQueue.main.async {
                self?.sweep()
            }
        }
        observer = NotificationCenter.default.addObserver(forName: .airLocalStoreDidChange, object: store, queue: .main) { [weak self] _ in
            self?.sweep()
        }
        sweep()
    }

    func stop() {
        token?.invalidate()
        token = nil
        if let observer = observer {
            NotificationCenter.default.removeObserver(observer)
        }
        observer = nil
    }

    /// Which of the waiting requests to drop: the positions of every key on the block list, in order.
    static func blockedPositions(publicKeys: [String], store: AirLocalStore) -> [Int] {
        return publicKeys.indices.filter { store.isBlocked(publicKey: publicKeys[$0]) }
    }

    private func sweep() {
        let waiting = (0..<requests.count).map { requests[$0] }.filter { !$0.isInvalidated }
        let positions = AirBlockGuard.blockedPositions(publicKeys: waiting.map { $0.publicKey }, store: store)
        for position in positions where !waiting[position].isInvalidated {
            submanagerFriends.remove(waiting[position])
        }
    }
}

/// Refused messages by chat, kept in the sealed part of air-local.json until "Retry" sends them or
/// the person drops them; removing the contact drops them too (AirContactRemoval).
final class AirFailedSends {
    static let shared = AirFailedSends(store: AirLocalStore.shared)

    private let store: AirLocalStore

    /// Without a store of the profile the list lives in memory only (the store is never attached).
    init(store: AirLocalStore = AirLocalStore()) {
        self.store = store
    }

    func items(forChat chatId: String) -> [AirFailedSend] {
        return store.failedSends(chatId: chatId)
    }

    @discardableResult
    func add(text: String, date: Date = Date(), toChat chatId: String) -> AirFailedSend {
        let item = AirFailedSend(id: UUID().uuidString, text: text, date: date)
        store.addFailedSend(item, chatId: chatId)
        notify(chatId)
        return item
    }

    func remove(id: String, fromChat chatId: String) {
        if store.removeFailedSend(id: id, chatId: chatId) {
            notify(chatId)
        }
    }

    func removeAll(fromChat chatId: String) {
        if store.removeFailedSends(chatId: chatId) {
            notify(chatId)
        }
    }

    private func notify(_ chatId: String) {
        NotificationCenter.default.post(name: .airFailedSendsDidChange, object: self, userInfo: ["chatId": chatId])
    }

    /// KHANDAQ (APP-13 i13, Android's AirChatSpeech.notSentWords): what is said of a text of ours that was not sent:
    /// "not sent" and the start of its words, as the list of chats starts a text (ChatListContent.spokenStart).
    static func notSentWords(_ text: String, join: SpokenJoin = .current) -> String {
        let failed = String(localized: "air_delivery_failed")
        let start = ChatListContent.spokenStart(text)
        return start.isEmpty ? failed : failed + join.parts + start
    }

    /// KHANDAQ (QA-Live 2026-11-13): a shared text that toxcore refuses waits in its chat with "Retry",
    /// as a text from the composer does (ChatPrivateController.onSendFailed). The share showed an error
    /// alert instead, and that alert comes while the "Send to" sheet is still going away: when it finds
    /// no screen to stand on, the shared text is gone without a word. True when the text was kept; false
    /// when the chat has no person left to send to again, and the caller shows the error as before.
    @discardableResult
    func keepRefusedShare(_ text: String, toChat chatId: String, hasPerson: Bool) -> Bool {
        guard hasPerson, !text.isEmpty else {
            return false
        }
        add(text: text, toChat: chatId)
        return true
    }
}

/// Invitations to groups waiting in Requests (E12).
final class AirGroupInvites {
    static let shared = AirGroupInvites(store: AirLocalStore.shared)

    private let store: AirLocalStore

    init(store: AirLocalStore = AirLocalStore()) {
        self.store = store
    }

    var items: [AirGroupInvite] {
        return store.groupInvites.sorted { $0.date > $1.date }
    }

    func item(id: String) -> AirGroupInvite? {
        return store.groupInvites.first { $0.id == id }
    }

    @discardableResult
    func add(inviterKey: String, groupName: String, data: Data, date: Date = Date()) -> AirGroupInvite {
        let invite = AirGroupInvite(id: UUID().uuidString, inviterKey: inviterKey, groupName: groupName, data: data, date: date)
        store.addGroupInvite(invite)
        notify()
        return invite
    }

    func remove(id: String) {
        if store.removeGroupInvite(id: id) {
            notify()
        }
    }

    func removeAll(from inviterKey: String) {
        if store.removeGroupInvites(inviterKey: inviterKey) {
            notify()
        }
    }

    private func notify() {
        NotificationCenter.default.post(name: .airGroupInvitesDidChange, object: self)
    }
}

/// KHANDAQ (0.2.60): our invitations to groups (owner, 2026-11-18: a person is added to a group even when they
/// are offline). tox_group_invite_friend sends one at once over the link with the contact and toxcore keeps
/// none, so the invitation a contact offline now cannot take waits in the store and goes once both are online
/// (AirOutgoingInviteSender).
enum AirOutgoingInvites {
    /// A contact as an invitation that waits sees them.
    enum Contact: Equatable {
        /// Removed: their invitations go.
        case gone
        case offline
        case online(OCTToxFriendNumber)
    }

    /// A group as an invitation that waits sees it.
    enum Group: Equatable {
        /// Left: its invitations go.
        case gone
        /// Not with toxcore yet (no group number): its invitations wait.
        case waiting
        case ready(OCTToxGroupNumber)
    }

    /// "Invite" in the group dossier: the contacts chosen, to the group of `chat`.
    static func invite(_ candidates: [AirInviteCandidate],
                       to chat: OCTChat,
                       submanagerGroups: OCTSubmanagerGroups,
                       store: AirLocalStore = AirLocalStore.shared) -> AirInviteTally {
        let friends = candidates.filter { $0.canInvite }.map { (number: OCTToxFriendNumber($0.friendNumber), key: $0.publicKey) }
        return invite(friends: friends, to: chat, submanagerGroups: submanagerGroups, store: store)
    }

    /// "New group": the contacts chosen on its sheet, to the group just made.
    static func invite(_ friends: [OCTFriend],
                       to chat: OCTChat,
                       submanagerGroups: OCTSubmanagerGroups,
                       store: AirLocalStore = AirLocalStore.shared) -> AirInviteTally {
        let numbers = friends.filter { !$0.isInvalidated }.map { (number: $0.friendNumber, key: $0.publicKey) }
        return invite(friends: numbers, to: chat, submanagerGroups: submanagerGroups, store: store)
    }

    /// Invites `friends` (friend number and key) to the group `groupKey`, `groupNumber` in this session,
    /// through `send`; the invitation of one offline now is kept in `store`, one sent or refused goes from it.
    static func invite(friends: [(number: OCTToxFriendNumber, key: String)],
                       groupNumber: OCTToxGroupNumber,
                       groupKey: String,
                       store: AirLocalStore,
                       now: Date = Date(),
                       send: (OCTToxFriendNumber, OCTToxGroupNumber) throws -> Void) -> AirInviteTally {
        var tally = AirInviteTally()
        for friend in friends {
            guard friend.number >= 0 else {
                tally.refused += 1
                continue
            }
            var failure: NSError?
            do {
                try send(friend.number, groupNumber)
            }
            catch let error as NSError {
                failure = error
            }
            switch AirInviteOutcome(error: failure) {
                case .sent:
                    tally.sent += 1
                    // One kept from before goes too: it has just been sent.
                    store.dropOutgoingInvite(friendKey: friend.key, groupKey: groupKey)
                    // KHANDAQ (29.11.2026, inbox #70): a contact in the group already answers it (AirInviteMembers).
                    store.noteInvited(friendKey: friend.key, groupKey: groupKey, at: now)
                case .later:
                    store.keepOutgoingInvite(friendKey: friend.key, groupKey: groupKey, at: now, now: now)
                    if store.hasOutgoingInvite(friendKey: friend.key, groupKey: groupKey) {
                        tally.later += 1
                    }
                    else {
                        // Keys that are not keys cannot be kept: nothing would ever send it.
                        tally.refused += 1
                        tally.firstRefusal = tally.firstRefusal ?? failure
                    }
                case .refused:
                    tally.refused += 1
                    tally.firstRefusal = tally.firstRefusal ?? failure
                    store.dropOutgoingInvite(friendKey: friend.key, groupKey: groupKey)
            }
        }
        return tally
    }

    /// Sends the invitations kept in `store` whose contact is online now and whose group is with toxcore.
    /// Those sent and those refused go, as do those of a contact or a group gone and those older than
    /// AirLocalStore.outgoingInviteKeepSeconds; the others wait. Returns how many were sent.
    @discardableResult
    static func sendWaiting(store: AirLocalStore,
                            now: Date = Date(),
                            contact: (String) -> Contact,
                            group: (String) -> Group,
                            send: (OCTToxFriendNumber, OCTToxGroupNumber) throws -> Void) -> Int {
        store.pruneOutgoingInvites(now: now)
        var sent = 0
        for invite in store.outgoingInvites {
            let groupState = group(invite.groupKey)
            let contactState = contact(invite.friendKey)
            if groupState == .gone || contactState == .gone {
                store.dropOutgoingInvite(friendKey: invite.friendKey, groupKey: invite.groupKey)
                continue
            }
            guard case .ready(let groupNumber) = groupState, case .online(let friendNumber) = contactState else {
                continue
            }
            var failure: Error?
            do {
                try send(friendNumber, groupNumber)
            }
            catch {
                failure = error
            }
            switch AirInviteOutcome(error: failure) {
                case .sent:
                    sent += 1
                    store.dropOutgoingInvite(friendKey: invite.friendKey, groupKey: invite.groupKey)
                    // KHANDAQ (29.11.2026, inbox #70): the two minutes of AirInviteMembers start when it goes.
                    store.noteInvited(friendKey: invite.friendKey, groupKey: invite.groupKey, at: now)
                case .later:
                    break
                case .refused:
                    log("AirOutgoingInvites: a kept group invitation was refused (\((failure as NSError?)?.code ?? -1)) and dropped")
                    store.dropOutgoingInvite(friendKey: invite.friendKey, groupKey: invite.groupKey)
            }
        }
        return sent
    }

    private static func invite(friends: [(number: OCTToxFriendNumber, key: String)],
                               to chat: OCTChat,
                               submanagerGroups: OCTSubmanagerGroups,
                               store: AirLocalStore) -> AirInviteTally {
        guard !chat.isInvalidated, chat.groupNumber >= 0 else {
            var tally = AirInviteTally()
            tally.refused = friends.count
            return tally
        }
        return invite(friends: friends,
                      groupNumber: OCTToxGroupNumber(chat.groupNumber),
                      groupKey: chat.groupChatIdHex ?? "",
                      store: store) { friendNumber, groupNumber in
            try submanagerGroups.inviteFriend(withNumber: friendNumber, toGroupNumber: groupNumber)
        }
    }
}

/// KHANDAQ (29.11.2026, inbox #70, DESIGN-group-invite-members.md §2): a contact told which member of a group they are
/// (packet 162), once objcTox has checked it: they joined it by our invitation (why 01) or were in it already when it
/// came (why 02). toxcore makes a new key pair for every group, so nothing else tells which member a contact is.
enum AirInviteMembers {
    /// How long after toxcore took our invitation of a contact to a group their "I was in it already" is told.
    static let alreadyMemberNoteSeconds: TimeInterval = 120

    /// Keeps the contact's key in the group for the invite list (in place of an earlier one) and drops our invitation
    /// of them to that group that waits: they are in. True when the note "«name» is already in the group" is due: why
    /// 02 within two minutes of toxcore taking our invitation (at once, or once it had waited for them to be online),
    /// once per invitation. Why 01 says nothing: the join shows in the group as any join does.
    @discardableResult
    static func receive(reason: UInt8,
                        groupKey: String,
                        friendKey: String,
                        memberKey: String,
                        store: AirLocalStore = AirLocalStore.shared,
                        now: Date = Date()) -> Bool {
        store.keepInviteMember(friendKey: friendKey, groupKey: groupKey, memberKey: memberKey, at: now)
        store.dropOutgoingInvite(friendKey: friendKey, groupKey: groupKey)
        guard let invited = store.takeInvitedAt(friendKey: friendKey, groupKey: groupKey),
              reason == OCTGroupInviteMemberReason.alreadyMember.rawValue else {
            return false
        }
        let age = now.timeIntervalSince(invited)
        return age >= 0 && age < alreadyMemberNoteSeconds
    }
}

/// KHANDAQ (0.2.60): sends our invitations kept for contacts who were offline (AirOutgoingInvites) while a
/// profile runs: a little after the contacts change (one came online), and every retryInterval while any
/// wait, as the group may have been disconnected when the contact came.
final class AirOutgoingInviteSender {
    static let retryInterval: TimeInterval = 60
    /// After a change of the contacts: the link with one who has just come online settles first.
    static let settleDelay: TimeInterval = 3

    private let submanagerObjects: OCTSubmanagerObjects
    private let submanagerGroups: OCTSubmanagerGroups
    private let store: AirLocalStore
    private let friends: Results<OCTFriend>
    private var token: RLMNotificationToken?
    private var timer: Timer?
    private var scheduled = false

    init(submanagerObjects: OCTSubmanagerObjects, submanagerGroups: OCTSubmanagerGroups, store: AirLocalStore = AirLocalStore.shared) {
        self.submanagerObjects = submanagerObjects
        self.submanagerGroups = submanagerGroups
        self.store = store
        self.friends = submanagerObjects.friends()
    }

    deinit {
        stop()
    }

    func start() {
        guard token == nil else {
            return
        }
        token = friends.addNotificationBlock { [weak self] _ in
            self?.schedule()
        }
        timer = Timer.scheduledTimer(withTimeInterval: AirOutgoingInviteSender.retryInterval, repeats: true) { [weak self] _ in
            self?.sendWaiting()
        }
        schedule()
    }

    func stop() {
        token?.invalidate()
        token = nil
        timer?.invalidate()
        timer = nil
    }

    /// Out of the notification itself: sending an invitation may write to Realm (objcTox prepares the group,
    /// joining it again if need be).
    private func schedule() {
        guard !scheduled, !store.outgoingInvites.isEmpty else {
            return
        }
        scheduled = true
        DispatchQueue.main.asyncAfter(deadline: .now() + AirOutgoingInviteSender.settleDelay) { [weak self] in
            self?.scheduled = false
            self?.sendWaiting()
        }
    }

    private func sendWaiting() {
        guard token != nil, !store.outgoingInvites.isEmpty else {
            return
        }
        let objects = submanagerObjects
        let groups = submanagerGroups
        let sent = AirOutgoingInvites.sendWaiting(store: store,
                                                  contact: { key in
                                                      let found = objects.friends(predicate: NSPredicate(format: "publicKey ==[c] %@", key))
                                                      guard let friend = found.object(at: 0), !friend.isInvalidated else {
                                                          return .gone
                                                      }
                                                      return friend.isConnected ? .online(friend.friendNumber) : .offline
                                                  },
                                                  group: { key in
                                                      let chats = objects.chats(predicate: NSPredicate(format: "isGroup == YES AND groupChatIdHex ==[c] %@", key))
                                                      var waiting = false
                                                      for index in 0..<chats.count {
                                                          guard let chat = chats.object(at: index), !chat.isInvalidated else {
                                                              continue
                                                          }
                                                          if chat.groupNumber >= 0 {
                                                              return .ready(OCTToxGroupNumber(chat.groupNumber))
                                                          }
                                                          waiting = true
                                                      }
                                                      return waiting ? .waiting : .gone
                                                  },
                                                  send: { friendNumber, groupNumber in
                                                      try groups.inviteFriend(withNumber: friendNumber, toGroupNumber: groupNumber)
                                                  })
        if sent > 0 {
            log("AirOutgoingInvites: \(sent) group invitation(s) kept for offline contacts sent")
        }
    }
}

/// Removing a contact, the same from the list, the old contacts screen and the dossier: the contact
/// goes, and with them the conversation and what this device kept about them outside Realm.
enum AirContactRemoval {
    static func remove(_ friend: OCTFriend, submanagerChats: OCTSubmanagerChats, submanagerFriends: OCTSubmanagerFriends) {
        guard !friend.isInvalidated else {
            return
        }
        let publicKey = friend.publicKey
        let chat: OCTChat? = submanagerChats.getOrCreateChat(with: friend)
        let chatId = chat?.uniqueIdentifier
        do {
            try submanagerFriends.remove(friend)
        }
        catch let error as NSError {
            handleErrorWithType(.removeFriend, error: error)
            return
        }
        if let chat = chat, !chat.isInvalidated {
            submanagerChats.removeAllMessages(in: chat, removeChat: true)
        }
        AirLocalStore.shared.forget(publicKey: publicKey)
        AirGroupInvites.shared.removeAll(from: publicKey)
        // KHANDAQ (task 16, stage 3, part 2): and the chat's own wallpaper.
        ThemeAppearance.resetChatBackground(chat: publicKey)
        if let chatId = chatId {
            AirFailedSends.shared.removeAll(fromChat: chatId)
            ChatPinStore.clearPins(forChat: chatId)
            // KHANDAQ (inbox #123): and the place it was left at.
            ResumePlaceStore.chatGone(chatId)
        }
    }

    /// Runs `work` once the navigation controller has finished the transition it is in, so the screen
    /// being left no longer shows the objects `work` removes. KHANDAQ (23.12.2026): one of the app's stacks takes the
    /// changes asked of it first (a pop asked for during another change waits for its end,
    /// KhandaqNavigationController.afterChanges), then the transition it is in.
    static func afterTransition(of navigation: UINavigationController?, run work: @escaping () -> Void) {
        if let stack = navigation as? KhandaqNavigationController, stack.isChangingStack {
            stack.afterChanges { [weak stack] in
                AirContactRemoval.afterTransition(of: stack, run: work)
            }
            return
        }
        guard let coordinator = navigation?.transitionCoordinator else {
            DispatchQueue.main.async(execute: work)
            return
        }
        coordinator.animate(alongsideTransition: nil) { _ in
            DispatchQueue.main.async(execute: work)
        }
    }
}
