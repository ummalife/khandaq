// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md section 3): Hide their messages on iOS. The "log" cases of
 tools/groups/attention_vectors.json run on rows of a profile of the test's own, as objcTox keeps them, through the
 filter the group's log, its files and the row of the chat list read (AirHiddenMembers), the reactions the chips draw,
 the unread count of the row and its last line, with the list kept as AirLocalStore keeps it. objcTox's side is
 checked on its own submanagers: a file of a hidden member waits for a tap, and the 190/03 sets leave their group out.
 */
final class GroupHiddenMembersTests: XCTestCase {
    private static let ours = String(repeating: "A1", count: 32)
    private static let groupId = String(repeating: "C3", count: 32)
    private let start: TimeInterval = 1_800_000_000

    private var savedKeys: (() -> [String])?
    private var savedShownAgainAt: ((String) -> TimeInterval?)?
    private var savedShownAgain: (() -> [String: TimeInterval])?
    private var folders: [URL] = []
    private var kept: [AnyObject] = []

    override func setUp() {
        super.setUp()
        savedKeys = AirHiddenMembers.keys
        savedShownAgainAt = AirHiddenMembers.shownAgainAt
        savedShownAgain = AirHiddenMembers.shownAgain
    }

    override func tearDown() {
        if let keys = savedKeys {
            AirHiddenMembers.keys = keys
        }
        if let shown = savedShownAgainAt {
            AirHiddenMembers.shownAgainAt = shown
        }
        if let shown = savedShownAgain {
            AirHiddenMembers.shownAgain = shown
        }
        kept = []
        for folder in folders {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    // MARK: - The list

    /// The list keeps keys in upper case, oldest first, takes nothing but a key, and remembers when one was shown again.
    func testTheListKeepsKeysAndWhenEachWasShownAgain() {
        let store = AirLocalStore()
        let bilal = String(repeating: "b2", count: 32)
        let chen = String(repeating: "C4", count: 32)
        store.setHidden(true, memberKey: bilal)
        store.setHidden(true, memberKey: chen)
        store.setHidden(true, memberKey: "not a key")
        XCTAssertEqual(store.hiddenMemberKeys, [bilal.uppercased(), chen])
        XCTAssertTrue(store.isHidden(memberKey: bilal.uppercased()))
        XCTAssertNil(store.hiddenShownAt(memberKey: bilal), "a key hidden now has a moment it was shown again")
        store.setHidden(false, memberKey: bilal, now: Date(timeIntervalSince1970: start))
        XCTAssertEqual(store.hiddenMemberKeys, [chen])
        XCTAssertFalse(store.isHidden(memberKey: bilal))
        XCTAssertEqual(store.hiddenShownAt(memberKey: bilal), start)
        // Hidden again, the moment waits until the next show.
        store.setHidden(true, memberKey: bilal)
        XCTAssertNil(store.hiddenShownAt(memberKey: bilal))
    }

    // MARK: - The vectors

    /// "log": after every step of every case the log shows the messages, the reactions, the unread count and the last
    /// line of the row the vectors say.
    func testEveryLogCaseShowsWhatTheVectorsSay() throws {
        let cases = try GroupMentionsOnlyTests.cases("log")
        XCTAssertEqual(cases.count, 5)
        var wrong: [String] = []
        for one in cases {
            wrong += try run(one)
        }
        XCTAssertEqual(wrong, [], "steps that differ")
    }

    private struct World {
        let realmManager: OCTRealmManager
        let objects: OCTSubmanagerObjectsMock
        let groups: OCTSubmanagerGroupsMock
        let chat: OCTChat
        let store: AirLocalStore
        /// The id of each message of the case, by its row.
        var rows: [String: OCTMessageAbstract] = [:]
        /// The reactions of the case, in their order: [message, actor, emoji].
        var reactions: [[String]] = []
        var clock: TimeInterval
    }

    private func key(_ name: String) -> String {
        switch name {
            case "K_ME":
                return GroupHiddenMembersTests.ours
            case "K_B":
                return String(repeating: "B2", count: 32)
            case "K_C":
                return String(repeating: "C4", count: 32)
            default:
                return String(repeating: "D5", count: 32)
        }
    }

    private func name(ofKey key: String) -> String {
        for name in ["K_ME", "K_B", "K_C"] where self.key(name).caseInsensitiveCompare(key) == .orderedSame {
            return name
        }
        return key
    }

    private func run(_ one: [String: Any]) throws -> [String] {
        let caseName = one["name"] as? String ?? "?"
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("grp09-\(UUID().uuidString)")
        folders.append(folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: folder.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let groups = OCTSubmanagerGroupsMock()
        kept += [realmManager, objects, groups]
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 2
        chat.groupName = "Book club"
        chat.groupChatIdHex = GroupHiddenMembersTests.groupId
        chat.lastReadDateInterval = start
        realmManager.add(chat)
        let store = AirLocalStore()
        AirHiddenMembers.keys = { store.hiddenMemberKeys }
        AirHiddenMembers.shownAgainAt = { store.hiddenShownAt(memberKey: $0) }
        AirHiddenMembers.shownAgain = { store.shownAgainMembers }
        var world = World(realmManager: realmManager, objects: objects, groups: groups, chat: chat, store: store, clock: start + 100)
        for hidden in one["hidden"] as? [String] ?? [] {
            store.setHidden(true, memberKey: key(hidden), now: Date(timeIntervalSince1970: start))
        }
        for (index, message) in (one["messages"] as? [[String: Any]] ?? []).enumerated() {
            let unread = message["unread"] as? Bool ?? false
            // A read message came before the read date of the chat, an unread one after it.
            try add(message, at: unread ? start + 10 + Double(index) : start - 100 + Double(index), to: &world)
        }
        for reaction in one["reactions"] as? [[String]] ?? [] {
            world.reactions.append(reaction)
        }
        try writeReactions(&world)
        var wrong: [String] = []
        for (index, step) in (one["steps"] as? [[String: Any]] ?? []).enumerated() {
            world.clock += 10
            let now = Date(timeIntervalSince1970: world.clock)
            switch step["do"] as? String {
                case "hide":
                    store.setHidden(true, memberKey: key(try XCTUnwrap(step["key"] as? String)), now: now)
                case "show":
                    store.setHidden(false, memberKey: key(try XCTUnwrap(step["key"] as? String)), now: now)
                case "arrive":
                    try add(try XCTUnwrap(step["message"] as? [String: Any]), at: world.clock, to: &world)
                case "react":
                    let on = try XCTUnwrap(step["on"] as? String)
                    let by = try XCTUnwrap(step["by"] as? String)
                    world.reactions.removeAll { $0[0] == on && $0[1] == by }
                    if let emoji = step["emoji"] as? String, !emoji.isEmpty {
                        world.reactions.append([on, by, emoji])
                    }
                    try writeReactions(&world)
                case "delete":
                    let id = try XCTUnwrap(step["id"] as? String)
                    let row = try XCTUnwrap(world.rows.removeValue(forKey: id))
                    world.reactions.removeAll { $0[0] == id }
                    realmManager.realm.beginWriteTransaction()
                    realmManager.realm.delete(row)
                    try realmManager.realm.commitWriteTransaction()
                    try setLastMessage(world)
                default:
                    wrong.append("\(caseName): unknown step")
            }
            let view = try self.view(of: world)
            let then = try XCTUnwrap(step["then"] as? [String: Any])
            if !NSDictionary(dictionary: view).isEqual(to: then) {
                wrong.append("\(caseName), step \(index + 1): \(view)")
            }
        }
        return wrong
    }

    /// A message of the case as objcTox stores it: ours, or a member's text with its key (and the block of a mention of
    /// us when it mentions us).
    private func add(_ message: [String: Any], at date: TimeInterval, to world: inout World) throws {
        let id = try XCTUnwrap(message["id"] as? String)
        let author = try XCTUnwrap(message["author"] as? String)
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        let mentions = message["mentionsUs"] as? Bool ?? false
        text.text = (mentions ? GroupMentionHelper.block(for: [GroupMentionHelper.MentionEntry(pubkey: GroupHiddenMembersTests.ours,
                                                                                                 handle: "Isa")]) : "") + id
        text.isDelivered = true
        let row = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        row.chatUniqueIdentifier = world.chat.uniqueIdentifier
        row.dateInterval = date
        row.sortTimestamp = date
        if author != "K_ME" {
            // As objcTox keeps a live text (groupTextSenderPubkeyToFreeze): the author's key, in lower case, on
            // the row's groupPrivatePeerPubkey.
            row.groupPrivatePeerPubkey = key(author).lowercased()
            text.groupPeerName = author
            row.groupSenderPeerId = author == "K_B" ? 3 : 5
        }
        row.messageText = text
        world.realmManager.add(row)
        world.rows[id] = row
        try setLastMessage(world)
    }

    /// The chat's last message, as objcTox keeps it: the newest row.
    private func setLastMessage(_ world: World) throws {
        let newest = world.rows.values.max { $0.sortTimestamp < $1.sortTimestamp }
        world.realmManager.realm.beginWriteTransaction()
        world.chat.lastMessage = newest
        try world.realmManager.realm.commitWriteTransaction()
    }

    /// The reactions of the case into reactionsJSON, as objcTox keeps them: an entry for each emoji with its actors.
    private func writeReactions(_ world: inout World) throws {
        world.realmManager.realm.beginWriteTransaction()
        for (id, row) in world.rows {
            var entries: [[String: Any]] = []
            for reaction in world.reactions where reaction[0] == id {
                let actor = reaction[1] == "K_ME" ? ChatReactionsFormat.ownActor : key(reaction[1])
                if let index = entries.firstIndex(where: { $0["e"] as? String == reaction[2] }) {
                    entries[index]["p"] = (entries[index]["p"] as? [String] ?? []) + [actor]
                }
                else {
                    entries.append(["e": reaction[2], "p": [actor]])
                }
            }
            row.reactionsJSON = entries.isEmpty ? nil
                : String(decoding: try JSONSerialization.data(withJSONObject: entries), as: UTF8.self)
        }
        try world.realmManager.realm.commitWriteTransaction()
    }

    /// What the group shows: the ids of its log in order, the reactions drawn on them, the unread count of its row, the
    /// unread mentions of us and the last line of the row.
    private func view(of world: World) throws -> [String: Any] {
        let predicate = AirHiddenMembers.shown(NSPredicate(format: "chatUniqueIdentifier == %@", world.chat.uniqueIdentifier))
        let log = world.objects.messages(predicate: predicate)
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))
        let ids = Dictionary(uniqueKeysWithValues: world.rows.map { ($0.value.uniqueIdentifier ?? "", $0.key) })
        var shown: [String] = []
        var reactions: [[String]] = []
        var mentions: [String] = []
        let hiding = AirHiddenMembers.keys()
        for index in 0..<log.count {
            let row = log[index]
            let id = ids[row.uniqueIdentifier ?? ""] ?? "?"
            shown.append(id)
            // The actors the chips count, as the case lists them.
            let chips = ChatReactionsFormat.chips(from: row.reactionsJSON, hiding: hiding)
            var drawn: [[String]] = []
            for reaction in world.reactions where reaction[0] == id {
                let actor = reaction[1] == "K_ME" ? ChatReactionsFormat.ownActor : key(reaction[1])
                if !ChatReactionsFormat.shown([actor], hiding: hiding).isEmpty {
                    drawn.append(reaction)
                }
            }
            XCTAssertEqual(chips.reduce(0) { $0 + $1.count }, drawn.count, "the chips of \(id) count another number")
            reactions += drawn
            if ChatListContent.countsAsUnread(row) && GroupMentionHelper.parse(row.messageText?.text).mentions
                .contains(where: { $0.pubkey == GroupHiddenMembersTests.ours }) {
                mentions.append(id)
            }
        }
        // The reactions in the order they came, as the case lists them.
        let inOrder = world.reactions.filter { reaction in reactions.contains(reaction) }
        let last = ChatListContent.shownLastMessage(in: world.chat)
        let lastLine: Any = last.flatMap { ids[$0.uniqueIdentifier ?? ""] }.map { $0 as Any } ?? NSNull()
        let unread = ChatListContent.unreadCount(for: world.chat, submanagerGroups: world.groups, submanagerObjects: world.objects)
        return [
            "shown": shown,
            "reactions": inOrder,
            "unread": unread,
            "mentions": mentions,
            "lastLine": lastLine,
        ]
    }

    /// The filter of the log leaves out a hidden member's live text (their key on the row), text the history brought
    /// (on the text, upper case), file (on the file, lower case) and private message to us, and nothing of ours or of
    /// the others, a private message of ours to them included.
    func testTheLogLeavesOutTheirTextsFilesAndPrivateMessagesOnly() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("grp09-f-\(UUID().uuidString)")
        folders.append(folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: folder.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept += [realmManager, objects]
        let bilal = String(repeating: "B2", count: 32)
        let chen = String(repeating: "C4", count: 32)
        func row(_ name: String, text: String? = nil, file: String? = nil, privatelyWith: String? = nil, ours: Bool = false,
                 live: String? = nil, synced: Bool = false) throws {
            let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.chatUniqueIdentifier = "book-club"
            message.groupSenderPeerId = ours || synced ? 0 : 3
            message.groupHistorySync = synced
            if let key = live {
                message.groupPrivatePeerPubkey = key
            }
            message.dateInterval = start + Double(name.count)
            if let key = text {
                let words = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
                words.text = name
                words.groupSenderPubkey = ours ? nil : key
                message.messageText = words
            }
            if let key = file {
                let attachment = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
                attachment.fileName = name
                attachment.groupSenderPubkey = key
                message.messageFile = attachment
            }
            if let key = privatelyWith {
                message.groupPrivateMessage = true
                message.groupPrivatePeerPubkey = key
            }
            realmManager.add(message)
        }
        try row("their text", text: bilal, synced: true)
        try row("their live text", text: "", live: bilal.lowercased())
        try row("their file", file: bilal.lowercased())
        try row("their private message", text: "", privatelyWith: bilal.lowercased())
        try row("our private message to them", text: "", privatelyWith: bilal.lowercased(), ours: true)
        try row("text of Chen", text: chen)
        try row("file of Chen", file: chen.lowercased())
        let base = NSPredicate(format: "chatUniqueIdentifier == %@", "book-club")
        func shown(_ keys: [String]) -> Set<String> {
            let rows = objects.messages(predicate: AirHiddenMembers.shown(base, keys: keys))
            var names = Set<String>()
            for index in 0..<rows.count {
                names.insert(rows[index].messageText?.text ?? rows[index].messageFile?.fileName ?? "?")
            }
            return names
        }
        XCTAssertEqual(shown([bilal]), ["our private message to them", "text of Chen", "file of Chen"])
        XCTAssertEqual(shown([bilal.lowercased(), chen]), ["our private message to them"])
        XCTAssertEqual(shown([]).count, 7)
        XCTAssertNil(AirHiddenMembers.shownPredicate(keys: []))
    }

    // MARK: - The private messages

    /// A hidden member's private messages count for nothing on the group's row; a hide or a show marks theirs read.
    func testTheirPrivateMessagesCountForNothingAndAHideReadsThem() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("grp09-p-\(UUID().uuidString)")
        folders.append(folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: folder.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        let groups = PrivateCounts()
        kept += [realmManager, objects, groups]
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupChatIdHex = GroupHiddenMembersTests.groupId
        realmManager.add(chat)
        let bilal = String(repeating: "B2", count: 32)
        for (peerId, key) in [(Int32(3), bilal.lowercased()), (Int32(5), String(repeating: "c4", count: 32))] {
            let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
            peer.uniqueIdentifier = "\(chat.uniqueIdentifier ?? ""):\(peerId)"
            peer.chatUniqueIdentifier = chat.uniqueIdentifier
            peer.peerId = peerId
            peer.peerPublicKeyHex = key
            realmManager.add(peer)
        }
        groups.unread = [3: 2, 5: 1]
        XCTAssertEqual(AirHiddenMembers.privateUnread(in: chat, groups: groups, objects: objects, keys: []), 3)
        XCTAssertEqual(AirHiddenMembers.privateUnread(in: chat, groups: groups, objects: objects, keys: [bilal]), 1)

        AirHiddenMembers.markPrivateRead(of: [bilal], at: Date(timeIntervalSince1970: start), objects: objects, groups: groups)
        XCTAssertEqual(groups.read.map { $0.peerId }, [3])
        XCTAssertEqual(groups.read.first?.interval, start)
    }

    /// The private counts of a group, by the number of the member, and the read marks set.
    private final class PrivateCounts: OCTSubmanagerGroupsMock {
        var unread: [UInt32: Int32] = [:]
        var read: [(peerId: UInt32, interval: TimeInterval)] = []

        override func totalUnreadPrivateMessageCount(for chat: OCTChat!) -> Int32 {
            return unread.values.reduce(0, +)
        }

        override func unreadPrivateMessageCount(forPeerId peerId: UInt32, in chat: OCTChat!) -> Int32 {
            return unread[peerId] ?? 0
        }

        override func setPrivateLastReadDateInterval(_ interval: TimeInterval, peerId: UInt32, for chat: OCTChat!) {
            read.append((peerId, interval))
        }
    }

    // MARK: - objcTox

    /// What objcTox asks its manager for, with the chats submanager that keeps the list of hidden members.
    private final class Profile: NSObject {
        let tox: OCTTox
        let realmManager: OCTRealmManager
        let chats: AnyObject
        private let center = NotificationCenter()

        init(tox: OCTTox, realmManager: OCTRealmManager, chats: AnyObject) {
            self.tox = tox
            self.realmManager = realmManager
            self.chats = chats
            super.init()
        }

        @objc func managerGetTox() -> OCTTox {
            return tox
        }

        @objc func managerIsToxConnected() -> Bool {
            return false
        }

        @objc func managerSaveTox() {
        }

        @objc func managerGetRealmManager() -> OCTRealmManager {
            return realmManager
        }

        @objc func managerGetNotificationCenter() -> NotificationCenter {
            return center
        }

        @objc func managerUseFauxOfflineMessaging() -> Bool {
            return false
        }

        @objc func managerGetChats() -> AnyObject {
            return chats
        }
    }

    /// A file of a member hidden here waits for a tap whatever the rule of the app, and their group leaves the 190/03
    /// sets as a muted member's does; a member not hidden goes by the rule.
    func testObjcToxKeepsAHiddenMembersFileWaitingAndLeavesTheirGroupOutOfTheWakes() throws {
        let bed = try GroupTestBed(peerName: "Isa")
        defer {
            bed.remove()
        }
        let hidden = String(repeating: "B2", count: 32)
        let shown = String(repeating: "C4", count: 32)
        let chats = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: OCTSubmanagerChatsImpl.Type.self).init()
        let profile = Profile(tox: bed.tox, realmManager: bed.realmManager, chats: chats)
        kept += [profile]
        chats.setValue(profile, forKey: "dataSource")
        chats.groupHiddenMemberKeys = { [hidden.lowercased()] }
        XCTAssertTrue(chats.isGroupMemberHidden(hidden))
        XCTAssertFalse(chats.isGroupMemberHidden(shown))

        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(profile, forKey: "dataSource")
        // The app's copy of the class conforms to the protocol, which the runtime knows by its name.
        (groups as AnyObject as! OCTSubmanagerGroups).groupFileComesByItself = { _, _, _ in true }
        XCTAssertTrue(groups.isGroupMemberHidden(withKey: hidden))
        XCTAssertFalse(groups.takesIncomingGroupFile(withGroupNumber: UInt32(bed.group), senderPublicKeyHex: hidden,
                                                     fileName: "plan.pdf", fileSize: 4_096,
                                                     msgIdHex: String(repeating: "E6", count: 32)),
                       "a file of a hidden member comes by itself")
        XCTAssertTrue(groups.takesIncomingGroupFile(withGroupNumber: UInt32(bed.group), senderPublicKeyHex: shown,
                                                    fileName: "plan.pdf", fileSize: 4_096,
                                                    msgIdHex: String(repeating: "E7", count: 32)))

        let wake = chats.groupWakeGroups(with: bed.tox)
        XCTAssertEqual(wake.count, 1)
        XCTAssertTrue(wake.first?.mutedMemberKeyHexes.contains(hidden) ?? false,
                      "the group's 190/03 exceptions leave the hidden member out")
        // The list taken again after a show.
        chats.groupHiddenMemberKeys = { [] }
        XCTAssertFalse(chats.isGroupMemberHidden(hidden))
        XCTAssertEqual(chats.groupWakeGroups(with: bed.tox).first?.mutedMemberKeyHexes, [])
    }

