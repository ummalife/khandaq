// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 9, 11 and 21), over the sources of objcTox: every add of a row of
/// a group that may be an event hands the row to OCTForumTopics as it is stored, a member's as theirs, and ours as ours
/// as toxcore takes it: at once, each part of a text in its order, or once it waited for the group and went (12.15),
/// never as it begins to wait; a row of the history goes to it again once it comes to name its author (the author's
/// live copy or own relayed copy, the author's signed copy); an edit of an event changes nothing; and leaving the
/// group, either way, or deleting its chat forgets what the profile holds for it. ForumTopicHeldTests and
/// ForumTopicHeldSessionTests hold what each does.
final class ForumTopicHeldWiringTests: XCTestCase {
    private static let groups = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"
    private static let signedHistory = "local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcSignedHistory.m"
    private static let realmManager = "local_pod_repo/objcTox/Classes/Private/Manager/Database/OCTRealmManager.m"

    /// Each add of a text of the group that is no private message and no line of this device, in the method that makes
    /// it, and the take that follows it: a member's with their key and their role; ours with our key and our role, as
    /// toxcore takes it, each part of a text that went as its row is written, a text that waited as it goes.
    private static let adds: [(method: String, add: String, take: String)] = [
        ("sendMessageToChat:text:type:successBlock:failureBlock:",
         "*message = [realmManager addGroupMessageWithText:text",
         "[self.forumTopics takeEventOfRow:message inChat:chat own:YES];"),
        ("sendTextToChat:messages:writtenMs:successBlock:failureBlock:",
         "*made = [realmManager addOwnGroupTexts:kept",
         "[self.forumTopics takeEventOfRow:made[k] inChat:chat own:YES];"),
        ("flushPendingGroupTextMessage:chat:groupNumber:realmManager:",
         "[realmManager markGroupPendingMessageSent:pendingMessage messageId:messageId];",
         "[self.forumTopics takeEventOfRow:pendingMessage inChat:chat own:YES];"),
        ("flushPendingGroupWhole:chat:groupNumber:realmManager:",
         "*rows = [realmManager splitGroupPendingMessage:pendingMessage",
         "[self.forumTopics takeEventOfRow:rows[k] inChat:chat own:YES];"),
        ("tox:groupMessage:type:groupNumber:peerId:messageId:held:textAtMs:",
         "*stored = [realmManager addGroupMessageWithText:message",
         "[self.forumTopics takeEventOfRow:stored inChat:chat own:NO];"),
        ("ownRelayedTextInGroupNumber:syncerPeerId:authorPubkeyHex:messageId:textData:text:",
         "[realmManager makeGroupSyncedMessageOwn:memberCopy",
         "[self.forumTopics takeEventOfRow:memberCopy inChat:chat own:YES];"),
        ("ownRelayedTextInGroupNumber:syncerPeerId:authorPubkeyHex:messageId:textData:text:",
         "*relayedOwn = [realmManager addGroupOwnRelayedMessageWithText:text",
         "[self.forumTopics takeEventOfRow:relayedOwn inChat:chat own:YES];"),
        ("setupHistSyncIfNeeded",
         "*stored = [realmManager addGroupSyncedMessageWithText:text",
         "[self.forumTopics takeEventOfRow:stored inChat:chat own:NO];"),
    ]

    /// The adds of a text of the group in the submanager, each as many times as `adds` has it, with those of ours that
    /// wait, each taken as it goes, in the flush: a text sent that waits, a message of a text that waits whole
    /// (-queueOwnGroupText:...), the parts of a text that wait after one that went, and a caption held for its file.
    private static let addCalls = [
        "[realmManager addGroupPendingMessageWithText:": 1,
        "[realmManager addGroupMessageWithText:": 2,
        "addOwnGroupTexts:": 2,
        "[realmManager addOwnGroupCaptionTexts:": 1,
        "[realmManager splitGroupPendingMessage:": 1,
        "[realmManager makeGroupSyncedMessageOwn:": 1,
        "[realmManager addGroupOwnRelayedMessageWithText:": 1,
        "[realmManager addGroupSyncedMessageWithText:": 1,
    ]

