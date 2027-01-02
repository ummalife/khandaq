// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

class OCTSubmanagerGroupsMock: NSObject, OCTSubmanagerGroups {
    weak var delegate: OCTSubmanagerGroupsDelegate?
    /// The files the group asked to send, by path, in order (nothing goes anywhere).
    private(set) var sentFilePaths: [String] = []
    /// The reply each of those files went with, in the same order; nil for a file that answers nothing.
    private(set) var sentFileReplyHeaders: [String?] = []
    /// The files of ours sent again (sendGroupFileAgain(forMessage:)), in their order.
    private(set) var sentAgainMessages: [OCTMessageAbstract] = []
    /// The edits the group asked for, the message's id and its whole new text, in order.
    private(set) var editedMessages: [(messageId: String, text: String)] = []
    /// KHANDAQ (13.12.2026, MSG-03): the texts changed where they waited for the group.
    private(set) var changedQueuedMessages: [(messageId: String, text: String)] = []
    /// The private messages the group asked to send, in order: the key each one was for, and the number of the member
    /// it went to, nil for one that was refused.
    private(set) var privateSends: [(text: String, publicKey: String, peerId: UInt32?)] = []
    /// The demo world's store: with it, accepting an invitation adds the group as a real profile would.
    var realm: RLMRealm?
    /// Your peer id in every demo group (the members of a group are seeded in OCTManagerMock).
    static let selfPeerId: UInt32 = 900
    /// The members online now, by group number.
    var onlinePeers: [Int32: Set<Int32>] = [:]
    /// Your role in each group, by group number; a group without one has you as a member.
    var selfRoles: [Int32: OCTToxGroupRole] = [:]
    /// Your name in the demo groups.
    var selfName = ""
    /// Your key in the demo groups (OCTManagerMock seeds you with it).
    var selfPublicKey: String? = OCTManagerMock.demoSelfGroupKey
    /// KHANDAQ (GRP-08): the keys we had in every group before a rejoin (groupEarlierSelfPublicKeys(for:)).
    var earlierSelfPublicKeys: [String] = []
    /// Groups joined by key on this phone that no member has answered yet: they stay "connecting".
    var connectingGroups: Set<Int32> = []
    /// The offers that wait for their member, "<chat>|<member key in upper case>" (DESIGN-contact-ids.md §3).
    private(set) var waitingContactOffers: Set<String> = []
    /// KHANDAQ (13.12.2026, MSG-03): whether a text sent to a group is kept, as objcTox keeps it: sent at once while a
    /// member besides you is online, otherwise waiting on this device (groupPendingSend, message id 0) until one is.
    /// Only the demo world (OCTManagerMock, which exists under UI_TESTING alone) turns it on; the unit tests' mock
    /// sends nothing, as before.
    var keepsSentTexts = false
    /// The members of a demo group who are away, by group number. With DEMO_RETURN they come back four seconds after
    /// a second text begins to wait for them, and what waited goes.
    var awayPeers: [Int32: Set<Int32>] = [:]
    private let demoReturn = ProcessInfo.processInfo.arguments.contains("DEMO_RETURN")
    private var nextMessageId: OCTToxMessageId = 500
    private var returnsScheduled: Set<Int32> = []
    private var reconnectObserver: NSObjectProtocol?

    /// With DEMO_CONNECTING, Bilal invites you to a group 16 seconds after "Connect again" (ten after
    /// his message), so a walk sees the band of an invitation (E22).
    override init() {
        super.init()

        if ProcessInfo.processInfo.arguments.contains("DEMO_CONNECTING") {
            reconnectObserver = NotificationCenter.default.addObserver(forName: .khandaqManualReconnectRequested, object: nil, queue: .main) { [weak self] note in
                guard (note.object as? ReconnectBackoffCoordinator.Reason) == .manual else {
                    return
                }
                DispatchQueue.main.asyncAfter(deadline: .now() + 16) { [weak self] in
                    self?.receiveDemoInvite()
                }
            }
        }
    }

    deinit {
        if let observer = reconnectObserver {
            NotificationCenter.default.removeObserver(observer)
        }
    }

    /// An invitation from Bilal arriving now, handed over by friend number as toxcore does.
    private func receiveDemoInvite() {
        guard let realm = realm,
              let friend = OCTFriend.objects(in: realm, with: NSPredicate(format: "publicKey == %@", OCTManagerMock.demoBilalKey)).firstObject() as? OCTFriend else {
            return
        }
        // The demo contacts carry no friend numbers of their own; this one gets a number nobody else has.
        let number: OCTToxFriendNumber = 77
        realm.beginWriteTransaction()
        friend.friendNumber = number
        try? realm.commitWriteTransaction()
        delegate?.submanagerGroups(self, didReceiveInviteFromFriendNumber: number,
                                   invite: Data(repeating: 3, count: 32),
                                   groupName: OCTManagerMock.storeText("demo_s3_band_invite_group"))
    }

    func flushAllPendingGroupMessagesIfNeeded() {
        // nop
    }

    /// The reactions the screen toggled, by the id of the message (GroupReactionRightTests). Nothing else changes: the
    /// demo world keeps no reaction of ours.
    private(set) var toggledReactions: [(messageId: String, emoji: String)] = []

    func toggleReaction(onGroupMessage message: OCTMessageAbstract!, emoji: String!, in chat: OCTChat!) {
        if let message = message, !message.isInvalidated, let messageId = message.uniqueIdentifier, let emoji = emoji {
            toggledReactions.append((messageId, emoji))
        }
    }

    /// The ids of the messages the screen deleted for everyone and only from this phone (GroupMessageMenuTests).
    private(set) var deletedForEveryone: [String] = []
    private(set) var deletedHere: [String] = []

    func deleteGroupMessage(forBoth message: OCTMessageAbstract!, in chat: OCTChat!) {
        if let id = message?.uniqueIdentifier {
            deletedForEveryone.append(id)
        }
    }

    func removeGroupMessages(_ messages: [OCTMessageAbstract]!, in chat: OCTChat!) {
        deletedHere += (messages ?? []).compactMap { $0.uniqueIdentifier }
    }

    /// KHANDAQ (13.12.2026, MSG-03): a text waiting for its group changes where it waits.
    func changeQueuedGroupMessage(_ message: OCTMessageAbstract, toText text: String) -> Bool {
        guard !message.isInvalidated, message.groupPendingSend, let messageText = message.messageText,
              messageText.messageId == 0 else {
            return false
        }
        changedQueuedMessages.append((messageId: message.uniqueIdentifier, text: text))
        if let realm = realm, message.realm != nil {
            realm.beginWriteTransaction()
            messageText.text = text
            try? realm.commitWriteTransaction()
        }
        else {
            messageText.text = text
        }
        return true
    }

    func editGroupMessage(_ message: OCTMessageAbstract!, in chat: OCTChat!, newText: String!) {
        guard let message = message, !message.isInvalidated else {
            return
        }
        editedMessages.append((messageId: message.uniqueIdentifier, text: newText ?? ""))
    }

    /// The demo members are not asked over a network: the offer to one online now is said to have gone, and one to a
    /// member who is not waits for them, as objcTox keeps it.
    func sendContactOfferToMember(withPublicKeyHex memberPublicKeyHex: String, in chat: OCTChat) -> OCTGroupContactOfferResult {
        if contactPublicKey(forMemberPublicKeyHex: memberPublicKeyHex, in: chat) != nil {
            return .alreadyContact
        }
        let waitingKey = "\(chat.uniqueIdentifier ?? "")|\(memberPublicKeyHex.uppercased())"
        if let peers = peers(for: chat) {
            for index in 0..<peers.count {
                if let peer = peers.object(at: index) as? OCTGroupPeer, !peer.isInvalidated,
                   peer.peerPublicKeyHex?.caseInsensitiveCompare(memberPublicKeyHex) == .orderedSame,
                   isGroupPeerOnline(withId: UInt32(bitPattern: peer.peerId), in: chat) {
                    waitingContactOffers.remove(waitingKey)
                    return .sent
                }
            }
        }
        waitingContactOffers.insert(waitingKey)
        return .memberOffline
    }

