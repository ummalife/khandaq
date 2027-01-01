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
        /// KHANDAQ (task 18 R1; docs/PUSH_PREVIEWS.md, A call): `call`, a call to a phone that is asleep or a space
        /// that is locked, which cannot ring. Read from R1, sent from R2.
        case text, voice, video, photo, file, reaction, call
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
    /// KHANDAQ (GRP-08): `m` = 1, a group's text that mentions the member this device is in that group, as its sender
    /// knew it; the wake of Only when someone mentions you lets it through.
    var mentionsYou = false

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

    /// KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md, DESIGN-forward-multi.md 5.1): the wake of a forwarded file, whose
    /// line wakes nobody, says the line.
    struct Forward: Equatable {
        /// `fn`: whom the line names, cleaned as a name; "" for a line that names nobody.
        var name: String
        /// `fc`: its words; nil for none, and for an album, whose words are its caption.
        var words: String?
    }

    var forward: Forward? = nil

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 37): `tid`, the topic of a group's event on its sender's
    /// device, 16 lowercase hex; nil for General and for a wake of no group.
    var topicId: String? = nil
    /// `tt`, with `tid`: the title its sender holds, cleaned as a group's name, 48 characters at most; nil for none.
    var topicTitle: String? = nil

    /// KHANDAQ (GRP-16, rule 40): the topic of "Group › Topic": the title held here for `tid` (`heldHere`), else
    /// `tt`, else `unnamed`; nil for a preview without `tid`, which is General's.
    func shownTopic(heldHere: String?, unnamed: String) -> String? {
        guard topicId != nil else {
            return nil
        }
        if let held = heldHere {
            return held
        }
        return topicTitle ?? unnamed
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 63): what stands between the group and its place in the title of
    /// the notification of a place: the sign between a topic and its author in the row of a group (ForumTopicScreens).
    static let groupAndPlace = " \u{203A} "

    /// KHANDAQ (GRP-16, rule 63): the title of the notification of a place, "Group › Place", each isolated
    /// (docs/NAMES.md §6.2) so that neither turns the other around; the group alone with no place, as a group without
    /// topics says it.
    static func titled(_ group: String, place: String?) -> String {
        guard let place = place, !place.isEmpty, !group.isEmpty else {
            return group
        }
        return KhandaqNames.isolate(group) + groupAndPlace + KhandaqNames.isolate(place)
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 61 and 68): the key of the place of a topic, its group's chat
    /// id, "#" and the topic: the thread of the topic's previews, and the key whose hash the record of the push
    /// extension keeps the topic's mute by (AirLocalStore.topicPushKey).
    static func placeKey(groupId: String, topic: String) -> String {
        return groupId + "#" + topic
    }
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
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 37): the topic of a group's event, and the title its sender
        // holds, with it alone.
        let topicId: String? = groupId == nil ? nil : forumTopicId(fields["tid"])
        let topicTitle: String? = topicId == nil ? nil
            : text("tt", limit: 256).map(KhandaqNames.sanitizeDisplayText).flatMap { $0.isEmpty ? nil : String($0.prefix(48)) }

        if kind == .call {
            // KHANDAQ (task 18 R1): a call says who calls and nothing else; a group call does not wake, so whatever a
            // sender put besides is left out rather than shown under "Incoming call".
            return PushPreview(kind: .call, body: nil, reactedKind: nil, emoji: nil, senderName: senderName,
                               groupName: nil, groupId: nil, groupPeerKey: nil,
                               sentAt: (fields["ts"] as? NSNumber)?.doubleValue ?? 0,
                               eventKey: text("h", limit: 200), album: nil)
        }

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
                           mentionsYou: groupId != nil && (fields["m"] as? NSNumber)?.intValue == 1,
                           album: album(fields, caption: text("ac", limit: 200)),
                           forward: kind == .text || kind == .reaction ? nil
                               : forward(fields, words: text("fc", limit: 200)),
                           topicId: topicId,
                           topicTitle: topicTitle)
    }

    /// KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): `fn`, whom the line of a forwarded file names ("" for nobody), and
    /// its words; nil without `fn`.
    static func forward(_ fields: [String: Any], words: String?) -> PushPreview.Forward? {
        guard let name = fields["fn"] as? String else {
            return nil
        }
        let cleaned = name.isEmpty ? "" : KhandaqNames.sanitizeIncomingName(String(name.prefix(256)))
        return PushPreview.Forward(name: cleaned, words: fields["al"] == nil ? words : nil)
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

    /// KHANDAQ (GRP-16, rule 37): a topic id as `tid` gives it, exactly 16 lowercase hex digits and not all zero, as
    /// ForumTopicRules isTopicId of every client; nil for anything else, which stands for General.
    static func forumTopicId(_ value: Any?) -> String? {
        guard let id = value as? String, id.utf8.count == 16, id.utf8.allSatisfy({ byte in
            (byte >= 0x30 && byte <= 0x39) || (byte >= 0x61 && byte <= 0x66)
        }), id.utf8.contains(where: { $0 != 0x30 }) else {
            return nil
        }
        return id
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

    /// KHANDAQ (task 18, I6): `level`, the notification level's number; missing means the level `show` maps to (9.2).
    static func level() -> NotifyLevel {
        if let value = read("level"), let text = String(data: value, encoding: .utf8), let number = Int(text) {
            return NotifyLevel.of(number)
        }
        return NotifyLevel.ofShowText(showsContent())
    }

    static func mirror(level: NotifyLevel) {
        write("level", Data(String(level.rawValue).utf8))
    }

    /// `lang`: the app's language; missing means the phone's, if the app speaks it.
    static func language() -> String {
        if let value = read("lang"), let code = String(data: value, encoding: .utf8), PushPreviewText.languages.contains(code) {
            return code
        }
        // KHANDAQ (09.12.2026, docs/APP-LANGUAGES.md 2.1): by the tags of the set, as the app picks it.
        return AppStrings.systemLanguage(Locale.preferredLanguages, offered: PushPreviewText.languages)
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

    /// KHANDAQ (SEC-05): the language alone, for one picked while the second space is open: the language is the
    /// device's, the preview setting the main space's (AppLanguage.apply).
    static func mirror(language: String) {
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

    /// KHANDAQ (GRP-08): `mentions`: one byte, 1 while Settings > Notifications > Groups > Only when someone mentions
    /// you is on; a group's message that does not mention us then comes passive (GroupMentionsOnly). Missing means off.
    static func groupMentionsOnly() -> Bool {
        return read("mentions") == Data([1])
    }

    /// Called by the app whenever the switch changes and at each start. An unchanged value is not written again.
    static func mirror(groupMentionsOnly: Bool) {
        write("mentions", Data([groupMentionsOnly ? 1 : 0]))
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

/**
 KHANDAQ (task 18, I10; docs/DESIGN-spaces.md 10, 9.2): the second space's own items for the extension: its M, the
 senders it allows and its level, under accounts of their own (".2"). A push of the second space would be marked with
 its tag and its category, whose preview is hidden on the lock screen.

 KHANDAQ (SEC-05, R2 I4; the lead, 17 December 2026): the app writes none of them, and must not. Items of the second
 space in the Keychain group it shares with this extension would tell anyone who copies the device's data that a second
 space exists, and its secret weighs more than its previews. So this reading stays as it is and finds nothing: the
 extension knows nothing of a second space, and a wake of the second space looks like the main space's generic one
 (WAKE.md 2.1 P9), as on Android.
 */
struct PushSpaceKeys {
    static let suffix = ".2"
    /// The key of the tag in a notification's userInfo (SpaceNotifications); the main space's have none.
    static let tagKey = "khq_sp"
    /// The tag of a push the extension found the second space's.
    static let pushTag = "push"
    static let categoryIdentifier = "org.khandaq.space"

    let masterKey: Data
    let allowedSenders: Data?
    let level: NotifyLevel
}

extension PushPreviewStore {
    /// The second space's items, or nil while it registers no push.
    static func secondSpaceKeys() -> PushSpaceKeys? {
        guard let key = read("master" + PushSpaceKeys.suffix), key.count == 32 else {
            return nil
        }
        let level = read("level" + PushSpaceKeys.suffix).flatMap { String(data: $0, encoding: .utf8) }
            .flatMap { Int($0) }.map { NotifyLevel.of($0) } ?? .off
        return PushSpaceKeys(masterKey: key, allowedSenders: read("allow" + PushSpaceKeys.suffix), level: level)
    }
}

/// KHANDAQ (sounds, 29.11.2026): the sound of a push, by the rules the app keeps for its own notifications
/// (ChatSoundPolicy): none for a reaction, during a call of the phone or of ours that CallKit has, nor within the burst
/// limit of the last push that rang. What the app rang itself is not known here: it keeps its own notifications quiet
/// after a push of the same message (WakeBanners.rang(deliveredAt:now:)). KHANDAQ (push sounds, 30.11.2026): the file is
/// the chat's own set, else the global set, from the shared record (rule 14); a muted chat's push is passive.
/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 68): so is the push of a topic whose own mute holds.
enum PushSound {
    /// When a push last rang, in the extension's own defaults.
    static let lastSoundKey = "khandaq-sounds/last-push-sound"
    /// Marks a push the extension made passive for a muted chat, for the app to remove (rule 14).
    static let mutedMarkKey = "khq_muted"
    /// KHANDAQ (GRP-08): a group's message whose preview says it mentions us (PushPreview.mentionsYou).
    static let mentionKey = "khq_m"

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

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 68): the key the record keeps the mute of a push's topic by,
    /// the key of its place (PushPreview.placeKey) in the group of `chatKey`; nil for a push of no topic, General's,
    /// and for one whose preview did not open, whose chat is not known.
    static func placeKey(of userInfo: [AnyHashable: Any], chatKey: String?) -> String? {
        guard let chatKey = chatKey, let group = userInfo["khq_gid"] as? String,
              group.uppercased() == chatKey.uppercased(),
              let topic = PushPreviewCrypto.forumTopicId(userInfo[PushPreviewPresenter.topicKey]) else {
            return nil
        }
        return PushPreview.placeKey(groupId: chatKey.uppercased(), topic: topic)
    }

    /// What decides a push's sound and how it shows (ChatSoundFacts). KHANDAQ (GRP-16, rule 68): `placeKey`, the place
    /// of a topic, whose own mute holds the push back as its group's does.
    static func facts(eventKey: String?, chatKey: String?, record: PushNotifyRecord?, inCall: Bool,
                      lastChatSoundAt: Date?, now: Date, busyQuiet: Bool = false, groupMentionsOnly: Bool = false,
                      isGroup: Bool = false, mentionsYou: Bool = false, placeKey: String? = nil) -> ChatSoundFacts {
        var facts = ChatSoundFacts(event: ChatSoundEvent(pushEventKey: eventKey))
        facts.busyQuiet = busyQuiet
        // KHANDAQ (GRP-08): a group's message that does not say it mentions us comes passive, as on a muted chat; a
        // preview of a sender before GRP-08 says nothing of a mention, and its message is held back too.
        facts.heldByMentionsOnly = GroupMentionsOnly.holds(mentionsOnly: groupMentionsOnly, isGroup: isGroup,
                                                           mentionsMe: mentionsYou, isPrivate: false)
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
        // KHANDAQ (GRP-16, rule 68): whichever of the two mutes holds longer; a topic has no sound of its own.
        if let topic = record?.chat(placeKey) {
            facts.mutedUntil = max(facts.mutedUntil, topic.mutedUntil ?? 0)
        }
        return facts
    }

    /// Gives `content` what the decision says: a muted chat's push gets no sound, interruptionLevel .passive and the
    /// mark for the app; any other keeps the relay's wish for a sound or none, with the file of the decision.
    @discardableResult
    static func apply(to content: UNMutableNotificationContent, chatKey: String?, record: PushNotifyRecord?, inCall: Bool,
                      now: Date = Date(), defaults: UserDefaults = .standard,
                      busyQuiet: Bool = PushPreviewStore.busyQuiet(),
                      groupMentionsOnly: Bool = PushPreviewStore.groupMentionsOnly()) -> ChatSoundDecision {
        let decision = ChatSoundPolicy.decision(for: facts(eventKey: content.userInfo["khq_ev"] as? String,
                                                           chatKey: chatKey,
                                                           record: record,
                                                           inCall: inCall,
                                                           lastChatSoundAt: defaults.object(forKey: lastSoundKey) as? Date,
                                                           now: now,
                                                           busyQuiet: busyQuiet,
                                                           groupMentionsOnly: groupMentionsOnly,
                                                           isGroup: content.userInfo["khq_gid"] != nil,
                                                           mentionsYou: content.userInfo[mentionKey] != nil,
                                                           placeKey: placeKey(of: content.userInfo, chatKey: chatKey)))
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

/**
 KHANDAQ (task 18, I6; docs/DESIGN-spaces.md 9.2, F9): what a notification shows, the owner's four levels exactly, the
 same on every client and held to tools/spaces/spaces_vectors.json ("notify"), as Android's NotifyLevel and the
 desktop's Air::Notify are:

     | Level          | Title           | Body                                         | Avatar   |
     | Off            | none            | none                                         | none     |
     | No text        | sender or group | New message, New reaction, Incoming call...  | sender's |
     | No sender name | Khandaq         | the text, the reaction, the file's kind      | none     |
     | Normal         | sender or group | the text, a group's led by who wrote it      | sender's |

 Shared by the app and the notification extension, which reads the level the app mirrors (PushPreviewStore).
 */
enum NotifyLevel: Int {
    case off = 0
    case noText = 1
    case noSender = 2
    case normal = 3

    enum Event {
        case message, groupMessage, reaction, groupReaction, call, file, groupFile

        var isGroup: Bool {
            return self == .groupMessage || self == .groupReaction || self == .groupFile
        }
    }

    enum Title {
        case sender, group, khandaq
    }

    enum Body {
        case text, reaction, fileKind, newMessage, newReaction, incomingCall, newFile
    }

    struct Shown: Equatable {
        let title: Title
        let body: Body
        /// A group's line is led by the name of who wrote, reacted or sent.
        let author: Bool
        let avatar: Bool
        /// The public version on the device's lock screen: "Khandaq", "New message" (the second space's).
        let publicVersion: Bool
    }

    /// A level from the number it is kept under; another number is Normal, as the switch before the levels was.
    static func of(_ stored: Int) -> NotifyLevel {
        return NotifyLevel(rawValue: stored) ?? .normal
    }

    /// The level "show message preview" maps to (9.2): on, Normal; off, No text.
    static func ofShowText(_ showText: Bool) -> NotifyLevel {
        return showText ? .normal : .noText
    }

    /// What `event` shows at this level, in the second space or the main one; nil at Off.
    func shown(_ event: Event, secondSpace: Bool = false) -> Shown? {
        let group = event.isGroup
        switch self {
            case .off:
                return nil
            case .noText:
                return Shown(title: group ? .group : .sender, body: NotifyLevel.noTextBody(event), author: false,
                             avatar: true, publicVersion: secondSpace)
            case .noSender:
                return Shown(title: .khandaq, body: NotifyLevel.contentBody(event), author: false, avatar: false,
                             publicVersion: secondSpace)
            case .normal:
                // As before the levels: a group's message, reaction or file is led by who wrote, reacted or sent it.
                return Shown(title: group ? .group : .sender, body: NotifyLevel.contentBody(event), author: group,
                             avatar: true, publicVersion: secondSpace)
        }
    }

    /// Whether names are shown at all: the extension keeps the names of contacts and groups only then (9.6).
    var showsNames: Bool {
        return self == .noText || self == .normal
    }

    private static func noTextBody(_ event: Event) -> Body {
        switch event {
            case .reaction, .groupReaction:
                return .newReaction
            case .call:
                return .incomingCall
            case .file, .groupFile:
                return .newFile
            case .message, .groupMessage:
                return .newMessage
        }
    }

    private static func contentBody(_ event: Event) -> Body {
        switch event {
            case .reaction, .groupReaction:
                return .reaction
            case .call:
                return .incomingCall
            case .file, .groupFile:
                return .fileKind
            case .message, .groupMessage:
                return .text
        }
    }
}

/// How a preview reads, in the language of the app. KHANDAQ (task 25, docs/APP-LANGUAGES.md 2.2): the words come from the
/// app's Localizable.strings and .stringsdict, read from the app's bundle as the share extension reads them, English for
/// a key a language lacks; the marks before them are no words and stay here.
enum PushPreviewText {
    /// The languages the app offers (task 25, AppLanguageList): a preview speaks the app's language among them.
    static let languages = AppLanguageList.offered

    struct Strings {
        let newMessage: String
        let newReaction: String
        /// KHANDAQ (task 18, I6): what a file of any kind says at No text.
        let newFile: String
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
        /// KHANDAQ (task 18 R1): what a call's preview says at every level but Off.
        let incomingCall: String
        /// KHANDAQ (NOT-03): what it says when it came more than 90 s after its ts.
        let missedCall: String
        /// KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): the line of a forwarded file, `%@` whom it names, and one that
        /// names nobody.
        let forwardedFrom: String
        let forwarded: String
        /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 68): the title of a topic a preview names without `tt`.
        let unnamedTopic: String
    }

    static func strings(_ language: String) -> Strings {
        let words = { (key: String) -> String in AppStrings.string(key, language: language) }
        return Strings(newMessage: words("push_preview_new_message"),
                       newReaction: words("push_preview_new_reaction"),
                       newFile: words("push_preview_new_file"),
                       voice: "\u{1F3A4} " + words("push_preview_voice"),
                       video: "\u{1F3AC} " + words("push_preview_video"),
                       photo: "\u{1F4F7} " + words("push_preview_photo"),
                       file: "\u{1F4CE} " + words("push_preview_file"),
                       namedFile: "\u{1F4CE} {b}",
                       reactedText: words("push_preview_reacted_text"),
                       reactedVoice: words("push_preview_reacted_voice"),
                       reactedVideo: words("push_preview_reacted_video"),
                       reactedPhoto: words("push_preview_reacted_photo"),
                       reactedFile: words("push_preview_reacted_file"),
                       reactedMessage: words("push_preview_reacted_message"),
                       location: "\u{1F4CD} " + words("push_preview_location"),
                       reactedLocation: words("push_preview_reacted_location"),
                       emojiHidden: words("push_preview_emoji_hidden"),
                       incomingCall: words("air_call_incoming"),
                       missedCall: words("air_call_missed"),
                       forwardedFrom: words("chat_forwarded_from_format"),
                       forwarded: words("chat_forwarded_noname"),
                       unnamedTopic: words("air_forum_topic_unnamed"))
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
        return String(format: AppStrings.string("push_album_holds_format", language: language), photoWords, videoWords)
    }

    /// "Album: 5 photos".
    static func albumTitle(count: Int, videos: Int, language: String) -> String {
        let holds = albumHolds(count: count, videos: videos, language: language)
        return String(format: AppStrings.string("push_album_title_format", language: language), holds)
    }

    /// The line of an album's notification (section 5.5): "📷 Album: 5 photos", and 🎬 when every item is a video.
    static func albumBody(count: Int, videos: Int, language: String) -> String {
        let mark = videos == count ? "\u{1F3AC}" : "\u{1F4F7}"
        return mark + " " + albumTitle(count: count, videos: videos, language: language)
    }

    /// `count` photos or videos in `language`, by its plural rules (Localizable.stringsdict), in its digits.
    private static func albumCount(_ count: Int, video: Bool, language: String) -> String {
        let format = AppStrings.string(video ? "push_album_videos" : "push_album_photos", language: language)
        return AppStrings.digits(String(format: format, locale: Locale(identifier: language), count), language: language)
    }

    /// KHANDAQ (UX-1, CNT-10; DESIGN.md, Digits): `count` in the digits of `language` (AppStrings: Arabic-Indic in Arabic,
    /// Extended Arabic-Indic in Persian and Pashto, 0 to 9 in the others), with no separator of thousands. The app
    /// writes its counts with AppDigits.number, which the extension does not have; AppDigitsTests holds the two to the
    /// same digits.
    static func number(_ count: Int, language: String) -> String {
        return AppStrings.digits(String(count), language: language)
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
                // KHANDAQ (inbox #141, complaint 2, 19.12.2026; as Android's PushPreviewText, #1870): a file whose name is
                // a voice note's says Voice message, and one whose name says nothing (a hash of 32 hex digits and more,
                // a size, a voice note's own name) the word File: a member's voice note said "File: cff1995f2353...".
                guard let name = text else {
                    return s.file
                }
                if isVoiceNoteName(name) {
                    return s.voice
                }
                return isInternalFileName(name) ? s.file : fill(s.namedFile, emoji: nil, text: name)
            case .reaction:
                return s.newReaction
            case .call:
                return s.incomingCall
        }
    }

    /// A voice note's name by the one rule of every client (OCTPushPreview isVoiceNoteName:, which the extension does
    /// not link; PushPreviewTests holds the two to the same answers): any characters, then .file.m4a, or Android's
    /// .file.m4a, _, 30 to 43 letters and digits and .m4a; the Latin letters written out in both cases.
    static func isVoiceNoteName(_ name: String) -> Bool {
        let rule = "\\A[\\s\\S]+\\.[Ff][Ii][Ll][Ee]\\.[Mm]4[Aa](?:_[A-Za-z0-9]{30,43}\\.[Mm]4[Aa])?\\z"
        return name.range(of: rule, options: .regularExpression) != nil
    }

    /// A name a file carries that says nothing to a person, by Android's rule (NameRules.isInternalFileName): none, a
    /// size ("1234 bytes"), a voice note's own name (or a path to one), a hash or an id of 32 hex digits or more, or a
    /// long name of ids joined by "_". Where it would stand, the kind of the file is said.
    static func isInternalFileName(_ name: String?) -> Bool {
        guard let name = name, !name.isEmpty else {
            return true
        }
        if name.contains(" bytes") {
            return true
        }
        if isVoiceNoteName(name.components(separatedBy: "/").last ?? name) {
            return true
        }
        let length = name.utf16.count
        if length >= 32 && name.range(of: "\\A[0-9A-Fa-f]+\\z", options: .regularExpression) != nil {
            return true
        }
        return length > 48 && name.contains("_")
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
    ///
    /// KHANDAQ (task 18, I6; docs/DESIGN-spaces.md 9.2): by the level (NotifyLevel), `showsContent` being the switch
    /// before the levels (on Normal, off No text). At Off the extension cannot hide a push it got (10): it says only
    /// "Khandaq", "New message", as a wake without a preview does.
    /// KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md, A call): `late`, a call's preview that came more than
    /// `callRings` after its ts, says "Missed call" in place of "Incoming call".
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 63 and 68): where the title is the group's, a preview of a
    /// topic names the topic after it, "Group › Topic", by `tt`, else Unnamed topic: the extension opens no profile
    /// and holds no topic. One without `tid` names its group alone, as the extension knows no group to have topics.
    static func content(for preview: PushPreview, showsContent: Bool, language: String,
                        names: PushNamesRecord? = nil, senderKey: String? = nil,
                        hidesLivingBeings: Bool = false, level: NotifyLevel? = nil,
                        late: Bool = false) -> (title: String, body: String) {
        let s = strings(language)
        let isGroup = preview.groupId != nil
        let senderName = names?.contactName(senderKey) ?? preview.senderName
        let groupName = names?.groupName(preview.groupId) ?? preview.groupName
        let event: NotifyLevel.Event
        switch preview.kind {
            case .call:
                // KHANDAQ (task 18 R1): the call rows of the levels; never a group event (decode).
                event = .call
            case .reaction:
                event = isGroup ? .groupReaction : .reaction
            case .text:
                event = preview.album != nil ? (isGroup ? .groupFile : .file) : (isGroup ? .groupMessage : .message)
            default:
                event = isGroup ? .groupFile : .file
        }
        guard let shown = (level ?? NotifyLevel.ofShowText(showsContent)).shown(event) else {
            return ("Khandaq", s.newMessage)
        }
        let title: String
        switch shown.title {
            case .sender:
                title = senderName ?? "Khandaq"
            case .group:
                let topic = preview.shownTopic(heldHere: nil, unnamed: s.unnamedTopic)
                title = groupName.map { PushPreview.titled($0, place: topic) } ?? "Khandaq"
            case .khandaq:
                title = "Khandaq"
        }
        switch shown.body {
            case .newMessage:
                return (title, s.newMessage)
            case .newReaction:
                return (title, s.newReaction)
            case .newFile:
                return (title, s.newFile)
            case .incomingCall:
                return (title, late ? s.missedCall : s.incomingCall)
            case .text, .reaction, .fileKind:
                break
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
            // KHANDAQ (media albums): what the album holds, and its caption on the next line; a forwarded album's
            // after its line (below).
            body = albumBody(count: album.count, videos: album.videos, language: language)
            if preview.forward == nil, let caption = album.caption.map(drawn), !EmojiRules.isBlank(caption) {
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
        if let forward = preview.forward, preview.kind != .text, preview.kind != .reaction, preview.kind != .call {
            // KHANDAQ (15.12.2026, docs/PUSH_PREVIEWS.md): a forwarded file's line under its words, as the app folds
            // the line into the file's notification: whom it names, then its words, an album's being its caption.
            body += "\n" + (forward.name.isEmpty ? s.forwarded
                : String(format: s.forwardedFrom, KhandaqNames.isolate(forward.name)))
            if let words = (preview.album != nil ? preview.album?.caption : forward.words).map(drawn),
               !EmojiRules.isBlank(words) {
                body += "\n" + words
            }
        }
        if shown.author, let sender = senderName {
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
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 68): the key of userInfo that names the topic of a group's
    /// preview, its `tid`; none for General's.
    static let topicKey = "khq_tid"

    /// The preview sealed for this device under `masterKey` by an allowed sender, fresh enough; nil otherwise.
    static func open(_ sealed: String, sender: String, masterKey: Data?, allowedSenders: Data?, now: Date) -> PushPreview? {
        guard PushPreviewStore.allows(allowedSenders, senderHex: sender),
              let masterKey = masterKey,
              let key = PushPreviewCrypto.contactKey(masterKey: masterKey, publicKeyHex: sender),
              let plaintext = PushPreviewCrypto.open(sealed, key: key),
              let preview = PushPreviewCrypto.decode(plaintext),
              now.timeIntervalSince1970 - preview.sentAt <= maxAge else {
            return nil
        }
        return preview
    }

    /// A preview older than this is old news: the relay's own text stays.
    static let maxAge: TimeInterval = 48 * 3600
    /// KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md, A call): a call's wake that comes more than this after its ts is a
    /// missed call. It waited in the push service; the 90 s hold the clocks of two devices apart.
    static let callRings: TimeInterval = 90

    /// Replaces the relay's generic text with what the sealed preview in `userInfo` says, when it comes from
    /// a contact on the allowed list and opens with this device's key. On anything else the content is left
    /// as it came.
    @discardableResult
    static func apply(to content: UNMutableNotificationContent,
                      userInfo: [AnyHashable: Any],
                      masterKey: Data? = PushPreviewStore.masterKey(),
                      allowedSenders: Data? = PushPreviewStore.allowedSenders(),
                      showsContent: Bool? = nil,
                      level: NotifyLevel? = nil,
                      language: String = PushPreviewStore.language(),
                      names: PushNamesRecord? = PushPreviewStore.namesRecord(),
                      hidesLivingBeings: Bool = PushPreviewStore.hidesLivingBeings(),
                      second: PushSpaceKeys? = PushPreviewStore.secondSpaceKeys(),
                      now: Date = Date()) -> Bool {
        guard let sealed = userInfo["khq_pv"] as? String,
              let sender = userInfo["sender_pubkey"] as? String else {
            return false
        }
        // KHANDAQ (task 18, I10; DESIGN-spaces.md 10): the space is found by its M: the main space's first, then the
        // second space's, whose items exist only once it registers push (R2). Its names are never kept (9.6).
        var inSecond = false
        var found = open(sealed, sender: sender, masterKey: masterKey, allowedSenders: allowedSenders, now: now)
        if found == nil, let second = second {
            found = open(sealed, sender: sender, masterKey: second.masterKey, allowedSenders: second.allowedSenders,
                         now: now)
            inSecond = found != nil
        }
        guard let preview = found else {
            return false
        }

        // KHANDAQ (task 18, I6): the level given, or the switch before the levels, or the level the app mirrored.
        let resolved = inSecond ? (second?.level ?? .off)
            : level ?? showsContent.map { NotifyLevel.ofShowText($0) } ?? PushPreviewStore.level()
        // At a level without names the extension uses none it keeps (the app keeps none there for it either).
        let shown = PushPreviewText.content(for: preview, showsContent: resolved == .normal, language: language,
                                            names: resolved.showsNames && !inSecond ? names : nil, senderKey: sender,
                                            hidesLivingBeings: hidesLivingBeings, level: resolved,
                                            late: preview.kind == .call
                                                && now.timeIntervalSince1970 - preview.sentAt > callRings)
        content.title = shown.title
        content.body = shown.body
        content.threadIdentifier = thread(of: preview, sender: sender)

        var info = content.userInfo
        if inSecond {
            // Private on the device's lock screen where the phone hides previews, and opened only in its space.
            content.categoryIdentifier = PushSpaceKeys.categoryIdentifier
            content.threadIdentifier = PushSpaceKeys.pushTag
            info[PushSpaceKeys.tagKey] = PushSpaceKeys.pushTag
        }
        if let eventKey = preview.eventKey {
            info["khq_ev"] = eventKey
        }
        if let groupId = preview.groupId {
            info["khq_gid"] = groupId
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 64, 65 and 68): the topic of the preview, whose place a
        // tap opens and opening takes the notification away with; none for General's, whatever the wake carried.
        if let topic = preview.topicId {
            info[topicKey] = topic
        }
        else {
            info.removeValue(forKey: topicKey)
        }
        // KHANDAQ (GRP-08): a group's message that mentions us, which Only when someone mentions you lets through.
        if preview.mentionsYou {
            info[PushSound.mentionKey] = 1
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

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 61 and 68): the thread of the notification of a preview: a
    /// topic's by the key of its place (PushPreview.placeKey), General's by its group's chat id, as a group's was
    /// before topics; a contact's by the key that sent it.
    static func thread(of preview: PushPreview, sender: String) -> String {
        guard let groupId = preview.groupId else {
            return sender.uppercased()
        }
        guard let topic = preview.topicId else {
            return groupId
        }
        return PushPreview.placeKey(groupId: groupId, topic: topic)
    }

    /// The sealed preview in `userInfo`, opened as `apply` opens it: from an allowed sender, with the main space's key
    /// and then the second space's, and not old news. KHANDAQ (task 10, power P1): the app reads the group a wake is
    /// for from it.
    static func open(userInfo: [AnyHashable: Any],
                     masterKey: Data? = PushPreviewStore.masterKey(),
                     allowedSenders: Data? = PushPreviewStore.allowedSenders(),
                     second: PushSpaceKeys? = PushPreviewStore.secondSpaceKeys(),
                     now: Date = Date()) -> PushPreview? {
        guard let sealed = userInfo["khq_pv"] as? String,
              let sender = userInfo["sender_pubkey"] as? String else {
            return nil
        }
        if let preview = open(sealed, sender: sender, masterKey: masterKey, allowedSenders: allowedSenders, now: now) {
            return preview
        }
        guard let second = second else {
            return nil
        }
        return open(sealed, sender: sender, masterKey: second.masterKey, allowedSenders: second.allowedSenders, now: now)
    }
}

/// KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the previews of texts of a person the push
/// extension opened, kept for the app, which puts each in its chat as a row from a push and deletes it (PushRowImport):
/// the sender's key, when it came (ms) and the preview as it came, sealed, never its words. One item a push id, service
/// org.khandaq.push.rows, in the shared group, this device only; at most `capacity`, the oldest goes first.
enum PushRowStore {
    static let service = "org.khandaq.push.rows"
    /// As objcTox's kOCTPushRowMaxKept (PushRowsVectorsTests holds the two together): the extension has no objcTox.
    static let capacity = 128
    /// A kept preview goes this long after it came, as a key the profile took (kOCTPushRowMarkMs).
    static let maxAgeMs: Int64 = 49 * 3600 * 1000

    struct Item: Equatable {
        /// The push's id (`khq_pid`), lower case.
        let pid: String
        /// The sender's public key, upper case.
        let sender: String
        /// When it came to this device, in ms.
        let cameMs: Int64
        /// The preview as it came (`khq_pv`).
        let sealed: String
    }

    /// Keeps the preview of `userInfo` when it opens with `masterKey` (the main space's: the second space's previews are
    /// never kept) from an allowed sender, is fresh (PushPreviewPresenter.maxAge) and tells of a text of a person; whatever
    /// the extension shows, with previews off too. One kept already stays as it is. True when it is kept.
    @discardableResult
    static func keep(userInfo: [AnyHashable: Any],
                     masterKey: Data? = PushPreviewStore.masterKey(),
                     allowedSenders: Data? = PushPreviewStore.allowedSenders(),
                     now: Date = Date(),
                     capacity: Int = PushRowStore.capacity) -> Bool {
        guard let sealed = userInfo["khq_pv"] as? String, !sealed.isEmpty,
              let sender = userInfo["sender_pubkey"] as? String,
              let pid = pid(of: userInfo),
              let preview = PushPreviewPresenter.open(sealed, sender: sender, masterKey: masterKey,
                                                      allowedSenders: allowedSenders, now: now),
              preview.kind == .text, preview.groupId == nil, preview.body?.isEmpty == false else {
            return false
        }
        if items().contains(where: { $0.pid == pid }) {
            return true
        }
        return add(Item(pid: pid, sender: sender.uppercased(), cameMs: milliseconds(now), sealed: sealed),
                   capacity: capacity)
    }

    /// The push id of `userInfo`: 16 to 64 hex digits, lower case; nil for none.
    static func pid(of userInfo: [AnyHashable: Any]) -> String? {
        guard let pid = (userInfo["khq_pid"] as? String)?.lowercased(), (16...64).contains(pid.count),
              pid.rangeOfCharacter(from: CharacterSet(charactersIn: "0123456789abcdef").inverted) == nil else {
            return nil
        }
        return pid
    }

    /// Writes `item` in the shared group, the oldest kept going first while `capacity` or more are kept. True when it
    /// is written.
    @discardableResult
    static func add(_ item: Item, capacity: Int = PushRowStore.capacity) -> Bool {
        let fields: [String: Any] = ["s": item.sender, "c": NSNumber(value: item.cameMs), "p": item.sealed]
        guard let value = try? JSONSerialization.data(withJSONObject: fields, options: []) else {
            return false
        }
        remove(pid: item.pid)
        var kept = items()
        while !kept.isEmpty && kept.count >= max(capacity, 1) {
            remove(pid: kept.removeFirst().pid)
        }
        var add: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: item.pid,
            kSecValueData as String: value,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        if let group = PushKeychainGroup.shared {
            add[kSecAttrAccessGroup as String] = group
        }
        return SecItemAdd(add as CFDictionary, nil) == errSecSuccess
    }

    /// Every kept preview, the oldest first. kSecAttrAccessible and the group stay out of the query, so it covers every
    /// group of the process (PushPreviewStore.read says why).
    static func items() -> [Item] {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecReturnAttributes as String: true,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitAll,
        ]
        var found: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &found) == errSecSuccess,
              let entries = found as? [[String: Any]] else {
            return []
        }
        var items: [Item] = []
        for entry in entries {
            guard let pid = entry[kSecAttrAccount as String] as? String,
                  let value = entry[kSecValueData as String] as? Data,
                  let fields = (try? JSONSerialization.jsonObject(with: value, options: [])) as? [String: Any],
                  let sender = fields["s"] as? String,
                  let came = (fields["c"] as? NSNumber)?.int64Value,
                  let sealed = fields["p"] as? String else {
                continue
            }
            items.append(Item(pid: pid, sender: sender, cameMs: came, sealed: sealed))
        }
        return items.sorted { ($0.cameMs, $0.pid) < ($1.cameMs, $1.pid) }
    }

    static func remove(pid: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: pid,
        ]
        SecItemDelete(query as CFDictionary)
    }

    /// Every kept preview, in whichever group (also done by objcTox's OCTPushPreview resetAll).
    static func removeAll() {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
        ]
        SecItemDelete(query as CFDictionary)
    }

    /// The kept previews that came maxAgeMs ago or longer go.
    static func removeExpired(now: Date = Date()) {
        let nowMs = milliseconds(now)
        for item in items() where nowMs - item.cameMs >= maxAgeMs {
            remove(pid: item.pid)
        }
    }

    /// The kept previews that came before `date` go; one that came in its very ms stays.
    static func removeCame(before date: Date) {
        let beforeMs = milliseconds(date)
        for item in items() where item.cameMs < beforeMs {
            remove(pid: item.pid)
        }
    }

    /// The preview of `item` and the length of its plaintext, opened with `masterKey` as the extension opened it, as it
    /// came; nil when it does not open.
    static func open(_ item: Item, masterKey: Data?, allowedSenders: Data?) -> (preview: PushPreview, plaintextBytes: Int)? {
        let came = Date(timeIntervalSince1970: TimeInterval(item.cameMs) / 1000)
        guard let preview = PushPreviewPresenter.open(item.sealed, sender: item.sender, masterKey: masterKey,
                                                      allowedSenders: allowedSenders, now: came),
              let masterKey = masterKey,
              let key = PushPreviewCrypto.contactKey(masterKey: masterKey, publicKeyHex: item.sender),
              let plaintext = PushPreviewCrypto.open(item.sealed, key: key) else {
            return nil
        }
        return (preview, plaintext.count)
    }

    private static func milliseconds(_ date: Date) -> Int64 {
        return Int64((date.timeIntervalSince1970 * 1000).rounded(.down))
    }
}
