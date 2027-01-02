// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rules 33 and 34; task 48), over the sources of the app and of its
/// objcTox: every add of a row of a group puts its place in the write that adds it (OCTForumTopicPlaces placeRow), with
/// nothing that decides the place set after it; no statement but that one sets the place of a row, so nothing moves a
/// row to another topic; a change of a row keeps its times, a row deleted takes them and a history cleared or a group
/// gone takes the times of its rows; a profile reads its groups with topics as it opens, before a row of it is stored; a
/// profile restored from a backup places each row as it writes it; the rows stored before a label are walked in the
/// background, the walk waiting for nothing of the main thread; and the app gives the rules of its chat at launch,
/// before a profile opens. ForumTopicPlacesTests and ForumTopicStoreTests hold what each does.
final class ForumTopicWiringTests: XCTestCase {
    private static let realmManager = "local_pod_repo/objcTox/Classes/Private/Manager/Database/OCTRealmManager.m"
    private static let places = "local_pod_repo/objcTox/Classes/Private/Manager/Database/OCTForumTopicPlaces.m"
    private static let groups = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"

    /// The adds of a row that go through the write of the realm manager that places a row (addPlacedMessage:inChat:).
    private static let placedAdds = [
        "addGroupPendingMessageWithText:type:chat:",
        "addGroupSystemMessageWithText:payload:inChat:",
        "addAutoDeleteLineWithText:payload:inChat:",
        "addGroupPrivateMessageWithText:type:chat:peerId:peerName:counterpartyId:counterpartyPubkey:messageId:isOutgoing:",
        "addGroupMessageWithFileName:fileSize:filePath:fileType:chat:peerId:fileUTI:groupMsgIdHashHex:"
            + "groupTransferProgress:dateInterval:senderPubkeyHex:",
        "addGroupSyncedMessageWithText:type:chat:peerId:peerName:senderPubkeyHex:messageId:dateInterval:relayerPubkeyHex:",
        "addGroupOwnRelayedMessageWithText:type:chat:authorPubkeyHex:messageId:dateInterval:",
        "addGroupSyncedMessageWithFileName:fileSize:filePath:fileType:chat:peerId:peerName:senderPubkeyHex:fileUTI:"
            + "groupMsgIdHashHex:dateInterval:relayerPubkeyHex:fileBlock:",
    ]
    private static let placedAdd = "[self addPlacedMessage:messageAbstract inChat:chat];"
    /// What decides where a row stands, set on the row of an add.
    private static let decides = "messageAbstract\\.(messageText|messageFile|groupPrivateMessage|groupSystemMessage"
        + "|groupHistorySync|groupSenderPeerId|groupPrivatePeerPubkey|chatUniqueIdentifier|dateInterval|sortTimestamp"
        + "|tssent|tsrcvd)\\s*=[^=]"
    /// The writes of rows to a group that add their rows in a write of their own: ours (task 50, docs/LONG-TEXTS.md
    /// 7.1), a text in its messages, a caption, a text that waited whole in its parts; and the rows of a member's
    /// caption that came in the fields of a BEGIN (GRP-37, docs/LARGE-FILES.md 11.4). Each places each row right
    /// before it adds it, and asks for the walk after the write.
    private static let placedWrites = [
        "addOwnGroupTexts:type:chat:messageIds:firstMs:",
        "addOwnGroupCaptionTexts:chat:firstMs:",
        "splitGroupPendingMessage:intoParts:messageIds:chat:",
        "addBeginCaptionTexts:ofFileRow:inChat:tailSha256:authorKeyHex:relayerKeyHex:",
    ]
    /// The rows of a person, which stand in no topic. KHANDAQ (MSG-47): the add that knows how long the link had stood
    /// and where the message a text quotes stands; the add before it hands its rows on to it. KHANDAQ (task 57): with
    /// the keys a text of theirs takes, in its one write.
    private static let personAdd = "addMessageAbstractWithChat:sender:messageText:messageFile:messageCall:"
        + "tssent:tsrcvd:sentDateInterval:linkStoodMs:quotedPlace:marks:"
    /// KHANDAQ (task 57, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the row a push puts in, which stands for
    /// a text of a person until the text comes over Tox, in no topic either.
    private static let pushRowAdd = "addPushRowText:chat:sender:msgv3HashHex:state:timeMs:marks:removingMarks:"

