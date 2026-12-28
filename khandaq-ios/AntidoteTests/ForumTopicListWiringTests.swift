// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.6, 12.7 and 12.10), over the sources of objcTox: where the list of
/// the topics comes and goes. The packet 02 71 is read by either path, before the photos and so before the check of an
/// observer and of a member hidden here (rules 22 to 27); a peer that joins and a member made member, by the role the
/// event says, are told the topics (rule 29); a join of our own, which objcTox hears as the group connected, starts the
/// asks again (rule 30); leaving a group, either way, or deleting its chat forgets what the session keeps of its topics
/// (rule 21); a wake of ours says the topic its text or its file stands in, with the title held here, once there is
/// someone to wake (rule 37); and the platform goes to toxcore and the profile as the photo of the group does, the pace
/// by a clock that goes on while the device sleeps. ForumTopicListRuntimeTests holds what each does.
final class ForumTopicListWiringTests: XCTestCase {
    private static let groups = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"
    private static let realmManager = "local_pod_repo/objcTox/Classes/Private/Manager/Database/OCTRealmManager.m"

    private func groupMethods() throws -> [String: String] {
        return ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.groups))
    }

    func testAPacket0271IsReadBeforeThePhotosWhicheverWayItComes() throws {
        let source = try ForumTopicWiringTests.source(Self.groups)
        let methods = ForumTopicWiringTests.methods(of: source)
        let take = ["if ([OCTForumTopics isPacket:data]) {",
                    "[self.forumTopics packet:data groupNumber:groupNumber peerId:peerId];",
                    "return;",
                    "if ([OCTGroupPhotos isGroupPhotoPacket:data]) {",
                    "if ([self isBlockedIncomingPeerId:peerId groupNumber:groupNumber]) {"]
        let group = try XCTUnwrap(methods["tox:groupCustomPacketWithGroupNumber:peerId:data:"])
        let setting = "if ([OCTNewMemberHistory isPacket:data withId:kOCTNewMemberHistoryPacketSetting]) {"
        try ForumTopicWiringTests.assertInOrder(group, ["if (selfPeerId > 0 && peerId == selfPeerId) {",
                                                        "if ([OCTSubmanagerGroupsImpl isGroupLeaveNoticePacket:data]) {",
                                                        setting] + take)
        let peer = try XCTUnwrap(methods["tox:groupCustomPrivatePacketWithGroupNumber:peerId:data:"])
        try ForumTopicWiringTests.assertInOrder(peer, ["if (selfPeerId > 0 && peerId == selfPeerId) {"] + take)
        XCTAssertEqual(ForumTopicWiringTests.count("[self.forumTopics packet:", in: source), 2)
    }

    func testAPeerThatJoinsAndAMemberMadeMemberAreToldTheTopics() throws {
        let methods = try groupMethods()
        let join = try XCTUnwrap(methods["tox:groupPeerJoinWithGroupNumber:peerId:"])
        try ForumTopicWiringTests.assertInOrder(join, [
            "OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];",
            "if (selfPeerId == 0 || peerId != selfPeerId) {",
            "[self.groupHiddenLists peerJoinedGroupNumber:groupNumber peerId:peerId];",
            "[self.forumTopics peerJoinedChat:chat groupNumber:groupNumber peerId:peerId madeMember:NO];",
            "[self groupFileSourceJoinedGroupNumber:groupNumber peerId:peerId];",
        ])

        // Made member from observer: by the role the event says, after the roles are written.
        let moderation = try XCTUnwrap(methods["tox:groupModerationWithGroupNumber:sourcePeerId:targetPeerId:event:"])
        let madeMember = "if \\(event == OCTToxGroupModEventUser\\) \\{\\s*"
            + "\\[self\\.forumTopics peerJoinedChat:chat groupNumber:groupNumber peerId:targetPeerId madeMember:YES\\];\\s*\\}"
        XCTAssertNotNil(moderation.range(of: madeMember, options: .regularExpression), moderation)
        try ForumTopicWiringTests.assertInOrder(moderation, ["if (chat) {",
                                                             "setGroupPeerRole:role peerId:targetPeerId chat:chat];",
                                                             "[self refreshPeersForChat:chat];",
                                                             "if (event == OCTToxGroupModEventUser) {",
                                                             "OCTLogInfo(@\"NGC group moderation"])
        XCTAssertEqual(ForumTopicWiringTests.count("[self.forumTopics peerJoinedChat:",
                                                   in: try ForumTopicWiringTests.source(Self.groups)), 2)
    }

    /// objcTox has no callback of a join of our own: the group connected is one, as the sync of the history and the
    /// announce of our key take it.
    func testAJoinOfOurOwnStartsTheAsksAgain() throws {
        let status = try XCTUnwrap(try groupMethods()["tox:groupConnectionStatusChanged:groupNumber:"])
        try ForumTopicWiringTests.assertInOrder(status, ["if (chat) {",
                                                         "[self refreshPeersForChat:chat];",
                                                         "if (status > 0) {",
                                                         "[self.histSync handleGroupConnectedWithGroupNumber:groupNumber];",
                                                         "[self scheduleGroupPresenceBroadcast];",
                                                         "[self.forumTopics selfJoinedChat:chat];",
                                                         "postNotificationName:kOCTGroupConnectionStatusChangeNotification"])
        XCTAssertEqual(ForumTopicWiringTests.count("[self.forumTopics selfJoinedChat:",
                                                   in: try ForumTopicWiringTests.source(Self.groups)), 1)
    }

    func testLeavingAGroupEitherWayOrDeletingItsChatForgetsWhatTheSessionKeepsOfItsTopics() throws {
        let source = try ForumTopicWiringTests.source(Self.groups)
        let methods = ForumTopicWiringTests.methods(of: source)
        let leave = try XCTUnwrap(methods["leaveGroupWithNumber:partMessage:error:"])
        try ForumTopicWiringTests.assertInOrder(leave, ["forgetForumTopicsOfGroupId:deferredChatIdHex ?: chatIdHex];",
                                                        "[self.forumTopics forgetChatId:deferredChatIdHex ?: chatIdHex];",
                                                        "if (error) {"])
        let keeping = try XCTUnwrap(methods["leaveGroupKeepingHistoryInChat:error:"])
        try ForumTopicWiringTests.assertInOrder(keeping, ["[realmManager forgetForumTopicsOfGroupId:chat.groupChatIdHex];",
                                                          "[self.forumTopics forgetChatId:chat.groupChatIdHex];",
                                                          "return YES;"])
        let remove = try XCTUnwrap(methods["removeAllMessagesInChat:removeChat:leaveGroup:"])
        try ForumTopicWiringTests.assertInOrder(remove, ["NSString *photoChatId = removeChat ? chat.groupChatIdHex : nil;",
                                                         "[realmManager removeAllMessagesInChat:chat removeChat:removeChat];",
                                                         "if ([OCTGroupPhoto isChatId:photoChatId]) {",
                                                         "[self.groupHiddenLists forgetChatId:photoChatId];",
                                                         "[self.forumTopics forgetChatId:photoChatId];"])
        XCTAssertEqual(ForumTopicWiringTests.count("[self.forumTopics forgetChatId:", in: source), 3)
    }

    func testAWakeOfOursSaysTheTopicItStandsInWithTheTitleHeldHere() throws {
        let methods = try groupMethods()
        for wake in ["wakeAwayContactsForGroupTextWithMessageId:text:groupNumber:",
                     "wakeAwayContactsForWaitingGroupText:groupNumber:"] {
            let body = try XCTUnwrap(methods[wake], wake)
            try ForumTopicWiringTests.assertInOrder(body, ["NSString *topic = [OCTForumTopicRules readBlock:text].topic;",
                                                           "[weakSelf wakeAwayContactsInGroupNumber:groupNumber",
                                                           "extraFields:(topic != nil ? @{@\"tid\": topic} : nil)"])
        }
        let file = try XCTUnwrap(methods["wakeAwayContactsForGroupFileWithMsgIdHex:fileName:groupNumber:"])
        try ForumTopicWiringTests.assertInOrder(file, ["NSString *body = album.count == 0",
                                                       "[album removeObjectForKey:@\"k\"];",
                                                       "NSString *topic = [OCTForumTopicRules fileTopicOfId:msgIdHex inGroup:YES];",
                                                       "album[@\"tid\"] = topic;",
                                                       "extraFields:album"])

        // The title held is read once there is someone to wake, and goes with the topic id into the fields.
        let general = try XCTUnwrap(methods["wakeAwayContactsInGroupNumber:kind:body:extraFields:mentionedKeys:eventKeyBlock:"])
        try ForumTopicWiringTests.assertInOrder(general, ["if (targets.count == 0) {",
                                                          "[own addEntriesFromDictionary:extraFields];",
                                                          "NSString *topicId = own[@\"tid\"];",
                                                          "[own removeObjectForKey:@\"tid\"];",
                                                          "[OCTPushPreview addForumTopicWakeFields:own",
                                                          "title:[self.forumTopics titleHeldOfTopic:topicId chatId:chatIdHex]];",
                                                          "[OCTPushPreview groupWakeFieldsWithFields:own"])
    }

    func testThePlatformGoesToToxcoreAndTheProfileAsThePhotoOfTheGroupDoes() throws {
        let methods = try groupMethods()
        let elapsed = try XCTUnwrap(methods["forumTopicElapsedMs"])
        XCTAssertTrue(elapsed.contains("clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW)"), elapsed)
        let send = try XCTUnwrap(methods["forumTopicSendToPeer:group:packet:"])
        XCTAssertTrue(send.contains("[self groupPhotoSendToPeer:peerId group:groupNumber packet:packet]"), send)
        let photoSend = try XCTUnwrap(methods["groupPhotoSendToPeer:group:packet:"])
        XCTAssertTrue(photoSend.contains("groupSendCustomPrivatePacket:packet groupNumber:groupNumber peerId:peerId lossless:YES"),
                      photoSend)
        let peer = try XCTUnwrap(methods["forumTopicPeerOfKey:group:"])
        XCTAssertTrue(peer.contains("[self groupPhotoPeerOfKey:key.uppercaseString group:groupNumber]"), peer)
        let held = try XCTUnwrap(methods["forumTopicHeldOfChatId:"])
        XCTAssertTrue(held.contains("forumTopicsHeldOfGroupId:chatId]"), held)
        let offer = try XCTUnwrap(methods["forumTopicOfferTopics:topicIds:chatId:"])
        XCTAssertTrue(offer.contains("offerForumTopics:topics topicIds:topicIds groupId:chatId]"), offer)

        // The realm manager labels the group in the write that takes a topic, and the walk of its rows starts after it.
        let realm = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.realmManager))
        let offers = try XCTUnwrap(realm["offerForumTopics:topicIds:groupId:"])
        try ForumTopicWiringTests.assertInOrder(offers, ["dispatch_sync(self.queue, ^{",
                                                         "[self.realm beginWriteTransaction];",
                                                         "[OCTForumTopicBook offerTopics:topics",
                                                         "[self.realm cancelWriteTransaction];",
                                                         "[OCTForumTopicPlaces labelChat:chat realm:self.realm];",
                                                         "[self.realm commitWriteTransaction:&error]",
                                                         "[self walkTopicTimesIfWantedOfChat:chatId];"])
        // And so does the write that takes the topic of an event (rule 9): the row of an event of a member hidden here
        // labels nothing as it is stored (rules 8, 33 and 42), and a topic held gives the group topics all the same.
        let one = try XCTUnwrap(realm["offerForumTopic:topicId:groupId:markingRow:"])
        try ForumTopicWiringTests.assertInOrder(one, ["OCTChat *chat = [self chatWithGroupChatIdHex:groupId];",
                                                      "dispatch_sync(self.queue, ^{",
                                                      "[self.realm beginWriteTransaction];",
                                                      "[OCTForumTopicBook offerTopic:topic",
                                                      "[self.realm cancelWriteTransaction];",
                                                      "[OCTForumTopicPlaces labelChat:chat realm:self.realm];",
                                                      "[self.realm commitWriteTransaction:&error]",
                                                      "[self walkTopicTimesIfWantedOfChat:chatId];"])
    }
}
