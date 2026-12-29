// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md): where objcTox hands a group's moderation to OCTGroupModerations and asks
 it, read in its sources: both packet paths after the hidden list and before the block check (rule 22), the join of
 another peer and a member made member (rules 24 and 28), the join of our own (rule 25), toxcore's removal of us before
 anything else of its event (rules 39 and 42), the joins that a ban refuses, and the question of an invitation from
 someone who is not a contact, which says a ban by a toast (rule 40), the line gone with a join again and with the
 chat, the entries gone with a group deleted and kept with one left keeping its history (rule 74), none of it in a
 backup (rule 75), and what the submanager does for the moderation: the removal, the leave and a member's role.
 What the entries take and keep out (rules 30, 32 and 36, Q16): a text, a file, an edit and a reaction that come live
 asked of before anything tells of them, the author's own 01 42 not, and the rows that a deletion, a purge or that
 01 42 takes going as a message whose end came goes. And the founder's word (section 10.2): a friend's packet 162 of
 why 06, 07 or 08 handed to OCTGroupFounderWord between member proof and the invitations, with toxcore's length; member
 proof's answers and a contact gone offline, the joins of a peer and our own, and a group left or deleted, each
 reaching the word; and what the submanager does for it. As Android's GroupModerationWiringTest, the live part of its
 GroupModerationFiltersWiringTest and the wiring of its GroupFounderWordTest.
 */
final class GroupModerationWiringTests: XCTestCase {
    private static let groups = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"
    private static let realm = "local_pod_repo/objcTox/Classes/Private/Manager/Database/OCTRealmManager.m"
    private static let tox = "local_pod_repo/objcTox/Classes/Private/Wrapper/OCTTox.m"
    private static let delegate = "local_pod_repo/objcTox/Classes/Public/Wrapper/OCTToxDelegate.h"
    private static let fileTransfer = "local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupFileTransfer.m"
    private static let fileTransferHeader = "local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupFileTransfer.h"
    private static let histSync = "local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupHistSync.m"
    private static let histSyncHeader = "local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupHistSync.h"
    /// The heads of the packets of a serve of the 130 minutes and of its long part (OCTSubmanagerGroupsImpl).
    private static let recentHead = "- (NSArray<OCTNgcHistoryServePacket *> *)recentHistoryPacketsOfGroupNumber:"
        + "(uint32_t)groupNumber\n"
    private static let longHead = "self.histSync.historyLongPartPacketsForGroupBlock = "
        + "^NSArray<OCTNgcHistoryServePacket *> *"
    private static let memberHistoryServer = "local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNewMemberHistoryServer.m"
    private static let session = "Antidote/ActiveSessionCoordinator.swift"

    func testBothPacketPathsHandTheModerationOnAfterTheHiddenListAndBeforeTheBlockCheck() throws {
        let impl = try Self.source(Self.groups)
        let list = "[self.groupHiddenLists packet:data groupNumber:groupNumber peerId:peerId];\n        return;\n    }\n"
        let ours = "    if ([OCTGroupModeration isModerationPacket:data]) {\n"
            + "        [self.groupModerations packet:data groupNumber:groupNumber peerId:peerId];\n"
            + "        return;\n    }\n"
        for head in ["- (void)tox:(OCTTox *)tox groupCustomPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber\n",
                     "- (void)tox:(OCTTox *)tox groupCustomPrivatePacketWithGroupNumber:(OCTToxGroupNumber)groupNumber\n"] {
            let body = try XCTUnwrap(Self.body(of: head, in: impl), head)
            Self.assertInOrder(body, ["if ([self isGroupNumberBeingLeft:groupNumber]) {", list, ours,
                                      "if ([self isBlockedIncomingPeerId:peerId groupNumber:groupNumber]) {"], head)
        }
        XCTAssertEqual(Self.count("[self.groupModerations packet:", in: impl), 2, "the two paths alone")
    }

    func testTheJoinsOfOthersAndOurOwnAndAMemberMadeMember() throws {
        let impl = try Self.source(Self.groups)
        let join = try XCTUnwrap(Self.body(of: "- (void)tox:(OCTTox *)tox groupPeerJoinWithGroupNumber:(OCTToxGroupNumber)groupNumber "
                                           + "peerId:(uint32_t)peerId\n", in: impl))
        Self.assertInOrder(join, ["if ([self isGroupNumberBeingLeft:groupNumber]) {",
                                  "if (selfPeerId == 0 || peerId != selfPeerId) {",
                                  "[self.groupHiddenLists peerJoinedGroupNumber:groupNumber peerId:peerId];",
                                  "        [self.groupModerations peerJoinedGroupNumber:groupNumber peerId:peerId];\n",
                                  "        @autoreleasepool {\n"
                                      + "            [self groupFileSourceJoinedGroupNumber:groupNumber peerId:peerId];\n"
                                      + "        }\n    }\n"],
                           "the join of another peer, in its branch")

        let connected = try XCTUnwrap(Self.body(of: "- (void)tox:(OCTTox *)tox groupConnectionStatusChanged:(int32_t)status\n",
                                                in: impl))
        Self.assertInOrder(connected, ["if ([self isGroupNumberBeingLeft:groupNumber]) {",
                                       "        if (status > 0) {\n            [self setupHistSyncIfNeeded];",
                                       "[self.memberHistoryClient peersChangedInGroupNumber:groupNumber];",
                                       "[self.groupModerations selfJoinedGroupNumber:groupNumber];"], "the join of our own")

        let moderation = try Self.moderationEvent(in: impl)
        Self.assertInOrder(moderation, ["[[self.dataSource managerGetRealmManager] setGroupPeerRole:role peerId:targetPeerId chat:chat];",
                                        "[self refreshPeersForChat:chat];",
                                        "        if (named && event == OCTToxGroupModEventUser && targetPeerId != selfPeerId) {\n"
                                        + "            [self.groupModerations madeMemberGroupNumber:groupNumber peerId:targetPeerId];\n"
                                        + "        }\n"], "a member made member")
        for call in ["[self.groupModerations peerJoinedGroupNumber:", "[self.groupModerations selfJoinedGroupNumber:",
                     "[self.groupModerations madeMemberGroupNumber:"] {
            XCTAssertEqual(Self.count(call, in: impl), 1, call)
        }
    }

    func testARemovalOfOurselvesIsTakenFromToxcoresEventBeforeAnythingElseOfIt() throws {
        let impl = try Self.source(Self.groups)
        let moderation = try Self.moderationEvent(in: impl)
        Self.assertInOrder(moderation, [
            "if ([self isGroupNumberBeingLeft:groupNumber]) {",
            "    NSError *selfError = nil;\n"
                + "    const uint32_t selfPeerId = [tox groupSelfPeerIdForGroupNumber:groupNumber error:&selfError];\n"
                + "    const BOOL named = ! selfError && sourcePeerId != UINT32_MAX && targetPeerId != UINT32_MAX;\n"
                + "    if (named && event == OCTToxGroupModEventKick && targetPeerId == selfPeerId) {\n"
                + "        [self.groupModerations removedGroupNumber:groupNumber];\n"
                + "    }\n",
            "OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];",
        ], "our removal")
        XCTAssertEqual(Self.count("[self.groupModerations removedGroupNumber:", in: impl), 1)
    }

    /// Rule 40: both ways into toxcore of a group refuse it while it is kept with the line of a ban, before toxcore is
    /// asked; the third, a group's own join again, never joins a group left (prepareChatForGroupActivity), which a removal
    /// and a ban make it.
    func testAJoinIsRefusedWhileABanIsKeptBeforeToxcoreIsAsked() throws {
        let impl = try Self.source(Self.groups)
        let byId = try XCTUnwrap(Self.body(of: "- (OCTToxGroupNumber)joinGroupWithChatIdHex:(NSString *)chatIdHex\n"
                                           + "                                   peerName:(NSString *)peerName\n"
                                           + "                                   password:(NSString *)password\n"
                                           + "                               announceJoin:(BOOL)announceJoin\n", in: impl))
        Self.assertInOrder(byId, ["NSString *normalizedChatIdHex = [self normalizedGroupChatIdHexString:chatIdHex];",
                                  "OCTToxErrorGroupJoinBadChatId",
                                  "    if ([self.groupModerations refusesJoinOfChatId:normalizedChatIdHex]) {\n",
                                  "*error = [OCTTox createErrorWithCode:OCTToxErrorGroupJoinBanned\n",
                                  "        return kOCTToxGroupNumberFailure;\n    }\n",
                                  "[self performSyncOnToxQueue:^(OCTTox *tox) {",
                                  "[tox groupJoinWithChatIdHex:normalizedChatIdHex"], "a join by the group's ID")

        let invite = try XCTUnwrap(Self.body(of: "- (nullable OCTChat *)acceptGroupInviteFromFriendNumber:(OCTToxFriendNumber)friendNumber\n"
                                             + "                                             inviteData:(NSData *)inviteData\n"
                                             + "                                              groupName:(NSString *)groupName\n"
                                             + "                                               password:(NSString *)password\n"
                                             + "                                           announceJoin:(BOOL)announceJoin\n",
                                             in: impl))
        Self.assertInOrder(invite, ["NSString *chatIdHex = [self normalizedGroupChatIdHexString:[self chatIdHexFromInviteData:inviteData]];",
                                    "    if ([self.groupModerations refusesJoinOfChatId:chatIdHex]) {\n",
                                    "*error = [OCTTox createErrorWithCode:OCTToxErrorGroupInviteAcceptBanned\n",
                                    "        return nil;\n    }\n",
                                    "[self performSyncOnToxQueue:^(OCTTox *tox) {",
                                    "[tox groupInviteAcceptWithFriendNumber:friendNumber"], "an invitation")

        let again = try XCTUnwrap(Self.body(of: "- (BOOL)prepareChatForGroupActivity:(OCTChat *)chat\n", in: impl))
        Self.assertInOrder(again, ["if ([realmManager isGroupLeftForChat:chat]) {", "[tox groupJoinWithChatIdHex:chatIdHex"],
                           "a group's own join again")
        XCTAssertEqual(Self.count("[tox groupJoinWithChatIdHex:", in: impl), 2, "another way into toxcore")
        XCTAssertEqual(Self.count("[tox groupInviteAcceptWithFriendNumber:", in: impl), 1, "another way into toxcore")
        XCTAssertEqual(Self.count("refusesJoinOfChatId:", in: impl), 2)

        // Our removal and our ban leave the group keeping its history: a group left.
        XCTAssertTrue(impl.contains("- (void)moderationLeaveChatId:(NSString *)chatId\n{\n"))
        let leave = try XCTUnwrap(Self.body(of: "- (void)moderationLeaveChatId:(NSString *)chatId\n", in: impl))
        XCTAssertTrue(leave.contains("if (! [self leaveGroupKeepingHistoryInChat:chat error:&error]) {"), leave)
    }