    func hasWaitingContactOfferToMember(withPublicKeyHex memberPublicKeyHex: String, in chat: OCTChat) -> Bool {
        return waitingContactOffers.contains("\(chat.uniqueIdentifier ?? "")|\(memberPublicKeyHex.uppercased())")
    }

    /// The demo knows the members of its group rows, the members it keeps by key and the authors of the group's
    /// messages.
    func knownMemberName(forPublicKeyHex memberPublicKeyHex: String, in chat: OCTChat) -> String? {
        if let own = selfPublicKey, own.caseInsensitiveCompare(memberPublicKeyHex) == .orderedSame {
            return nil
        }
        if let peers = peers(for: chat) {
            for index in 0..<peers.count {
                if let peer = peers.object(at: index) as? OCTGroupPeer, !peer.isInvalidated,
                   peer.peerPublicKeyHex?.caseInsensitiveCompare(memberPublicKeyHex) == .orderedSame {
                    return peer.peerName ?? ""
                }
            }
        }
        if let kept = knownMembers(for: chat) {
            for index in 0..<kept.count {
                if let member = kept.object(at: index) as? OCTGroupMember, !member.isInvalidated,
                   member.publicKeyHex.caseInsensitiveCompare(memberPublicKeyHex) == .orderedSame {
                    return member.name ?? ""
                }
            }
        }
        guard let realm = realm, let chatKey = chat.uniqueIdentifier else {
            return nil
        }
        let theirs = NSPredicate(format: "chatUniqueIdentifier == %@ AND (messageText.groupSenderPubkey ==[c] %@ OR messageFile.groupSenderPubkey ==[c] %@ OR groupPrivatePeerPubkey ==[c] %@)",
                                 chatKey, memberPublicKeyHex, memberPublicKeyHex, memberPublicKeyHex)
        let messages = OCTMessageAbstract.objects(in: realm, with: theirs).sortedResults(usingKeyPath: "dateInterval", ascending: false)
        guard messages.count > 0 else {
            return nil
        }
        for index in 0..<messages.count {
            // Ours to them carries our own name: only what they wrote names them.
            if let message = messages.object(at: index) as? OCTMessageAbstract, !message.isOutgoing() {
                let name = message.messageText?.groupPeerName ?? message.messageFile?.groupPeerName ?? ""
                if !name.isEmpty {
                    return name
                }
            }
        }
        return ""
    }

    /// In the demo world a member who is a contact has the same key in the group as their ID (Bilal).
    func contactPublicKey(forMemberPublicKeyHex memberPublicKeyHex: String, in chat: OCTChat) -> String? {
        guard let realm = realm,
              let friend = OCTFriend.objects(in: realm, with: NSPredicate(format: "publicKey ==[c] %@", memberPublicKeyHex)).firstObject() as? OCTFriend else {
            return nil
        }
        return friend.publicKey.uppercased()
    }

    func contactAddress(forMemberPublicKeyHex memberPublicKeyHex: String, in chat: OCTChat) -> String? {
        return nil
    }

    /// KHANDAQ (inbox #161): the demo world keeps no link from before the proof.
    func keptLinkWaits(forMemberPublicKeyHex memberPublicKeyHex: String, in chat: OCTChat) -> Bool {
        return false
    }

    /// KHANDAQ (PRS-02): what the member's row keeps (OCTGroupMember.hidesOnline); nobody in the demo world asks.
    func groupMemberHidesOnline(withPublicKeyHex memberPublicKeyHex: String, in chat: OCTChat) -> Bool {
        return hidingKeys(of: chat).contains(memberPublicKeyHex.uppercased())
    }

    /// KHANDAQ (PRS-02): as objcTox reads it, from the rows of the members, the links and the contacts of the realm.
    func onlineSeenOfMembers(in chat: OCTChat) -> [String: OCTOnlineSeenMember] {
        guard let realm = realm, !chat.isInvalidated else {
            return [:]
        }
        let asking = hidingKeys(of: chat)
        var facts: [String: OCTOnlineSeenMember] = [:]
        for (member, contact) in contactPublicKeysByMemberPublicKeyHex(in: chat) {
            guard let friend = OCTFriend.objects(in: realm, with: NSPredicate(format: "publicKey ==[c] %@", contact)).firstObject() as? OCTFriend,
                  !friend.isInvalidated else {
                continue
            }
            facts[member] = OCTOnlineSeenMember(asks: asking.contains(member),
                                                contactAsks: NSNumber(value: friend.hidesOnline),
                                                contactOnline: friend.connectionStatus != .none)
        }
        for key in asking where facts[key] == nil {
            facts[key] = OCTOnlineSeenMember(asks: true, contactAsks: nil, contactOnline: false)
        }
        return facts
    }

    /// The keys, upper case, of the members of the chat whose rows say that they ask.
    private func hidingKeys(of chat: OCTChat) -> Set<String> {
        guard let kept = knownMembers(for: chat) else {
            return []
        }
        var keys = Set<String>()
        for index in 0..<kept.count {
            if let member = kept.object(at: index) as? OCTGroupMember, !member.isInvalidated, member.hidesOnline,
               !member.publicKeyHex.isEmpty {
                keys.insert(member.publicKeyHex.uppercased())
            }
        }
        return keys
    }

    /// KHANDAQ (inbox #81): the members the group lists or keeps by key behind whom contactPublicKey finds a contact.
    func contactPublicKeysByMemberPublicKeyHex(in chat: OCTChat) -> [String: String] {
        guard realm != nil, !chat.isInvalidated else {
            return [:]
        }
        var contacts: [String: String] = [:]
        for key in memberKeys(of: chat) {
            if let contact = contactPublicKey(forMemberPublicKeyHex: key, in: chat) {
                contacts[key] = contact.uppercased()
            }
        }
        return contacts
    }

    /// KHANDAQ (inbox #81): the members of the demo groups known as that contact, by the chat id of their group.
    func memberPublicKeysByChatIdHex(forContactPublicKeyHex contactPublicKeyHex: String) -> [String: [String]] {
        guard let realm = realm else {
            return [:]
        }
        var members: [String: [String]] = [:]
        let groups = OCTChat.objects(in: realm, with: NSPredicate(format: "isGroup == YES"))
        for index in 0..<groups.count {
            guard let chat = groups.object(at: index) as? OCTChat, !chat.isInvalidated,
                  let chatIdHex = chat.groupChatIdHex, !chatIdHex.isEmpty else {
                continue
            }
            let keys = contactPublicKeysByMemberPublicKeyHex(in: chat)
                .filter { $0.value.caseInsensitiveCompare(contactPublicKeyHex) == .orderedSame }
                .map { $0.key }
            if !keys.isEmpty {
                members[chatIdHex.uppercased()] = keys.sorted()
            }
        }
        return members
    }

    /// The keys of the members a group lists and keeps by key, in upper case, each once.
    private func memberKeys(of chat: OCTChat) -> [String] {
        var keys: [String] = []
        if let peers = peers(for: chat) {
            for index in 0..<peers.count {
                if let peer = peers.object(at: index) as? OCTGroupPeer, !peer.isInvalidated, let key = peer.peerPublicKeyHex, !key.isEmpty {
                    keys.append(key.uppercased())
                }
            }
        }
        if let kept = knownMembers(for: chat) {
            for index in 0..<kept.count {
                if let member = kept.object(at: index) as? OCTGroupMember, !member.isInvalidated, !member.publicKeyHex.isEmpty {
                    keys.append(member.publicKeyHex.uppercased())
                }
            }
        }
        var seen = Set<String>()
        return keys.filter { seen.insert($0).inserted }
    }

    func createPublicGroup(withName groupName: String!, peerName: String!, error: NSErrorPointer) -> OCTToxGroupNumber {
        return 0
    }

