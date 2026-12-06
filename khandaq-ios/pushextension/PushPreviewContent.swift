// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation
import Security
import UserNotifications

/// KHANDAQ (0.2.64): what a push preview says (docs/PUSH_PREVIEWS.md). The file is built into the
/// notification service extension, which opens previews, and into the app, which writes the settings the
/// extension reads and words its own notifications the same way.
struct PushPreview: Equatable {
    enum Kind: String {
        case text, voice, video, photo, file, reaction
    }

    var kind: Kind
    var body: String?
    var reactedKind: Kind?
    var emoji: String?
    var senderName: String?
    var groupName: String?
    var groupId: String?
    /// KHANDAQ (0.2.69, group message wakes): `gp`, the sender's key in the group (64 uppercase hex), which a group
    /// text that had to wait carries in place of an event key.
    var groupPeerKey: String?
    var sentAt: TimeInterval
    var eventKey: String?

    /// KHANDAQ (media albums, DESIGN-media-albums.md 5.6): the wake of an album's item 0 says what the whole album
    /// holds.
    struct Album: Equatable {
        /// `al`: 16 lowercase hex.
        var id: String
        /// `an`: 2 to 10.
        var count: Int
        /// `av`: 0 to `count`.
        var videos: Int
        /// `ac`: its caption, cut as `b` is; nil for none.
        var caption: String?
    }

    var album: Album?
}

enum PushPreviewCrypto {
    static let keyLabel = Data("khandaq push preview key v1".utf8)
    static let associatedData = Data("khandaq push preview v1".utf8)
    static let sealVersion: UInt8 = 1
    static let maxSealedCharacters = 1400
    static let maxPlaintextBytes = 900

    /// `K = HMAC-SHA256(M, "khandaq push preview key v1" || P)`.
    static func contactKey(masterKey: Data, publicKeyHex: String) -> SymmetricKey? {
        guard masterKey.count == 32, let publicKey = data(fromHex: publicKeyHex), publicKey.count == 32 else {
            return nil
        }
        let code = HMAC<SHA256>.authenticationCode(for: keyLabel + publicKey, using: SymmetricKey(data: masterKey))
        return SymmetricKey(data: Data(code))
    }

    /// The plaintext of `base64url(0x01 || nonce || ciphertext || tag)`, nil when it does not open.
    static func open(_ sealed: String, key: SymmetricKey) -> Data? {
        guard sealed.count <= maxSealedCharacters,
              let raw = base64URLDecoded(sealed),
              raw.count > 1 + 12 + 16,
              raw[raw.startIndex] == sealVersion else {
            return nil
        }
        do {
            let box = try ChaChaPoly.SealedBox(combined: raw.dropFirst())
            return try ChaChaPoly.open(box, using: key, authenticating: associatedData)
        }
        catch {
            return nil
        }
    }

    /// The preview a plaintext describes; nil for anything this version does not read.
    static func decode(_ plaintext: Data) -> PushPreview? {
        guard plaintext.count <= maxPlaintextBytes,
              let object = try? JSONSerialization.jsonObject(with: plaintext, options: []),
              let fields = object as? [String: Any],
              (fields["v"] as? NSNumber)?.intValue == 1,
              let kindName = fields["k"] as? String,
              let kind = PushPreview.Kind(rawValue: kindName) else {
            return nil
        }

        func text(_ name: String, limit: Int) -> String? {
            guard let value = fields[name] as? String else {
                return nil
            }
            let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty ? nil : String(trimmed.prefix(limit))
        }

        var groupId = text("gid", limit: 64)?.uppercased()
        if let id = groupId, id.count != 64 || data(fromHex: id) == nil {
            groupId = nil
        }

        // KHANDAQ (names, docs/NAMES.md §9): the names the sender put in are what anyone may choose: cleaned (a name by
        // §5, a group's name by §8), nil when nothing is left. The extension shows them only for a contact or a group
        // this device does not know by its key (PushNamesRecord).
        let senderName = text("n", limit: 256).map(KhandaqNames.sanitizeIncomingName).flatMap { $0.isEmpty ? nil : $0 }
        let groupName = text("g", limit: 256).map(KhandaqNames.sanitizeDisplayText).flatMap { $0.isEmpty ? nil : String($0.prefix(64)) }

        return PushPreview(kind: kind,
                           body: text("b", limit: 200),
                           reactedKind: (fields["rk"] as? String).flatMap { PushPreview.Kind(rawValue: $0) },
                           emoji: text("e", limit: 8),
                           senderName: senderName,
                           groupName: groupName,
                           groupId: groupId,
                           groupPeerKey: peerKey(fields["gp"]),
                           sentAt: (fields["ts"] as? NSNumber)?.doubleValue ?? 0,
                           eventKey: text("h", limit: 200),
                           album: album(fields, caption: text("ac", limit: 200)))
    }