    /// Rule 40: the question of an invitation from someone who is not a contact (only a contact invites in toxcore, so
    /// no test brings one) says the line of a ban by a toast, as the card of an invitation does, and any other refusal
    /// by its alert, as before.
    func testTheQuestionOfAnInvitationFromSomeoneNotAContactSaysABanByAToast() throws {
        let session = try Self.source(Self.session)
        let question = try XCTUnwrap(Self.body(of: "func showGroupInviteAlert(friendNumber: OCTToxFriendNumber, "
                                               + "inviteData: Data, groupName: String?) {\n", in: session))
        Self.assertBareInOrder(question, ["catch let error as NSError {",
                                          """
                                          if let line = AirGroupJoinError.invitationBanned(error) {
                                              AirToast.show(line, in: self.window)
                                          }
                                          else {
                                              handleErrorWithType(.acceptGroupInvite, error: error)
                                          }
                                          """], "the question of an invitation")
        XCTAssertEqual(Self.count("handleErrorWithType(", in: question), 1, "the question tells a refusal twice")
    }

    /// The line goes with the mark of a group left: in the group again (getOrCreateGroupChat) and with the chat's row, each
    /// in the write of that mark.
    func testTheLineGoesWithTheMarkOfAGroupLeft() throws {
        let realm = try Self.source(Self.realm)
        let again = try XCTUnwrap(Self.body(of: "- (OCTChat *)getOrCreateGroupChatWithGroupNumber:(uint32_t)groupNumber\n", in: realm))
        Self.assertInOrder(again, ["[self.realm beginWriteTransaction];",
                                   "forPrimaryKey:[kOCTGroupLeftKeyPrefix stringByAppendingString:chat.uniqueIdentifier]];",
                                   "forPrimaryKey:[kOCTGroupOutKeyPrefix stringByAppendingString:chat.uniqueIdentifier]];",
                                   "[self.realm deleteObject:out];",
                                   "[self.realm commitWriteTransaction];"], "in the group again")
        XCTAssertTrue(realm.contains("for (NSString *prefix in @[kOCTGroupMutedMembersKeyPrefix, kOCTGroupLeftKeyPrefix, "
                                     + "kOCTGroupOutKeyPrefix]) {"), "the chat deleted")
        XCTAssertEqual(Self.count("kOCTGroupOutKeyPrefix", in: realm), 5, "the line read, written and taken elsewhere")
    }

    /// Rules 74 and 75: the entries go with a group deleted, after its photo and its hidden list, and stay with one left
    /// keeping its history; no backup reads them or the line.
    func testTheEntriesGoWithAGroupDeletedAndNeverIntoABackup() throws {
        let impl = try Self.source(Self.groups)
        Self.assertInOrder(impl, ["    if ([OCTGroupPhoto isChatId:photoChatId]) {\n        [self.groupPhotos forgetChatId:photoChatId];",
                                  "        [self.groupHiddenLists forgetChatId:photoChatId];",
                                  "        [self.groupModerations forgetChatId:photoChatId];\n"], "a group deleted")
        XCTAssertEqual(Self.count("[self.groupModerations forgetChatId:", in: impl), 1)
        let leave = try XCTUnwrap(Self.body(of: "- (BOOL)leaveGroupKeepingHistoryInChat:(OCTChat *)chat error:(NSError **)error\n",
                                            in: impl))
        XCTAssertFalse(leave.contains("groupModerations"), "a group left keeping its history lost its entries")

        let app = Self.root.appendingPathComponent("Antidote")
        let backup = try FileManager.default.contentsOfDirectory(atPath: app.path)
            .filter { $0.hasPrefix("ProfileBackup") && $0.hasSuffix(".swift") }
        XCTAssertGreaterThanOrEqual(backup.count, 7, "the files of the backup")
        for file in backup {
            let source = try String(contentsOf: app.appendingPathComponent(file), encoding: .utf8)
            for word in ["kqmod", "kqgroupout", OCTGroupModerations.rowPrefix(), "Moderation", "moderation"] {
                XCTAssertFalse(source.contains(word), "\(file): \(word)")
            }
        }
    }

    /// What the submanager does for the moderation: the removal of a member as Remove from the group does it, the leave
    /// as Leave and keep the history, a member's role as the hidden list reads it, and a change said as the hidden list's.
    func testWhatTheSubmanagerDoesForTheModeration() throws {
        let impl = try Self.source(Self.groups)
        let remove = try XCTUnwrap(Self.body(of: "- (BOOL)moderationRemovePeer:(uint32_t)peerId group:(uint32_t)groupNumber\n", in: impl))
        XCTAssertTrue(remove.contains("const BOOL removed = [self kickPeerWithId:peerId inChat:chat error:&error];"), remove)
        let role = try XCTUnwrap(Self.body(of: "- (NSInteger)moderationMemberRoleOfKey:(NSString *)key chatId:(NSString *)chatId\n",
                                           in: impl))
        XCTAssertTrue(role.contains("[self lastKnownRoleOfMemberWithPublicKey:key inChat:chat]"), role)
        XCTAssertTrue(role.contains("return role >= 0 ? role : OCTToxGroupRoleUser;"), role)
        let changed = try XCTUnwrap(Self.body(of: "- (void)moderationChangedOfChatId:(NSString *)chatId\n", in: impl))
        XCTAssertEqual(changed, "{\n    [self hiddenListChangedOfChatId:chatId];")
        let made = try XCTUnwrap(Self.body(of: "- (OCTGroupModerations *)groupModerations\n", in: impl))
        XCTAssertTrue(made.contains("_groupModerations = [[OCTGroupModerations alloc] initWithPlatform:self];"), made)
    }

    // MARK: - What the entries take and keep out (rules 30, 32 and 36, Q16)

    /// A text that comes live is asked of after the block check and the notice of a large file, as Android asks of it,
    /// and before anything tells of it: the chat, toxcore's pace, the member's presence, its row and its receipt; the
    /// notification its push preview showed goes. A message private to the group is no message of the group.
    func testATextThatComesLiveIsCheckedBeforeAnythingTellsOfIt() throws {
        let impl = try Self.source(Self.groups)
        let live = try XCTUnwrap(Self.body(of: "  messageId:(uint32_t)messageId\n       held:(BOOL)held\n   textAtMs:(int64_t)textAtMs\n",
                                           in: impl))
        Self.assertBareInOrder(live, [
            "if ([self isBlockedIncomingPeerId:peerId groupNumber:groupNumber]) { return; }",
            "NSInteger (^fate)(OCTChat *, NSString *, NSString *, int64_t, BOOL, BOOL) = self.largeFileNoticeFate;",
            "if (! [self.groupModerations admitsLiveOfChatId:[tox groupChatIdHexForGroupNumber:groupNumber error:nil]"
                + " author:senderPubkeyHex what:kOCTGroupModerationWhatMessage anchor:[OCTGroupModeration textAnchorOfId:messageId]]) {"
                + " [OCTAutoDeleteBook postRefusedEvent:[OCTPushPreview groupTextEventKeyWithMessageId:messageId"
                + " senderPeerKeyHex:senderPubkeyHex] center:[self.dataSource managerGetNotificationCenter]]; return; }",
            "if (! chat) {", "[self holdPaceForGroupText:message",
            "[self noteGroupLiveTextInChat:chat peerId:peerId publicKeyHex:senderPubkeyHex];",
            "OCTMessageAbstract *stored = [realmManager addGroupMessageWithText:message",
            "[self.histSync sendDeliveryReceiptForMessageId:messageId",
        ], "a text that comes live")
        let privately = try XCTUnwrap(Self.body(of: "- (void)tox:(OCTTox *)tox groupPrivateMessage:(NSString *)message\n", in: impl))
        XCTAssertFalse(privately.contains("groupModerations"), "a message private to the group was asked of")
    }