    func createPublicGroup(withName groupName: String!, peerName: String!, completion: ((OCTToxGroupNumber, Error?) -> Void)!) {
        completion(addCreatedGroup(name: groupName ?? "", privacy: .public), nil)
    }

    func createPrivateGroup(withName groupName: String!, peerName: String!, error: NSErrorPointer) -> OCTToxGroupNumber {
        return 0
    }

    func createPrivateGroup(withName groupName: String!, peerName: String!, completion: ((OCTToxGroupNumber, Error?) -> Void)!) {
        completion(addCreatedGroup(name: groupName ?? "", privacy: .private), nil)
    }

    /// A group joined by its key: it waits for a member to answer, as a cold join does on a real
    /// network, so the demo shows the group connecting.
    func joinGroup(withChatIdHex chatIdHex: String!, peerName: String!, password: String?, error: NSErrorPointer) -> OCTToxGroupNumber {
        guard let realm = realm else {
            return 0
        }
        let number = addDemoGroup(name: "", privacy: .public)
        let found = OCTChat.objects(in: realm, with: NSPredicate(format: "isGroup == YES AND groupNumber == %d", number))
        if let chat = found.firstObject() as? OCTChat {
            realm.beginWriteTransaction()
            chat.groupName = nil
            chat.groupPeerCount = 0
            chat.groupChatIdHex = (chatIdHex ?? "").uppercased()
            try? realm.commitWriteTransaction()
        }
        connectingGroups.insert(number)
        return OCTToxGroupNumber(number)
    }

    func leaveGroup(withNumber groupNumber: OCTToxGroupNumber, partMessage: String?) throws {
        // nop
    }

    func leavePendingGroupsNow() {
        // nop
    }

    func endGroupWholeMapsNow() {
        // nop
    }

    func groupWholeHolds(_ message: OCTMessageAbstract?) -> Bool {
        return false
    }

    /// KHANDAQ (GRP-28, rule 7, docs/POWER.md): no row of the demo world waits under rule 7.
    func groupMessageWaitsUnderRule7(_ message: OCTMessageAbstract?) -> Bool {
        return false
    }

    func sendMessage(_ message: String!, type: OCTToxMessageType, groupNumber: OCTToxGroupNumber, messageId: UnsafeMutablePointer<UInt32>?) throws {
        // nop
    }

    func chatIdHex(forGroupNumber groupNumber: OCTToxGroupNumber) throws -> String {
        return ""
    }

    func chatIdHex(for chat: OCTChat!) throws -> String {
        return chat?.groupChatIdHex ?? ""
    }

    func chat(forGroupNumber groupNumber: OCTToxGroupNumber) -> OCTChat? {
        guard let realm = realm else {
            return nil
        }
        let chats = OCTChat.objects(in: realm, with: NSPredicate(format: "isGroup == YES AND groupNumber == %d", Int32(groupNumber)))
        return chats.count > 0 ? chats.firstObject() as? OCTChat : nil
    }

    func peerCount(for chat: OCTChat!) -> Int32 {
        return chat?.groupPeerCount ?? 0
    }

    func offlinePeerCount(for chat: OCTChat!) -> Int32 {
        return 0
    }

    func peers(for chat: OCTChat!) -> RLMResults<AnyObject>! {
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@", chat?.uniqueIdentifier ?? "")
        // The demo store, not the default realm: the demo world lives in memory.
        guard let realm = realm else {
            return OCTGroupPeer.objects(with: predicate).sortedResults(usingKeyPath: "peerName", ascending: true)
        }
        return OCTGroupPeer.objects(in: realm, with: predicate).sortedResults(usingKeyPath: "peerName", ascending: true)
    }

    func knownMembers(for chat: OCTChat!) -> RLMResults<AnyObject>! {
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@", chat?.uniqueIdentifier ?? "")
        guard let realm = realm else {
            return OCTGroupMember.objects(with: predicate)
        }
        return OCTGroupMember.objects(in: realm, with: predicate)
    }

    func refreshPeers(for chat: OCTChat!) {
        // nop
    }

    func foregroundReconnect(for chat: OCTChat!) {
        // nop
    }

    func prepareGroupLiveMediaMonitoring(for chat: OCTChat!) {
        // nop
    }

    func syncGroupsWithTox() {
        // nop
    }

    func setGroupBackgroundWorkPaused(_ paused: Bool) {
        // nop
    }

    func acceptGroupInvite(fromFriendNumber friendNumber: OCTToxFriendNumber, invite inviteData: Data!, groupName: String!, password: String?) throws -> OCTChat {
        guard realm != nil else {
            return OCTChat()
        }
        let number = addDemoGroup(name: groupName ?? "", privacy: .private)
        return chat(forGroupNumber: OCTToxGroupNumber(number)) ?? OCTChat()
    }

    func joinGroupInvite(fromFriendNumber friendNumber: OCTToxFriendNumber, invite inviteData: Data!, groupName: String?,
                         typedPassword: String?) throws -> OCTChat {
        return try acceptGroupInvite(fromFriendNumber: friendNumber, invite: inviteData, groupName: groupName, password: typedPassword)
    }

    func groupOffersPasswordEntry(for chat: OCTChat!) -> Bool {
        return false
    }

    func groupPasswordEntryRejoinsAsNewMember(for chat: OCTChat!) -> Bool {
        return false
    }

    func enterGroupPassword(_ typedPassword: String!, for chat: OCTChat!) throws {
        // nop
    }

    func groupPasswordJoinInviterKey(for chat: OCTChat!) -> String? {
        return nil
    }

    func inviteFriend(withNumber friendNumber: OCTToxFriendNumber, toGroupNumber groupNumber: OCTToxGroupNumber) throws {
        // nop
    }

    /// Nothing unless keepsSentTexts: then the text is stored as objcTox's sendMessageToChat stores it. What waits goes
    /// first; while something still waits, or nobody besides you is online, the new text waits behind it.
    func sendMessage(to chat: OCTChat!, text: String!, type: OCTToxMessageType, successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        guard keepsSentTexts, let realm = realm, let chat = chat, !chat.isInvalidated, let text = text else {
            return
        }
        let goes = sendWaitingTexts(in: chat)
        let now = Date().timeIntervalSince1970

        let messageText = OCTMessageText()
        messageText.text = text
        messageText.type = type
        messageText.isDelivered = goes
        messageText.messageId = goes ? takeMessageId() : 0

        let message = OCTMessageAbstract()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = now
        message.sortTimestamp = now
        message.groupPendingSend = !goes
        if goes {
            message.groupSyncDedupTimestamp = now
        }
        message.messageText = messageText

        realm.beginWriteTransaction()
        realm.add(message)
        chat.lastMessage = message
        chat.lastActivityDateInterval = now
        try? realm.commitWriteTransaction()

        successBlock?(message)

        if !goes && demoReturn && waitingTexts(in: chat).count > 1 {
            scheduleReturn(to: chat)
        }
    }

    /// KHANDAQ (task 50, MSG-44): the parts of the messages of a text, each handed to sendMessage(to:text:...) as a text
    /// of its own, in their order: the first one refused stops them, counted over all of them, and the parts before it
    /// stay as they went. No map, no dates.
    func sendText(to chat: OCTChat, messages: [[String]], writtenMs: Int64,
                  successBlock: (([OCTMessageAbstract]) -> Void)?, failureBlock: ((UInt, Error?) -> Void)?) {
        var rows: [OCTMessageAbstract] = []
        for (index, part) in messages.joined().enumerated() {
            var refused = false
            var refusal: Error?
            sendMessage(to: chat, text: part, type: .normal, successBlock: { message in
                if let message = message {
                    rows.append(message)
                }
            }, failureBlock: { error in
                refused = true
                refusal = error
            })
            if refused {
                failureBlock?(UInt(index), refusal)
                return
            }
        }
        successBlock?(rows)
    }

