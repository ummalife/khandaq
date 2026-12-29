// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 4): where a reaction, a reply, a forward and a copy of a
 whole of a group take it by its first part, read from the source; GroupWholeReactReplyTests plays them. A reaction
 of a member (the groups submanager, handleIncomingGroupReactionPacket) stands on the first part of the whole of the
 row it names, once that row is found and before anything of it is read; a whole bound (OCTRealmManager
 bindGroupWholeRows) takes the reactions of its later parts in the write that binds it, after the mark of a mention.
 Reply (ChatGroupController startReply), Forward (MessageForwarder.forwardedText), Copy of the menu
 (ChatMessageCopy.of) and Copy of the rows chosen (ChatSelectCopy) take the message a row stands in
 (GroupWholeShown.whole(of:)) and the words of the whole. KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): Reply takes a row
 of a caption that came in the fields of its file's BEGIN by its file, quoted by its label (BeginCaptionRows).
 */
final class GroupWholeReactReplyWiringTests: XCTestCase {
    private static let groups = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"
    private static let realmManager = "local_pod_repo/objcTox/Classes/Private/Manager/Database/OCTRealmManager.m"

    func testAReactionOfAMemberStandsOnTheWholeAndAWholeBoundTakesThoseOfItsParts() throws {
        let groups = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.groups))
        let reaction = try XCTUnwrap(groups["handleIncomingGroupReactionPacketWithGroupNumber:peerId:data:"])
        try ForumTopicWiringTests.assertInOrder(reaction, [
            "    if (! found) {\n        return YES; // reactions never create rows for unknown originals\n    }\n",
            "    if (found.groupWholeIndex > 1 && found.groupWholeFirst.length > 0) {\n",
            "        OCTMessageAbstract *first = [realmManager objectWithUniqueIdentifier:found.groupWholeFirst\n",
            "        if (first != nil && first.groupWholeIndex == 1) {\n            found = first;\n        }\n",
            "    NSString *reactorHex = ",
        ])
        XCTAssertEqual(ForumTopicWiringTests.count("found = first;", in: reaction), 1)
        XCTAssertEqual(ForumTopicWiringTests.count("objectWithUniqueIdentifier:", in: reaction), 1)

        let realmManager = ForumTopicWiringTests.methods(of: try ForumTopicWiringTests.source(Self.realmManager))
        let bind = try XCTUnwrap(realmManager["bindGroupWholeRows:inChat:author:words:map:"])
        try ForumTopicWiringTests.assertInOrder(bind, [
            "        first.messageText.groupWholeMap = map;\n",
            "            [self.realm addObject:moved];\n",
            "                messages[i].reactionsJSON = nil;\n",
            "            first.reactionsJSON = kqGroupReactionsOfWhole(first.reactionsJSON, reactions);\n",
            "        [self.realm commitWriteTransaction];\n",
        ])
        XCTAssertEqual(ForumTopicWiringTests.count("kqGroupReactionsOfWhole(", in: bind), 1)
    }

    func testReplyForwardAndCopyTakeTheMessageARowStandsIn() throws {
        let tools = try ForumTopicWiringTests.source("Antidote/ChatGroupController+MessageTools.swift")
        let replyHead = "func startReply(to message: OCTMessageAbstract, quoting: String? = nil)"
        let reply = try XCTUnwrap(Self.body(of: replyHead, in: tools))
        try ForumTopicWiringTests.assertInOrder(reply, [
            "guard groupTakesOurMessages else {",
            "guard let message = BeginCaptionRows.replyTarget(of: GroupWholeShown.whole(of: message)) else {\n",
            "let wholeWords = message.groupWholeIndex == 1 ? GroupWholeShown.plainBody(of: message) : nil\n",
            "let quoting = BeginCaptionRows.quote(of: message) ?? quoting\n",
            "closeSearchForTheField()",
            "replyController.startReply(to: message, ",
            "quoting: quoting ?? wholeWords)",
        ])

        let forwarder = try ForumTopicWiringTests.source("Antidote/ChatMovableDateCell.swift")
        let forward = try XCTUnwrap(Self.body(of: "static func forwardedText(_ message: OCTMessageAbstract,",
                                              in: forwarder))
        try ForumTopicWiringTests.assertInOrder(forward, [
            "let message = GroupWholeShown.whole(of: message)\n",
            "guard let raw = GroupWholeShown.words(of: message), !raw.isEmpty else {",
            "let text = EmojiRules.typed(GroupWholeShown.plainBody(of: message) ?? raw)",
        ])

        let menu = try ForumTopicWiringTests.source("Antidote/ChatMessageMenu.swift")
        let copy = try XCTUnwrap(Self.body(of: "static func of(_ message: OCTMessageAbstract, caption:", in: menu))
        XCTAssertTrue(copy.contains("EmojiRules.typed(GroupWholeShown.plainBody(of: GroupWholeShown.whole(of: "
                                    + "message)) ?? \"\")"), "Copy of the menu")
        let chosen = try XCTUnwrap(Self.body(of: "private static func words(of message: OCTMessageAbstract, album:",
                                             in: menu))
        try ForumTopicWiringTests.assertInOrder(chosen, [
            "let whole = GroupWholeShown.whole(of: message)\n",
            "if whole.groupWholeIndex == 1 {\n",
            "return GroupWholeShown.plainBody(of: whole)\n",
            "return MessageReplyHelper.previewText(for: message)\n",
        ])
    }

    /// The body of the Swift function whose declaration starts with `head`: from its first brace to the one that closes
    /// it.
    static func body(of head: String, in source: String) -> String? {
        guard let at = source.range(of: head), let open = source[at.upperBound...].firstIndex(of: "{") else {
            return nil
        }
        var depth = 0
        var index = open
        while index < source.endIndex {
            if source[index] == "{" {
                depth += 1
            }
            else if source[index] == "}" {
                depth -= 1
                if depth == 0 {
                    return String(source[open...index])
                }
            }
            index = source.index(after: index)
        }
        return nil
    }
}