    func testEveryTextOfAGroupGoesToTheTopicsAsItIsStored() throws {
        let source = try ForumTopicWiringTests.source(Self.groups)
        let methods = ForumTopicWiringTests.methods(of: source)
        for add in Self.adds {
            let body = try XCTUnwrap(methods[add.method], add.method)
            try ForumTopicWiringTests.assertInOrder(body, [add.add, add.take])
        }
        // Ours that went at once before the caller hears of it; one that waits, and a caption held for its file, are
        // no event taken as they begin to wait.
        let send = try XCTUnwrap(methods["sendMessageToChat:text:type:successBlock:failureBlock:"])
        try ForumTopicWiringTests.assertInOrder(send, ["*pendingMessage = [realmManager addGroupPendingMessageWithText:text",
                                                       "successBlock(pendingMessage);",
                                                       "*message = [realmManager addGroupMessageWithText:text",
                                                       "[self.forumTopics takeEventOfRow:message inChat:chat own:YES];",
                                                       "successBlock(message);"])
        XCTAssertFalse(send.contains("takeEventOfRow:pendingMessage"), send)
        let caption = try XCTUnwrap(methods["addHeldGroupCaptionWithParts:toChat:"])
        XCTAssertFalse(caption.contains("[self.forumTopics takeEventOfRow:"), caption)
        // A text handed over in its messages: each part that went is taken in its order as its row is written, before
        // what follows it and before the caller hears of it; a part that waits, and a message that waits whole, are no
        // event taken as they begin to wait.
        let text = try XCTUnwrap(methods["sendTextToChat:messages:writtenMs:successBlock:failureBlock:"])
        try ForumTopicWiringTests.assertInOrder(text, ["*made = [realmManager addOwnGroupTexts:kept",
                                                       "for (NSUInteger k = 0; k < went && k < made.count; k++) {",
                                                       "[self.forumTopics takeEventOfRow:made[k] inChat:chat own:YES];",
                                                       "[self followOwnGroupParts:made went:went",
                                                       "successBlock(rows);"])
        let queued = try XCTUnwrap(methods["queueOwnGroupText:dated:chat:wakingWith:"])
        XCTAssertFalse(queued.contains("[self.forumTopics takeEventOfRow:"), queued)
        // One that waited is taken once toxcore took it, with our role then; one that ended while it waited never goes.
        let flush = try XCTUnwrap(methods["flushPendingGroupTextMessage:chat:groupNumber:realmManager:"])
        try ForumTopicWiringTests.assertInOrder(flush, ["if ([OCTAutoDeleteBook isMessage:pendingMessage hiddenAtMs:",
                                                        "sent = [tox groupSendMessage:text",
                                                        "if (! sent) {",
                                                        "[realmManager markGroupPendingMessageSent:pendingMessage messageId:messageId];",
                                                        "[self.forumTopics takeEventOfRow:pendingMessage inChat:chat own:YES];",
                                                        "[self sendLiveSignatureOfGroupMessage:pendingMessage groupNumber:groupNumber];"])
        // A whole that waited goes as its parts: each that went is taken in its order as its row is written, the first
        // in the row the whole waited in, before what follows them.
        let whole = try XCTUnwrap(methods["flushPendingGroupWhole:chat:groupNumber:realmManager:"])
        try ForumTopicWiringTests.assertInOrder(whole, ["error = [self sendGroupParts:parts",
                                                        "*rows = [realmManager splitGroupPendingMessage:pendingMessage",
                                                        "for (NSUInteger k = 0; k < ids.count && k < rows.count; k++) {",
                                                        "[self.forumTopics takeEventOfRow:rows[k] inChat:chat own:YES];",
                                                        "[self followOwnGroupParts:rows went:ids.count"])
        // A row of the history before the sync hears of it.
        let history = try XCTUnwrap(methods["setupHistSyncIfNeeded"])
        try ForumTopicWiringTests.assertInOrder(history, ["insertSyncedMessageBlock:^OCTMessageAbstract *",
                                                          "[self.forumTopics takeEventOfRow:stored inChat:chat own:NO];",
                                                          "return stored;"])
        // No other add of a text of the group, and no other take.
        for (call, count) in Self.addCalls {
            XCTAssertEqual(ForumTopicWiringTests.count(call, in: source), count, call)
        }
        XCTAssertEqual(ForumTopicWiringTests.count("[self.forumTopics takeEventOfRow:", in: source), Self.adds.count + 2)
    }