    /// KHANDAQ (task 50, MSG-44): the cut of a text that waited whole (objcTox asks it as it sends the queue).
    var partsOfGroupText: ((String) -> [String])?

    /// KHANDAQ (task 50, MSG-44, GRP-16): the text the parts of a message of ours that waits whole make (objcTox asks).
    var textOfGroupParts: (([String]) -> String)?

    /// KHANDAQ (task 50, MSG-44): told the last of the rows of ours objcTox dated itself (the rows of a caption).
    var groupOwnRowsWritten: ((OCTChat, Int64) -> Void)?

    /// KHANDAQ (task 50, MSG-44): the time a file of ours is dated by, in ms (as a text of ours of one message).
    var groupFileDated: ((OCTChat) -> Int64)?

    func sendFile(atPath filePath: String!, to chat: OCTChat!, moveToUploads: Bool, successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        sendFile(atPath: filePath, to: chat, moveToUploads: moveToUploads, replyHeader: nil, successBlock: successBlock, failureBlock: failureBlock)
    }

    func sendFile(atPath filePath: String!, to chat: OCTChat!, moveToUploads: Bool, replyHeader: String?, successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        sentFilePaths.append(filePath ?? "")
        sentFileReplyHeaders.append(replyHeader)
    }

    func sendFile(atPath filePath: String!, to chat: OCTChat!, moveToUploads: Bool, replyHeader: String?, offeredBlock: ((OCTMessageAbstract?) -> Void)?, successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        sendFile(atPath: filePath, to: chat, moveToUploads: moveToUploads, replyHeader: replyHeader, successBlock: successBlock, failureBlock: failureBlock)
    }

    /// KHANDAQ (media albums): the id each file went with, in order; nil for a random one.
    private(set) var sentFileMsgIds: [String?] = []

    func sendFile(atPath filePath: String!, to chat: OCTChat!, moveToUploads: Bool, replyHeader: String?, msgIdHex: String?, offeredBlock: ((OCTMessageAbstract?) -> Void)?, successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        sentFileMsgIds.append(msgIdHex)
        sendFile(atPath: filePath, to: chat, moveToUploads: moveToUploads, replyHeader: replyHeader, offeredBlock: offeredBlock, successBlock: successBlock, failureBlock: failureBlock)
    }

    func addHeldGroupCaption(withParts parts: [String]!, to chat: OCTChat!) -> [String]? {
        return nil
    }

    func releaseHeldGroupMessages(withIdentifiers identifiers: [String]!, in chat: OCTChat!) {
        // nop
    }

    func releaseHeldGroupMessages(withIdentifiers identifiers: [String]!, in chat: OCTChat!, wakeAway: Bool) {
        // nop
    }

    /// KHANDAQ (GRP-28, rule 7, 29.12.2026): no file of the demo world is under rule 7: a caption goes as before.
    func sendGroupCaptionUnderRule7(withParts parts: [String], ofFileWithMsgIdHex msgIdHex: String, to chat: OCTChat,
                                    wakeAway: Bool) -> Bool {
        return false
    }

    /// KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4, Too long): what the tests say of rule 7 for a file of ours sent to a
    /// group now, and of the room of the edit of a row of our caption; with groupCaptionFieldsSend off each answers no,
    /// as objcTox does. No file of the demo world is under rule 7.
    var ownFileSentNowUnderRule7: ((OCTChat) -> Bool)?
    var ownCaptionEditHasNoRoom: ((OCTMessageAbstract, String) -> Bool)?

    func ownFileSentNowDecidedByRule7(in chat: OCTChat) -> Bool {
        return groupCaptionFieldsSend && (ownFileSentNowUnderRule7?(chat) ?? false)
    }

    func ownCaptionRow(_ row: OCTMessageAbstract, editHasNoRoomWithText text: String) -> Bool {
        return groupCaptionFieldsSend && (ownCaptionEditHasNoRoom?(row, text) ?? false)
    }

    func removeAllMessages(in chat: OCTChat!, removeChat: Bool, leaveGroup: Bool) {
        // nop
    }

    func removeGroupSystemMessages(in chat: OCTChat!) -> UInt {
        return 0
    }

    func groupSystemMessageCount(for chat: OCTChat!) -> UInt {
        return 0
    }

    func isGroupPeerOnline(withId peerId: UInt32, in chat: OCTChat!) -> Bool {
        guard let number = chat?.groupNumber else {
            return false
        }
        return onlinePeers[number]?.contains(Int32(bitPattern: peerId)) ?? false
    }

    /// KHANDAQ (audit#2 finding 1): the mock never has a verdict store, and "unproved" is the honest
    /// answer for it: the same one the real thing gives for every row until both sides sign.
    func isGroupMessageAuthorVerified(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        return false
    }

    /// KHANDAQ (re-review 2026-08-22, KQ-03). true, not false: the mock has no HSK directory, and
    /// the question is "must this row's author be hidden". Answering false here would strip the
    /// sender name from every message in every preview and test that uses the mock.
    func isGroupMessageAttributable(_ message: OCTMessageAbstract?, in chat: OCTChat?) -> Bool {
        return true
    }

    func groupPeerLastSeenDateInterval(forPeerId peerId: UInt32, in chat: OCTChat!) -> TimeInterval {
        return peer(peerId, in: chat)?.peerLastSeenDateInterval ?? 0
    }

    /// The members online now besides you, as toxcore counts them.
    func onlineGroupPeerCount(for chat: OCTChat!) -> Int32 {
        guard let number = chat?.groupNumber else {
            return 0
        }
        return Int32(onlinePeers[number]?.filter { $0 != Int32(OCTSubmanagerGroupsMock.selfPeerId) }.count ?? 0)
    }

    func groupSelfPeerName(for chat: OCTChat!) throws -> String {
        return selfName
    }

    func groupSelfPeerId(for chat: OCTChat!) -> UInt32 {
        return OCTSubmanagerGroupsMock.selfPeerId
    }

    func groupSelfPublicKey(for chat: OCTChat!) -> String? {
        return selfPublicKey
    }

    /// KHANDAQ (GRP-08): the keys this profile had in the group before the one it has now, as a test gives them.
    func groupEarlierSelfPublicKeys(for chat: OCTChat!) -> [String] {
        return earlierSelfPublicKeys
    }

    func setGroupSelfPeerName(_ name: String!, for chat: OCTChat!) throws {
        selfName = name ?? ""
        // As objcTox tells it (task 48): the name taken, to the open screens of the group.
        if let chat = chat {
            let told: [String: Any] = [kOCTGroupSelfNameChangedChatUniqueIdentifierKey: chat.uniqueIdentifier ?? "",
                                       kOCTGroupSelfNameChangedNameKey: selfName]
            NotificationCenter.default.post(name: .octGroupSelfNameChanged, object: nil, userInfo: told)
        }
        guard let realm = realm, let chat = chat,
              let own = peer(OCTSubmanagerGroupsMock.selfPeerId, in: chat) else {
            return
        }
        realm.beginWriteTransaction()
        own.peerName = selfName
        try? realm.commitWriteTransaction()
        postPeersUpdated(chat)
    }

    func cancelGroupFileTransfer(forMessage message: OCTMessageAbstract!) throws {
        // nop
    }

    // KHANDAQ (inbox #106, task 14): the rule of the app for a file of a member, and the taps on one.
    var groupFileComesByItself: ((OCTChat, String, OCTToxFileSize) -> Bool)?
    var groupFileWouldComeByItself: ((OCTChat, String, OCTToxFileSize) -> Bool)?
    var groupFileNoRoom: ((OCTChat, String, OCTToxFileSize) -> Void)?
    var largeFileNoticeNamed: ((OCTChat, String, Data) -> Void)?
    var largeFileNoticeFate: ((OCTChat, String, String, Int64, Bool, Bool) -> Int)?
    var groupMessageHoldsPace: ((String, String?, [String], String?, Bool, Bool) -> Bool)?
    var largeFileV2Send = false
    var groupCaptionFieldsSend = false
    var largeFileNoticeText: ((String, UInt64) -> String?)?
    var largeFileNoticeWent: ((String) -> Bool)?
    var largeFileNoticeSent: ((OCTChat, String, String, Data) -> Void)?
    /// The files of members asked for (fetchGroupFile) and stopped (stopGroupFile), in their order.
    private(set) var fetchedGroupFiles: [OCTMessageAbstract] = []
    private(set) var stoppedGroupFiles: [OCTMessageAbstract] = []

