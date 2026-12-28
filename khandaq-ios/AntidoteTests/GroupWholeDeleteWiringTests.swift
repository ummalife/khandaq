// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rules 1 and 3): where a delete of a part of a whole of a group takes
 the whole and where no row of a whole is edited, read from the source; GroupWholeDeleteTests, GroupWholeGoneHereTests
 and GroupWholeEditTests play them. The rows of a whole are read by its first part in one place (OCTRealmManager
 messagesWithTheirGroupWholes), a row gone meanwhile left out: a 0x42 of a member, as a deletion or a purge of a
 moderator, takes them where rows go here as at their end, which tells of each of them with its event
 (removeGroupMessagesGoneHere); Delete for me and the end of a timer take them as the groups submanager removes rows
 (removeStoppedGroupMessages), each recorded before it goes, and the sweep of the timers tells of each of them with
 its event; Delete for everyone takes each part as a message of its own goes, with its 0x42. objcTox edits no row of a
 whole, by 0x41 nor where it waits; the rule of an edit in a group asks the record of the row, and the menu, the
 editor and its Save ask that rule. Delete of the rows picked reads no row a retraction before it took.
 */
final class GroupWholeDeleteWiringTests: XCTestCase {
    private static let groups = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"
    private static let chats = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerChatsImpl.m"
    private static let realmManager = "local_pod_repo/objcTox/Classes/Private/Manager/Database/OCTRealmManager.m"