    /// The most items an album holds (DESIGN-media-albums.md 5.6; 20 since 03.12.2026, the owner's task 14), as
    /// MediaAlbum.maxCount of the app.
    static let albumMaxCount = 20

    /// KHANDAQ (media albums): `al`, `an` and `av` when all three say an album (16 hex, 2 to 20 items, at most as many
    /// videos); nil otherwise, and the preview reads as one without them.
    static func album(_ fields: [String: Any], caption: String?) -> PushPreview.Album? {
        guard let id = fields["al"] as? String, id.utf8.count == 16, data(fromHex: id) != nil,
              let count = (fields["an"] as? NSNumber)?.intValue, (2...albumMaxCount).contains(count),
              let videos = (fields["av"] as? NSNumber)?.intValue, (0...count).contains(videos) else {
            return nil
        }
        return PushPreview.Album(id: id.lowercased(), count: count, videos: videos, caption: caption)
    }

    /// KHANDAQ (0.2.69, group message wakes): a member key as `gp` gives it, exactly 64 hex digits, in upper case; nil
    /// for anything else, so that a value cut short or padded never stands for a key.
    static func peerKey(_ value: Any?) -> String? {
        guard let key = value as? String, key.utf8.count == 64, key.utf8.allSatisfy({ byte in
            (byte >= 0x30 && byte <= 0x39) || (byte >= 0x41 && byte <= 0x46) || (byte >= 0x61 && byte <= 0x66)
        }) else {
            return nil
        }
        return key.uppercased()
    }

    /// KHANDAQ (0.2.69, group message wakes): what a text says, on one line: CR LF, LF and CR each as a space, then
    /// trimmed.
    static func oneLine(_ text: String) -> String {
        return text.replacingOccurrences(of: "\r\n", with: " ", options: .literal)
            .replacingOccurrences(of: "\n", with: " ", options: .literal)
            .replacingOccurrences(of: "\r", with: " ", options: .literal)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /**
     * KHANDAQ (0.2.69, group message wakes): the mark of a group text by what it says (docs/PUSH_PREVIEWS.md, "Group
     * message wakes"): 32 lowercase hex, the first 16 bytes of SHA-256 over the UTF-8 of the sender's key in the
     * group in upper case, a line feed and the text on one line. The push extension puts it in `khq_tm` for a text
     * that had to wait, whose preview has no event key; the app computes it for a group text that comes over Tox, and
     * the two meet. Nil for a key that is not 64 hex or a text with nothing on its line.
     */
    static func textMark(senderKey: String, text: String) -> String? {
        let said = oneLine(text)
        guard let key = peerKey(senderKey), !said.isEmpty else {
            return nil
        }
        let digest = SHA256.hash(data: Data((key + "\n" + said).utf8))
        return digest.prefix(16).map { String(format: "%02x", $0) }.joined()
    }

    static func data(fromHex hex: String) -> Data? {
        guard hex.count % 2 == 0 else {
            return nil
        }
        var bytes = [UInt8]()
        bytes.reserveCapacity(hex.count / 2)
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            guard let byte = UInt8(hex[index..<next], radix: 16) else {
                return nil
            }
            bytes.append(byte)
            index = next
        }
        return Data(bytes)
    }

    static func base64URLDecoded(_ text: String) -> Data? {
        var base64 = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        let remainder = base64.count % 4
        if remainder == 1 {
            return nil
        }
        if remainder > 0 {
            base64 += String(repeating: "=", count: 4 - remainder)
        }
        return Data(base64Encoded: base64)
    }
}

/// KHANDAQ (task 18, X2): the Keychain groups of this build, from KhandaqKeychainPrefix (the team prefix) in the
/// Info.plist. The push extension's entitlements name the shared group only: it reads what the app writes there and
/// nothing else of the app's. The app's own group stays its default one.
enum PushKeychainGroup {
    static let sharedSuffix = "org.khandaq.messenger.push"
    static let appSuffix = "org.khandaq.messenger"

    static var prefix: String? {
        return Bundle.main.object(forInfoDictionaryKey: "KhandaqKeychainPrefix") as? String
    }

    /// The group the app and the push extension share; nil when the build names no prefix.
    static var shared: String? {
        return prefix.map { $0 + sharedSuffix }
    }

    /// The app's own group, where an earlier version kept the preview items too.
    static var app: String? {
        return prefix.map { $0 + appSuffix }
    }
}

/// This device's preview items in the Keychain, shared by the app and the extension: the master key and
/// the allowed senders (written by objcTox, OCTPushPreview), and the "show message preview" setting and the
/// language, which the app mirrors here because the extension cannot read the app's own settings. They are written into
/// the shared group (PushKeychainGroup); the extension finds them there, its only group.
enum PushPreviewStore {
    static let service = "org.khandaq.push.preview"