    func fetchGroupFile(forMessage message: OCTMessageAbstract!) throws {
        fetchedGroupFiles.append(message)
    }

    /// KHANDAQ (task 14, part 2): the messages whose files a tap asked for came to nothing, as the tests give them.
    var notSentAgainMessages = Set<String>()

    func groupFileWasNotSentAgain(_ message: OCTMessageAbstract!) -> Bool {
        return notSentAgainMessages.contains(message?.uniqueIdentifier ?? "")
    }

    /// KHANDAQ (task 14, part 2): the pace the tests give.
    var groupFilePaceMembers = 1
    var groupFilePaceRelayed = false

    func groupFilePace(for chat: OCTChat!, completion: @escaping (UInt, Bool) -> Void) {
        let members = UInt(groupFilePaceMembers)
        let relayed = groupFilePaceRelayed
        DispatchQueue.main.async {
            completion(members, relayed)
        }
    }

    func stopGroupFile(forMessage message: OCTMessageAbstract!) throws {
        stoppedGroupFiles.append(message)
    }

    /// KHANDAQ (GRP-28): the rows of members' files the screen drew (groupFileRowDrawn(_:)), in their order.
    private(set) var drawnGroupFileRows: [OCTMessageAbstract] = []

    func groupFileRowDrawn(_ message: OCTMessageAbstract) {
        drawnGroupFileRows.append(message)
    }

    func sendGroupFileAgain(forMessage message: OCTMessageAbstract!) throws {
        sentAgainMessages.append(message)
    }

    func setGroupNotificationsSilent(_ silent: Bool, for chat: OCTChat!) {
        // nop
    }

    func setPeerNotificationsSilent(_ silent: Bool, peerId: UInt32, for chat: OCTChat!) {
        // nop
    }

    /// The demo reaches every member online directly.
    func groupPeerConnectionStatus(withId peerId: UInt32, in chat: OCTChat!) -> OCTToxConnectionStatus {
        return isGroupPeerOnline(withId: peerId, in: chat) ? .UDP : .none
    }

    /// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 7, rule 2): the members muted by key, by the chat.
    private(set) var mutedMemberKeys: [String: Set<String>] = [:]

    func isGroupMemberMuted(withPublicKeyHex publicKeyHex: String!, in chat: OCTChat!) -> Bool {
        guard let chat = chat, !chat.isInvalidated, let key = publicKeyHex?.lowercased(), !key.isEmpty else {
            return false
        }
        return mutedMemberKeys[chat.uniqueIdentifier]?.contains(key) ?? false
    }

    func setGroupMemberMuted(_ muted: Bool, publicKeyHex: String!, for chat: OCTChat!) {
        guard let chat = chat, !chat.isInvalidated, let key = publicKeyHex?.lowercased(), !key.isEmpty else {
            return
        }
        var keys = mutedMemberKeys[chat.uniqueIdentifier] ?? []
        if muted {
            keys.insert(key)
        }
        else {
            keys.remove(key)
        }
        mutedMemberKeys[chat.uniqueIdentifier] = keys
    }

    /// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 6, rule 6): the group numbers that have not synced: a demo group has.
    var unsyncedGroups: Set<Int32> = []

    func isGroupSynced(for chat: OCTChat!) -> Bool {
        guard let chat = chat, !chat.isInvalidated, chat.groupNumber >= 0 else {
            return false
        }
        return !unsyncedGroups.contains(chat.groupNumber)
    }

    /// The limit toxcore holds for a group that synced, its default of 100 unless the founder set one.
    func knownGroupPeerLimit(for chat: OCTChat!) -> Int32 {
        guard isGroupSynced(for: chat) else {
            return 0
        }
        return chat.groupPeerLimit > 0 ? chat.groupPeerLimit : kOCTDefaultGroupPeerLimit
    }

    /// KHANDAQ (X-3, docs/GROUP-SETTINGS.md section 8): the chats of the groups left with their history.
    var leftChats: Set<String> = []

    func isGroupLeft(for chat: OCTChat!) -> Bool {
        guard let chat = chat, !chat.isInvalidated else {
            return false
        }
        return leftChats.contains(chat.uniqueIdentifier)
    }

    func leaveGroupKeepingHistory(in chat: OCTChat!) throws {
        guard let chat = chat, !chat.isInvalidated else {
            return
        }
        leftChats.insert(chat.uniqueIdentifier)
        store(chat) { chat in
            chat.groupNumber = -1
        }
    }

    /// The demo sends and gets no file: it leaves as above.
    func leaveGroupKeepingHistoryStoppingFiles(in chat: OCTChat!) throws {
        try leaveGroupKeepingHistory(in: chat)
    }

    func groupMembersHiddenChanged() {
        // nop
    }

    func canKickPeer(withId peerId: UInt32, in chat: OCTChat!) -> Bool {
        guard peerId != OCTSubmanagerGroupsMock.selfPeerId, peer(peerId, in: chat) != nil else {
            return false
        }
        return AirGroupRoles.canKick(peerRole(withId: peerId, in: chat), by: selfRole(in: chat))
    }

    /// The demo removes the member from the group's list, as toxcore does once the kick goes out.
    func kickPeer(withId peerId: UInt32, in chat: OCTChat!) throws {
        guard let realm = realm, let chat = chat, let member = peer(peerId, in: chat) else {
            return
        }
        realm.beginWriteTransaction()
        realm.delete(member)
        chat.groupPeerCount = max(1, chat.groupPeerCount - 1)
        try realm.commitWriteTransaction()
        onlinePeers[chat.groupNumber]?.remove(Int32(bitPattern: peerId))
        postPeersUpdated(chat)
    }

    func peerRole(withId peerId: UInt32, in chat: OCTChat!) -> OCTToxGroupRole {
        if peerId == OCTSubmanagerGroupsMock.selfPeerId {
            return selfRole(in: chat)
        }
        guard let member = peer(peerId, in: chat) else {
            return .user
        }
        return OCTToxGroupRole(rawValue: Int(member.peerRole)) ?? .user
    }

    func canSetPeerRole(_ role: OCTToxGroupRole, peerId: UInt32, in chat: OCTChat!) -> Bool {
        guard peerId != OCTSubmanagerGroupsMock.selfPeerId, peer(peerId, in: chat) != nil else {
            return false
        }
        return AirGroupRoles.canSet(role, on: peerRole(withId: peerId, in: chat), by: selfRole(in: chat))
    }

    func setPeerRole(_ role: OCTToxGroupRole, peerId: UInt32, in chat: OCTChat!) throws {
        guard let realm = realm, let chat = chat, let member = peer(peerId, in: chat) else {
            return
        }
        realm.beginWriteTransaction()
        member.peerRole = Int32(role.rawValue)
        try realm.commitWriteTransaction()
        postPeersUpdated(chat)
    }

    func refreshGroupMetadata(for chat: OCTChat!) {
        // nop
    }

    /// The demo groups (OCTManagerMock): one you founded, one where you only read, and the ones you
    /// create or join.
    func selfRole(in chat: OCTChat!) -> OCTToxGroupRole {
        guard let number = chat?.groupNumber else {
            return .user
        }
        return selfRoles[number] ?? .user
    }

    func groupTopic(for chat: OCTChat!) throws -> String {
        return chat?.groupTopic ?? ""
    }

    func setGroupTopic(_ topic: String!, for chat: OCTChat!) throws {
        store(chat) { chat in
            chat.groupTopic = topic
        }
    }