    func testEveryDeleteOfAPartTakesItsWholeReadInOnePlace() throws {
        let realm = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.realmManager))
        let reader = try XCTUnwrap(realm["messagesWithTheirGroupWholes:"])
        try ForumTopicWiringTests.assertInOrder(reader, [
            "            if (message.isInvalidated) {\n                continue;\n            }\n",
            "? [self groupWholeRowsInRealmOfFirst:first chatUniqueIdentifier:message.chatUniqueIdentifier] : @[];\n",
            "                if (row.isInvalidated || [identifiers containsObject:row.uniqueIdentifier ?: @\"\"]) {\n",
            "                [taken addObject:row];\n",
        ])

        let groups = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.groups))
        let packet = try XCTUnwrap(groups["handleIncomingGroupDeletePacketWithGroupNumber:peerId:data:"])
        try ForumTopicWiringTests.assertInOrder(packet, [
            "    if (found) {\n",
            "        [self removeGroupMessagesGoneHere:@[found] inChat:chat];\n",
        ])
        let goneHere = try XCTUnwrap(groups["removeGroupMessagesGoneHere:inChat:"])
        try ForumTopicWiringTests.assertInOrder(goneHere, [
            "    if (! chat || chat.isInvalidated) {\n        return;\n    }\n",
            "    messages = [[self.dataSource managerGetRealmManager] messagesWithTheirGroupWholes:messages];\n",
            "    for (OCTMessageAbstract *message in messages) {\n",
            "postNotificationName:kOCTAutoDeleteDidRemoveMessagesNotification\n",
        ])

        // Delete for me stops a member's file that still comes first (MED-16); its rows go as those at their end do.
        let forMe = try XCTUnwrap(groups["removeGroupMessages:inChat:"])
        XCTAssertTrue(forMe.hasSuffix("    [self removeStoppedGroupMessages:messages inChat:chat];"), "Delete for me")
        let removed = try XCTUnwrap(groups["removeStoppedGroupMessages:inChat:"])
        try ForumTopicWiringTests.assertInOrder(removed, [
            "    messages = [[self.dataSource managerGetRealmManager] messagesWithTheirGroupWholes:messages];\n",
            "    if (messages.count == 0) {\n        return;\n    }\n",
            "    [self recordDeletedGroupMessages:messages inChat:chat];\n",
            "    [[self.dataSource managerGetRealmManager] removeMessages:messages];\n",
        ])
        let atTheirEnd = try XCTUnwrap(groups["removeGroupMessagesAtTheirEnd:inChat:"])
        XCTAssertTrue(atTheirEnd.hasSuffix("    [self removeStoppedGroupMessages:messages inChat:chat];"),
                      "the end of a timer")

        let forEveryone = try XCTUnwrap(groups["deleteGroupMessageForBoth:inChat:"])
        try ForumTopicWiringTests.assertInOrder(forEveryone, [
            "        ? [[self.dataSource managerGetRealmManager] messagesWithTheirGroupWholes:@[message]] : @[];\n",
            "    for (OCTMessageAbstract *row in rows) {\n",
            "        [self deleteOneGroupMessageForBoth:row inChat:chat];\n",
        ])
        let one = try XCTUnwrap(groups["deleteOneGroupMessageForBoth:inChat:"])
        try ForumTopicWiringTests.assertInOrder(one, [
            "groupSendCustomPacket:pkt groupNumber:groupNumber lossless:YES error:nil];\n",
            "    [self recordDeletedGroupMessages:@[message] inChat:chat];\n",
            "    [[self.dataSource managerGetRealmManager] removeMessages:@[message]];",
        ])

        let chats = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.chats))
        let sweep = try XCTUnwrap(chats["sweepAutoDelete"])
        try ForumTopicWiringTests.assertInOrder(sweep, [
            "    NSArray<OCTMessageAbstract *> *due = [book dueMessagesAtMs:now limit:kOCTAutoDeleteSweepMost];\n",
            "        for (OCTMessageAbstract *message in [realmManager messagesWithTheirGroupWholes:due]) {\n",
            "                [identifiers addObject:message.uniqueIdentifier];\n",
            "            NSString *eventKey = KQAutoDeleteEventKey(message, inGroup);\n",
            "            book.removeGroupMessages(ofGroups[chatId], groupChats[chatId]);\n",
            "postNotificationName:kOCTAutoDeleteDidRemoveMessagesNotification\n",
        ])
        XCTAssertTrue(sweep.contains("        if (due.count >= kOCTAutoDeleteSweepMost) {\n"),
                      "the next sweep is planned by the rows due alone")
    }

    func testNoRowOfAWholeIsEditedAndDeleteOfTheRowsPickedReadsNoneGone() throws {
        let groups = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.groups))
        let edit = try XCTUnwrap(groups["editGroupMessage:inChat:newText:"])
        try ForumTopicWiringTests.assertInOrder(edit, [
            "    if (message.groupPrivateMessage) {\n        return;\n    }\n",
            "    if (message.groupWholeFirst.length > 0) {\n        return;\n    }\n",
            "    [realmManager updateObject:message withBlock:",
            "groupSendCustomPacket:pkt groupNumber:(OCTToxGroupNumber)chat.groupNumber lossless:YES error:nil];\n",
        ])
        let inPlace = try XCTUnwrap(groups["changeQueuedGroupMessage:toText:"])
        try ForumTopicWiringTests.assertInOrder(inPlace, [
            "        || current.messageText.messageId != 0) {\n        return NO;\n    }\n",
            "    if (current.groupWholeFirst.length > 0) {\n        return NO;\n    }\n",
            "    [realmManager updateObject:current withBlock:",
        ])

        let editor = try ForumTopicWiringTests.source("Antidote/ChatMessageEditor.swift")
        let rule = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(of: "static func how(_ facts: Facts) -> How?",
                                                                      in: editor))
        try ForumTopicWiringTests.assertInOrder(rule, [
            "guard !(facts.chat == .group && facts.groupPrivate) else {",
            "guard !(facts.chat == .group && facts.whole) else {\n            return nil\n        }",
            "switch facts.state {",
            "case .queued:\n                return .inPlace",
        ])
        let inGroup = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(
            of: "static func howInGroup(of message: OCTMessageAbstract, now: Date = Date()) -> How?", in: editor))
        XCTAssertTrue(inGroup.contains("                         whole: isGroupWholeRow(message),\n"),
                      "the rule of a group reads the record of the row")
        let record = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(
            of: "static func isGroupWholeRow(_ message: OCTMessageAbstract) -> Bool", in: editor))
        XCTAssertTrue(record.contains("return !message.isInvalidated && !(message.groupWholeFirst ?? \"\").isEmpty"))
        let way = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(
            of: "private func way(of message: OCTMessageAbstract, session: Session)", in: editor))
        XCTAssertTrue(way.contains("return ChatMessageEditRules.howInGroup(of: message, now: now())"), "Save")

        let screen = try ForumTopicWiringTests.source("Antidote/ChatGroupController.swift")
        let menu = "model.canEdit = ChatMessageEditRules.canEditGroupMessage(message)\n"
        XCTAssertEqual(ForumTopicWiringTests.count(menu, in: screen), 1, "the menu of a row")
        let tools = try ForumTopicWiringTests.source("Antidote/ChatGroupController+MessageTools.swift")
        let editorOpens = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(
            of: "func presentGroupMessageEditor(for message: OCTMessageAbstract, isCaption: Bool = false)", in: tools))
        XCTAssertTrue(editorOpens.contains("guard groupTakesOurMessages, ChatMessageEditRules.canEditGroupMessage("
                                           + "message),"), "the editor")
        let picked = try XCTUnwrap(GroupWholeReactReplyWiringTests.body(
            of: "@objc func editMessagesDeleteButtonPressed()", in: tools))
        try ForumTopicWiringTests.assertInOrder(picked, [
            "for message in toRemove where !message.isInvalidated {\n",
            "if retractsForEveryoneHere(message) {\n",
            "submanagerGroups.deleteGroupMessage(forBoth: message, in: chat)\n",
            "submanagerGroups.removeGroupMessages(localOnly, in: chat)\n",
        ])
    }
}