    /// A file that comes live is asked of by the member that sends it, before its assembly: a file of one packet and a
    /// BEGIN keep nothing, no row and no transfer, after the notice of v2 its BEGIN names and before a source or the
    /// downloads rule is asked; and one whole that has no row, taken while it came, has its copy go. The notification
    /// its push preview showed goes. So are a BEGIN that reaches the main thread with no row yet and a file with none
    /// that comes as a ban comes to hold (testAFileUnderWayStopsAsABanThatKeepsItOutComesToHold).
    func testAFileThatComesLiveIsCheckedByItsSenderBeforeItsAssemblyAndAtItsEnd() throws {
        let transfer = try Self.source(Self.fileTransfer)
        let packet = try XCTUnwrap(Self.body(of: "- (void)handleIncomingPacketWithGroupNumber:(uint32_t)groupNumber\n", in: transfer))
        Self.assertBareInOrder(packet, [
            "named(groupNumber, peerPublicKeyHex, begin.noticeHash);",
            "if ((pkt == kOCTNgcPktFileSingle || pkt == kOCTNgcPktFileBegin)"
                + " && [self keepsOutFileData:data groupNumber:groupNumber peerPublicKeyHex:peerPublicKeyHex]) { return; }",
            "sourced = [self sourcedFileOfBeginData:data",
            "! [self takesBeginData:data", "! [self takesSingleData:data", "dispatch_async(self.sendQueue, ^{",
        ], "a file of one packet and a BEGIN")
        let keeps = try XCTUnwrap(Self.body(of: "- (BOOL)keepsOutFileData:(NSData *)data\n", in: transfer))
        Self.assertBareInOrder(keeps, [
            "BOOL (^keptOut)(uint32_t, NSString *, NSString *) = self.incomingKeptOutBlock;",
            "if (! keptOut || data.length < 40) { return NO; }",
            "NSString *msgIdHex = [OCTTox binToHexString:(uint8_t *)data.bytes + 8 length:32];",
            "if (! keptOut(groupNumber, peerPublicKeyHex, msgIdHex)) { return NO; }", "return YES;",
        ], "by the member that sends it")
        XCTAssertTrue(Self.bare(try Self.source(Self.fileTransferHeader)).contains(Self.bare(
            "@property (atomic, copy, nullable) BOOL (^incomingKeptOutBlock)"
                + " (uint32_t groupNumber, NSString *_Nullable senderPublicKeyHex, NSString *msgIdHex);")))

        let impl = try Self.source(Self.groups)
        Self.assertBareInOrder(impl, [
            "self.fileTransfer.incomingTakesFileBlock = ^BOOL (uint32_t groupNumber,",
            "self.fileTransfer.incomingKeptOutBlock = ^BOOL (uint32_t groupNumber, NSString *senderPublicKeyHex, NSString *msgIdHex) {"
                + " __strong typeof(weakSelf) self = weakSelf; return self"
                + " && [self moderationKeepsOutLiveGroupFileWithGroupNumber:groupNumber author:senderPublicKeyHex msgIdHex:msgIdHex]; };",
        ], "the block the transfer asks")
        let kept = try XCTUnwrap(Self.body(of: "- (BOOL)moderationKeepsOutLiveGroupFileWithGroupNumber:(uint32_t)groupNumber\n", in: impl))
        Self.assertBareInOrder(kept, [
            "if ([self.groupModerations admitsLiveOfChatId:[self groupPhotoChatIdOfGroupNumber:groupNumber] author:author"
                + " what:kOCTGroupModerationWhatFile anchor:[OCTGroupModeration fileAnchorOfHex:msgIdHex]]) { return NO; }",
            "[OCTAutoDeleteBook postRefusedEvent:[OCTPushPreview groupFileEventKeyWithMsgIdHex:msgIdHex]"
                + " center:[self.dataSource managerGetNotificationCenter]];",
            "return YES;",
        ], "a file kept out")
        let complete = try XCTUnwrap(Self.body(of: "- (void)handleIncomingGroupFileCompleteWithGroupNumber:(uint32_t)groupNumber\n",
                                               in: impl))
        Self.assertBareInOrder(complete, [
            "BOOL handled = [realmManager markGroupIncomingFileReadyInChat:chat",
            "if ([self moderationKeepsOutLiveGroupFileWithGroupNumber:groupNumber author:senderPublicKeyHex msgIdHex:msgIdHex]) {"
                + " [[NSFileManager defaultManager] removeItemAtPath:filePath error:nil]; return; }",
            "if ([realmManager groupReadyFileDuplicateExistsInChat:chat fileName:fileName fileSize:fileSize]) {",
            "OCTMessageAbstract *completeMessage = [realmManager addGroupMessageWithFileName:fileName",
        ], "a file whole with no row")
        XCTAssertEqual(Self.count("moderationKeepsOutLiveGroupFileWithGroupNumber:", in: impl), 5,
                       "its method, the block, the end, a BEGIN with no row and a file with none as a ban holds alone")
    }