    func testEveryAddOfARowOfAGroupPutsItsPlaceInTheWriteThatAddsIt() throws {
        let source = try Self.source(Self.realmManager)
        let methods = Self.methods(of: source)
        for selector in Self.placedAdds {
            let body = try XCTUnwrap(methods[selector], selector)
            let parts = body.components(separatedBy: Self.placedAdd)
            XCTAssertEqual(parts.count, 2, "\(selector) adds its row placed, once")
            XCTAssertFalse(body.contains("addObject:messageAbstract"), "\(selector) adds no row unplaced")
            if let after = parts.last, parts.count == 2 {
                XCTAssertNil(after.range(of: Self.decides, options: .regularExpression),
                             "\(selector) sets what decides the place after it")
            }
        }
        // A member's text that came live and ours as toxcore takes it: in their own write, with the chat's last message.
        let live = try XCTUnwrap(methods["addGroupMessageWithText:type:chat:peerId:peerName:messageId:authorKeyHex:"])
        try Self.assertInOrder(live, ["dispatch_sync(self.queue", "[self.realm beginWriteTransaction];",
                                      "[OCTForumTopicPlaces placeRow:messageAbstract inChat:chat realm:self.realm];",
                                      "[self.realm addObject:messageAbstract];", "[self.realm commitWriteTransaction];"])
        let placedThere = try XCTUnwrap(live.components(separatedBy: "realm:self.realm];").last?
            .components(separatedBy: "[self.realm addObject:messageAbstract];").first)
        XCTAssertEqual(placedThere.trimmingCharacters(in: .whitespacesAndNewlines), "", "nothing between the two")
        // The write that places a row: its place, then the row.
        let helper = try XCTUnwrap(methods["addPlacedMessage:inChat:"])
        try Self.assertInOrder(helper, ["dispatch_sync(self.queue", "[self.realm beginWriteTransaction];",
                                        "[OCTForumTopicPlaces placeRow:message inChat:chat realm:self.realm];",
                                        "[self.realm addObject:message];", "[self.realm commitWriteTransaction];"])
        // Each add of a row of a chat: the eight through that write, the live text and the four writes in their own,
        // the rows of a person (addMessageAbstractWithChat:...) as before.
        XCTAssertEqual(Self.count(Self.placedAdd, in: source), Self.placedAdds.count)
        XCTAssertEqual(Self.count("[OCTForumTopicPlaces placeRow:", in: source), 2 + Self.placedWrites.count)
        XCTAssertEqual(Self.count("[self addObject:messageAbstract]", in: source), 1)
        // The four writes: each row in the write, right after its place.
        for selector in Self.placedWrites {
            let write = try XCTUnwrap(methods[selector], selector)
            XCTAssertNil(Self.firstMissing(of: ["dispatch_sync(self.queue", "[self.realm beginWriteTransaction];",
                                                "[OCTForumTopicPlaces placeRow:row inChat:chat realm:self.realm];",
                                                "[self.realm addObject:row];", "[self.realm commitWriteTransaction];"],
                                           in: write), "\(selector) places each row in its write")
        }
        // Whatever adds a row of a message to the profile, a person's aside: right after its place, in the write.
        var adding: Set<String> = []
        for add in Self.rowAdds(of: source) where add.selector != Self.personAdd && add.selector != Self.pushRowAdd {
            adding.insert(add.selector)
            let placed = "[OCTForumTopicPlaces placeRow:\(add.row) inChat:chat realm:self.realm];"
            XCTAssertTrue(add.before.hasSuffix(placed), "\(add.selector) adds \(add.row) right after its place")
        }
        XCTAssertEqual(adding, Set(["addGroupMessageWithText:type:chat:peerId:peerName:messageId:authorKeyHex:",
                                    "addPlacedMessage:inChat:"] + Self.placedWrites))
        let person = try XCTUnwrap(methods[Self.personAdd])
        XCTAssertTrue(person.contains("[self addObject:messageAbstract]"))
        // The row from a push: placed nowhere, in a write of its own with the keys it takes.
        let pushRow = try XCTUnwrap(methods[Self.pushRowAdd])
        XCTAssertFalse(pushRow.contains("placeRow:"), "a row from a push is placed in a topic")
        XCTAssertNil(Self.firstMissing(of: ["dispatch_sync(self.queue", "[self.realm beginWriteTransaction];",
                                            "[self.realm addObject:messageAbstract];",
                                            "[self writeNgcValuesInTransaction:marks removingKeys:removedMarks];",
                                            "[self.realm commitWriteTransaction];"], in: pushRow),
                     "a row from a push goes in with its keys in one write")
        // No row of a message is made anywhere else in objcTox.
        for file in try Self.files(in: "local_pod_repo/objcTox/Classes", ending: ".m") where !file.hasSuffix("OCTRealmManager.m") {
            XCTAssertFalse(try Self.source(file).contains("[OCTMessageAbstract new]"), file)
        }
    }