    func groupPassword(for chat: OCTChat!) throws -> String {
        return chat?.groupPassword ?? ""
    }

    func setGroupPassword(_ password: String!, for chat: OCTChat!) throws {
        store(chat) { chat in
            chat.groupPassword = password
        }
    }

    func groupTopicLock(for chat: OCTChat!, error: NSErrorPointer) -> OCTToxGroupTopicLock {
        return chat?.groupTopicLockEnabled == true ? .enabled : .disabled
    }

    func setGroupTopicLock(_ topicLock: OCTToxGroupTopicLock, for chat: OCTChat!) throws {
        store(chat) { chat in
            chat.groupTopicLockEnabled = topicLock == .enabled
        }
    }

    func groupPeerLimit(for chat: OCTChat!, error: NSErrorPointer) -> Int32 {
        return chat?.groupPeerLimit ?? kOCTDefaultGroupPeerLimit
    }

    func setGroupPeerLimit(_ peerLimit: Int32, for chat: OCTChat!) throws {
        store(chat) { chat in
            chat.groupPeerLimit = peerLimit
        }
    }

    /// As objcTox decides it: never an observer, always the founder and the moderators, and the others
    /// while the topic is not locked.
    func canEditGroupTopic(in chat: OCTChat!) -> Bool {
        switch selfRole(in: chat) {
            case .observer:
                return false
            case .founder, .moderator:
                return true
            default:
                return chat?.groupTopicLockEnabled != true
        }
    }

    func setPrivateLastReadDateInterval(_ interval: TimeInterval, peerId: UInt32, for chat: OCTChat!) {
        // nop
    }

    func unreadPrivateMessageCount(forPeerId peerId: UInt32, in chat: OCTChat!) -> Int32 {
        return 0
    }

    func totalUnreadPrivateMessageCount(for chat: OCTChat!) -> Int32 {
        return 0
    }

    func markAllPrivateThreadsRead(for chat: OCTChat!) {
    }

    func isGroupAtPeerCapacity(for chat: OCTChat!) -> Bool {
        return false
    }

    func isGroupConnected(for chat: OCTChat!) -> Bool {
        guard let number = chat?.groupNumber, number >= 0 else {
            return false
        }
        return !connectingGroups.contains(number)
    }

    func groupJoinAttempt(for chat: OCTChat!) -> Int {
        return 0
    }

    func isGroupJoinRetryRunning(for chat: OCTChat!) -> Bool {
        return false
    }

    func groupPrivacyState(for chat: OCTChat!, error: NSErrorPointer) -> OCTToxGroupPrivacyState {
        if chat?.groupPrivacyState == Int32(OCTToxGroupPrivacyState.private.rawValue) {
            return .private
        }
        // As objcTox: not public before the group synced (docs/GROUP-SETTINGS.md section 6, rule 6).
        if let chat = chat, chat.groupNumber >= 0, unsyncedGroups.contains(chat.groupNumber) {
            return .private
        }
        return .public
    }

    func setGroupPrivacyState(_ privacyState: OCTToxGroupPrivacyState, for chat: OCTChat!) throws {
        store(chat) { chat in
            chat.groupPrivacyState = Int32(privacyState.rawValue)
        }
    }

    func groupVoiceState(for chat: OCTChat!, error: NSErrorPointer) -> OCTToxGroupVoiceState {
        return OCTToxGroupVoiceState(rawValue: Int(chat?.groupVoiceState ?? 0)) ?? .all
    }

    func setGroupVoiceState(_ voiceState: OCTToxGroupVoiceState, for chat: OCTChat!) throws {
        store(chat) { chat in
            chat.groupVoiceState = Int32(voiceState.rawValue)
        }
    }

    func startGroupLiveAudio(for chat: OCTChat!) throws {
        // nop
    }

    func stopGroupLiveAudio() {}

    func isGroupLiveAudioActive() -> Bool {
        return false
    }

    func startGroupLiveVideo(for chat: OCTChat!,
                             remoteFrameBlock: ((UIImage?) -> Void)!,
                             localFrameBlock: ((UIImage?) -> Void)!) throws {
        // nop
    }

    func stopGroupLiveVideo() {}

    func isGroupLiveVideoActive() -> Bool {
        return false
    }

    func setGroupLiveVideoHighQuality(_ highQuality: Bool, for chat: OCTChat!) {
        // nop
    }

    func isGroupLiveVideoHighQuality() -> Bool {
        return false
    }

    /// Flip asked for, in order (nothing turns).
    private(set) var flips = 0

    func switchGroupLiveVideoCamera() {
        flips += 1
    }

    func isGroupLiveVideoFrontCamera() -> Bool {
        return flips % 2 == 0
    }

    /// Camera as last asked for (nothing starts or stops).
    private(set) var cameraEnabled = true

    func setGroupLiveVideoCameraEnabled(_ enabled: Bool) {
        cameraEnabled = enabled
    }

    func isGroupLiveVideoCameraEnabled() -> Bool {
        return cameraEnabled
    }

    /// Next asked for, in order (nothing changes).
    private(set) var nexts = 0

    func showNextGroupLiveVideoSender(for chat: OCTChat!) {
        nexts += 1
    }

    func groupLiveVideoIconState(for chat: OCTChat!) -> OCTGroupLiveVideoIconState {
        return .inactive
    }

    func recentIncomingGroupLiveVideoPeerCount(for chat: OCTChat!) -> UInt {
        return 0
    }

    func primaryRecentIncomingGroupLiveVideoPeerName(for chat: OCTChat!) -> String? {
        return nil
    }

    /// Kept as objcTox keeps a private message toxcore took: outgoing, threaded by the key asked for. The member is
    /// found by that key, as objcTox finds them right before the send. Refused as objcTox and toxcore refuse it: a key
    /// nobody in the group has now, someone offline, and from an observer.
    func sendPrivateMessage(_ text: String!, toPeerPublicKey peerPublicKeyHex: String!, in chat: OCTChat!, successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        let key = peerPublicKeyHex ?? ""
        guard let realm = realm, let chat = chat, selfRole(in: chat) != .observer,
              let member = peer(withKey: key, in: chat),
              isGroupPeerOnline(withId: UInt32(bitPattern: member.peerId), in: chat) else {
            privateSends.append((text: text ?? "", publicKey: key, peerId: nil))
            failureBlock?(NSError(domain: "OCTSubmanagerGroups", code: 0, userInfo: nil))
            return
        }
        privateSends.append((text: text ?? "", publicKey: key, peerId: UInt32(bitPattern: member.peerId)))
        let messageText = OCTMessageText()
        messageText.text = text
        messageText.isDelivered = true
        let message = OCTMessageAbstract()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.groupSenderPeerId = 0
        message.groupPrivateMessage = true
        message.groupPrivatePeerId = member.peerId
        message.groupPrivatePeerPubkey = key.lowercased()
        message.messageText = messageText
        realm.beginWriteTransaction()
        realm.add(message)
        try? realm.commitWriteTransaction()
        successBlock?(message)
    }

    /// The demo world keeps no files of groups.
    func groupFilesDirectory(forChatIdHex chatIdHex: String) -> String {
        return ""
    }

    func incomingGroupFilePathsInProgress() -> Set<String> {
        return []
    }

    // MARK: - History for new members (inbox #137)

    /// The founder's choice of History for new members in the demo groups, by chat id: Hidden until chosen.
    private var newMemberHistoryVisible: [String: Bool] = [:]

    func isNewMemberHistoryVisible(in chat: OCTChat) -> Bool {
        guard let chatId = chat.groupChatIdHex?.uppercased() else {
            return false
        }
        return KhandaqCommunity.isCommunity(chatIdHex: chatId) || newMemberHistoryVisible[chatId] == true
    }

    func canChooseNewMemberHistory(in chat: OCTChat) -> Bool {
        return !KhandaqCommunity.isCommunity(chat) && selfRole(in: chat) == .founder
    }