    static func masterKey() -> Data? {
        guard let key = read("master"), key.count == 32 else {
            return nil
        }
        return key
    }

    /// `show`: "1" or "0"; missing means on, as the app's own setting defaults to on.
    static func showsContent() -> Bool {
        guard let value = read("show") else {
            return true
        }
        return String(data: value, encoding: .utf8) != "0"
    }

    /// `lang`: the app's language; missing means the phone's, if the app speaks it.
    static func language() -> String {
        if let value = read("lang"), let code = String(data: value, encoding: .utf8), PushPreviewText.languages.contains(code) {
            return code
        }
        for tag in Locale.preferredLanguages {
            let base = tag.split(separator: "-").first.map(String.init) ?? tag
            if PushPreviewText.languages.contains(base) {
                return base
            }
        }
        return "en"
    }

    /// `allow`: the public keys, 32 bytes each, of the contacts this device handed its key to and still has
    /// (written by objcTox, OCTPushPreview). Nil when there is none or it cannot be read: then nothing is shown.
    static func allowedSenders() -> Data? {
        return read("allow")
    }

    /// True when `senderHex` (64 hex) is on that list. A contact removed or blocked keeps the key it was given,
    /// so the key alone does not let a preview through.
    static func allows(_ allowed: Data?, senderHex: String) -> Bool {
        guard let allowed = allowed, allowed.count % 32 == 0,
              let sender = PushPreviewCrypto.data(fromHex: senderHex), sender.count == 32 else {
            return false
        }
        var offset = allowed.startIndex
        while offset < allowed.endIndex {
            if allowed[offset..<(offset + 32)] == sender {
                return true
            }
            offset += 32
        }
        return false
    }

    /// Called by the app at launch and whenever either setting changes.
    static func mirror(showContent: Bool, language: String) {
        write("show", Data((showContent ? "1" : "0").utf8))
        write("lang", Data(language.utf8))
    }

    /// kSecAttrAccessible stays out of the query: in a search it is a predicate (see KhandaqPush.swift). Without a
    /// group the search covers every group of the process: the extension has the shared one only.
    private static func read(_ account: String, group: String? = nil) -> Data? {
        var query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        if let group = group {
            query[kSecAttrAccessGroup as String] = group
        }
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess else {
            return nil
        }
        return item as? Data
    }

    @discardableResult
    private static func add(_ account: String, _ value: Data, group: String?) -> OSStatus {
        var add: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecValueData as String: value,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        if let group = group {
            add[kSecAttrAccessGroup as String] = group
        }
        return SecItemAdd(add as CFDictionary, nil)
    }

    /// Every copy of the item, in whichever group, then the new one in the shared group.
    private static func write(_ account: String, _ value: Data) {
        let shared = PushKeychainGroup.shared
        if read(account, group: shared) == value {
            return
        }
        let base: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(base as CFDictionary)
        add(account, value, group: shared)
    }

    /// Called by the app at launch and when protected data becomes available: the items an earlier version kept in
    /// the app's own group move into the shared one, where the extension reads them. While the device is still locked
    /// nothing can be read, nothing moves, and the next call does it.
    static func moveIntoSharedGroup() {
        guard let shared = PushKeychainGroup.shared, let own = PushKeychainGroup.app, shared != own else {
            return
        }
        let list: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccessGroup as String: own,
            kSecReturnAttributes as String: true,
            kSecMatchLimit as String: kSecMatchLimitAll,
        ]
        var found: CFTypeRef?
        guard SecItemCopyMatching(list as CFDictionary, &found) == errSecSuccess,
              let items = found as? [[String: Any]] else {
            return
        }
        for item in items {
            guard let account = item[kSecAttrAccount as String] as? String,
                  let value = read(account, group: own) else {
                continue
            }
            // A copy the shared group has already is the newer one.
            if read(account, group: shared) == nil, add(account, value, group: shared) != errSecSuccess {
                continue
            }
            let old: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: service,
                kSecAttrAccount as String: account,
                kSecAttrAccessGroup as String: own,
            ]
            SecItemDelete(old as CFDictionary)
        }
    }
}

// MARK: - Sounds and mutes

/// KHANDAQ (push sounds, 30.11.2026): what the push extension knows of this device's notification settings
/// (docs/SOUNDS.md, rule 14): the global sound set, and every chat whose sound or muted_until is not the default. The
/// app writes it into the keychain record the two share (PushPreviewStore.mirror(notify:)): the extension cannot read
/// the app's UserDefaults, and it is in no App Group. Chats are keyed by the hash the app files them under
/// (AirLocalStore), of the key the preview names a chat by: a group's chat id, else the sender's public key. The record
/// holds no key in the clear.
struct PushNotifyRecord: Codable, Equatable {
    struct Chat: Codable, Equatable {
        /// muted_until; absent for 0.
        var mutedUntil: Int64?
        /// "" or absent for Default, a set id, "none" for No sound.
        var sound: String?

