// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1, "Mentions us"): whether a message of another member
 mentions us on iOS, held to the cases of tools/groups/mention_vectors.json: by its block, our key now with a handle of
 ours or a key we had before a rejoin by itself; by its own words, a whole "@" token that is a handle of ours and that
 no entry of the block gives to another key. Two readers are asked: the one of the notifications
 (NotificationCoordinator.namesSelf), through the mute of a group, which a message that mentions us breaks (docs/SOUNDS.md,
 rule 11), of a text or of each row of a caption that came in the fields of a BEGIN, one of which is enough; and the
 one of the pace (GroupMessagePace.mentionsUs), of a text.
 */
final class GroupMentionVectorsTests: XCTestCase {
    /// The member who writes to us in the cases, as the vectors name them.
    private static let author = String(repeating: "6B", count: 32)

    private var folder: URL?
    private var realmManager: OCTRealmManager?
    private var objects: OCTSubmanagerObjectsMock?

    override func tearDown() {
        objects = nil
        realmManager = nil
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        super.tearDown()
    }

    static func cases() throws -> [[String: Any]] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/groups/mention_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        XCTAssertEqual(vectors["rule"] as? String, "docs/DESIGN-group-mentions-hidden.md")
        XCTAssertEqual(vectors["section"] as? Int, 1)
        return try XCTUnwrap(vectors["cases"] as? [[String: Any]], "the vectors have no cases")
    }

    /// Every case comes to what the vectors say: by the reader of the notifications, and for a text by that of the
    /// pace. A failure lists the cases that do not, by their ids, in the order of the vectors.
    func testEveryCaseComesToWhatTheVectorsSay() throws {
        let cases = try GroupMentionVectorsTests.cases()
        XCTAssertEqual(cases.count, 39, "the vectors have another number of cases")
        let (notifications, realmManager) = try coordinator()
        let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNotificationsSilent = true
        chat.groupNumber = 4
        chat.groupName = "Book club"
        chat.groupChatIdHex = String(repeating: "3B", count: 32)
        realmManager.add(chat)
        guard ChatNotifications.isMuted(chat) else {
            XCTFail("the group is not muted here")
            return
        }
        var notified: [String] = []
        var paced: [String] = []
        for one in cases {
            let id = try XCTUnwrap(one["id"] as? String)
            let selfKey = try XCTUnwrap(one["self"] as? String, id)
            let earlier = try XCTUnwrap(one["earlier"] as? [String], id)
            let members = try XCTUnwrap(one["members"] as? [[String: String]], id)
            let name = try XCTUnwrap(members.first(where: { $0["key"] == selfKey })?["name"], id)
            let ours = try XCTUnwrap(one["ours"] as? Bool, id)
            let mentionsUs = try XCTUnwrap(one["mentionsUs"] as? Bool, id)
            let text = one["text"] as? String
            let texts = try XCTUnwrap(text.map { [$0] } ?? one["rows"] as? [String], id)
            notifications.groupSelfIdentity = { _ in (selfKey, name) }
            notifications.groupEarlierSelfKeys = { _ in earlier }
            let rows = try texts.map { try row($0, ours: ours, in: chat) }
            if rows.contains(where: { !notifications.heldByMute(message: $0) }) != mentionsUs {
                notified.append(id)
            }
            if let text = text, !ours,
               GroupMessagePace.mentionsUs(text, selfKey: selfKey, selfName: name, earlierKeys: earlier) != mentionsUs {
                paced.append(id)
            }
        }
        XCTAssertEqual(notified, [], "the notifications read these cases otherwise than the vectors")
        XCTAssertEqual(paced, [], "the pace reads these cases otherwise than the vectors")
    }

    // MARK: - The bed

    /// The coordinator over a profile of the test's own.
    private func coordinator() throws -> (NotificationCoordinator, OCTRealmManager) {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("grp38-\(UUID().uuidString)")
        self.folder = folder
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true, attributes: nil)
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: folder.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let objects = OCTSubmanagerObjectsMock(realm: realmManager.realm)
        self.realmManager = realmManager
        self.objects = objects
        return (NotificationCoordinator(theme: ThemeAppearance.resolvedTheme(), submanagerObjects: objects), realmManager)
    }

    /// A text of the case as objcTox keeps it, unmanaged: ours with no peer, else the member's with its peer and key.
    private func row(_ words: String, ours: Bool, in chat: OCTChat) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = chat.uniqueIdentifier
        message.dateInterval = 1_800_000_000
        message.messageText = text
        if !ours {
            message.groupSenderPeerId = 3
            message.groupPrivatePeerPubkey = GroupMentionVectorsTests.author.lowercased()
        }
        return message
    }
}
