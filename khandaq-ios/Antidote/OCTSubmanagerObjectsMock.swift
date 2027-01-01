// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation
    
class OCTSubmanagerObjectsMock: NSObject, OCTSubmanagerObjects {
    var genericSettingsData: Data? = nil
    let realm: RLMRealm 

    init(realm: RLMRealm) {
        self.realm = realm

        super.init()
    }
    
    func objects(for type: OCTFetchRequestType, predicate: NSPredicate!) -> RLMResults<AnyObject>! {
        switch type {
            case .friend:
                return OCTFriend.objects(in: realm, with: predicate)
            case .friendRequest:
                return OCTFriendRequest.objects(in: realm, with: predicate)
            case .chat:
                return OCTChat.objects(in: realm, with: predicate)
            case .call:
                return OCTCall.objects(in: realm, with: predicate)
            case .messageAbstract:
                return OCTMessageAbstract.objects(in: realm, with: predicate)
            case .groupPeer:
                return OCTGroupPeer.objects(in: realm, with: predicate)
            case .chatBadge:
                return OCTChatBadge.objects(in: realm, with: predicate)
        }
    }
    
    func object(withUniqueIdentifier uniqueIdentifier: String!, for type: OCTFetchRequestType) -> OCTObject! {
        switch type {
            case .friend:
                return OCTFriend.object(in: realm, forPrimaryKey: uniqueIdentifier)
            case .friendRequest:
                return OCTFriendRequest.object(in: realm, forPrimaryKey: uniqueIdentifier)
            case .chat:
                return OCTChat.object(in: realm, forPrimaryKey: uniqueIdentifier)
            case .call:
                return OCTCall.object(in: realm, forPrimaryKey: uniqueIdentifier)
            case .messageAbstract:
                return OCTMessageAbstract.object(in: realm, forPrimaryKey: uniqueIdentifier)
            case .groupPeer:
                return OCTGroupPeer.object(in: realm, forPrimaryKey: uniqueIdentifier)
            case .chatBadge:
                return OCTChatBadge.object(in: realm, forPrimaryKey: uniqueIdentifier)
        }
    }

    /// KHANDAQ (task 19 B): as OCTRealmManager does, in this realm.
    func removeChatBadges(ofActor actor: String!) {
        let gone = OCTChatBadge.objects(in: realm, with: NSPredicate(format: "actor ==[c] %@", actor ?? ""))
        guard gone.count > 0 else {
            return
        }
        realm.beginWriteTransaction()
        realm.deleteObjects(gone)
        try? realm.commitWriteTransaction()
    }

    /// KHANDAQ (task 19 B): as OCTRealmManager does, in this realm.
    func removeChatBadgesInChat(withUniqueIdentifier chatUniqueIdentifier: String!,
                                messageUniqueIdentifiers: [String]?,
                                kind: Int) {
        var parts = [NSPredicate(format: "chatUniqueIdentifier == %@", chatUniqueIdentifier)]
        if let ids = messageUniqueIdentifiers {
            parts.append(NSPredicate(format: "messageUniqueIdentifier IN %@", ids))
        }
        if kind != 0 {
            parts.append(NSPredicate(format: "kind == %ld", kind))
        }
        let gone = OCTChatBadge.objects(in: realm, with: NSCompoundPredicate(andPredicateWithSubpredicates: parts))
        guard gone.count > 0 else {
            return
        }
        realm.beginWriteTransaction()
        realm.deleteObjects(gone)
        try? realm.commitWriteTransaction()
    }
    
    func change(_ friend: OCTFriend!, nickname: String!) {
        // nop
    }
    
    func change(_ chat: OCTChat!, enteredText: String!) {
        // nop
    }
    
    func change(_ chat: OCTChat!, lastReadDateInterval: TimeInterval) {
        // nop
    }

    func setGroupShowSystemMessages(_ enabled: Bool) {
        // nop
    }

    func getOrCreateSavedMessagesChat() -> OCTChat! {
        if let chat = OCTChat.objects(in: realm, with: NSPredicate(format: "isSavedMessages == YES")).firstObject() as? OCTChat {
            return chat
        }
        let chat = OCTChat()
        chat.isSavedMessages = true
        chat.lastActivityDateInterval = Date().timeIntervalSince1970
        realm.beginWriteTransaction()
        realm.add(chat)
        try? realm.commitWriteTransaction()
        return chat
    }

    /// A note "For yourself", stored as objcTox stores it: delivered, never sent anywhere.
    func addSavedTextMessage(_ text: String!, to chat: OCTChat!) -> OCTMessageAbstract! {
        guard let chat = chat, !chat.isInvalidated else {
            return nil
        }
        let now = Date().timeIntervalSince1970
        let messageText = OCTMessageText()
        messageText.text = text ?? ""
        messageText.isDelivered = true

        let message = OCTMessageAbstract()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = now
        message.sortTimestamp = now
        message.messageText = messageText

        realm.beginWriteTransaction()
        realm.add(message)
        chat.lastMessage = message
        chat.lastActivityDateInterval = now
        chat.lastReadDateInterval = now
        try? realm.commitWriteTransaction()
        return message
    }

    /// KHANDAQ (16.12.2026): a note kept under a msgV3 id, as objcTox keeps it: only an id of 64 hex digits.
    func addSavedTextMessage(_ text: String!, msgv3HashHex: String?, to chat: OCTChat!) -> OCTMessageAbstract! {
        guard let message = addSavedTextMessage(text, to: chat) else {
            return nil
        }
        if let id = msgv3HashHex, id.utf8.count == 64, id.allSatisfy({ $0.isHexDigit }) {
            realm.beginWriteTransaction()
            message.messageText?.msgv3HashHex = id.uppercased()
            try? realm.commitWriteTransaction()
        }
        return message
    }

    func addSavedFileMessage(withPath filePath: String!, fileName: String!, fileSize: OCTToxFileSize, fileUTI: String?, to chat: OCTChat!) -> OCTMessageAbstract! {
        return nil
    }

    func addSavedFileMessage(withPath filePath: String!, fileName: String!, fileSize: OCTToxFileSize, fileUTI: String?,
                             fileIdHex: String?, to chat: OCTChat!) -> OCTMessageAbstract! {
        return nil
    }

    func markMessage(asCaption message: OCTMessageAbstract!) {
        // nop
    }

    func setReplyHeader(_ replyHeader: String!, onSavedFileMessage message: OCTMessageAbstract!) {
        // nop: the demo world keeps no files of Saved Messages (addSavedFileMessage).
    }

    /// KHANDAQ (docs/KEEP-HISTORY.md): the demo world keeps no history aside, so the chat list has nothing to say.
    func takeKeepNotice() -> String? {
        return nil
    }
}

extension OCTSubmanagerObjectsMock {
    /// KHANDAQ (MSG-45, task 52): the messages that match `predicate`, newest first as the screen of a chat keeps its
    /// log, counting the queries run on them, for the tests of what reads a log (LogEntryByKeyTests). Made here, in the
    /// app, whose copies of the classes of objcTox Realm gives its objects as.
    func countedMessages(predicate: NSPredicate) -> QueryCountingMessages {
        let rlmResults = objects(for: .messageAbstract, predicate: predicate)!
            .sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
        return QueryCountingMessages(results: rlmResults)
    }
}

/// KHANDAQ (MSG-45, task 52): messages that count the queries run on them (objects(with:)).
final class QueryCountingMessages: Results<OCTMessageAbstract> {
    private(set) var queries = 0

    override func objects(with predicate: NSPredicate) -> Results<OCTMessageAbstract> {
        queries += 1
        return super.objects(with: predicate)
    }
}