        enum CodingKeys: String, CodingKey {
            case mutedUntil = "u"
            case sound = "s"
        }
    }

    /// The global set's id.
    var soundSet: String
    var chats: [String: Chat]

    enum CodingKeys: String, CodingKey {
        case soundSet = "set"
        case chats
    }

    /// The hash a chat is filed under: the first 16 bytes of SHA-256 of its key in upper case, in hex.
    static func key(of chatKey: String) -> String {
        let digest = SHA256.hash(data: Data(chatKey.uppercased().utf8))
        return digest.prefix(16).map { String(format: "%02x", $0) }.joined()
    }

    /// What the record keeps for the chat of `chatKey`; nil for a chat it does not name, or none.
    func chat(_ chatKey: String?) -> Chat? {
        return chatKey.flatMap { chats[PushNotifyRecord.key(of: $0)] }
    }
}

extension PushPreviewStore {
    /// `notify`: the PushNotifyRecord, as JSON. Missing or unreadable means Drops and no chat of its own.
    static func notifyRecord() -> PushNotifyRecord? {
        guard let data = read("notify") else {
            return nil
        }
        return try? JSONDecoder().decode(PushNotifyRecord.self, from: data)
    }

    /// Called by the app whenever the global set or a chat's sound or mute changes. An unchanged record is not written
    /// again.
    static func mirror(notify record: PushNotifyRecord) {
        let encoder = JSONEncoder()
        encoder.outputFormatting = .sortedKeys
        guard let data = try? encoder.encode(record) else {
            return
        }
        write("notify", data)
    }

    /// KHANDAQ (task 19C, NOT-09): `busy`: one byte, 1 while our status is Busy and Sound while Busy is off; a push
    /// then rings with no sound. Missing means not.
    static func busyQuiet() -> Bool {
        return read("busy") == Data([1])
    }

    /// KHANDAQ (task 27, docs/DESIGN-emoji.md): `living`: one byte, 1 while Settings > Chats > Hide emoji of living
    /// beings is on; a preview then draws its words without them, as the app does. Missing means off.
    static func hidesLivingBeings() -> Bool {
        return read("living") == Data([1])
    }

    /// Called by the app whenever the switch changes and at each start. An unchanged value is not written again.
    static func mirror(hidesLivingBeings: Bool) {
        write("living", Data([hidesLivingBeings ? 1 : 0]))
    }

    /// Called by the app whenever the status or the switch changes. An unchanged value is not written again.
    static func mirror(busyQuiet: Bool) {
        write("busy", Data([busyQuiet ? 1 : 0]))
    }
}

// MARK: - Names

/// KHANDAQ (names, docs/NAMES.md §9): the names this device gives its contacts and groups, for the push extension to
/// title a preview with: a contact by the key that sent it, a group by its id, rather than by the names in the preview,
/// which the sender chose ("Mom", "Khandaq Security"). The app writes it into the keychain record the two share
/// (PushPreviewStore.mirror(names:)), as it does the notify record; keys by the same hash (PushNotifyRecord.key(of:)),
/// so the record holds no key in the clear. The names are cleaned already (OCTFriend.displayName, §8 for a group).
struct PushNamesRecord: Codable, Equatable {
    /// By the hash of a contact's public key.
    var contacts: [String: String]
    /// By the hash of a group's chat id.
    var groups: [String: String]

    enum CodingKeys: String, CodingKey {
        case contacts = "c"
        case groups = "g"
    }

    func contactName(_ publicKey: String?) -> String? {
        return publicKey.flatMap { contacts[PushNotifyRecord.key(of: $0)] }.flatMap { $0.isEmpty ? nil : $0 }
    }

    func groupName(_ chatId: String?) -> String? {
        return chatId.flatMap { groups[PushNotifyRecord.key(of: $0)] }.flatMap { $0.isEmpty ? nil : $0 }
    }
}

extension PushPreviewStore {
    /// `names`: the PushNamesRecord, as JSON; nil when missing or unreadable (the preview's names, cleaned, then).
    static func namesRecord() -> PushNamesRecord? {
        guard let data = read("names") else {
            return nil
        }
        return try? JSONDecoder().decode(PushNamesRecord.self, from: data)
    }

    /// Called by the app whenever a contact's or a group's name changes. An unchanged record is not written again.
    static func mirror(names record: PushNamesRecord) {
        let encoder = JSONEncoder()
        encoder.outputFormatting = .sortedKeys
        guard let data = try? encoder.encode(record) else {
            return
        }
        write("names", data)
    }
}