    /// Rule 34: a row's place is put once, as it is stored; no statement of the app or of objcTox sets it again.
    func testNothingMovesARowToAnotherTopic() throws {
        var found: [String] = []
        let files = try Self.files(in: "local_pod_repo/objcTox/Classes", ending: ".m") + Self.files(in: "Antidote", ending: ".swift")
        XCTAssertGreaterThan(files.count, 300)
        for file in files {
            let text = try Self.source(file)
            var from = text.startIndex
            while let one = text.range(of: "(\\.forumTopic\\s*=[^=]|setForumTopic:)", options: .regularExpression,
                                       range: from..<text.endIndex) {
                found.append(file)
                from = one.upperBound
            }
        }
        XCTAssertEqual(found, [Self.places], "only where a row is placed")
    }

    /// The times kept of the rows of a group with topics: a change of a row keeps them (a member's file is dated by its
    /// offer after it is stored), a row deleted takes them, a history cleared takes those of its rows and a group gone
    /// its label too, each in the write that does it.
    func testTheTimesKeptFollowEveryChangeOfTheRows() throws {
        let methods = Self.methods(of: try Self.source(Self.realmManager))
        let update = try XCTUnwrap(methods["updateObject:withBlock:"])
        try Self.assertInOrder(update, ["if (object.isInvalidated) {", "[self.realm beginWriteTransaction];",
                                        "updateBlock(object);",
                                        "[OCTForumTopicPlaces keepTimesOfRow:(OCTMessageAbstract *)object realm:self.realm];",
                                        "[self.realm commitWriteTransaction];"])
        XCTAssertTrue(update.contains("[object isKindOfClass:[OCTMessageAbstract class]]"), "of a row alone")
        let removed = try XCTUnwrap(methods["removeMessagesWithSubmessages:"])
        try Self.assertInOrder(removed, ["[OCTForumTopicPlaces removeTimesOfMessages:messages realm:self.realm];",
                                         "[self.realm deleteObjects:messages];"])
        let cleared = try XCTUnwrap(methods["removeAllMessagesInChat:removeChat:"])
        try Self.assertInOrder(cleared, ["[self.realm beginWriteTransaction];", "[self removeMessagesWithSubmessages:messages];",
                                         "[OCTForumTopicPlaces forgetRowsOfChat:chat removingLabel:removeChat realm:self.realm];",
                                         "[self.realm deleteObject:chat];", "[self.realm commitWriteTransaction];"])
    }

    /// Task 50 (docs/LONG-TEXTS.md 7.6, rule 5): the write that makes the parts of a whole messages of their own again
    /// and then changes its part keeps the times of the row after the change, as a change of a row does above.
    func testTheTimesKeptFollowTheChangeOfAPartOfAWhole() throws {
        let methods = Self.methods(of: try Self.source(Self.realmManager))
        let unbind = try XCTUnwrap(methods["unbindGroupWholeOfMessage:thenUpdateWithBlock:"])
        try Self.assertInOrder(unbind, ["if (message.isInvalidated) {", "[self.realm beginWriteTransaction];",
                                        "updateBlock(message);",
                                        "[OCTForumTopicPlaces keepTimesOfRow:message realm:self.realm];",
                                        "[self.realm commitWriteTransaction];"])
    }