    /// A member's file that comes when a ban that keeps it out comes to hold stops at once (rules 32 and 36), as
    /// Android's NgcGroupFileTransfer.stopKeptOut stops it: each file the transfer puts together for the group, by the
    /// key its row is looked up by, is asked of by its row, the bytes of a row of the history by their author's time
    /// alone, or by the member that sends it while its BEGIN made no row yet. A BEGIN that reaches the main thread
    /// after the ban is asked of again, after a row stopped here and before the row is made or changed; so is a file
    /// whole, before it comes into its row; and a tap, before anything asks for the file, asks nobody. A row stops as
    /// on Cancel; a file with no row is forgotten, telling nobody. KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): a row
    /// whose bytes are kept out takes no caption that came in the fields of a BEGIN. Five places ask of the bytes of a
    /// row, and no other.
    func testAFileUnderWayStopsAsABanThatKeepsItOutComesToHold() throws {
        let transfer = try Self.source(Self.fileTransfer)
        let comingHead = "- (NSDictionary<NSString *, NSString *> *)incomingFilesComingInGroupNumber:"
            + "(uint32_t)groupNumber"
        let coming = try XCTUnwrap(Self.body(of: comingHead + "\n", in: transfer), "no files that come")
        Self.assertBareInOrder(coming, [
            "@synchronized (self.assemblies) { coming = self.assemblies.allValues; }",
            "for (OCTNgcIncomingAssembly *assembly in coming) { @synchronized (assembly) {",
            "if (assembly.groupNumber == groupNumber && assembly.msgId.length == 32) {",
            "files[msgIdHex] = assembly.rowPublicKeyHex ?: @\"\";",
        ], "the files that come")
        XCTAssertTrue(Self.bare(try Self.source(Self.fileTransferHeader)).contains(Self.bare(comingHead + ";")))

        let impl = try Self.source(Self.groups)
        let held = try XCTUnwrap(Self.body(of: "- (void)moderationBanHeldKey:(NSString *)key"
                                           + " chatId:(NSString *)chatId\n", in: impl))
        Self.assertBareInOrder(held, [
            "[realmManager forgetGroupMemberFirstSeenWithPublicKeyHex:key forChat:chat];",
            "[self moderationStopGroupFilesKeptOutInChat:chat];",
        ], "a ban that comes to hold")
        let stops = try XCTUnwrap(Self.body(of: "- (void)moderationStopGroupFilesKeptOutInChat:(OCTChat *)chat\n",
                                            in: impl))
        Self.assertBareInOrder(stops, [
            "[self.fileTransfer incomingFilesComingInGroupNumber:groupNumber];",
            "OCTMessageAbstract *row = [realmManager groupMessageWithGroupMsgIdHashHex:msgIdHex senderPubkey:key"
                + " chat:chat];",
            "const BOOL keptOut = row ? [self moderationKeepsOutBytesOfGroupFileRow:row inChat:chat]"
                + " : [self moderationKeepsOutLiveGroupFileWithGroupNumber:groupNumber author:key"
                + " msgIdHex:msgIdHex];",
            "if (! keptOut) { continue; }",
            "[self moderationStopGroupFileOfRow:row msgIdHex:msgIdHex groupNumber:groupNumber];",
        ], "the files that come as a ban comes to hold")
        let bytes = try XCTUnwrap(Self.body(of: "- (BOOL)moderationKeepsOutBytesOfGroupFileRow:"
                                            + "(OCTMessageAbstract *)row inChat:(OCTChat *)chat\n", in: impl))
        Self.assertBareInOrder(bytes, [
            "|| [row isOutgoing] || row.groupPrivateMessage) { return NO; }",
            "if ([self moderationKeepsOutHistoryInChat:chat author:file.groupSenderPubkey textId:0"
                + " fileIdHex:file.groupMsgIdHashHex dateInterval:[row shownDateInterval]]) { return YES; }",
            "return ! row.groupHistorySync && ! [self.groupModerations admitsLiveOfChatId:chat.groupChatIdHex"
                + " author:file.groupSenderPubkey what:kOCTGroupModerationWhatFile"
                + " anchor:[OCTGroupModeration fileAnchorOfHex:file.groupMsgIdHashHex]];",
        ], "the bytes of a row")
        let stop = try XCTUnwrap(Self.body(of: "- (void)moderationStopGroupFileOfRow:"
                                           + "(nullable OCTMessageAbstract *)row\n", in: impl))
        Self.assertBareInOrder(stop, [
            "if (row && [self stopGroupFileForMessage:row error:nil]) { return; }",
            "[self.fileTransfer stopIncomingFileWithGroupNumber:groupNumber msgIdHex:msgIdHex];",
        ], "the stop of a file kept out")

        let begin = try XCTUnwrap(Self.body(of: "- (void)handleIncomingGroupFileBeginWithGroupNumber:"
                                            + "(uint32_t)groupNumber\n", in: impl))
        Self.assertBareInOrder(begin, [
            "if (OCTGroupFileRowStoppedHere(existing)) {",
            "const BOOL keptOut = existing ? [self moderationKeepsOutBytesOfGroupFileRow:existing inChat:chat]"
                + " : [self moderationKeepsOutLiveGroupFileWithGroupNumber:groupNumber author:senderPublicKeyHex"
                + " msgIdHex:msgIdHex];",
            "if (keptOut) {",
            "[self moderationStopGroupFileOfRow:existing msgIdHex:msgIdHex groupNumber:groupNumber]; return; }",
            "if (existing) {",
        ], "a BEGIN that reaches the main thread")
        let complete = try XCTUnwrap(Self.body(of: "- (void)handleIncomingGroupFileCompleteWithGroupNumber:"
                                               + "(uint32_t)groupNumber\n", in: impl))
        Self.assertBareInOrder(complete, [
            "if (OCTGroupFileRowStoppedHere(stored)) {",
            "if (stored && [self moderationKeepsOutBytesOfGroupFileRow:stored inChat:chat]) {",
            "[[NSFileManager defaultManager] removeItemAtPath:filePath error:nil];",
            "[self moderationStopGroupFileOfRow:stored msgIdHex:msgIdHex groupNumber:groupNumber]; return; }",
            "BOOL handled = [realmManager markGroupIncomingFileReadyInChat:chat",
        ], "a file whole")
        let tap = try XCTUnwrap(Self.body(of: "- (BOOL)fetchGroupFileForMessage:(OCTMessageAbstract *)message"
                                          + " error:(NSError **)error\n", in: impl))
        Self.assertBareInOrder(tap, [
            "[self setupFileTransferIfNeeded];",
            "if (! [self isSourcedGroupFileRow:message]"
                + " && [self moderationKeepsOutBytesOfGroupFileRow:message inChat:chat]) {",
            "[self.fileTransfer stopIncomingFileWithGroupNumber:(uint32_t)chat.groupNumber"
                + " msgIdHex:file.groupMsgIdHashHex];",
            "f.fileType = OCTMessageFileTypeCanceled; f.pausedBy = OCTMessageFilePausedByUserCancel;"
                + " f.groupTransferProgress = 0.0f; }]; return YES; }",
            "[self.groupFilesNotSentAgain removeObject:message.uniqueIdentifier];",
            "[self.fileTransfer fetchIncomingFileWithGroupNumber:",
        ], "a tap")
        let caption = try XCTUnwrap(Self.body(of: "- (void)takeBeginCaption:(nullable OCTBeginCaption *)caption\n",
                                              in: impl))
        Self.assertBareInOrder(caption, [
            "if ((! byAuthor && ! ofTheTail) || [self moderationKeepsOutBytesOfGroupFileRow:row inChat:chat]) {"
                + " return; }",
            "NSArray<OCTMessageAbstract *> *rows = [realmManager addBeginCaptionTexts:caption.texts",
        ], "a caption that came in the fields of a BEGIN")
        XCTAssertEqual(Self.count("[self moderationKeepsOutBytesOfGroupFileRow:", in: impl), 5,
                       "the bytes of a row are asked of in another number of places")
        XCTAssertEqual(Self.count("[self moderationStopGroupFilesKeptOutInChat:", in: impl), 1,
                       "the files that come stop elsewhere than as a ban comes to hold")
    }

    /// An edit and a reaction are asked of live, by their author, before they change a row; the author's own delete
    /// is taken as today, banned or not (rule 32).
    func testAnEditAndAReactionAreCheckedLiveAndTheAuthorsOwnDeleteIsNot() throws {
        let impl = try Self.source(Self.groups)
        let edit = try XCTUnwrap(Self.body(of: "- (BOOL)handleIncomingGroupEditPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber\n",
                                           in: impl))
        Self.assertBareInOrder(edit, [
            "if (peerName.length == 0 && senderPubkey.length == 0) { return YES; }",
            "if (! [self.groupModerations admitsLiveOfChatId:chat.groupChatIdHex author:senderPubkey"
                + " what:kOCTGroupModerationWhatEdit anchor:nil]) { return YES; }",
            "OCTMessageAbstract *found = [self groupTextRowForRetractionInResults:",
            "[m applyEditWithText:newText editedAt:(NSTimeInterval)editTs];",
        ], "an edit")
        let reaction = try XCTUnwrap(Self.body(of: "- (BOOL)handleIncomingGroupReactionPacketWithGroupNumber:(OCTToxGroupNumber)groupNumber\n",
                                               in: impl))
        Self.assertBareInOrder(reaction, [
            "if (reactorHex.length == 0) { return YES; }",
            "if (! [self.groupModerations admitsLiveOfChatId:chat.groupChatIdHex author:reactorHex"
                + " what:kOCTGroupModerationWhatReaction anchor:nil]) { return YES; }",
            "NSString *oldJson = found.reactionsJSON;", "msg.reactionsJSON = newJson;",
        ], "a reaction")
        let delete = try XCTUnwrap(Self.body(of: "- (BOOL)handleIncomingGroupDeletePacketWithGroupNumber:(OCTToxGroupNumber)groupNumber\n",
                                             in: impl))
        XCTAssertFalse(delete.contains("groupModerations"), "their 01 42 of a message of their own was asked of")
        XCTAssertEqual(Self.count("[self.groupModerations admitsLiveOfChatId:", in: impl), 5,
                       "a text, an edit, a reaction, a file and the bytes of a row alone")
    }

    /// What a deletion or a purge takes goes as a message at its end goes, and so does what the author's own 01 42
    /// takes (Q16): the copy of a file, its transfer and the mark against a serve, then the screens and the
    /// notifications are told by the events the app keyed them with, read before the rows go.
    func testWhatADeletionAPurgeAndTheAuthorsOwnDeleteTakeGoesAsAtItsEnd() throws {
        let impl = try Self.source(Self.groups)
        let delete = try XCTUnwrap(Self.body(of: "- (BOOL)handleIncomingGroupDeletePacketWithGroupNumber:(OCTToxGroupNumber)groupNumber\n",
                                             in: impl))
        Self.assertBareInOrder(delete, ["if (found) {", "[self removeGroupMessagesGoneHere:@[found] inChat:chat];"],
                               "the author's own 01 42")
        XCTAssertFalse(delete.contains("removeMessages:"), "the row of a 01 42 went with its file left on the disk")
        let apply = try XCTUnwrap(Self.body(of: "- (void)moderationApplyEntry:(OCTGroupModerationEntry *)entry\n", in: impl))
        Self.assertBareInOrder(apply, [
            "OCTChat *chat = [realmManager chatWithGroupChatIdHex:chatId];",
            "[self groupRowsTakenByModerationEntry:entry inChat:chat moment:moment]",
            "[self removeGroupMessagesGoneHere:rows inChat:chat];",
        ], "a deletion or a purge")
        let gone = try XCTUnwrap(Self.body(of: "- (void)removeGroupMessagesGoneHere:(NSArray<OCTMessageAbstract *> *)messages\n",
                                           in: impl))
        Self.assertBareInOrder(gone, [
            "NSString *eventKey = kqGroupRowEventKey(message);",
            "[self removeGroupMessagesAtTheirEnd:rows inChat:chat];",
            "postNotificationName:kOCTAutoDeleteDidRemoveMessagesNotification",
            "kOCTAutoDeleteRemovedIdentifiersKey : identifiers,", "kOCTAutoDeleteRemovedEventKeysKey : eventKeys,",
        ], "the event keys read before the rows go, the screens told after")
        // The event of a row as the app keys its notification (NotificationCoordinator eventKey(of:)).
        let key = try XCTUnwrap(Self.body(of: "static NSString *_Nullable kqGroupRowEventKey(OCTMessageAbstract *message)\n", in: impl))
        Self.assertBareInOrder(key, [
            "if (message.groupPrivateMessage || message.groupHistorySync || message.groupSystemMessage) { return row; }",
            "return [OCTPushPreview groupTextEventKeyWithMessageId:(uint32_t)message.messageText.messageId"
                + " senderPeerKeyHex:kqGroupTextRowAuthorKey(message)] ?: row;",
            "return [OCTPushPreview groupFileEventKeyWithMsgIdHex:message.messageFile.groupMsgIdHashHex] ?: row;",
        ], "the event of a row")
    }