/// KHANDAQ (sounds, 29.11.2026): the sound of a push, by the rules the app keeps for its own notifications
/// (ChatSoundPolicy): none for a reaction, during a call of the phone or of ours that CallKit has, nor within the burst
/// limit of the last push that rang. What the app rang itself is not known here: it keeps its own notifications quiet
/// after a push of the same message (WakeBanners.rang(deliveredAt:now:)). KHANDAQ (push sounds, 30.11.2026): the file is
/// the chat's own set, else the global set, from the shared record (rule 14); a muted chat's push is passive.
enum PushSound {
    /// When a push last rang, in the extension's own defaults.
    static let lastSoundKey = "khandaq-sounds/last-push-sound"
    /// Marks a push the extension made passive for a muted chat, for the app to remove (rule 14).
    static let mutedMarkKey = "khq_muted"

    /// The chat a push is for, as its preview names it: the group's chat id, else the sender. Nil when no preview
    /// opened: the extension cannot tell the chat then (a group's wake names only the member who wrote), and the
    /// global set plays.
    static func chatKey(of userInfo: [AnyHashable: Any], previewOpened: Bool) -> String? {
        guard previewOpened else {
            return nil
        }
        if let group = userInfo["khq_gid"] as? String, !group.isEmpty {
            return group.uppercased()
        }
        guard let sender = userInfo["sender_pubkey"] as? String, !sender.isEmpty else {
            return nil
        }
        return sender.uppercased()
    }

    /// What decides a push's sound and how it shows (ChatSoundFacts).
    static func facts(eventKey: String?, chatKey: String?, record: PushNotifyRecord?, inCall: Bool,
                      lastChatSoundAt: Date?, now: Date, busyQuiet: Bool = false) -> ChatSoundFacts {
        var facts = ChatSoundFacts(event: ChatSoundEvent(pushEventKey: eventKey))
        facts.busyQuiet = busyQuiet
        facts.appIsActive = false
        facts.inPushExtension = true
        facts.inCall = inCall
        facts.lastChatSoundAt = lastChatSoundAt
        facts.now = now
        facts.soundSet = SoundSet(id: record?.soundSet)
        if let chat = record?.chat(chatKey) {
            facts.mutedUntil = chat.mutedUntil ?? 0
            facts.chatSound = ChatSound(stored: chat.sound)
        }
        return facts
    }

    /// Gives `content` what the decision says: a muted chat's push gets no sound, interruptionLevel .passive and the
    /// mark for the app; any other keeps the relay's wish for a sound or none, with the file of the decision.
    @discardableResult
    static func apply(to content: UNMutableNotificationContent, chatKey: String?, record: PushNotifyRecord?, inCall: Bool,
                      now: Date = Date(), defaults: UserDefaults = .standard,
                      busyQuiet: Bool = PushPreviewStore.busyQuiet()) -> ChatSoundDecision {
        let decision = ChatSoundPolicy.decision(for: facts(eventKey: content.userInfo["khq_ev"] as? String,
                                                           chatKey: chatKey,
                                                           record: record,
                                                           inCall: inCall,
                                                           lastChatSoundAt: defaults.object(forKey: lastSoundKey) as? Date,
                                                           now: now,
                                                           busyQuiet: busyQuiet))
        switch decision.presentation {
            case .passive, .hidden:
                content.sound = nil
                content.interruptionLevel = .passive
                var info = content.userInfo
                info[mutedMarkKey] = 1
                content.userInfo = info
            case .shown:
                guard content.sound != nil else {
                    break
                }
                if let name = decision.fileName {
                    content.sound = UNNotificationSound(named: name)
                }
                else {
                    content.sound = nil
                }
                if decision.movesBurstClock {
                    defaults.set(now, forKey: lastSoundKey)
                }
        }
        return decision
    }

    /// The ids of the delivered notifications the extension made passive for a muted chat.
    static func mutedIdentifiers(_ delivered: [(identifier: String, userInfo: [AnyHashable: Any])]) -> [String] {
        return delivered.filter { $0.userInfo[mutedMarkKey] != nil }.map { $0.identifier }
    }
}

/// How a preview reads, in the four languages the app ships.
enum PushPreviewText {
    static let languages = ["en", "ru", "ar", "zh"]

    struct Strings {
        let newMessage: String
        let newReaction: String
        let voice: String
        let video: String
        let photo: String
        let file: String
        /// `{b}` is the file name.
        let namedFile: String
        /// `{e}` is the emoji, `{b}` the text reacted to.
        let reactedText: String
        let reactedVoice: String
        let reactedVideo: String
        let reactedPhoto: String
        let reactedFile: String
        let reactedMessage: String
        /// KHANDAQ (owner, 28.11): a place sent as a message, and a reaction to one.
        let location: String
        let reactedLocation: String
        /// KHANDAQ (task 27): a text with nothing visible left once its hidden emoji are left out.
        let emojiHidden: String
    }

