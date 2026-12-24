// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// The chats of the UI tests' mock profile. Sending stores the message as objcTox does: with the person
/// online it is sent at once and delivered a moment later; offline it waits in transit (message id -1).
/// With the DEMO_RETURN launch argument, a message to the offline demo contact brings them online a few
/// seconds later, so the tray can be seen emptying into the log. With DEMO_CONNECTING, Bilal writes a
/// few seconds after "Connect again" has found the network, so a walk sees the band of a message (E22).
class OCTSubmanagerChatsMock: NSObject, OCTSubmanagerChats {
    private let realm: RLMRealm?
    private let demoReturn = ProcessInfo.processInfo.arguments.contains("DEMO_RETURN")
    private var nextMessageId: OCTToxMessageId = 100
    private var returnScheduled = false
    private var reconnectObserver: NSObjectProtocol?

    init(realm: RLMRealm? = nil) {
        self.realm = realm
        super.init()

        if ProcessInfo.processInfo.arguments.contains("DEMO_CONNECTING") {
            reconnectObserver = NotificationCenter.default.addObserver(forName: .khandaqManualReconnectRequested, object: nil, queue: .main) { [weak self] note in
                guard (note.object as? ReconnectBackoffCoordinator.Reason) == .manual else {
                    return
                }
                DispatchQueue.main.asyncAfter(deadline: .now() + 6) { [weak self] in
                    self?.receiveDemoMessage(from: OCTManagerMock.demoBilalKey, text: OCTManagerMock.storeText("demo_s3_band_message"))
                }
            }
        }
    }

    deinit {
        if let observer = reconnectObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    func tickDeliveryWatchdog() {
        // nop
    }

    /// KHANDAQ (13.12.2026, MSG-03): a text still waiting (message id -1, no receipt) changes where it waits.
    func changeQueuedText(_ message: OCTMessageAbstract, toText text: String, completion: @escaping (Bool) -> Void) {
        guard !message.isInvalidated, let messageText = message.messageText, !messageText.isDelivered,
              messageText.messageId == -1 else {
            completion(false)
            return
        }
        if let realm = realm, message.realm != nil {
            realm.beginWriteTransaction()
            messageText.text = text
            try? realm.commitWriteTransaction()
        }
        else {
            messageText.text = text
        }
        completion(true)
    }

    var groupHiddenMemberKeys: (() -> [String])?

    func isGroupMemberHidden(_ memberPublicKeyHex: String?) -> Bool {
        guard let key = memberPublicKeyHex, let keys = groupHiddenMemberKeys?() else {
            return false
        }
        return keys.contains { $0.caseInsensitiveCompare(key) == .orderedSame }
    }

    /// KHANDAQ (task 50): the demo world keeps every text whole.
    var partsOfLongText: ((String) -> [String])?

    func tickDeliveryWatchdogForMsgV3Friends() {
        // nop
    }

    func getOrCreateChat(with friend: OCTFriend!) -> OCTChat! {
        if let realm = realm, let friend = friend,
           let chat = OCTChat.objects(in: realm, with: NSPredicate(format: "ANY friends == %@", friend)).firstObject() as? OCTChat {
            return chat
        }
        return OCTChat()
    }

    func sendOwnPush() {
        // nop
    }

    func broadcastOwnPushURLToConnectedFriends() {
        // nop
    }

    func deleteMessage(forBoth message: OCTMessageAbstract!) {
        guard let realm = realm, let message = message, !message.isInvalidated else {
            return
        }
        realm.beginWriteTransaction()
        if let text = message.messageText {
            realm.delete(text)
        }
        realm.delete(message)
        try? realm.commitWriteTransaction()
    }

    func toggleReaction(onMessage message: OCTMessageAbstract!, emoji: String!) {
        // KHANDAQ (20.12.2026, the promo films): with DEMO_PROMO the demo world keeps our reaction on the message as
        // objcTox does (toggleReactionOnMessage): one of ours, another emoji in its place, the same one again takes it
        // back. Without it, nothing.
        guard ProcessInfo.processInfo.arguments.contains("DEMO_PROMO"), let realm = realm,
              let message = message, !message.isInvalidated, let emoji = emoji, !emoji.isEmpty else {
            return
        }
        let own = ChatReactionsFormat.ownActor
        var entries: [[String: Any]] = []
        if let data = message.reactionsJSON?.data(using: .utf8),
           let read = (try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] {
            entries = read
        }
        let hadIt = entries.contains { ($0["e"] as? String) == emoji && (($0["p"] as? [String]) ?? []).contains(own) }
        var kept: [[String: Any]] = []
        for entry in entries {
            let actors = ((entry["p"] as? [String]) ?? []).filter { $0 != own }
            if !actors.isEmpty, let shown = entry["e"] as? String {
                kept.append(["e": shown, "p": actors])
            }
        }
        if !hadIt {
            if let index = kept.firstIndex(where: { ($0["e"] as? String) == emoji }) {
                kept[index]["p"] = ((kept[index]["p"] as? [String]) ?? []) + [own]
            }
            else {
                kept.append(["e": emoji, "p": [own]])
            }
        }
        var json: String?
        if !kept.isEmpty, let data = try? JSONSerialization.data(withJSONObject: kept) {
            json = String(data: data, encoding: .utf8)
        }
        realm.beginWriteTransaction()
        message.reactionsJSON = json
        try? realm.commitWriteTransaction()
    }

    func removeMessages(_ messages: [OCTMessageAbstract]!) {
        // nop
    }

    func deletedReplyTargets(in chat: OCTChat!) -> [String]! {
        // The demo world deletes no message a reply quotes.
        return []
    }

    func editMessage(_ message: OCTMessageAbstract!, newText: String!) {
        guard let realm = realm, let message = message, !message.isInvalidated, message.messageText != nil,
              let newText = newText else {
            return
        }
        realm.beginWriteTransaction()
        message.applyEdit(withText: newText, editedAt: Date().timeIntervalSince1970)
        try? realm.commitWriteTransaction()
    }

    func removeAllMessages(in chat: OCTChat!, removeChat: Bool) {
        // The demo world forgets a removed contact's conversation, as the real store does.
        guard let realm = realm, let chat = chat, !chat.isInvalidated else {
            return
        }
        let messages = OCTMessageAbstract.objects(in: realm, with: NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier))
        realm.beginWriteTransaction()
        realm.deleteObjects(messages)
        if removeChat {
            realm.delete(chat)
        }
        try? realm.commitWriteTransaction()
    }

