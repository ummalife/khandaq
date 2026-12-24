// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 6 and 8): every case of tools/quick-reaction/quick_reaction_vectors.json
 iOS has, through its own code: `value` and `choices` through the rules of the setting, `toggle` through the toggle a
 pick in the bar of the menu calls (objcTox's, on a note of Saved Messages, which sends no packet), `takes` through the
 one function of the lines that take a reaction, the `pending` of iOS left out, and the `targets` of a phone through the
 rules of the parts of a message. The rules are reached by their name in the runtime (QuickReactionRules).
 */
final class QuickReactionVectorsTests: XCTestCase {
    private var vectors: [String: Any] = [:]
    private var directory: URL?
    private var kept: [AnyObject] = []

    override func setUpWithError() throws {
        try super.setUpWithError()
        vectors = try AppearanceCascadeTests.json("tools/quick-reaction/quick_reaction_vectors.json")
    }

    override func tearDown() {
        kept = []
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        super.tearDown()
    }

    func testTheVectorsAreOfTheContract() throws {
        XCTAssertEqual(vectors["contract"] as? String, "docs/QUICK-REACTION.md")
        XCTAssertEqual(vectors["version"] as? Int, 1)
        let rules = try QuickReactionRules()
        XCTAssertEqual(vectors["default"] as? String, try rules.word("thumbsUp"))
        XCTAssertEqual(vectors["off"] as? String, try rules.word("off"))
        XCTAssertEqual(vectors["maxEmojiBytes"] as? Int, try rules.maxEmojiBytes())
        XCTAssertEqual(try rules.word("key"), QuickReactionRules.key)
        XCTAssertEqual(vectors["quickReactions"] as? [String], ChatReactionBar.quickReactions(hidingLivingBeings: false))
    }

    func testEveryValueCase() throws {
        let rules = try QuickReactionRules()
        let cases = try self.cases("value")
        XCTAssertEqual(cases.count, 25)
        for item in cases {
            let name = item["name"] as? String ?? "?"
            let put = try rules.value(kept: item["kept"] as? String, hidingLivingBeings: item["hideLiving"] as? Bool ?? false)
            XCTAssertEqual(put, item["puts"] as? String, name)
        }
    }

    func testEveryChoicesCase() throws {
        let rules = try QuickReactionRules()
        let cases = try self.cases("choices")
        XCTAssertEqual(cases.count, 2)
        for item in cases {
            XCTAssertEqual(try rules.choices(hidingLivingBeings: item["hideLiving"] as? Bool ?? false),
                           item["choices"] as? [String] ?? [], item["name"] as? String ?? "?")
        }
        // The two words of the choices are the rules' own.
        XCTAssertEqual(try rules.word("every"), "every")
        XCTAssertEqual(try rules.word("off"), "off")
    }

    /// Through objcTox's toggle, the one a pick in the bar of the menu calls, on a note of Saved Messages: the reactions
    /// of each case by their counts, ours among them, before and after.
    func testEveryToggleCaseThroughTheToggleOfAPick() throws {
        let cases = try self.cases("toggle")
        XCTAssertEqual(cases.count, 9)
        let (realmManager, chats) = try savedMessages()
        let chat = try XCTUnwrap(realmManager.getOrCreateSavedMessagesChat())
        for (index, item) in cases.enumerated() {
            let name = item["name"] as? String ?? "?"
            let counts = item["reactions"] as? [String: Int] ?? [:]
            let own = item["own"] as? String
            let picked = try XCTUnwrap(item["picked"] as? String, name)
            let message = try note("A note \(index)", reactions: counts, own: own, in: chat, realmManager)
            let before = QuickReactionVectorsTests.counts(of: message.reactionsJSON)

            chats.toggleReaction(onMessage: message, emoji: picked)

            let after = QuickReactionVectorsTests.counts(of: message.reactionsJSON)
            XCTAssertEqual(after.counts, item["reactionsAfter"] as? [String: Int] ?? [:], name)
            XCTAssertEqual(after.own, item["ownAfter"] as? String, name)
            XCTAssertEqual(after.counts != before.counts || after.own != before.own, item["changed"] as? Bool, name)
        }
    }

    func testEveryTakesCaseButThePendingOfIOS() throws {
        let rules = try QuickReactionRules()
        let pending = Set((vectors["pending"] as? [String: [String]])?["ios"] ?? [])
        var checked = 0
        for item in try cases("takes") {
            let name = item["name"] as? String ?? "?"
            if pending.contains(name) {
                continue
            }
            if let only = item["only"] as? [String], !only.contains("ios") {
                continue
            }
            let facts = item["facts"] as? [String: Any] ?? [:]
            let (message, place) = try line(of: facts)
            let groupMayReact = place == 2 && ["member", nil].contains(facts["role"] as? String)
            let takes = try rules.takes(message, place: place, groupMayReact: groupMayReact,
                                        choosing: facts["choosing"] as? Bool ?? false)
            XCTAssertEqual(takes, item["reacts"] as? Bool, name)
            checked += 1
        }
        XCTAssertEqual(checked + pending.count, 20, "every case of takes, ours or pending")
    }

    /// The targets of a phone: whether a double tap on the part reacts and a tap there waits, on a line that takes the
    /// double tap and on one that takes none. Where a touch is routed to its part is QuickReactionDoubleTapTests'.
    func testEveryTargetOfAPhone() throws {
        let rules = try QuickReactionRules()
        let parts = vectors["parts"] as? [String] ?? []
        XCTAssertEqual(parts.count, 15)
        var named = Set<String>()
        for item in try cases("targets") where item["device"] as? String == "phone" {
            let name = item["name"] as? String ?? "?"
            let part = try XCTUnwrap(item["part"] as? String, name)
            let active = item["active"] as? Bool ?? false
            XCTAssertEqual(try rules.reacts(onPart: part, active: active), item["reacts"] as? Bool, name)
            XCTAssertEqual(try rules.waits(onPart: part, active: active), item["waits"] as? Bool, name)
            named.insert(part)
        }
        XCTAssertEqual(named, Set(parts), "a part of the contract no case of a phone names")
        XCTAssertFalse(try rules.reacts(onPart: "nothing", active: true), "a part the contract does not name reacts")
    }

    // MARK: - Helpers

    private func cases(_ kind: String) throws -> [[String: Any]] {
        let all = try XCTUnwrap(vectors["cases"] as? [String: Any], "the vectors have no cases")
        return try XCTUnwrap(all[kind] as? [[String: Any]], "the vectors have no \(kind)")
    }

    /// A profile of the test's own, made from the app's classes, and objcTox's chats over it.
    private func savedMessages() throws -> (OCTRealmManager, OCTSubmanagerChats) {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("quick-reaction-vectors-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let tox = QuickToxStandIn(friendKey: QuickReactionScreenCase.aminaKey)
        let manager = QuickManagerStandIn(tox: tox, realmManager: realmManager)
        let impl = try GroupTestBed.appClass("OCTSubmanagerChatsImpl", as: NSObject.Type.self).init()
        impl.setValue(manager, forKey: "dataSource")
        kept += [realmManager, tox, manager, impl]
        return (realmManager, try XCTUnwrap(impl as? OCTSubmanagerChats, "OCTSubmanagerChatsImpl is no chats submanager"))
    }

    /// A note of Saved Messages with the reactions `counts`: ours on `own` among them, the others of members of their own.
    private func note(_ words: String, reactions counts: [String: Int], own: String?, in chat: OCTChat,
                      _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        var others = 0
        var entries: [[String: Any]] = []
        for (emoji, count) in counts.sorted(by: { $0.key < $1.key }) {
            var actors: [String] = emoji == own ? [ChatReactionsFormat.ownActor] : []
            while actors.count < count {
                others += 1
                actors.append(String(format: "%064X", others))
            }
            entries.append(["e": emoji, "p": actors])
        }
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.isDelivered = true
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = Date().timeIntervalSince1970
        message.sortTimestamp = message.dateInterval
        message.messageText = text
        if !entries.isEmpty {
            message.reactionsJSON = String(data: try JSONSerialization.data(withJSONObject: entries), encoding: .utf8)
        }
        realmManager.add(message)
        return message
    }

    /// The count of each emoji of reactions kept as objcTox keeps them, and ours.
    private static func counts(of json: String?) -> (counts: [String: Int], own: String?) {
        var counts: [String: Int] = [:]
        var own: String?
        for reaction in QuickReactionScreenCase.reactions(of: json) {
            counts[reaction.emoji] = reaction.actors.count
            if reaction.actors.contains(ChatReactionsFormat.ownActor) {
                own = reaction.emoji
            }
        }
        return (counts, own)
    }

    /// A line of the facts of a case of `takes`, and the place it stands in.
    private func line(of facts: [String: Any]) throws -> (OCTMessageAbstract, Int) {
        let chat = facts["chat"] as? String ?? ""
        let places = ["person": 0, "saved": 1, "group": 2, "memberPrivate": 3]
        let place = try XCTUnwrap(places[chat], "no place \(chat)")
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let hasId = facts["hasId"] as? Bool ?? true
        let ours = facts["ours"] as? Bool ?? false
        message.senderUniqueIdentifier = ours ? nil : "amina"
        message.groupSenderPeerId = ours ? 0 : 7
        message.groupPrivateMessage = facts["groupPrivate"] as? Bool ?? false
        let id = String(repeating: "C4", count: 32)
        switch facts["line"] as? String {
            case "call"?:
                let call = try GroupTestBed.appClass("OCTMessageCall", as: OCTMessageCall.Type.self).init()
                call.callDuration = 42
                message.messageCall = call
            case "service"?:
                let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
                text.text = "Amina joined the group"
                message.messageText = text
                message.groupSystemMessage = true
            default:
                if facts["kind"] as? String == "file" {
                    let file = try GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
                    file.fileName = "notes.pdf"
                    file.fileType = .ready
                    if hasId {
                        file.fileIdHex = id
                        file.groupMsgIdHashHex = id
                    }
                    message.messageFile = file
                }
                else {
                    let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
                    text.text = "Fine by me"
                    if hasId {
                        text.msgv3HashHex = id
                        text.messageId = 42
                    }
                    message.messageText = text
                }
        }
        return (message, place)
    }
}