    func setNewMemberHistoryVisible(_ visible: Bool, in chat: OCTChat) throws {
        guard canChooseNewMemberHistory(in: chat), let chatId = chat.groupChatIdHex?.uppercased() else {
            throw NSError(domain: "OCTSubmanagerGroupsMock", code: 1, userInfo: nil)
        }
        newMemberHistoryVisible[chatId] = visible
    }

    func isNewMemberHistoryPreview(_ message: OCTMessageAbstract) -> Bool {
        return false
    }

    // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md): the photo of a demo group is kept on its chat as on a real one; nothing goes.
    var groupPhotoClean: ((Data) -> Data?)?

    func groupPhotoEditCheck(in chat: OCTChat) -> OCTGroupPhotoResult {
        if !OCTGroupPhoto.isChatId(chat.groupChatIdHex) || KhandaqCommunity.isCommunity(chat) {
            return .notAllowed
        }
        if !isGroupConnected(for: chat) {
            return .notConnected
        }
        return OCTGroupPhoto.isManager(role: selfRole(in: chat).rawValue) ? .done : .notAllowed
    }

    func canEditGroupPhoto(in chat: OCTChat) -> Bool {
        return groupPhotoEditCheck(in: chat) == .done
    }

    func setGroupPhoto(_ image: UIImage, in chat: OCTChat, completion: ((OCTGroupPhotoResult) -> Void)?) {
        let allowed = groupPhotoEditCheck(in: chat)
        guard allowed == .done else {
            completion?(allowed)
            return
        }
        var result = OCTGroupPhotoResult.unusable
        if let jpeg = OCTGroupPhoto.jpeg(for: image, clean: groupPhotoClean, result: &result) {
            keepGroupPhoto(jpeg, in: chat)
        }
        completion?(result)
    }

    func setGroupPhoto(data: Data, in chat: OCTChat, completion: ((OCTGroupPhotoResult) -> Void)?) {
        guard let image = OCTGroupPhoto.image(with: data) else {
            let allowed = groupPhotoEditCheck(in: chat)
            completion?(allowed == .done ? .unusable : allowed)
            return
        }
        setGroupPhoto(image, in: chat, completion: completion)
    }

    func removeGroupPhoto(in chat: OCTChat) -> OCTGroupPhotoResult {
        let allowed = groupPhotoEditCheck(in: chat)
        if allowed == .done {
            keepGroupPhoto(nil, in: chat)
        }
        return allowed
    }

    private func keepGroupPhoto(_ jpeg: Data?, in chat: OCTChat) {
        let now = UInt64(max(0, Date().timeIntervalSince1970))
        let held = chat.groupPhotoSetAt != 0 ? OCTGroupPhotoState.removed(at: UInt64(bitPattern: chat.groupPhotoSetAt)) : nil
        let setAt = OCTGroupPhoto.setAt(held: held, now: now)
        let state = jpeg.map { OCTGroupPhotoState.photo($0, setAt: setAt) } ?? OCTGroupPhotoState.removed(at: setAt)
        store(chat) { chat in
            chat.groupPhotoSetAt = Int64(bitPattern: state.setAt)
            chat.groupPhotoSize = Int32(state.size)
            chat.groupPhotoHash = state.digest
            chat.groupPhotoData = jpeg
        }
    }

    // KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md): a demo group keeps the state of its member list here by its chat id
    // in upper case, as a real one keeps it in the profile; nothing goes.
    var memberListHidden: [String: Bool] = [:]

    func groupMemberListHiddenFromUs(in chat: OCTChat) -> Bool {
        guard let chatId = chat.groupChatIdHex?.uppercased(), !KhandaqCommunity.isCommunity(chat) else {
            return false
        }
        return memberListHidden[chatId] == true && !OCTGroupPhoto.isManager(role: selfRole(in: chat).rawValue)
    }

    func groupMemberListHidden(in chat: OCTChat) -> Bool {
        guard let chatId = chat.groupChatIdHex?.uppercased() else {
            return false
        }
        return memberListHidden[chatId] == true
    }

    func groupMemberListEditCheck(in chat: OCTChat) -> OCTGroupHiddenListResult {
        if !OCTGroupPhoto.isChatId(chat.groupChatIdHex) || KhandaqCommunity.isCommunity(chat)
            || !OCTGroupPhoto.isManager(role: selfRole(in: chat).rawValue) {
            return .notAllowed
        }
        return isGroupConnected(for: chat) ? .done : .notConnected
    }

    func setGroupMemberListHidden(_ hidden: Bool, in chat: OCTChat) -> OCTGroupHiddenListResult {
        let allowed = groupMemberListEditCheck(in: chat)
        guard allowed == .done, let chatId = chat.groupChatIdHex?.uppercased() else {
            return allowed
        }
        memberListHidden[chatId] = hidden
        postPeersUpdated(chat)
        return .done
    }