    // MARK: - History (rules 36 and 37)

    /// A text of the history and our own text relayed back are asked of by the time their author's app wrote for them,
    /// after the marks of today and before a row: one kept out is one here, as a text deleted here is.
    func testATextOfTheHistoryAndOurOwnRelayedBackAreAskedOfByTheTimeTheyWereWritten() throws {
        let impl = try Self.source(Self.groups)
        let exists = try XCTUnwrap(Self.between("messageExistsBlock:^BOOL(OCTChat *chat, uint32_t messageId,", "fileExistsBlock:^",
                                                in: impl))
        Self.assertBareInOrder(exists, [
            "if ([self isDeletedGroupTextInChat:chat",
            "OCTLogInfo(@\"NGC history copy of a message deleted here skipped msgid=%u\", messageId); return YES; }",
            "if ([self moderationKeepsOutHistoryInChat:chat author:senderPubkeyHex textId:messageId fileIdHex:nil"
                + " dateInterval:dateInterval]) { return YES; }",
            "if ([self isGroupTextHeldInChat:chat messageId:messageId authorKeyHex:senderPubkeyHex]) {",
        ], "a text of the history")
        let own = try XCTUnwrap(Self.body(of: "- (OCTNgcGroupHistSyncOwnText)ownRelayedTextInGroupNumber:(uint32_t)groupNumber\n",
                                          in: impl))
        Self.assertBareInOrder(own, [
            "const NSTimeInterval sentAt = (NSTimeInterval)entry.sentSeconds;",
            "OCTLogInfo(@\"NGC history text of ours deleted here skipped msgid=%u\", messageId);"
                + " return OCTNgcGroupHistSyncOwnTextTaken; }",
            "if ([self moderationKeepsOutHistoryInChat:chat author:authorPubkeyHex textId:messageId fileIdHex:nil"
                + " dateInterval:sentAt]) { return OCTNgcGroupHistSyncOwnTextTaken; }",
            "NSPredicate *memberCopyPredicate =",
        ], "our own text relayed back")
    }

    /// A file of the history (01 03, a new member's session) is asked of by its author, its id and its time before
    /// anything of it is kept: before the row of a record takes its bytes, and it goes as a file deleted here goes. A
    /// record of a file (02 53) is dropped as one of a file deleted here, before its proof and its row.
    func testAFileOfTheHistoryAndARecordAreAskedOfBeforeAnythingOfThemIsKept() throws {
        let sync = try Self.source(Self.histSync)
        let store = try XCTUnwrap(Self.body(of: "- (nullable OCTMessageAbstract *)storeSyncedFileWithGroupNumber:(uint32_t)groupNumber\n",
                                            in: sync))
        Self.assertBareInOrder(store, [
            "OCTChat *chat = self.chatForGroupBlock(groupNumber, YES);",
            "if (self.fileKeptOutBlock && self.fileKeptOutBlock(chat, senderPubkeyHex, msgIdHashHex, timestamp)) {"
                + " if (self.fileSyncConfirmationBlock) { self.fileSyncConfirmationBlock(chat, msgIdHashHex, peerId); }"
                + " return nil; }",
            "OCTMessageAbstract *recordRow = [self fillRecordRowInChat:chat",
            "if (self.fileExistsBlock(chat, msgIdHashHex)) {",
        ], "a file of the history")
        let impl = try Self.source(Self.groups)
        XCTAssertTrue(Self.bare(impl).contains(Self.bare(
            "self.histSync.fileKeptOutBlock = ^BOOL (OCTChat *chat, NSString *senderPubkeyHex, NSString *msgIdHashHex,"
                + " uint64_t timestamp) { return [weakSelf moderationKeepsOutHistoryInChat:chat author:senderPubkeyHex"
                + " textId:0 fileIdHex:msgIdHashHex dateInterval:(NSTimeInterval)timestamp]; };")),
            "the submanager does not hand the history sync the check of its files")
        let record = try XCTUnwrap(Self.body(of: "- (OCTNgcGroupHistSyncRecord)takeGroupFileRecord:(OCTGroupFileRecordPacket *)record\n",
                                             in: impl))
        Self.assertBareInOrder(record, [
            "|| [self isDeletedGroupFileInChat:chat msgIdHashHex:record.fileIdHex]"
                + " || [self moderationKeepsOutHistoryInChat:chat author:record.authorKeyHex textId:0"
                + " fileIdHex:record.fileIdHex dateInterval:(NSTimeInterval)record.timestamp]) {"
                + " return OCTNgcGroupHistSyncRecordDropped; }",
            "[self setupSignedHistoryIfNeeded];",
            "const OCTGroupFileRecordProof proof = [self.signedHistory proofOfFileRecord:record groupNumber:groupNumber];",
        ], "a record of a file")
    }

    /// The row of a record that came before the entries, whose file they keep out, takes no bytes: the submanager asks
    /// of the file by the row's author and its time as the chat shows it, and tells its sources, which then ask nobody
    /// and take no BEGIN of a member that holds it (GroupModerationHistoryTests). It does so before a tap asks for the
    /// file, before a source that came asks for it again, as it looks for a source of a row that would ask by itself,
    /// and as a BEGIN of the file comes, whose tail it then keeps no more. Four places, and no other.
    func testTheRowOfARecordAsksNoSourceOfAFileTheEntriesKeepOut() throws {
        let impl = try Self.source(Self.groups)
        let check = try XCTUnwrap(Self.body(of: "- (BOOL)moderationKeepsOutSourcesOfGroupFileRow:(OCTMessageAbstract *)row\n",
                                            in: impl), "no check of the sources of a row")
        Self.assertBareInOrder(check, [
            "const BOOL keptOut = [self moderationKeepsOutHistoryInChat:chat author:file.groupSenderPubkey textId:0"
                + " fileIdHex:file.groupMsgIdHashHex dateInterval:[row shownDateInterval]];",
            "[self.fileTransfer.sources keptOut:keptOut inGroupNumber:groupNumber fileIdHex:file.groupMsgIdHashHex ?: @\"\""
                + " authorKeyHex:file.groupSenderPubkey ?: @\"\"];",
            "return keptOut;",
        ], "the check of the sources of a row")
        let tells = "[self moderationKeepsOutSourcesOfGroupFileRow:"
        XCTAssertEqual(Self.count(tells, in: impl), 4, "the sources of a row are told in another number of places")
        let tap = try XCTUnwrap(Self.body(of: "- (BOOL)fetchGroupFileForMessage:(OCTMessageAbstract *)message error:(NSError **)error\n",
                                          in: impl))
        Self.assertBareInOrder(tap, [
            "if ([self isSourcedGroupFileRow:message]) {",
            tells + "message inChat:chat groupNumber:(uint32_t)chat.groupNumber];",
            "[self.fileTransfer fetchSourcedFileWithGroupNumber:",
        ], "a tap")
        let came = try XCTUnwrap(Self.body(of: "- (void)groupFileSourceMayHaveComeForRow:(OCTMessageAbstract *)row\n", in: impl))
        Self.assertBareInOrder(came, [
            "if ([sources stoppedInGroupNumber:groupNumber fileIdHex:fileIdHex]"
                + " && ! " + tells + "row inChat:chat groupNumber:groupNumber]) {",
            "[self.fileTransfer fetchSourcedFileWithGroupNumber:",
        ], "a source that came")
        let has = try XCTUnwrap(Self.body(of: "- (BOOL)hasSourceOfGroupFileRow:(OCTMessageAbstract *)row inChat:(OCTChat *)chat\n",
                                          in: impl))
        Self.assertBareInOrder(has, [
            "[self setupFileTransferIfNeeded];",
            "if (" + tells + "row inChat:chat groupNumber:(uint32_t)groupNumber]) { return NO; }",
            "return [self.fileTransfer.sources hasSourceInGroupNumber:",
        ], "a row that would ask by itself")
        let begin = try XCTUnwrap(Self.body(of: "- (nullable OCTNgcSourcedFile *)sourcedGroupFileOfGroupNumber:(uint32_t)groupNumber\n",
                                            in: impl))
        Self.assertBareInOrder(begin, [
            "if (! [self isSourcedGroupFileRow:row]) { return nil; }",
            "if (" + tells + "row inChat:chat groupNumber:groupNumber]) { return sourced; }",
            "OCTGroupFileOffer *offer = [OCTGroupFileSignature offerOfPacket:begin];",
            "[self keepTail:offer.tail ofBeginOnGroupFileRow:row];",
        ], "a BEGIN of the file")
    }

