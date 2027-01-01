// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation

// KHANDAQ (PRF-02, 12.12.2026): what Export profile's backup takes from the open profile (docs/PROFILE-BACKUP.md 5,
// 10.3), read on the main thread where Realm lives: every chat of Realm (a person, a group, Saved Messages) with its
// rows, system lines and rows without an author left out; the marks of air-local.json (mutes, sounds, verified, and in
// its sealed part the block list and the hidden members, which leave the device only this way); the pins and stars of
// UserDefaults by the chat's unique identifier, written by the chat's key; the look of ProfileSettings and its photos.

extension ProfileBackupExport {
    /// The snapshot of the open profile; nil when no profile is open or it gives no save.
    static func gather(manager: OCTManager, choice: Choice, store: AirLocalStore = .shared, now: Date = Date()) -> Snapshot? {
        guard let save = manager.plainToxSaveData?(), save.starts(with: ProfileBackup.saveHeader) else {
            return nil
        }
        var snapshot = Snapshot()
        snapshot.save = save
        snapshot.madeMs = ProfileBackup.milliseconds(now.timeIntervalSince1970)
        snapshot.app = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "ios"
        let name = manager.user.userName() ?? "" // names: raw (the backup keeps a name as it is stored, NAMES.md §5.4)
        snapshot.name = String(name.utf8.prefix(ProfileBackup.nameMaxBytes)) ?? ""
        snapshot.avatar = manager.user.userAvatar()
        snapshot.blocked = store.blockedKeys.map { $0.uppercased() }.filter(ProfileBackup.isKey)
        snapshot.autoDeleteDefault = manager.chats.autoDelete?.defaultPeriod ?? 0
        // KHANDAQ (task 32, docs/COMMUNITY-HINT.md rule 9): Got it on the card of Khandaq Community.
        snapshot.communityHintSeen = store.communityHintSeen
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9 rule 1): the setting, only once the profile changed it.
        snapshot.onlineSeenBy = onlineSeenBy(of: manager.user)
        gatherAppearance(into: &snapshot, choice: choice)