    public func sendMessagePush(to chat: OCTChat!)
    {
       // nop
    }

    func startWakingForCall(in chat: OCTChat!) {
    }

    func stopWakingForCall(in chat: OCTChat!) {
    }

    func wakeForCall(in chat: OCTChat!) {
    }

    func canWake(_ friend: OCTFriend!) -> Bool {
        return false
    }

    func friendHasWakeAddress(_ friend: OCTFriend!) -> Bool {
        return false
    }

    func triggerWakePush(for chat: OCTChat!) {
        // nop
    }

    public func sendMessage(to chat: OCTChat!,
            text: String!,
            type: OCTToxMessageType,
            successBlock userSuccessBlock: ((OCTMessageAbstract?) -> Void)!,
            failureBlock userFailureBlock: ((Error?) -> Void)!) {
        guard let realm = realm, let chat = chat, !chat.isInvalidated, let text = text else {
            return
        }
        let friend = chat.friends.firstObject() as? OCTFriend
        let online = friend?.isConnected ?? false
        let now = Date().timeIntervalSince1970

        let messageText = OCTMessageText()
        messageText.text = text
        messageText.type = type
        messageText.isDelivered = false
        messageText.messageId = online ? takeMessageId() : -1
        messageText.msgv3HashHex = OCTManagerMock.demoMessageHash()

        let message = OCTMessageAbstract()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = now
        message.sortTimestamp = now
        message.tssent = now
        message.messageText = messageText

        realm.beginWriteTransaction()
        realm.add(message)
        chat.lastMessage = message
        chat.lastActivityDateInterval = now
        try? realm.commitWriteTransaction()

        userSuccessBlock?(message)

        let messageId: String = message.uniqueIdentifier
        if online {
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) { [weak self] in
                self?.markDelivered([messageId])
            }
        }
        else if demoReturn, let friend = friend, friend.publicKey == OCTManagerMock.demoYusufKey {
            scheduleReturn(of: friend, chat: chat)
        }
    }

    /// KHANDAQ (media albums): the captions of albums asked to go, with their msgV3 ids, in order.
    private(set) var sentAlbumCaptions: [(text: String, messageIdHex: String)] = []

    /// KHANDAQ (media albums): stored as sendMessage stores a text, with the caption tag as its msgV3 id.
    func sendAlbumCaption(to chat: OCTChat!,
                          text: String!,
                          messageIdHex: String!,
                          successBlock userSuccessBlock: ((OCTMessageAbstract?) -> Void)!,
                          failureBlock userFailureBlock: ((Error?) -> Void)!) {
        sentAlbumCaptions.append((text: text ?? "", messageIdHex: messageIdHex ?? ""))
        sendMessage(to: chat, text: text, type: .normal, successBlock: { [weak self] message in
            if let message = message, let id = messageIdHex, let realm = self?.realm {
                realm.beginWriteTransaction()
                message.messageText?.msgv3HashHex = id
                try? realm.commitWriteTransaction()
            }
            userSuccessBlock?(message)
        }, failureBlock: userFailureBlock)
    }

    /// The parts of one long text, each stored as sendMessage stores a text.
    func sendMessageParts(to chat: OCTChat!,
                          parts: [String]!,
                          type: OCTToxMessageType,
                          successBlock userSuccessBlock: ((OCTMessageAbstract?, Int) -> Void)!,
                          failureBlock userFailureBlock: ((Error?, Int) -> Void)!) {
        for (index, part) in (parts ?? []).enumerated() {
            sendMessage(to: chat, text: part, type: type, successBlock: { message in
                userSuccessBlock?(message, index)
            }, failureBlock: { error in
                userFailureBlock?(error, index)
            })
        }
    }

    func setIsTyping(_ isTyping: Bool, in chat: OCTChat!) throws {
        // nop
    }

    func reportSeen(in chat: OCTChat!) {
        // nop: the people of the mock profile take no read receipts.
    }

    func setSendsSeenReceipts(_ sends: Bool) {
        // nop: nothing is sent from the mock profile.
    }

    /// The moments the tests give, by the message's id: the people of the mock profile send no receipts.
    var seenDates: [String: Date] = [:]
    var deliveredDates: [String: Date] = [:]

    func seenDate(ofMessage message: OCTMessageAbstract!) -> Date! {
        return message?.uniqueIdentifier.flatMap { seenDates[$0] }
    }

    func deliveredDate(ofMessage message: OCTMessageAbstract!) -> Date! {
        return message?.uniqueIdentifier.flatMap { deliveredDates[$0] }
    }

    /// A message from the demo contact with `key`, arriving now as objcTox stores one.
    private func receiveDemoMessage(from key: String, text: String) {
        guard let realm = realm,
              let friend = OCTFriend.objects(in: realm, with: NSPredicate(format: "publicKey == %@", key)).firstObject() as? OCTFriend,
              let chat = OCTChat.objects(in: realm, with: NSPredicate(format: "ANY friends == %@", friend)).firstObject() as? OCTChat else {
            return
        }
        let now = Date().timeIntervalSince1970

        let messageText = OCTMessageText()
        messageText.text = text
        messageText.isDelivered = true
        messageText.msgv3HashHex = OCTManagerMock.demoMessageHash()

        let message = OCTMessageAbstract()
        message.senderUniqueIdentifier = friend.uniqueIdentifier
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = now
        message.sortTimestamp = now
        message.tssent = now
        message.messageText = messageText

        realm.beginWriteTransaction()
        realm.add(message)
        chat.lastMessage = message
        chat.lastActivityDateInterval = now
        try? realm.commitWriteTransaction()
    }

    private func takeMessageId() -> OCTToxMessageId {
        nextMessageId += 1
        return nextMessageId
    }

    private func markDelivered(_ ids: [String]) {
        guard let realm = realm else {
            return
        }
        realm.beginWriteTransaction()
        for id in ids {
            guard let message = OCTMessageAbstract.object(in: realm, forPrimaryKey: id), let text = message.messageText else {
                continue
            }
            if text.messageId < 0 {
                text.messageId = takeMessageId()
            }
            text.isDelivered = true
        }
        try? realm.commitWriteTransaction()
    }

    private func markFilesSent(_ ids: [String]) {
        guard let realm = realm, !ids.isEmpty else {
            return
        }
        realm.beginWriteTransaction()
        for id in ids {
            if let file = OCTMessageAbstract.object(in: realm, forPrimaryKey: id)?.messageFile {
                file.fileType = .ready
                file.isDelivered = true
            }
        }
        try? realm.commitWriteTransaction()
    }

    /// The person comes online four seconds later; objcTox then sends everything that waited (one
    /// check each), and the receipts follow (two checks). A file that waited goes through by then too.
    private func scheduleReturn(of friend: OCTFriend, chat: OCTChat) {
        guard !returnScheduled, let realm = realm else {
            return
        }
        returnScheduled = true
        let chatId: String = chat.uniqueIdentifier
        let friendId: String = friend.uniqueIdentifier
        DispatchQueue.main.asyncAfter(deadline: .now() + 4) { [weak self] in
            guard let self = self, let friend = OCTFriend.object(in: realm, forPrimaryKey: friendId) else {
                return
            }
            realm.beginWriteTransaction()
            friend.connectionStatus = .UDP
            friend.isConnected = true
            friend.lastSeenOnlineInterval = Date().timeIntervalSince1970
            try? realm.commitWriteTransaction()

            let waiting = OCTMessageAbstract.objects(in: realm, with: NSPredicate(
                    format: "chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil AND messageText != nil AND messageText.isDelivered == NO",
                    chatId))
            var ids: [String] = []
            for index in 0..<waiting.count {
                if let message = waiting.object(at: index) as? OCTMessageAbstract {
                    ids.append(message.uniqueIdentifier)
                }
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { [weak self] in
                guard let self = self else {
                    return
                }
                realm.beginWriteTransaction()
                for id in ids {
                    if let text = OCTMessageAbstract.object(in: realm, forPrimaryKey: id)?.messageText, text.messageId < 0 {
                        text.messageId = self.takeMessageId()
                    }
                }
                try? realm.commitWriteTransaction()
            }
            let files = OCTMessageAbstract.objects(in: realm, with: NSPredicate(
                    format: "chatUniqueIdentifier == %@ AND senderUniqueIdentifier == nil AND messageFile != nil AND messageFile.fileType == %d",
                    chatId, OCTMessageFileType.waitingConfirmation.rawValue))
            var fileIds: [String] = []
            for index in 0..<files.count {
                if let message = files.object(at: index) as? OCTMessageAbstract {
                    fileIds.append(message.uniqueIdentifier)
                }
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 2.0) { [weak self] in
                self?.markDelivered(ids)
                self?.markFilesSent(fileIds)
            }
        }
    }
}