    /// Every way of the history serves nothing the entries keep out, by a snapshot of them taken on the main thread
    /// before its walk of the realm: the 130 minutes and the records of their files, the long part, the rows of a new
    /// member's session, which count for nothing, and a member's file this device holds (02 54), as a file deleted
    /// here. A session asks again as each row and each record goes (testTheServerOfASessionAsksAgainInTheHopsItMakes),
    /// and the sync as each packet of the 130 minutes and of the long part goes
    /// (testAServeOfTheHistoryAsksOfEachPacketAgainAsItGoes).
    func testEveryWayOfTheHistoryServesNothingTheEntriesKeepOut() throws {
        let impl = try Self.source(Self.groups)
        let snapshot = "OCTGroupModerationServe *moderation = [self moderationServeOfGroupNumber:groupNumber];"
        let recent = try XCTUnwrap(Self.body(of: Self.recentHead, in: impl))
        Self.assertBareInOrder(recent, [
            snapshot, "NSString *selfKey = [self groupPhotoSelfKey:groupNumber];",
            "[realmManager groupHistorySyncPacketsForGroupNumber:groupNumber",
            "[self appendRecordsOfFiles:[records takeFilesBeforePlace:message.sortTimestamp after:message.dateInterval]"
                + " toPackets:withEnds];",
            "if (! OCTGroupModerationServesRow(moderation, message, selfKey)) { return nil; }",
            "NSData *packet = [histSync buildSyncPacketForMessage:message",
        ], "the 130 minutes")
        let plan = try XCTUnwrap(Self.body(of: "- (OCTGroupFileRecordPlan *)recordPlanOfServeOfGroupNumber:(uint32_t)groupNumber\n",
                                           in: impl))
        Self.assertBareInOrder(plan, [
            snapshot, "[[self.dataSource managerGetRealmManager] groupNewMemberHistoryRowsForGroupNumber:groupNumber",
            "if (! OCTGroupModerationServesRow(moderation, message, selfKey)) { return nil; }",
            "return message.dateInterval > since ? [self recordFileOfMessage:message",
        ], "the records of the 130 minutes")
        let long = try XCTUnwrap(Self.between(Self.longHead, "self.histSync.newestHistoryRowBlock = ", in: impl))
        Self.assertBareInOrder(long, [
            snapshot, "[realmManager groupHistoryLongPartForGroupNumber:groupNumber",
            "rowFromMessage:^BOOL (OCTMessageAbstract *message) {"
                + " if (! OCTGroupModerationServesRow(moderation, message, selfKey)) { return YES; }",
            "if (message.messageFile) {",
        ], "the long part")
        let session = try XCTUnwrap(Self.body(of: "- (NSArray<OCTNewMemberHistoryRow *> *)memberHistoryRowsOfGroupNumber:(uint32_t)groupNumber since:(uint64_t)since\n",
                                              in: impl))
        Self.assertBareInOrder(session, [
            snapshot, "return [realmManager groupNewMemberHistoryRowsForGroupNumber:groupNumber",
            "const BOOL served = OCTGroupModerationServesRow(moderation, message, selfKey);",
            "item.textId = (uint32_t)messageText.messageId;",
            "item.recordFile = served ? [self recordFileOfMessage:message",
            "deleted:! served",
        ], "the rows of a session")
        Self.assertBareInOrder(impl, [
            "server.packetsBlock = ^NSArray<NSData *> *(uint32_t groupNumber, OCTNewMemberHistoryServeItem *item) {",
            "server.servesItemBlock = ^BOOL (uint32_t groupNumber, OCTNewMemberHistoryServeItem *item) {"
                + " return [weakSelf moderationServesItem:item groupNumber:groupNumber]; };",
            "server.servedRecordsBlock = ^NSArray<OCTGroupFileRecordFile *> *(uint32_t groupNumber,"
                + " NSArray<OCTGroupFileRecordFile *> *files) {"
                + " return [weakSelf moderationServedRecordFiles:files groupNumber:groupNumber] ?: files; };",
        ], "what a session asks again")
        let holder = try XCTUnwrap(Self.body(of: "- (nullable OCTGroupFileHolderFile *)holderFileOfRow:(nullable OCTMessageAbstract *)row\n",
                                             in: impl))
        XCTAssertTrue(Self.bare(holder).contains(Self.bare(
            "holder.deleted = [self isDeletedGroupFileInChat:chat msgIdHashHex:file.groupMsgIdHashHex]"
                + " || ! OCTGroupModerationServesRow([self moderationServeOfGroupNumber:groupNumber], row, nil);")),
            "a member's file this device holds is not asked of")
    }

    /// The server of a new member's session asks of a row again as it goes, in the hops to the main thread it makes:
    /// a text or a file sent whole in the hop of its packets, before them; the records due before a row, and the row of
    /// a voice note or a preview, in one hop of their own, and those left at the end in another.
    func testTheServerOfASessionAsksAgainInTheHopsItMakes() throws {
        let server = try Self.source(Self.memberHistoryServer)
        let serve = try XCTUnwrap(Self.body(of: "- (void)serve:(OCTNewMemberHistorySelection *)selection\n", in: server))
        Self.assertBareInOrder(serve, [
            "const BOOL alone = pick.form == OCTNewMemberHistoryFormVoice || pick.form == OCTNewMemberHistoryFormPreview;",
            "NSArray<OCTGroupFileRecordFile *> *served = [self servedRecords:due item:alone ? item : nil goes:&goes"
                + " groupNumber:groupNumber];",
            "const OCTNewMemberHistoryRecords before = [self sendRecords:served chatIdHex:chatIdHex asker:asker"
                + " sent:&recordsSent];",
            "if (! goes) { continue; }",
            "OCTNewMemberHistoryOnProfileThread(^{ if (self.servesItemBlock && ! self.servesItemBlock(groupNumber, item)) {"
                + " return; } packets = self.packetsBlock(groupNumber, item); });",
            "const OCTNewMemberHistoryRecords after = [self sendRecords:[self servedRecords:[records takeFilesLeft]"
                + " item:nil goes:NULL groupNumber:groupNumber]",
        ], "the serve of a session")
        XCTAssertEqual(Self.count("OCTNewMemberHistoryOnProfileThread(", in: serve), 3,
                       "the serve makes another hop to the main thread")
        let asks = try XCTUnwrap(Self.body(of: "- (NSArray<OCTGroupFileRecordFile *> *)servedRecords:(nullable NSArray<OCTGroupFileRecordFile *> *)files\n",
                                           in: server))
        XCTAssertEqual(Self.count("OCTNewMemberHistoryOnProfileThread(", in: asks), 1)
    }