    static func strings(_ language: String) -> Strings {
        switch language {
            case "ru":
                return Strings(newMessage: "Новое сообщение",
                               newReaction: "Новая реакция",
                               voice: "🎤 Голосовое сообщение",
                               video: "🎬 Видео",
                               photo: "📷 Фото",
                               file: "📎 Файл",
                               namedFile: "📎 {b}",
                               reactedText: "Реакция {e} на «{b}»",
                               reactedVoice: "Реакция {e} на ваше голосовое сообщение",
                               reactedVideo: "Реакция {e} на ваше видео",
                               reactedPhoto: "Реакция {e} на ваше фото",
                               reactedFile: "Реакция {e} на ваш файл",
                               reactedMessage: "Реакция {e} на ваше сообщение",
                               location: "📍 Геопозиция",
                               reactedLocation: "Реакция {e} на вашу геопозицию",
                               emojiHidden: "Эмодзи скрыто")
            case "ar":
                return Strings(newMessage: "رسالة جديدة",
                               newReaction: "تفاعل جديد",
                               voice: "🎤 رسالة صوتية",
                               video: "🎬 فيديو",
                               photo: "📷 صورة",
                               file: "📎 ملف",
                               namedFile: "📎 {b}",
                               reactedText: "تفاعل {e} مع «{b}»",
                               reactedVoice: "تفاعل {e} مع رسالتك الصوتية",
                               reactedVideo: "تفاعل {e} مع الفيديو الخاص بك",
                               reactedPhoto: "تفاعل {e} مع صورتك",
                               reactedFile: "تفاعل {e} مع ملفك",
                               reactedMessage: "تفاعل {e} مع رسالتك",
                               location: "📍 الموقع",
                               reactedLocation: "تفاعل {e} مع موقعك",
                               emojiHidden: "رمز تعبيري مخفي")
            case "zh":
                return Strings(newMessage: "新消息",
                               newReaction: "新的表情回应",
                               voice: "🎤 语音消息",
                               video: "🎬 视频",
                               photo: "📷 照片",
                               file: "📎 文件",
                               namedFile: "📎 {b}",
                               reactedText: "对“{b}”回应了 {e}",
                               reactedVoice: "对你的语音消息回应了 {e}",
                               reactedVideo: "对你的视频回应了 {e}",
                               reactedPhoto: "对你的照片回应了 {e}",
                               reactedFile: "对你的文件回应了 {e}",
                               reactedMessage: "对你的消息回应了 {e}",
                               location: "📍 位置",
                               reactedLocation: "对你的位置回应了 {e}",
                               emojiHidden: "表情已隐藏")
            default:
                return Strings(newMessage: "New message",
                               newReaction: "New reaction",
                               voice: "🎤 Voice message",
                               video: "🎬 Video",
                               photo: "📷 Photo",
                               file: "📎 File",
                               namedFile: "📎 {b}",
                               reactedText: "Reacted {e} to \"{b}\"",
                               reactedVoice: "Reacted {e} to your voice message",
                               reactedVideo: "Reacted {e} to your video",
                               reactedPhoto: "Reacted {e} to your photo",
                               reactedFile: "Reacted {e} to your file",
                               reactedMessage: "Reacted {e} to your message",
                               location: "📍 Location",
                               reactedLocation: "Reacted {e} to your location",
                               emojiHidden: "Emoji hidden")
        }
    }

    /// KHANDAQ (media albums, DESIGN-media-albums.md 1.5): what an album of `count` items, `videos` of them videos,
    /// holds, in `language`: "5 photos", "3 photos, 2 videos", "4 videos".
    static func albumHolds(count: Int, videos: Int, language: String) -> String {
        let photos = max(count - videos, 0)
        let photoWords = albumCount(photos, video: false, language: language)
        let videoWords = albumCount(videos, video: true, language: language)
        if videos == 0 {
            return photoWords
        }
        if photos == 0 {
            return videoWords
        }
        let joiner: String
        switch language {
            case "ar":
                joiner = "، "
            case "zh":
                joiner = "，"
            default:
                joiner = ", "
        }
        return photoWords + joiner + videoWords
    }

    /// "Album: 5 photos".
    static func albumTitle(count: Int, videos: Int, language: String) -> String {
        let holds = albumHolds(count: count, videos: videos, language: language)
        switch language {
            case "ru":
                return "Альбом: " + holds
            case "ar":
                return "ألبوم: " + holds
            case "zh":
                return "相册：" + holds
            default:
                return "Album: " + holds
        }
    }