    /// Task 48: the groups with topics are read as a profile opens, before a row of it is stored.
    func testAProfileReadsItsGroupsWithTopicsAsItOpens() throws {
        let methods = Self.methods(of: try Self.source(Self.realmManager))
        // KHANDAQ (docs/KEEP-HISTORY.md): the open that tells why a database did not open, which the other calls.
        let open = try XCTUnwrap(methods["initWithDatabaseFileURL:encryptionKey:error:"])
        try Self.assertInOrder(open, ["[OCTRealmManager createRealmWithFileURL:fileURL encryptionKey:encryptionKey error:&realmError];",
                                      "[strongSelf createSettingsStorage];",
                                      "[OCTForumTopicPlaces readGroupsWithTopicsInRealm:self->_realm];",
                                      "[self convertAllCallsToMessages];"])
        // Read there alone, once for each profile opened.
        var reads = 0
        for file in try Self.files(in: "local_pod_repo/objcTox/Classes", ending: ".m") + Self.files(in: "Antidote", ending: ".swift") {
            reads += Self.count("[OCTForumTopicPlaces readGroupsWithTopicsInRealm:", in: try Self.source(file))
            reads += Self.count("OCTForumTopicPlaces.readGroupsWithTopics(in:", in: try Self.source(file))
        }
        XCTAssertEqual(reads, 1)
    }

    /// Task 48: the rows of a group stored before its label are walked away from the write that labels it, in the
    /// background. Each write that places a row of a group asks for the walk after it, and so do the writes that offer
    /// the topics of packets and the topic of an event (OCTRealmManager offerForumTopics:topicIds:groupId: and
    /// offerForumTopic:topicId:groupId:markingRow:, ForumTopicListWiringTests), which label the group once they take one;
    /// a profile opened goes on with a walk it left. The walk waits for
    /// nothing of the main thread: it runs on a queue of its own, in a realm opened for each of its writes and let go
    /// of after it, given the configuration of the profile and the mark of its stop alone, no object of the profile's
    /// realm and no realm manager; and the realm manager going marks it stopped before it waits for its write to end,
    /// which it can, as nothing of the walk waits for the thread that waits.
    func testTheWalkOfTheRowsBeforeALabelWaitsForNothingOfTheMainThread() throws {
        let source = try Self.source(Self.realmManager)
        let methods = Self.methods(of: source)
        let helper = try XCTUnwrap(methods["addPlacedMessage:inChat:"])
        try Self.assertInOrder(helper, ["[OCTForumTopicPlaces placeRow:message inChat:chat realm:self.realm];",
                                        "[self.realm commitWriteTransaction];",
                                        "[self walkTopicTimesIfWantedOfChat:chatId];"])
        let live = try XCTUnwrap(methods["addGroupMessageWithText:type:chat:peerId:peerName:messageId:authorKeyHex:"])
        try Self.assertInOrder(live, ["[OCTForumTopicPlaces placeRow:messageAbstract inChat:chat realm:self.realm];",
                                      "[self.realm commitWriteTransaction];",
                                      "[self walkTopicTimesIfWantedOfChat:chatId];"])
        for selector in Self.placedWrites {
            let write = try XCTUnwrap(methods[selector], selector)
            XCTAssertNil(Self.firstMissing(of: ["[self.realm commitWriteTransaction];",
                                                "[self walkTopicTimesIfWantedOfChat:chatId];"], in: write),
                         "\(selector) asks for the walk after its write")
        }
        XCTAssertEqual(Self.count("[self walkTopicTimesIfWantedOfChat:", in: source), 8,
                       "after each write that places a row or labels a group")
        let open = try XCTUnwrap(methods["initWithDatabaseFileURL:encryptionKey:error:"])
        try Self.assertInOrder(open, ["_topicWalkQueue = dispatch_queue_create(\"OCTRealmManager topic walk\"",
                                      "[OCTForumTopicPlaces readGroupsWithTopicsInRealm:self->_realm];",
                                      "if ([OCTForumTopicPlaces walksWaitInRealm:self->_realm]) {",
                                      "[self keepTopicTimesInBackground];"])
        // Its queue: the configuration and the mark of its stop go there, nothing else.
        let start = try XCTUnwrap(methods["keepTopicTimesInBackground"])
        let block = try XCTUnwrap(start.components(separatedBy: "dispatch_async(self.topicWalkQueue, ^{").dropFirst().first?
            .components(separatedBy: "});").first)
        XCTAssertEqual(block.trimmingCharacters(in: .whitespacesAndNewlines),
                       "[OCTRealmManager walkTopicTimesWithConfiguration:configuration walk:walk];")
        let walk = try XCTUnwrap(methods["walkTopicTimesWithConfiguration:walk:"])
        try Self.assertInOrder(walk, ["while (! walk.stopped) {", "@autoreleasepool {",
                                      "[RLMRealm realmWithConfiguration:configuration error:&error];",
                                      "[OCTForumTopicPlaces keepTimesOfWaitingRowsInRealm:realm];", "[realm invalidate];"])
        for waits in ["dispatch_sync", "dispatch_get_main_queue", "dispatch_semaphore_wait", "dispatch_group_wait",
                      "performSelectorOnMainThread", "mainQueue", "MainThread", "self", "queue", "RLMResults",
                      "OCTMessageAbstract", "OCTChat"] {
            XCTAssertFalse(walk.contains(waits), "the walk: \(waits)")
        }
        // The realm manager going: the walk marked stopped, then its write waited for, once off its queue.
        let gone = try XCTUnwrap(methods["dealloc"])
        try Self.assertInOrder(gone, ["_topicWalk.stopped = YES;", "dispatch_sync(_topicWalkQueue, ^{"])
        // The places never dispatch, nor wait for a thread.
        let places = try Self.source(Self.places)
        for waits in ["dispatch_", "MainThread", "mainQueue", "NSThread", "semaphore"] {
            XCTAssertFalse(places.contains(waits), "OCTForumTopicPlaces: \(waits)")
        }
    }