    /// A serve of the history is made at once and goes a packet at a time from the sync's queue: each packet of a row
    /// is asked of again right before it goes, by the entries held then, in a hop to the main thread. Nothing waits
    /// for that queue, so the hop cannot deadlock. The submanager gives each packet the row it is of, as the walk asks
    /// of that row, or the file of its record, as a new member's session asks of it, and answers by the entries held
    /// now.
    func testAServeOfTheHistoryAsksOfEachPacketAgainAsItGoes() throws {
        let sync = try Self.source(Self.histSync)
        let serve = try XCTUnwrap(Self.body(of: "- (void)syncHistoryToPeerWithGroupNumber:(uint32_t)groupNumber\n"
                                            + "                                  peerId:(uint32_t)peerId\n"
                                            + "                                  recent:(BOOL)recent\n", in: sync))
        Self.assertBareInOrder(serve, [
            "NSArray<OCTNgcHistoryServePacket *> *packets = @[];",
            "dispatch_async(self.syncQueue, ^{",
            "for (OCTNgcHistoryServePacket *served in packets) {",
            "usleep(delayMs * 1000);",
            "if (! [self servesPacket:served groupNumber:groupNumber]) { continue; }",
            "self.sendPrivatePacketBlock(groupNumber, peerId, served.packet, NULL);",
        ], "the serve")
        let asks = try XCTUnwrap(Self.body(of: "- (BOOL)servesPacket:(OCTNgcHistoryServePacket *)packet"
                                           + " groupNumber:(uint32_t)groupNumber\n", in: sync))
        Self.assertBareInOrder(asks, [
            "if (! packet.what) { return YES; }",
            "dispatch_block_t ask = ^{ if (self.servesPacketBlock) {"
                + " serves = self.servesPacketBlock(groupNumber, packet); } };",
            "if ([NSThread isMainThread]) { ask(); } else { dispatch_sync(dispatch_get_main_queue(), ask); }",
            "return serves;",
        ], "the question of a packet")
        // The hop is the one wait of the sync, and nothing waits for its queue, which only the sync sees.
        XCTAssertEqual(Self.count("dispatch_sync(", in: sync), 1, "the sync waits elsewhere too")
        for wait in ["dispatch_barrier_sync(", "dispatch_semaphore_wait(", "dispatch_group_wait(",
                     "waitUntilDone:YES"] {
            XCTAssertEqual(Self.count(wait, in: sync), 0, "the sync waits: \(wait)")
        }
        XCTAssertFalse(try Self.source(Self.histSyncHeader).contains("syncQueue"), "another class sees the queue")

        let impl = try Self.source(Self.groups)
        XCTAssertTrue(Self.bare(impl).contains(Self.bare(
            "self.histSync.servesPacketBlock = ^BOOL (uint32_t groupNumber, OCTNgcHistoryServePacket *packet) {"
                + " return [weakSelf moderationServesPacket:packet groupNumber:groupNumber]; };")),
            "the sync is not answered")
        let answers = try XCTUnwrap(Self.body(of: "- (BOOL)moderationServesPacket:(OCTNgcHistoryServePacket *)packet"
                                              + " groupNumber:(uint32_t)groupNumber\n", in: impl))
        Self.assertBareInOrder(answers, [
            "if (! packet.what) { return YES; }",
            "return [self.groupModerations servesOfChatId:[self groupPhotoChatIdOfGroupNumber:groupNumber]"
                + " author:packet.author what:packet.what anchor:packet.anchor timeMs:packet.timeMs];",
        ], "the answer")

        // Each packet with its row: the 130 minutes, the long part and the records of their files.
        let recent = try XCTUnwrap(Self.body(of: Self.recentHead, in: impl))
        Self.assertBareInOrder(recent, [
            "[signedPackets addObject:OCTNgcHistoryServePacketOfRow(signedTwin, message, selfKey)];",
            "[withEnds addObject:OCTNgcHistoryServePacketOfRow(end, message, selfKey)];",
            "[withEnds addObject:OCTNgcHistoryServePacketOfRecord(recorded.record, recorded)];",
            "[withEnds addObject:OCTNgcHistoryServePacketOfRow(packet, message, selfKey)];",
            "[self appendRecordsOfFiles:[records takeFilesLeft] toPackets:withEnds];",
        ], "the packets of the 130 minutes")
        let long = try XCTUnwrap(Self.between(Self.longHead, "self.histSync.newestHistoryRowBlock = ", in: impl))
        Self.assertBareInOrder(long, [
            "OCTNgcHistoryServePacket *servedTwin = OCTNgcHistoryServePacketOfRow(signedTwin, message, selfKey);",
            "OCTNgcHistoryServePacket *servedText = OCTNgcHistoryServePacketOfRow(packet, message, selfKey);",
            "[rows addObject:end ? @[OCTNgcHistoryServePacketOfRow(end, message, selfKey), servedTwin, servedText]"
                + " : @[servedTwin, servedText]];",
            "[self appendRecordsOfFiles:recorded ? @[recorded] : @[] toPackets:packets];",
        ], "the packets of the long part")
        let records = try XCTUnwrap(Self.body(of: "- (void)appendRecordsOfFiles:"
                                              + "(NSArray<OCTGroupFileRecordFile *> *)files\n", in: impl))
        Self.assertBareInOrder(records, [
            "[packets addObject:OCTNgcHistoryServePacketOfRecord(file.end, file)];",
            "[packets addObject:OCTNgcHistoryServePacketOfRecord(file.record, file)];",
        ], "the packets of the records")
        // The row as the walk asks of it, and the file of a record as a new member's session asks of it.
        let walk = try XCTUnwrap(Self.body(of: "static BOOL OCTGroupModerationServesRow(", in: impl))
        let row = try XCTUnwrap(Self.body(of: "static OCTNgcHistoryServePacket *OCTNgcHistoryServePacketOfRow(",
                                          in: impl))
        for part in ["message.groupPrivateMessage || message.groupSystemMessage || (! file && ! message.messageText)",
                     "OCTGroupModerationAuthorOfRow(message, selfKey)",
                     "file ? kOCTGroupModerationWhatFile : kOCTGroupModerationWhatMessage",
                     "file ? [OCTGroupModeration fileAnchorOfHex:file.groupMsgIdHashHex]"
                         + " : [OCTGroupModeration textAnchorOfId:(uint32_t)message.messageText.messageId]",
                     "(int64_t)(MAX(0.0, [message shownDateInterval]) * 1000.0)"] {
            XCTAssertTrue(Self.bare(walk).contains(Self.bare(part)), "the walk asks otherwise: \(part)")
            XCTAssertTrue(Self.bare(row).contains(Self.bare(part)), "the packet of a row asks otherwise: \(part)")
        }
        let session = try XCTUnwrap(Self.body(of: "- (nullable NSArray<OCTGroupFileRecordFile *> *)"
                                              + "moderationServedRecordFiles:", in: impl))
        let record = try XCTUnwrap(Self.body(of: "static OCTNgcHistoryServePacket *OCTNgcHistoryServePacketOfRecord(",
                                             in: impl))
        for part in ["[OCTNgcHskStore hexFromData:file.authorKey]", "kOCTGroupModerationWhatFile", "file.fileId",
                     "(int64_t)file.sentTs * 1000"] {
            XCTAssertTrue(session.contains(part), "a session asks otherwise: \(part)")
            XCTAssertTrue(record.contains(part), "the packet of a record asks otherwise: \(part)")
        }
    }

    // MARK: - The founder's word (section 10.2)

    /// toxcore's bytes, as many as its length, go to the main thread as the founder's packet after member proof's and
    /// before an invitation's are read; the submanager hands them to the word.
    func testAFriendsPacketOfTheFounderGoesToTheWordBetweenMemberProofAndTheInvitations() throws {
        let tox = try Self.source(Self.tox)
        XCTAssertTrue(tox.contains("#import \"OCTGroupModeration.h\"\n"))
        let packet = try XCTUnwrap(Self.body(of: "if (pktType == kOCTGroupInviteMemberPacketId) {\n", in: tox))
        Self.assertInOrder(packet, [
            "OCTGroupMemberProofPacket *proof = [OCTGroupMemberProof parseBytes:data length:length];",
            "[tox.delegate tox:tox friendMemberProofPacket:proof friendNumber:friendNumber];",
            "            return;\n        }\n",
            "        NSData *founderPacket = [NSData dataWithBytes:data length:length];\n"
                + "        if ([OCTGroupModeration isFounderPacket:founderPacket]) {\n"
                + "            dispatch_async(dispatch_get_main_queue(), ^{\n"
                + "                if ([tox.delegate respondsToSelector:@selector(tox:friendFounderPacket:friendNumber:)]) {\n"
                + "                    [tox.delegate tox:tox friendFounderPacket:founderPacket friendNumber:friendNumber];\n"
                + "                }\n"
                + "            });\n"
                + "            return;\n"
                + "        }\n",
            "OCTGroupInviteMemberPacket *packet = [OCTGroupInviteMemberPacket parseBytes:data length:length];",
        ], "packet 162")
        XCTAssertEqual(Self.count("friendFounderPacket:", in: tox), 2)

        // An optional method of the delegate, which OCTManagerImpl hands to the submanager that answers it.
        let delegate = try Self.source(Self.delegate)
        Self.assertInOrder(delegate, ["@protocol OCTToxDelegate <NSObject>", "@optional",
                                      "- (void)tox:(OCTTox *)tox friendFounderPacket:(NSData *)packet friendNumber:(OCTToxFriendNumber)friendNumber;",
                                      "@end"], "the delegate")
        XCTAssertEqual(Self.count("@required", in: delegate), 0)
        let impl = try Self.source(Self.groups)
        let handed = try XCTUnwrap(Self.body(of: "- (void)tox:(OCTTox *)tox friendFounderPacket:(NSData *)packet "
                                             + "friendNumber:(OCTToxFriendNumber)friendNumber\n", in: impl))
        XCTAssertEqual(handed, "{\n    [self.groupFounderWord packet:packet friendNumber:friendNumber];")
    }

    /// Member proof's answer, after the claims of the contact have it, and a contact gone offline, after the questions
    /// asked of it are forgotten (rule 51). A question is not an answer.
    func testMemberProofsAnswersAndAContactGoneOfflineReachTheWord() throws {
        let impl = try Self.source(Self.groups)
        let proof = try XCTUnwrap(Self.body(of: "- (void)tox:(OCTTox *)tox friendMemberProofPacket:(OCTGroupMemberProofPacket *)packet "
                                            + "friendNumber:(OCTToxFriendNumber)friendNumber\n", in: impl))
        Self.assertInOrder(proof, ["if (contactKey.length != 64 || [[self.dataSource managerGetRealmManager] friendWithPublicKey:contactKey] == nil) {",
                                   "    if (packet.why == OCTGroupMemberProofWhyQuestion) {\n",
                                   "        return;\n    }\n",
                                   "    [self contact:contactKey answeredSubject:packet.subject yes:packet.why == OCTGroupMemberProofWhyYes];\n"
                                       + "    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): and the founder's word it was asked for, if any.\n"
                                       + Self.answered], "member proof's answer")
        XCTAssertTrue(proof.hasSuffix(Self.answered), proof)

        let went = try XCTUnwrap(Self.body(of: "- (void)friendConnectionStatusChangeNotification:(NSNotification *)notification\n", in: impl))
        Self.assertInOrder(went, ["NSString *contactKey = friend.publicKey.uppercaseString;",
                                  "    if (friend.connectionStatus == OCTToxConnectionStatusNone) {\n",
                                  "[self.memberQuestionsAsked removeObject:asked];",
                                  "        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): its founder's words go with it.\n"
                                      + "        [self.groupFounderWord contactWent:contactKey];\n        return;\n    }\n",
                                  "[self askMemberClaimsOfContact:contactKey];"], "a contact gone offline")
        for call in ["[self.groupFounderWord answeredContact:", "[self.groupFounderWord contactWent:"] {
            XCTAssertEqual(Self.count(call, in: impl), 1, call)
        }
    }