    /// The line of an album's notification (section 5.5): "📷 Album: 5 photos", and 🎬 when every item is a video.
    static func albumBody(count: Int, videos: Int, language: String) -> String {
        let mark = videos == count ? "\u{1F3AC}" : "\u{1F4F7}"
        return mark + " " + albumTitle(count: count, videos: videos, language: language)
    }

    /// `count` photos or videos in `language`, by its plural rules.
    private static func albumCount(_ count: Int, video: Bool, language: String) -> String {
        switch language {
            case "ru":
                // The Russian words for photo and video do not change with the number.
                return number(count, language: language) + " " + (video ? "видео" : "фото")
            case "ar":
                switch count {
                    case 1:
                        return video ? "فيديو واحد" : "صورة واحدة"
                    case 2:
                        return video ? "فيديوهان" : "صورتان"
                    case 3...10:
                        return number(count, language: language) + " " + (video ? "فيديوهات" : "صور")
                    default:
                        return number(count, language: language) + " " + (video ? "فيديو" : "صورة")
                }
            case "zh":
                return number(count, language: language) + " " + (video ? "个视频" : "张照片")
            default:
                if count == 1 {
                    return "1 " + (video ? "video" : "photo")
                }
                return number(count, language: language) + " " + (video ? "videos" : "photos")
        }
    }

    /// KHANDAQ (UX-1, CNT-10; DESIGN.md, Digits): `count` in the digits of `language`, Arabic-Indic in Arabic and 0 to
    /// 9 in the others, with no separator of thousands. The app writes its counts with AppDigits.number, which the
    /// extension does not have; AppDigitsTests holds the two to the same digits.
    static func number(_ count: Int, language: String) -> String {
        let written = String(count)
        guard language == "ar" else {
            return written
        }
        var scalars = String.UnicodeScalarView()
        for scalar in written.unicodeScalars {
            let value = scalar.value
            scalars.append(value >= 0x30 && value <= 0x39 ? Unicode.Scalar(value - 0x30 + 0x660) ?? scalar : scalar)
        }
        return String(scalars)
    }

    /// The line for a message of `kind`: the text itself, or what kind of file it is.
    static func messageBody(kind: PushPreview.Kind, text: String?, language: String) -> String {
        let s = strings(language)
        switch kind {
            case .text:
                // KHANDAQ (owner, 28.11): a place is named, not shown as its wire text "khandaq-location:…".
                return isLocation(text) ? s.location : (text ?? s.newMessage)
            case .voice:
                return s.voice
            case .video:
                return s.video
            case .photo:
                return s.photo
            case .file:
                return text.map { fill(s.namedFile, emoji: nil, text: $0) } ?? s.file
            case .reaction:
                return s.newReaction
        }
    }

    /// The line for a reaction `emoji` to a message of `reactedKind` (its text in `text`).
    static func reactionBody(emoji: String, reactedKind: PushPreview.Kind?, text: String?, language: String) -> String {
        let s = strings(language)
        let template: String
        switch reactedKind {
            case .some(.text) where isLocation(text):
                template = s.reactedLocation
            case .some(.text) where text != nil:
                template = s.reactedText
            case .some(.voice):
                template = s.reactedVoice
            case .some(.video):
                template = s.reactedVideo
            case .some(.photo):
                template = s.reactedPhoto
            case .some(.file):
                template = s.reactedFile
            default:
                template = s.reactedMessage
        }
        return fill(template, emoji: emoji, text: text)
    }

    /// Title and body the extension shows for a preview that opened. KHANDAQ (names, docs/NAMES.md §9): a contact and a
    /// group by the names this device gives them (`names`, by the key of `senderKey` and the group's id), the names in
    /// the preview only for ones it does not know; the sender in a group's body isolated (§6.2).
    /// KHANDAQ (task 27, docs/DESIGN-emoji.md): the words drawn without the emoji the rules hide (`hidesLivingBeings`,
    /// the app's setting); a reaction with a hidden emoji says only that there is a new one.
    static func content(for preview: PushPreview, showsContent: Bool, language: String,
                        names: PushNamesRecord? = nil, senderKey: String? = nil,
                        hidesLivingBeings: Bool = false) -> (title: String, body: String) {
        let s = strings(language)
        let isGroup = preview.groupId != nil
        let senderName = names?.contactName(senderKey) ?? preview.senderName
        let groupName = names?.groupName(preview.groupId) ?? preview.groupName
        let title = (isGroup ? groupName : senderName) ?? "Khandaq"

        guard showsContent else {
            return (title, preview.kind == .reaction ? s.newReaction : s.newMessage)
        }

        let drawn = { (text: String) -> String in EmojiRules.drawn(text, hidingLivingBeings: hidesLivingBeings) }
        let words = preview.body.map(drawn).flatMap { EmojiRules.isBlank($0) ? nil : $0 }
        var body: String
        if preview.kind == .reaction {
            if let emoji = preview.emoji, EmojiRules.offered(emoji, hidingLivingBeings: hidesLivingBeings) {
                body = reactionBody(emoji: emoji, reactedKind: preview.reactedKind, text: words, language: language)
            }
            else {
                body = s.newReaction
            }
        }
        else if let album = preview.album {
            // KHANDAQ (media albums): what the album holds, and its caption on the next line.
            body = albumBody(count: album.count, videos: album.videos, language: language)
            if let caption = album.caption.map(drawn), !EmojiRules.isBlank(caption) {
                body += "\n" + caption
            }
        }
        else if preview.kind == .text, let text = preview.body,
                EmojiRules.hiddenNote(text, hidingLivingBeings: hidesLivingBeings) {
            body = s.emojiHidden
        }
        else {
            body = messageBody(kind: preview.kind, text: preview.kind == .text ? words : preview.body, language: language)
        }
        if isGroup, let sender = senderName {
            body = KhandaqNames.isolate(sender) + ": " + body
        }
        return (title, body)
    }