    // MARK: - Settings > Privacy

    /// Hidden in groups names each member as this device knows them, with their group, after Blocked; None without one.
    func testHiddenInGroupsNamesTheMemberAndTheGroup() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("grp09-s-\(UUID().uuidString)")
        folders.append(folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: folder.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        kept += [realmManager, objects]
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupName = "Book club"
        chat.groupChatIdHex = GroupHiddenMembersTests.groupId
        realmManager.add(chat)
        let bilal = String(repeating: "B2", count: 32)
        let peer = try GroupTestBed.appClass("OCTGroupPeer", as: OCTGroupPeer.Type.self).init()
        peer.uniqueIdentifier = "\(chat.uniqueIdentifier ?? ""):3"
        peer.chatUniqueIdentifier = chat.uniqueIdentifier
        peer.peerId = 3
        peer.peerName = "Bilal"
        peer.peerPublicKeyHex = bilal.lowercased()
        realmManager.add(peer)
        let unknown = String(repeating: "F7", count: 32)

        let entries = AirHiddenMembersController.entries(keys: [bilal, unknown], objects: objects)
        XCTAssertEqual(entries, [AirHiddenMembersController.Entry(key: bilal, name: "Bilal", group: "Book club"),
                                 AirHiddenMembersController.Entry(key: unknown, name: nil, group: nil)])
        XCTAssertEqual(String(localized: "air_hidden_title"), "Hidden in groups")
        XCTAssertEqual(String(localized: "air_group_member_hide"), "Hide their messages")
        XCTAssertEqual(String(localized: "air_group_member_hidden_format", "Bilal"), "Bilal: messages hidden on this device")

        let privacy = AirPrivacyController()
        privacy.loadViewIfNeeded()
        let identifiers = privacy.view.subviewIdentifiers
        let blocked = try XCTUnwrap(identifiers.firstIndex(of: "air.settings.privacy.blocked"))
        let hiddenRow = try XCTUnwrap(identifiers.firstIndex(of: "air.settings.privacy.hidden"), "Privacy has no Hidden in groups")
        XCTAssertLessThan(blocked, hiddenRow, "Hidden in groups is not after Blocked")
    }
}

private extension UIView {
    /// The accessibility identifiers under the view, in the order of a walk that goes down before it goes on.
    var subviewIdentifiers: [String] {
        var found: [String] = []
        for view in subviews {
            if let identifier = view.accessibilityIdentifier {
                found.append(identifier)
            }
            found += view.subviewIdentifiers
        }
        return found
    }
}