    /// DESIGN-ngc-signed-history-sync.md section 13: a row of the history names its author once the author's own copy
    /// proves it, live or relayed by them (-proveRelayedGroupTextInChat:...), or the author's signed copy does (a
    /// verdict of OCTNgcSignedHistory); its event is taken then.
    func testARowOfTheHistoryGoesToTheTopicsAgainOnceItNamesItsAuthor() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.groups))
        let prove = try XCTUnwrap(methods["proveRelayedGroupTextInChat:messageId:text:authorKeyHex:"])
        try ForumTopicWiringTests.assertInOrder(prove, ["[self.signedHistory recordLiveCopyProofForGroupId:chatIdHex",
                                                        "[self.forumTopics takeEventOfRow:relayed inChat:chat own:NO];"])

        let setup = try XCTUnwrap(methods["setupSignedHistoryIfNeeded"])
        try ForumTopicWiringTests.assertInOrder(setup, ["self.signedHistory = [[OCTNgcSignedHistory alloc]",
                                                        "self.signedHistory.verdictStoredBlock = ^",
                                                        "takeForumTopicEventOfVerdictInGroupId:groupId",
                                                        "messageId:messageId",
                                                        "authorKeyHex:authorPubHex",
                                                        "text:text];"])
        let verdict = try XCTUnwrap(methods["takeForumTopicEventOfVerdictInGroupId:messageId:authorKeyHex:text:"])
        try ForumTopicWiringTests.assertInOrder(verdict, ["hasPrefix:kOCTForumTopicEventPrefix",
                                                          "groupHistorySync == YES",
                                                          "forumTopicTaken == NO",
                                                          "messageText.messageId == %d",
                                                          "[realmManager firstRowOfPredicate:predicate",
                                                          "authorKeyHex:authorKeyHex];",
                                                          "[self.forumTopics takeEventOfRow:row inChat:chat own:NO];"])

        let signed = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.signedHistory))
        let handle = try XCTUnwrap(signed["handleIncomingPacketWithGroupNumber:peerId:data:"])
        try ForumTopicWiringTests.assertInOrder(handle, ["self.setValueBlock(row, verdict);",
                                                         "self.verdictStoredBlock(groupId, st.msgId, authorHex,",
                                                         "[self scheduleVerdictRefreshForGroupId:groupId];"])
    }

    /// Rule 11: an edit (0x41) of an event changes nothing, taken or not, before last-write-wins and the edit itself.
    func testAnEditOfAnEventChangesNothing() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.groups))
        let edit = try XCTUnwrap(methods["handleIncomingGroupEditPacketWithGroupNumber:peerId:data:"])
        try ForumTopicWiringTests.assertInOrder(edit, ["if (! found || found.messageText == nil) {",
                                                       "if ([OCTForumTopicRules readEvent:found.messageText.text].event != nil) {",
                                                       "return YES;",
                                                       "if (found.edited && found.editedTimestamp >= (NSTimeInterval)editTs) {",
                                                       "applyEditWithText:newText"])
    }

    /// Rule 21: leaving the group forgets what the profile holds for it, whether its history is kept or not (a group
    /// toxcore no longer has too), and so does deleting its chat; a history cleared keeps it.
    func testLeavingTheGroupOrDeletingItsChatForgetsItsTopics() throws {
        let methods = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.groups))
        let leave = try XCTUnwrap(methods["leaveGroupWithNumber:partMessage:error:"])
        try ForumTopicWiringTests.assertInOrder(leave, ["[self.memberHistoryClient leftChatId:deferredChatIdHex ?: chatIdHex];",
                                                        "[[self.dataSource managerGetRealmManager] "
                                                            + "forgetForumTopicsOfGroupId:deferredChatIdHex ?: chatIdHex];",
                                                        "if (error) {"])
        let keeping = try XCTUnwrap(methods["leaveGroupKeepingHistoryInChat:error:"])
        try ForumTopicWiringTests.assertInOrder(keeping, ["[realmManager markGroupLeftKeepingHistoryForChat:chat];",
                                                          "[realmManager forgetForumTopicsOfGroupId:chat.groupChatIdHex];",
                                                          "return YES;"])

        let realm = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.realmManager))
        let remove = try XCTUnwrap(realm["removeAllMessagesInChat:removeChat:"])
        try ForumTopicWiringTests.assertInOrder(remove, ["[self.realm beginWriteTransaction];",
                                                         "if (removeChat) {",
                                                         "if (chat.isGroup) {",
                                                         "[OCTForumTopicBook forgetGroupId:chat.groupChatIdHex realm:self.realm];",
                                                         "[self.realm deleteObject:chat];",
                                                         "else {",
                                                         "[self.realm commitWriteTransaction];"])
        XCTAssertEqual(ForumTopicWiringTests.count("[OCTForumTopicBook forgetGroupId:", in: remove), 1)
    }
}