    /// The word's part of member proof's answer, the last of its handling.
    private static let answered = "    [self.groupFounderWord answeredContact:contactKey\n"
        + "                                   subject:packet.subject\n"
        + "                                       yes:packet.why == OCTGroupMemberProofWhyYes];"

    /// toxcore's join of another peer, in its branch, and of our own (rule 51): a word that waits for its founder is
    /// checked again.
    func testTheJoinsOfAPeerAndOurOwnReachAWordThatWaits() throws {
        let impl = try Self.source(Self.groups)
        let join = try XCTUnwrap(Self.body(of: "- (void)tox:(OCTTox *)tox groupPeerJoinWithGroupNumber:(OCTToxGroupNumber)groupNumber "
                                           + "peerId:(uint32_t)peerId\n", in: impl))
        Self.assertInOrder(join, ["if ([self isGroupNumberBeingLeft:groupNumber]) {",
                                  "if (selfPeerId == 0 || peerId != selfPeerId) {",
                                  "        [self.groupModerations peerJoinedGroupNumber:groupNumber peerId:peerId];\n"
                                      + "        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): a founder's word that waits for the "
                                      + "founder is checked.\n"
                                      + "        [self.groupFounderWord peerCameGroupNumber:groupNumber];\n",
                                  "        @autoreleasepool {\n"
                                      + "            [self groupFileSourceJoinedGroupNumber:groupNumber peerId:peerId];\n"
                                      + "        }\n    }\n"],
                           "the join of another peer, in its branch")
        let connected = try XCTUnwrap(Self.body(of: "- (void)tox:(OCTTox *)tox groupConnectionStatusChanged:(int32_t)status\n",
                                                in: impl))
        Self.assertInOrder(connected, ["        if (status > 0) {\n",
                                       "            [self.groupModerations selfJoinedGroupNumber:groupNumber];\n"
                                           + "            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): and a founder's word that waits.\n"
                                           + "            [self.groupFounderWord peerCameGroupNumber:groupNumber];\n",
                                       "[self scheduleGroupPresenceBroadcast];"], "the join of our own")
        XCTAssertEqual(Self.count("[self.groupFounderWord peerCameGroupNumber:", in: impl), 2)
    }

    /// Every leave goes through -leaveGroupWithNumber:, whose start takes the word, whether toxcore leaves or not, as
    /// Android's leave does; a group deleted takes it next to its entries.
    func testTheWordGoesWithAGroupLeftOrDeleted() throws {
        let impl = try Self.source(Self.groups)
        let leave = try XCTUnwrap(Self.body(of: "- (BOOL)leaveGroupWithNumber:(OCTToxGroupNumber)groupNumber\n"
                                            + "                partMessage:(NSString *)partMessage\n"
                                            + "                      error:(NSError **)error\n", in: impl))
        Self.assertInOrder(leave, ["{\n    OCTChat *chat = [[self.dataSource managerGetRealmManager] chatWithGroupNumber:groupNumber];\n",
                                   "    if (chat) {\n        [self cancelGroupJoinRetryForChat:chat];\n    }\n\n"
                                       + "    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): the founder's word for the group goes with it.\n"
                                       + "    [self.groupFounderWord groupGoneChatId:[self groupPhotoChatIdOfGroupNumber:groupNumber]];\n",
                                   "[self performSyncOnToxQueue:^(OCTTox *tox) {",
                                   "result = [tox groupLeaveWithGroupNumber:groupNumber"], "a leave")
        XCTAssertTrue(leave.hasPrefix("{\n    OCTChat *chat"), leave)
        Self.assertInOrder(impl, ["        [self.groupModerations forgetChatId:photoChatId];\n"
                                      + "        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 51): and the founder's word for it.\n"
                                      + "        [self.groupFounderWord groupGoneChatId:photoChatId];\n    }\n"], "a group deleted")
        XCTAssertEqual(Self.count("[self.groupFounderWord groupGoneChatId:", in: impl), 2)
        for (head, call) in [("- (BOOL)leaveGroupKeepingHistoryInChat:(OCTChat *)chat error:(NSError **)error\n",
                              "[self leaveGroupWithNumber:(OCTToxGroupNumber)chat.groupNumber partMessage:nil error:error]"),
                             ("- (void)moderationLeaveChatId:(NSString *)chatId\n",
                              "[self leaveGroupKeepingHistoryInChat:chat error:&error]")] {
            XCTAssertTrue(try XCTUnwrap(Self.body(of: head, in: impl), head).contains(call), head)
        }
    }

    /// What the submanager does for the word: toxcore's friends and their lossless packets, the one founder toxcore
    /// lists, a nonce, the waits of the photo of a group and the main thread.
    func testWhatTheSubmanagerDoesForTheWord() throws {
        let impl = try Self.source(Self.groups)
        let made = try XCTUnwrap(Self.body(of: "- (OCTGroupFounderWord *)groupFounderWord\n", in: impl))
        XCTAssertTrue(made.contains("_groupFounderWord = [[OCTGroupFounderWord alloc] initWithPlatform:self];"), made)
        let friend = try XCTUnwrap(Self.body(of: "- (int64_t)founderWordFriendOfKey:(NSString *)contactKey\n", in: impl))
        XCTAssertTrue(friend.contains("return error || friendNumber == kOCTToxFriendNumberFailure ? -1 : friendNumber;"), friend)
        let founder = try XCTUnwrap(Self.body(of: "- (NSString *)founderWordFounderKeyOfGroup:(uint32_t)groupNumber\n", in: impl))
        Self.assertInOrder(founder, ["for (NSDictionary *entry in [tox groupPeersForGroupNumber:groupNumber error:nil]) {",
                                     "if ([entry[@\"role\"] integerValue] != OCTToxGroupRoleFounder) {",
                                     "founders += 1;",
                                     "return founders == 1 ? founder : nil;"], "the founder")
        XCTAssertEqual(try XCTUnwrap(Self.body(of: "- (uint32_t)founderWordNonce\n", in: impl)), "{\n    return arc4random();")
        XCTAssertEqual(try XCTUnwrap(Self.body(of: "- (dispatch_block_t)founderWordAfter:(NSTimeInterval)seconds run:(dispatch_block_t)block\n",
                                               in: impl)), "{\n    return [self groupPhotoAfter:seconds run:block];")
        XCTAssertEqual(try XCTUnwrap(Self.body(of: "- (void)founderWordOnMain:(dispatch_block_t)block\n", in: impl)),
                       "{\n    dispatch_async(dispatch_get_main_queue(), block);")
    }

    // MARK: - The sources

    /// khandaq-ios, where this file's folder is.
    private static var root: URL {
        return URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
    }

    private static func source(_ path: String) throws -> String {
        return try String(contentsOf: root.appendingPathComponent(path), encoding: .utf8)
    }

    /// The body of the function whose head is `head`, up to its closing brace at the same indent.
    private static func body(of head: String, in text: String) -> String? {
        guard let start = text.range(of: head) else {
            return nil
        }
        let lineStart = text[..<start.lowerBound].lastIndex(of: "\n").map { text.index(after: $0) } ?? text.startIndex
        let indent = String(text[lineStart..<start.lowerBound])
        guard let end = text.range(of: "\n" + indent + "}\n", range: start.upperBound..<text.endIndex) else {
            return nil
        }
        return String(text[start.upperBound..<end.lowerBound])
    }

    /// The text after `head` up to the first `end` after it.
    private static func between(_ head: String, _ end: String, in text: String) -> String? {
        guard let start = text.range(of: head), let stop = text.range(of: end, range: start.upperBound..<text.endIndex) else {
            return nil
        }
        return String(text[start.upperBound..<stop.lowerBound])
    }

    private static func moderationEvent(in impl: String) throws -> String {
        return try XCTUnwrap(body(of: "- (void)tox:(OCTTox *)tox groupModerationWithGroupNumber:(OCTToxGroupNumber)groupNumber\n",
                                  in: impl))
    }

    /// Each part found in `text`, each after the one before.
    private static func assertInOrder(_ text: String, _ parts: [String], _ what: String,
                                      file: StaticString = #filePath, line: UInt = #line) {
        var from = text.startIndex
        for part in parts {
            guard let found = text.range(of: part, range: from..<text.endIndex) else {
                XCTFail("\(what): not found in its place: \(part)", file: file, line: line)
                return
            }
            from = found.upperBound
        }
    }

    private static func count(_ part: String, in text: String) -> Int {
        return text.components(separatedBy: part).count - 1
    }

    /// The text without its white space.
    private static func bare(_ text: String) -> String {
        return text.components(separatedBy: .whitespacesAndNewlines).joined()
    }

    /// assertInOrder of the parts in the text, both without their white space.
    private static func assertBareInOrder(_ text: String, _ parts: [String], _ what: String,
                                          file: StaticString = #filePath, line: UInt = #line) {
        assertInOrder(bare(text), parts.map { bare($0) }, what, file: file, line: line)
    }
}