    /// KHANDAQ (owner, 28.11): whether a text is a place sent as a message: the wire text of every client,
    /// "khandaq-location:LAT,LON" (LocationMessage in the app, HelperLocationMessage on Android).
    static func isLocation(_ text: String?) -> Bool {
        guard let text = text else {
            return false
        }
        return text.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("khandaq-location:")
    }

    /// Templates take `{e}` and `{b}` by plain replacement, so a `%` in a message is never a format.
    private static func fill(_ template: String, emoji: String?, text: String?) -> String {
        var result = template
        if let text = text {
            result = result.replacingOccurrences(of: "{b}", with: text)
        }
        if let emoji = emoji {
            result = result.replacingOccurrences(of: "{e}", with: emoji)
        }
        return result
    }
}

enum PushPreviewPresenter {
    /// KHANDAQ (media albums): the key of userInfo that names the album a notification was for.
    static let albumKey = "khq_al"

    /// A preview older than this is old news: the relay's own text stays.
    static let maxAge: TimeInterval = 48 * 3600

    /// Replaces the relay's generic text with what the sealed preview in `userInfo` says, when it comes from
    /// a contact on the allowed list and opens with this device's key. On anything else the content is left
    /// as it came.
    @discardableResult
    static func apply(to content: UNMutableNotificationContent,
                      userInfo: [AnyHashable: Any],
                      masterKey: Data? = PushPreviewStore.masterKey(),
                      allowedSenders: Data? = PushPreviewStore.allowedSenders(),
                      showsContent: Bool = PushPreviewStore.showsContent(),
                      language: String = PushPreviewStore.language(),
                      names: PushNamesRecord? = PushPreviewStore.namesRecord(),
                      hidesLivingBeings: Bool = PushPreviewStore.hidesLivingBeings(),
                      now: Date = Date()) -> Bool {
        guard let sealed = userInfo["khq_pv"] as? String,
              let sender = userInfo["sender_pubkey"] as? String,
              PushPreviewStore.allows(allowedSenders, senderHex: sender),
              let masterKey = masterKey,
              let key = PushPreviewCrypto.contactKey(masterKey: masterKey, publicKeyHex: sender),
              let plaintext = PushPreviewCrypto.open(sealed, key: key),
              let preview = PushPreviewCrypto.decode(plaintext),
              now.timeIntervalSince1970 - preview.sentAt <= maxAge else {
            return false
        }

        let shown = PushPreviewText.content(for: preview, showsContent: showsContent, language: language, names: names,
                                            senderKey: sender, hidesLivingBeings: hidesLivingBeings)
        content.title = shown.title
        content.body = shown.body
        content.threadIdentifier = preview.groupId ?? sender.uppercased()

        var info = content.userInfo
        if let eventKey = preview.eventKey {
            info["khq_ev"] = eventKey
        }
        if let groupId = preview.groupId {
            info["khq_gid"] = groupId
        }
        // KHANDAQ (media albums, DESIGN-media-albums.md 5.6): the app skips its own notification for every row of this
        // album.
        if let album = preview.album {
            info[albumKey] = album.id
        }
        // KHANDAQ (0.2.69, group message wakes): a group text that had to wait on the sender's device has no event
        // key, since toxcore gives a text its id only when it goes; it names the sender's key in the group instead,
        // and the app knows the text by that key and what it says when it comes over Tox.
        if preview.groupId != nil, preview.kind == .text, preview.eventKey == nil,
           let senderKey = preview.groupPeerKey, let body = preview.body,
           let mark = PushPreviewCrypto.textMark(senderKey: senderKey, text: body) {
            info["khq_tm"] = mark
        }
        content.userInfo = info
        return true
    }
}