    /// A profile restored from a backup places each row of a group as it writes it, in the write that writes it.
    func testARestoredProfilePlacesEachRowAsItWritesIt() throws {
        let restore = try Self.source("Antidote/ProfileBackupRestore.swift")
        try Self.assertInOrder(restore, ["let made = ProfileBackupRestore.messageObject(of: row, chat: chat, kind: chatKind",
                                         "OCTForumTopicPlaces.place(made, in: chat, realm: realm)",
                                         "realm.add(made)"])
        XCTAssertEqual(Self.count("OCTForumTopicPlaces.place(", in: restore), 1)
        XCTAssertEqual(Self.count("realm.add(made)", in: restore), 2, "the chat, then each row")
    }

    /// The rules of the chat that place a caption and a reply are the app's: it gives them at launch, before a window
    /// or a profile, as it gives the reader of a push preview.
    func testTheAppGivesTheRulesOfItsChatAtLaunch() throws {
        let app = try Self.source("Antidote/AppDelegate.swift")
        let launch = try XCTUnwrap(app.components(separatedBy: "didFinishLaunchingWithOptions launchOptions:").dropFirst().first)
        try Self.assertInOrder(launch, ["OCTPushPreview.previewTextSanitizer =", "ForumTopicPlacer.install()",
                                        "pendingLaunchOptions = launchOptions"])
        let placer = try Self.source("Antidote/ForumTopicPlaces.swift")
        let install = try XCTUnwrap(placer.components(separatedBy: "static func install() {").dropFirst().first?
            .components(separatedBy: "\n    }\n").first)
        XCTAssertTrue(install.contains("OCTForumTopicPlaces.placer = shared"), install)
    }

