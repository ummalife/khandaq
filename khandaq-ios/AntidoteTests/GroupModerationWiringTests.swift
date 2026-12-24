// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-33, docs/GROUP-MODERATION.md): where objcTox hands a group's moderation to OCTGroupModerations and asks
 it, read in its sources: both packet paths after the hidden list and before the block check (rule 22), the join of
 another peer and a member made member (rules 24 and 28), the join of our own (rule 25), toxcore's removal of us before
 anything else of its event (rules 39 and 42), the joins that a ban refuses (rule 40), the line gone with a join again
 and with the chat, the entries gone with a group deleted and kept with one left keeping its history (rule 74), none of
 it in a backup (rule 75), and what the submanager does for the moderation: the removal, the leave and a member's role.
 As Android's GroupModerationWiringTest.
 */
final class GroupModerationWiringTests: XCTestCase {
    private static let groups = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"
    private static let realm = "local_pod_repo/objcTox/Classes/Private/Manager/Database/OCTRealmManager.m"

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
                                  "        [self groupFileSourceJoinedGroupNumber:groupNumber peerId:peerId];\n    }\n"],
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
                                  "        [self.groupModerations forgetChatId:photoChatId];\n    }\n"], "a group deleted")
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
}