        let pins = ChatPinsStore.current
        let objects = manager.objects
        var hiddenLeft = store.hiddenMemberKeys.map { $0.uppercased() }.filter(ProfileBackup.isKey)
        var firstGroup: Int?
        let chats = objects.chats().sortedResultsUsingProperty("lastActivityDateInterval", ascending: false).allObjects()
        var savedTaken = false
        for chat in chats where !chat.isInvalidated {
            guard var made = chatSnapshot(chat, manager: manager, store: store, pins: pins, choice: choice, now: now) else {
                continue
            }
            if made.kind == .saved {
                guard !savedTaken else {
                    continue
                }
                savedTaken = true
            }
            if made.kind == .group {
                // A hidden member goes into the first group whose history names them; the rest into the first group.
                let authors = Set(made.rows.compactMap { $0.author })
                let hidden = hiddenLeft.filter { authors.contains($0) }
                hiddenLeft.removeAll { hidden.contains($0) }
                if !hidden.isEmpty {
                    made.header["hidden"] = .array(hidden.map { .string($0) })
                }
                if firstGroup == nil {
                    firstGroup = snapshot.chats.count
                }
            }
            snapshot.chats.append(made)
        }
        if let first = firstGroup, !hiddenLeft.isEmpty {
            var hidden = snapshot.chats[first].header["hidden"].flatMap { value -> [String]? in
                if case .array(let items) = value {
                    return items.compactMap { $0.string }
                }
                return nil
            } ?? []
            for key in hiddenLeft where hidden.count < ProfileBackup.hiddenMax && !hidden.contains(key) {
                hidden.append(key)
            }
            snapshot.chats[first].header["hidden"] = .array(hidden.map { .string($0) })
        }
        return snapshot
    }

    /// The look (with its photo when ticked) and the per-chat map with the photos it names.
    private static func gatherAppearance(into snapshot: inout Snapshot, choice: Choice) {
        guard let document = ThemeAppearance.storedDocument else {
            return
        }
        let photo = choice.includePhotos ? AirAppearanceExport.photo() : nil
        snapshot.appearance = AirAppearanceExport.fileBytes(includePhoto: photo != nil)
            ?? AirAppearanceExport.fileBytes(includePhoto: false)
        guard let chats = document["chats"] as? [String: Any] else {
            return
        }
        var looks = KQJSONObject()
        for key in chats.keys.sorted() {
            let upper = key.uppercased()
            guard ProfileBackup.isKey(upper), let entry = KQJSON.of(chats[key]), entry.object != nil else {
                continue
            }
            looks[upper] = entry
            if choice.includePhotos, let folder = ChatWallpaperPhotos.folder,
               let object = chats[key] as? [String: Any], object["kind"] as? String == "photo",
               let id = object["photo"] as? String, !id.isEmpty {
                let path = ChatWallpaperPhotos.file(of: id, in: folder).path
                if FileManager.default.fileExists(atPath: path) {
                    snapshot.chatPhotos[upper] = path
                }
            }
        }
        snapshot.chatLooks = looks
    }

    /// The header and rows of a chat; nil for a chat the backup has no place for (a person without a contact, a group
    /// without its chat id).
    private static func chatSnapshot(_ chat: OCTChat, manager: OCTManager, store: AirLocalStore,
                                     pins: ChatPinsStore.Pins, choice: Choice, now: Date) -> Chat? {
        let kind: ProfileBackup.ChatKind
        var header = KQJSONObject()
        var friend: OCTFriend?
        if chat.isSavedMessages {
            kind = .saved
            header["chat"] = .string("saved")
        } else if chat.isGroup {
            guard let id = chat.groupChatIdHex?.uppercased(), ProfileBackup.isKey(id) else {
                return nil
            }
            kind = .group
            header["chat"] = .string("group")
            header["key"] = .string(id)
            if let name = chat.groupName {
                header["name"] = .string(String(name.utf8.prefix(ProfileBackup.nameMaxBytes)) ?? "")
            }
        } else {
            guard let contact = chat.friends.lastObject() as? OCTFriend, !contact.isInvalidated else {
                return nil
            }
            let key = contact.publicKey.uppercased()
            guard ProfileBackup.isKey(key) else {
                return nil
            }
            friend = contact
            kind = .person
            header["chat"] = .string("person")
            header["key"] = .string(key)
            // iOS keeps the name the person gave a contact as its nickname; one equal to the contact's own name is none.
            let alias = contact.nickname // names: raw (the backup keeps a name as it is stored)
            if !alias.isEmpty, alias != contact.name, alias.utf8.count <= ProfileBackup.nameMaxBytes { // names: raw (compared only)
                header["alias"] = .string(alias)
            }
            if let verified = store.verifiedAt(publicKey: key) {
                header["verified"] = ProfileBackup.integer(ProfileBackup.milliseconds(verified.timeIntervalSince1970))
            }
        }
        if kind != .saved {
            let until = ChatNotifications.mutedUntil(of: chat, store: store)
            if ChatMute.isForever(until) {
                header["muted"] = ProfileBackup.integer(-1)
            } else if until > Int64(now.timeIntervalSince1970) {
                header["muted"] = ProfileBackup.integer(until * 1000)
            }
            if let key = ChatNotifications.key(of: chat) {
                let sound = store.chatSound(chatKey: key)
                if !sound.isEmpty, sound.utf8.count <= ProfileBackup.soundMaxBytes {
                    header["sound"] = .string(sound)
                }
            }
            if ChatFavoritesStore.isFavorite(chat: chat) {
                header["favourite"] = .bool(true)
            }
        }
        if pins.order(of: chat) != nil {
            header["pinned"] = .bool(true)
        }
        if let draft = chat.enteredText, !draft.isEmpty, draft.utf8.count <= ProfileBackup.textMaxBytes {
            header["draft"] = .string(draft)
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the chat's timer with the changes kept, our own in a group.
        if let book = manager.chats.autoDelete {
            if kind == .person, let key = header["key"]?.string,
               let line = ProfileBackup.autoDeleteLine(of: book.held(friendKey: key), friendKey: key) {
                header["autoDelete"] = line
            }
            if kind == .group {
                let own = book.ownPeriod(in: chat)
                if own > 0 {
                    header["autoDeleteOwn"] = ProfileBackup.integer(own)
                }
            }
        }
        var made = Chat(header: header, kind: kind, rows: [])
        let pinned = Set(ChatPinStore.pins(forChat: chat.uniqueIdentifier))
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier)
        let messages = manager.objects.messages(predicate: predicate)
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))
        var last: Int64 = 0
        // KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): the rows of the history that stand where they came, each with
        // the time it says, go in by that time once the others are in.
        var byTime: [(row: ProfileBackupRow, file: FileRef?)] = []
        for message in messages.allObjects() where !message.isInvalidated {
            // KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): a backup never holds a message that has ended.
            guard let plain = ProfileBackupExport.row(of: message, chat: chat, kind: kind, friend: friend, manager: manager),
                  var row = withAutoDeleteEnd(plain, expiresMs: message.autoDeleteExpires, kind: kind, now: now) else {
                continue
            }
            row.pinned = pinned.contains(message.uniqueIdentifier)
            var file: FileRef?
            if choice.includeFiles, case .file = row.content, let messageFile = message.messageFile,
               messageFile.fileType == .ready, let path = messageFile.filePath(), let size = fileSize(path), size > 0 {
                file = FileRef(path: path, size: size)
            }
            if ChatListContent.standsWhereItCame(message) {
                byTime.append((row, file))
                continue
            }
            // The lines go in the order of their time: a row Realm sorts before an earlier one keeps the later time.
            row.timeMs = max(row.timeMs, last)
            last = row.timeMs
            if let file = file {
                made.files[made.rows.count] = file
            }
            made.rows.append(row)
        }
        insertByTime(byTime, into: &made)
        if kind != .saved {
            appendNotSent(store.failedSends(chatId: chat.uniqueIdentifier), to: &made)
        }
        return made
    }

    /// KHANDAQ (task 31, docs/AUTO-DELETE.md 8.3): the row with the end of its message, `expiresMs` (0: none; never in
    /// Saved Messages); nil when that end has passed by `now`, as a backup never holds a message that has ended.
    static func withAutoDeleteEnd(_ row: ProfileBackupRow, expiresMs: Int64, kind: ProfileBackup.ChatKind,
                                  now: Date) -> ProfileBackupRow? {
        guard OCTAutoDelete.keeps(expiresMs: expiresMs, nowMs: Int64(now.timeIntervalSince1970 * 1000)) else {
            return nil
        }
        var row = row
        if kind != .saved, expiresMs > 0 {
            row.expiresMs = expiresMs
        }
        return row
    }

    /// KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): `entries`, in the order of the log, into the lines of `chat`,
    /// which are in the order of their times: each by its time, after the lines of the same time, a file with its file.
    /// Those of the same time keep the order given.
    static func insertByTime(_ entries: [(row: ProfileBackupRow, file: FileRef?)], into chat: inout Chat) {
        guard !entries.isEmpty else {
            return
        }
        let sorted = entries.enumerated().sorted { one, other in
            return one.element.row.timeMs != other.element.row.timeMs
                ? one.element.row.timeMs < other.element.row.timeMs : one.offset < other.offset
        }.map { $0.element }
        var rows: [ProfileBackupRow] = []
        var files: [Int: FileRef] = [:]
        rows.reserveCapacity(chat.rows.count + sorted.count)
        var next = 0
        func take(_ row: ProfileBackupRow, _ file: FileRef?) {
            if let file = file {
                files[rows.count] = file
            }
            rows.append(row)
        }
        for (index, line) in chat.rows.enumerated() {
            while next < sorted.count, sorted[next].row.timeMs < line.timeMs {
                take(sorted[next].row, sorted[next].file)
                next += 1
            }
            take(line, chat.files[index])
        }
        for entry in sorted[next...] {
            take(entry.row, entry.file)
        }
        chat.rows = rows
        chat.files = files
    }

    /// The texts the network refused, which wait in air-local.json with Send again: lines of ours that were not sent
    /// ("unsent"), each in its place by its time.
    static func appendNotSent(_ sends: [AirFailedSend], to chat: inout Chat) {
        guard !sends.isEmpty else {
            return
        }
        var entries: [(row: ProfileBackupRow, file: FileRef?)] = chat.rows.enumerated().map { ($0.element, chat.files[$0.offset]) }
        for send in sends where !send.text.isEmpty && send.text.utf8.count <= ProfileBackup.textMaxBytes {
            var row = ProfileBackupRow(content: .text(send.text, action: false),
                                       timeMs: ProfileBackup.milliseconds(send.date.timeIntervalSince1970), ours: true)
            row.state = "unsent"
            let at = entries.firstIndex { $0.row.timeMs > row.timeMs } ?? entries.count
            entries.insert((row, nil), at: at)
        }
        chat.rows = entries.map { $0.row }
        chat.files = [:]
        for (index, entry) in entries.enumerated() {
            if let file = entry.file {
                chat.files[index] = file
            }
        }
    }

    /// The row of a message of Realm; nil for what the backup leaves out (a system line, a row of theirs without its
    /// author's key, an empty text, a row from a push).
    static func row(of message: OCTMessageAbstract, chat: OCTChat, kind: ProfileBackup.ChatKind, friend: OCTFriend?,
                    manager: OCTManager) -> ProfileBackupRow? {
        guard !message.groupSystemMessage else {
            return nil
        }
        // KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a row from a push is what a push said
        // of a text still to come, not the text: a backup never holds it, as on Android (AndroidBackupSource).
        guard (message.messageText?.pushRow ?? 0) == 0 else {
            return nil
        }
        let ours = kind == .saved || message.isOutgoing()
        // KHANDAQ (GRP-16, docs/PROFILE-BACKUP.md 4.7): a row of the history that stands where it came goes with the
        // time it says, as on Android and the desktop; any other with the time it stands at.
        let seconds = ChatListContent.standsWhereItCame(message) ? message.dateInterval
            : (message.sortTimestamp > 0 ? message.sortTimestamp : message.dateInterval)
        let timeMs = ProfileBackup.milliseconds(seconds)
        var author: String?
        if !ours {
            switch kind {
                case .person:
                    author = friend?.publicKey.uppercased()
                case .group:
                    author = (message.messageText?.groupSenderPubkey ?? message.messageFile?.groupSenderPubkey)?.uppercased()
                case .saved:
                    author = nil
            }
            guard let key = author, ProfileBackup.isKey(key) else {
                return nil
            }
        }
        let content: ProfileBackupRow.Content
        var delivered = false
        if let text = message.messageText {
            guard let words = text.text, !words.isEmpty, words.utf8.count <= ProfileBackup.textMaxBytes else {
                return nil
            }
            content = .text(words, action: text.type == .action)
            delivered = text.isDelivered
        } else if let file = message.messageFile {
            let name = (file.fileName?.isEmpty == false ? file.fileName : nil) ?? "file"
            let id = lineFileId(of: message, file: file)
            let reply = file.replyHeader.flatMap { $0.utf8.count <= ProfileBackup.textMaxBytes ? $0 : nil }
            content = .file(name: String(name.utf8.prefix(ProfileBackup.nameMaxBytes)) ?? "file",
                            size: max(0, Int64(file.fileSize)), id: id, sha256: nil, reply: reply)
            delivered = file.isDelivered || file.fileType == .ready
        } else if let call = message.messageCall {
            guard kind == .person else {
                return nil
            }
            content = .call(seconds: max(0, Int64(call.callDuration.rounded())), answered: call.callEvent == .answered)
        } else {
            return nil
        }
        var row = ProfileBackupRow(content: content, timeMs: timeMs, ours: ours, author: ours ? nil : author)
        let isCall: Bool
        if case .call = content {
            isCall = true
        } else {
            isCall = false
        }
        if kind == .group {
            let name = message.messageText?.groupPeerName ?? message.messageFile?.groupPeerName
            row.name = name.map { String($0.utf8.prefix(ProfileBackup.nameMaxBytes)) ?? "" }
            if message.groupPrivateMessage, let peer = message.groupPrivatePeerPubkey?.uppercased(), ProfileBackup.isKey(peer) {
                row.privatePeer = peer
            }
            if !ours, message.groupHistorySync {
                row.synced = true
                row.unconfirmed = !manager.groups.isGroupMessageAttributable(message, in: chat)
            }
            if case .text = content, let text = message.messageText, text.messageId != 0 {
                row.gid = String(format: "%08X", UInt32(truncatingIfNeeded: text.messageId))
            }
        }
        if kind == .person, case .text = content, let v3 = message.messageText?.msgv3HashHex?.uppercased(), ProfileBackup.isKey(v3) {
            row.v3 = v3
        }
        if ours, kind != .saved, !isCall {
            if message.groupPendingSend {
                row.state = "unsent"
            } else if kind == .group {
                row.state = "delivered"
            } else if delivered {
                let seen = friend?.seenWatermark ?? 0
                row.state = seen > 0 && seconds <= seen ? "read" : "delivered"
            } else {
                row.state = "sent"
            }
        }
        if case .text = content, message.edited, message.editedTimestamp > 0 {
            row.editedMs = ProfileBackup.milliseconds(message.editedTimestamp)
        }
        if case .text = content, message.isCaption {
            row.caption = true
        }
        if !isCall {
            row.reactions = ProfileBackup.reactions(fromStored: message.reactionsJSON)
        }
        // KHANDAQ (GRP-24, docs/PROFILE-BACKUP.md 4.7): a file of a member keeps when it said it was sent (tssent); its t
        // is when it came, where it stands.
        if kind == .group, !ours, case .file = content, message.tssent > 0 {
            row.sentAtMs = ProfileBackup.milliseconds(message.tssent)
        }
        // KHANDAQ (MSG-35, docs/PROFILE-BACKUP.md 4.7): a text of a member keeps when it was written (tssent, set only by
        // its author's 02 69); its t is when it came, where it stands.
        if kind == .group, !ours, case .text = content, message.tssent > 0 {
            row.writtenMs = ProfileBackup.milliseconds(message.tssent)
        }
        // KHANDAQ (GRP-37 level 2, docs/PROFILE-BACKUP.md 4.7): while the switch of the fields is on, the way of the
        // caption of a file of ours and the file a row of such a caption names.
        if kind == .group, ours, manager.groups.groupCaptionFieldsSend {
            fillCaptionWay(of: message, into: &row)
        }
        return row
    }

    private static func fileSize(_ path: String) -> Int64? {
        guard let attributes = try? FileManager.default.attributesOfItem(atPath: path),
              let size = attributes[.size] as? NSNumber else {
            return nil
        }
        return size.int64Value
    }

    /// A file id for a row that keeps none (rows older than the id): 32 bytes of SHA-256 over its row's identifier and
    /// name, the same on every export of the same row.
    private static func stableFileId(of message: OCTMessageAbstract, name: String) -> String {
        let digest = SHA256.hash(data: Data((message.uniqueIdentifier + "|" + name).utf8))
        return ProfileBackup.hexUpper(Data(digest))
    }

    /// The id of the line of the file of `message`, `file` its file: its Tox id where it keeps one, else stableFileId.
    private static func lineFileId(of message: OCTMessageAbstract, file: OCTMessageFile) -> String {
        let name = (file.fileName?.isEmpty == false ? file.fileName : nil) ?? "file"
        return file.fileIdHex.map { $0.uppercased() }.flatMap { ProfileBackup.isKey($0) ? $0 : nil }
            ?? stableFileId(of: message, name: name)
    }

    /// KHANDAQ (GRP-37 level 2, docs/PROFILE-BACKUP.md 4.7): on `row`, the line of our `message` of a group, the way of
    /// the caption of its file, "" or the hash its row keeps (never the bytes kept for the fields, which are in no
    /// backup); or, on a row of such a caption that never went as a text and does not wait to go, the id of the line of
    /// its file of ours (lineFileId). Nothing for a way of another length, a file gone or a member's.
    private static func fillCaptionWay(of message: OCTMessageAbstract, into row: inout ProfileBackupRow) {
        if let file = message.messageFile {
            if let tail = file.beginCaptionTail, tail.isEmpty || tail.count == 32 {
                row.captionWay = tail.isEmpty ? "" : ProfileBackup.hexUpper(tail)
            }
            return
        }
        guard message.messageText != nil, row.gid == nil, !message.groupPendingSend,
              let fileRow = BeginCaptionRows.file(of: message), fileRow.isOutgoing(), let file = fileRow.messageFile else {
            return
        }
        row.captionOf = lineFileId(of: fileRow, file: file)
    }
}