    /// KHANDAQ (docs/DESIGN-group-topics.md rules 33 and 42): the members hidden here go to objcTox as one set of their
    /// keys (OCTForumTopicPlaces hiddenAuthorKeys), as the app starts and each time the marks of the profile change: as
    /// they are read when a profile opens (AirLocalStore attach) and as a member is hidden or shown again, on the main
    /// thread, where they change. Log out and a switch of spaces let go of them with the marks of the profile closed.
    /// ForumTopicPlacesTests holds what each gives.
    func testTheAppGivesTheMembersHiddenHereAsTheMarksOfTheProfileChange() throws {
        let placer = try Self.source("Antidote/ForumTopicPlaces.swift")
        let install = try XCTUnwrap(placer.components(separatedBy: "static func install() {").dropFirst().first?
            .components(separatedBy: "\n    }\n").first)
        try Self.assertInOrder(install, ["OCTForumTopicPlaces.placer = shared", "shared.giveHiddenMembers()",
                                         "addObserver(forName: .airLocalStoreDidChange, object: AirLocalStore.shared,",
                                         "queue: .main)", "shared.giveHiddenMembers()"])
        for file in ["Antidote/ActiveSessionCoordinator.swift", "Antidote/SpaceSingletons.swift"] {
            let source = try Self.source(file)
            XCTAssertEqual(Self.count("AirLocalStore.shared.detach()", in: source), 1, file)
            XCTAssertEqual(Self.count("AirLocalStore.shared.detach()\n        ForumTopicPlacer.shared.giveHiddenMembers()",
                                      in: source), 1, file)
        }
    }

    /// KHANDAQ (docs/DESIGN-group-topics.md rules 33 and 42): a member's file that comes live is stored with the key of
    /// its author, found before the add as the freeze after it finds one (the packet's, else toxcore's, else the
    /// roster's), in the write that places the row: its BEGIN and a file whole that has no row. The freeze stamps no key
    /// a row has, and a file of ours keeps none.
    func testAMembersFileComesWithItsAuthorIntoTheWriteThatPlacesIt() throws {
        let groups = try Self.source(Self.groups)
        let methods = Self.methods(of: groups)
        let ends = ["handleIncomingGroupFileBeginWithGroupNumber:": "beginMessage",
                    "handleIncomingGroupFileCompleteWithGroupNumber:": "completeMessage"]
        for (start, row) in ends {
            let selector = start
                + "peerId:senderPublicKeyHex:fileName:filePath:fileSize:msgIdHex:offeredAt:sentAt:rowId:"
            let body = try XCTUnwrap(methods[selector], selector)
            try Self.assertInOrder(body, ["NSString *authorKey = [self groupFileSenderPubkeyToStore:senderPublicKeyHex",
                                          "OCTMessageAbstract *\(row) = [realmManager addGroupMessageWithFileName:fileName",
                                          "dateInterval:[[NSDate date] timeIntervalSince1970]",
                                          "senderPubkeyHex:authorKey];",
                                          "[self freezeGroupFileSenderOnMessage:\(row)"])
        }
        let find = try XCTUnwrap(methods["groupFileSenderPubkeyToStore:groupNumber:peerId:chat:"])
        try Self.assertInOrder(find, ["[senderPublicKeyHex lowercaseString]",
                                      "[[self groupStableSenderPubkeyHexForGroupNumber:groupNumber peerId:peerId chat:chat]"
                                          + " lowercaseString]"])
        XCTAssertEqual(Self.count("addGroupMessageWithFileName:", in: groups), 3, "ours, a BEGIN and a file whole")
        XCTAssertEqual(Self.count("senderPubkeyHex:authorKey];", in: groups), 2)
    }

    /// The rules of the chat ask the groups of the session whether the author of a row of the history is proved here:
    /// the session gives them its groups as it starts, before it takes the news of its groups.
    func testTheSessionGivesItsGroupsToTheRulesOfTheChat() throws {
        let session = try Self.source("Antidote/ActiveSessionCoordinator.swift")
        try Self.assertInOrder(session, ["ForumTopicPlacer.shared.groups = toxManager.groups",
                                         "toxManager.groups.delegate = self"])
    }

    // MARK: - Sources

    /// A file of the app's sources (khandaq-ios/...).
    static func source(_ path: String) throws -> String {
        return try String(contentsOf: root.appendingPathComponent(path), encoding: .utf8)
    }

    static var root: URL {
        return URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
    }

    /// The files under `directory` (of khandaq-ios) whose names end with `ending`, by their paths from khandaq-ios.
    static func files(in directory: String, ending: String) throws -> [String] {
        let base = root.appendingPathComponent(directory)
        guard let walk = FileManager.default.enumerator(atPath: base.path) else {
            throw NSError(domain: "ForumTopicWiringTests", code: 1, userInfo: [NSLocalizedDescriptionKey: directory])
        }
        var found: [String] = []
        for case let path as String in walk where path.hasSuffix(ending) {
            found.append(directory + "/" + path)
        }
        return found.sorted()
    }