    func groupMemberListHidesMember(publicKey: String, in chat: OCTChat) -> Bool {
        // A key not of 64 hex digits is nobody's, as in objcTox.
        guard OCTGroupPhoto.isChatId(publicKey), groupMemberListHiddenFromUs(in: chat) else {
            return false
        }
        // The role last known: the demo peer's, else the one a member kept from before has.
        let kept = knownMembers(for: chat)?.objects(with: NSPredicate(format: "publicKeyHex ==[c] %@", publicKey))
            .firstObject() as? OCTGroupMember
        let role = peer(withKey: publicKey, in: chat).map { Int($0.peerRole) } ?? kept.map { Int($0.role) } ?? -1
        return !OCTGroupHiddenList.offersContact(hiddenView: true, manager: OCTGroupPhoto.isManager(role: role))
    }

    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md): a demo group keeps no entries; the screens' actions are kept here in
    // their order, each made as `moderationResult` says, and nothing goes.
    private(set) var moderations: [OCTGroupModerationAction] = []
    private(set) var removedBanned: [OCTGroupModerationAction] = []
    var moderationResult = OCTGroupModerationActionResult.done

    func groupModerationRole(ofMember publicKeyHex: String, in chat: OCTChat) -> Int {
        // Rule 1: the demo peer's role, else the one a member kept from before has, else member.
        if let listed = peer(withKey: publicKeyHex, in: chat) {
            return Int(listed.peerRole)
        }
        let kept = knownMembers(for: chat)?.objects(with: NSPredicate(format: "publicKeyHex ==[c] %@", publicKeyHex))
            .firstObject() as? OCTGroupMember
        return kept.map { Int($0.role) } ?? OCTToxGroupRole.user.rawValue
    }

    func groupModerationLists(member publicKeyHex: String, in chat: OCTChat) -> Bool {
        return OCTGroupPhoto.isChatId(publicKeyHex) && peer(withKey: publicKeyHex, in: chat) != nil
    }

    func groupModerate(_ action: OCTGroupModerationAction, in chat: OCTChat) -> OCTGroupModerationActionResult {
        moderations.append(action)
        return moderationResult
    }

    func groupModerationRemoveBanned(_ action: OCTGroupModerationAction, in chat: OCTChat) {
        removedBanned.append(action)
    }

    // Rules 39 and 40: no demo group is left by a removal or a ban; the line of a chat is the one set here.
    var moderationLines: [String: String] = [:]

    func groupModerationLine(in chat: OCTChat) -> String? {
        guard !chat.isInvalidated else {
            return nil
        }
        return moderationLines[chat.uniqueIdentifier]
    }

    // Rule 44: the bans of a chat are the ones set here, by its unique identifier, in the order given (objcTox gives
    // the newest first); the actions above change nothing of them.
    var moderationBans: [String: [OCTGroupModerationEntry]] = [:]

    func groupModerationBans(in chat: OCTChat) -> [OCTGroupModerationEntry] {
        guard !chat.isInvalidated else {
            return []
        }
        return moderationBans[chat.uniqueIdentifier] ?? []
    }

    func groupModerationBanned(member publicKeyHex: String, in chat: OCTChat) -> Bool {
        return groupModerationBans(in: chat).contains { $0.keyHex.caseInsensitiveCompare(publicKeyHex) == .orderedSame }
    }

    // Rule 52: the founder's word stands for the chats of these unique identifiers; each ask is kept in its order and
    // answered as `founderAnswer` says, on the main queue after the call, as objcTox answers.
    var founderWordChats: Set<String> = []
    private(set) var founderAsks: [(role: OCTToxGroupRole, key: String)] = []
    var founderAnswer = OCTGroupFounderWordOutcome.done

    func groupFounderWordStands(in chat: OCTChat) -> Bool {
        return !chat.isInvalidated && founderWordChats.contains(chat.uniqueIdentifier)
    }

    func groupAskFounder(toGive role: OCTToxGroupRole, member publicKeyHex: String, in chat: OCTChat,
                         answer: @escaping (OCTGroupFounderWordOutcome) -> Void) {
        founderAsks.append((role: role, key: publicKeyHex))
        let outcome = founderAnswer
        DispatchQueue.main.async {
            answer(outcome)
        }
    }

    // MARK: - KHANDAQ (GRP-16 stage 3) the topics held

    /// The topics held for each group, by its chat id in upper case: what a test or the demo world puts there.
    var forumTopicsHeldByGroup: [String: [String: OCTForumTopicHeld]] = [:]

    func forumTopicsHeld(in chat: OCTChat) -> [String: OCTForumTopicHeld] {
        guard let chatId = chat.groupChatIdHex?.uppercased(), OCTGroupPhoto.isChatId(chatId) else {
            return [:]
        }
        return forumTopicsHeldByGroup[chatId] ?? [:]
    }

    /// What the profile holds of the topics of the group changed, as objcTox posts it (on the default center here).
    func setForumTopicsHeld(_ held: [String: OCTForumTopicHeld], in chat: OCTChat) {
        guard let chatId = chat.groupChatIdHex?.uppercased(), OCTGroupPhoto.isChatId(chatId) else {
            return
        }
        forumTopicsHeldByGroup[chatId] = held
        NotificationCenter.default.post(name: .octGroupForumTopicsChanged, object: nil,
                                        userInfo: [kOCTGroupForumTopicsChangedGroupIdKey: chatId])
    }

    // MARK: - The demo world

    private func peer(_ peerId: UInt32, in chat: OCTChat?) -> OCTGroupPeer? {
        guard let realm = realm, let chat = chat else {
            return nil
        }
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND peerId == %d", chat.uniqueIdentifier, Int32(bitPattern: peerId))
        let found = OCTGroupPeer.objects(in: realm, with: predicate)
        return found.count > 0 ? found.firstObject() as? OCTGroupPeer : nil
    }

    /// The member of a demo group with this key in it, whatever their number is now.
    private func peer(withKey key: String, in chat: OCTChat) -> OCTGroupPeer? {
        guard let realm = realm, !key.isEmpty else {
            return nil
        }
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND peerPublicKeyHex ==[c] %@", chat.uniqueIdentifier, key)
        let found = OCTGroupPeer.objects(in: realm, with: predicate)
        return found.count > 0 ? found.firstObject() as? OCTGroupPeer : nil
    }

    /// A change to a demo group, written to the demo store so the screens read it back.
    private func store(_ chat: OCTChat?, _ change: (OCTChat) -> Void) {
        guard let realm = realm, let chat = chat, !chat.isInvalidated else {
            return
        }
        realm.beginWriteTransaction()
        change(chat)
        try? realm.commitWriteTransaction()
    }

    private func postPeersUpdated(_ chat: OCTChat) {
        NotificationCenter.default.post(name: .octGroupPeersUpdated, object: nil,
                                        userInfo: [kOCTGroupPeersUpdatedChatUniqueIdentifierKey: chat.uniqueIdentifier])
    }

    private func takeMessageId() -> OCTToxMessageId {
        nextMessageId += 1
        return nextMessageId
    }

    /// The texts waiting in `chat` go, in their order, once a member besides you is online and the group is connected,
    /// as objcTox's flushPendingGroupMessagesForChat sends them (markGroupPendingMessageSent); true when nothing waits.
    @discardableResult
    private func sendWaitingTexts(in chat: OCTChat) -> Bool {
        guard let realm = realm, onlineGroupPeerCount(for: chat) > 0, isGroupConnected(for: chat) else {
            return false
        }
        let messages = waitingTexts(in: chat)
        guard !messages.isEmpty else {
            return true
        }
        realm.beginWriteTransaction()
        for message in messages {
            message.groupPendingSend = false
            message.messageText?.isDelivered = true
            message.messageText?.messageId = takeMessageId()
        }
        try? realm.commitWriteTransaction()
        return true
    }

    /// Our texts waiting in `chat`, oldest first.
    private func waitingTexts(in chat: OCTChat) -> [OCTMessageAbstract] {
        guard let realm = realm else {
            return []
        }
        let waiting = OCTMessageAbstract.objects(in: realm, with: NSPredicate(
                format: "chatUniqueIdentifier == %@ AND groupPendingSend == YES AND messageText != nil", chat.uniqueIdentifier))
            .sortedResults(usingKeyPath: "dateInterval", ascending: true)
        var messages: [OCTMessageAbstract] = []
        for index in 0..<waiting.count {
            if let message = waiting.object(at: index) as? OCTMessageAbstract {
                messages.append(message)
            }
        }
        return messages
    }

    /// DEMO_RETURN: the members away from `chat` (awayPeers) come back four seconds after a second text begins to wait
    /// for them (the first alone leaves time to change it where it waits), and what waited goes, as objcTox sends it
    /// when a member joins.
    private func scheduleReturn(to chat: OCTChat) {
        let number = chat.groupNumber
        guard let away = awayPeers[number], !away.isEmpty, !returnsScheduled.contains(number) else {
            return
        }
        returnsScheduled.insert(number)
        let chatId: String = chat.uniqueIdentifier
        DispatchQueue.main.asyncAfter(deadline: .now() + 4) { [weak self] in
            guard let self = self, let realm = self.realm,
                  let chat = OCTChat.object(in: realm, forPrimaryKey: chatId), !chat.isInvalidated else {
                return
            }
            self.returnsScheduled.remove(number)
            self.onlinePeers[number, default: []].formUnion(self.awayPeers[number] ?? [])
            self.awayPeers[number] = nil
            self.postPeersUpdated(chat)
            self.sendWaitingTexts(in: chat)
        }
    }

    /// A group created on this phone: you are its founder and its only member.
    private func addCreatedGroup(name: String, privacy: OCTToxGroupPrivacyState) -> OCTToxGroupNumber {
        guard realm != nil else {
            return 0
        }
        let number = addDemoGroup(name: name, privacy: privacy)
        selfRoles[number] = .founder
        return OCTToxGroupNumber(number)
    }

    /// A new group in the demo store, numbered after the others; returns its number.
    private func addDemoGroup(name: String, privacy: OCTToxGroupPrivacyState) -> Int32 {
        guard let realm = realm else {
            return 0
        }
        let groups = OCTChat.objects(in: realm, with: NSPredicate(format: "isGroup == YES"))
        var number: Int32 = 100
        for index in 0..<groups.count {
            if let group = groups.object(at: index) as? OCTChat {
                number = max(number, group.groupNumber)
            }
        }
        number += 1
        let chat = OCTChat()
        realm.beginWriteTransaction()
        chat.isGroup = true
        chat.groupNumber = number
        chat.groupName = name
        chat.groupPeerCount = 1
        chat.groupPrivacyState = Int32(privacy.rawValue)
        chat.groupChatIdHex = OCTManagerMock.demoMessageHash()
        chat.lastActivityDateInterval = Date().timeIntervalSince1970
        chat.lastReadDateInterval = chat.lastActivityDateInterval
        realm.add(chat)
        try? realm.commitWriteTransaction()
        return number
    }
}