    /// The methods of an Objective-C implementation by their selectors: the lines of each body, between the line "{"
    /// under its signature and the line "}" that closes it.
    static func methods(of source: String) -> [String: String] {
        let lines = source.components(separatedBy: "\n")
        var found: [String: String] = [:]
        var index = 0
        while index < lines.count {
            guard lines[index].hasPrefix("- (") || lines[index].hasPrefix("+ (") else {
                index += 1
                continue
            }
            var signature = lines[index]
            var open = index + 1
            while open < lines.count, lines[open] != "{", !signature.hasSuffix(";") {
                signature += "\n" + lines[open]
                open += 1
            }
            guard open < lines.count, lines[open] == "{", !signature.hasSuffix(";") else {
                index = open
                continue
            }
            var close = open + 1
            while close < lines.count, lines[close] != "}" {
                close += 1
            }
            found[selector(of: signature)] = lines[(open + 1)..<min(close, lines.count)].joined(separator: "\n")
            index = close + 1
        }
        return found
    }

    /// The selector of an Objective-C signature: its pieces, each with its colon; the name alone without arguments.
    static func selector(of signature: String) -> String {
        var pieces: [String] = []
        var from = signature.startIndex
        while let piece = signature.range(of: "[A-Za-z_][A-Za-z0-9_]*:\\s*\\(", options: .regularExpression,
                                          range: from..<signature.endIndex) {
            let name = signature[piece].prefix { $0 != ":" }
            pieces.append(String(name) + ":")
            from = piece.upperBound
        }
        if pieces.isEmpty, let close = signature.firstIndex(of: ")") {
            return String(signature[signature.index(after: close)...]).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return pieces.joined()
    }

    static func count(_ needle: String, in text: String) -> Int {
        return text.components(separatedBy: needle).count - 1
    }

    /// `parts` are in `text`, each once more after the one before it.
    static func assertInOrder(_ text: String, _ parts: [String], file: StaticString = #filePath,
                              line: UInt = #line) throws {
        var from = text.startIndex
        for part in parts {
            let found = try XCTUnwrap(text.range(of: part, range: from..<text.endIndex), "\(part) after the one before",
                                      file: file, line: line)
            from = found.upperBound
        }
    }

    /// The first of `parts` that is not in `text` once more after the one before it; nil when each is.
    private static func firstMissing(of parts: [String], in text: String) -> String? {
        var from = text.startIndex
        for part in parts {
            guard let found = text.range(of: part, range: from..<text.endIndex) else {
                return part
            }
            from = found.upperBound
        }
        return nil
    }

    /// Each add of a row of a message to the realm in an Objective-C implementation, `[self.realm addObject:row];` or
    /// `[self addObject:row];` where the signature or the body of its method declares `row` an OCTMessageAbstract: the
    /// selector of the method, the row, and its body before the add, trimmed.
    private static func rowAdds(of source: String) -> [(selector: String, row: String, before: String)] {
        var found: [(selector: String, row: String, before: String)] = []
        for (selector, body) in methods(of: source) {
            guard let opened = source.range(of: "\n{\n" + body + "\n}") else {
                continue
            }
            // From the line its signature opens with, the last that opens one before its body.
            let starts = ["\n- (", "\n+ ("].compactMap {
                source.range(of: $0, options: .backwards, range: source.startIndex..<opened.lowerBound)?.lowerBound
            }
            guard let start = starts.max() else {
                continue
            }
            let method = source[start..<opened.upperBound]
            var from = body.startIndex
            while let add = body.range(of: "\\[self(\\.realm)? addObject:\\w+\\];", options: .regularExpression,
                                       range: from..<body.endIndex) {
                from = add.upperBound
                let row = String(body[add].drop { $0 != ":" }.dropFirst().dropLast(2))
                let declared = "OCTMessageAbstract\\s*\\*\\s*\\)?\\s*\(row)\\b"
                guard method.range(of: declared, options: .regularExpression) != nil else {
                    continue
                }
                let before = body[body.startIndex..<add.lowerBound].trimmingCharacters(in: .whitespacesAndNewlines)
                found.append((selector: selector, row: row, before: before))
            }
        }
        return found
    }
}
