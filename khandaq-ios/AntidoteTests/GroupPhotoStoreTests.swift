// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-25, docs/GROUP-PHOTO.md sections 5 to 7): the photo of a group in objcTox's groups submanager, with a
 profile of the test's own (GroupTestBed) and a stand-in for Tox. A state and its JPEG come by either path and are kept on
 the group's chat (rule 29), with the line of rule 37; an ask is answered; our photo is set cleaned, sent and removed; a
 group deleted, or left with its history deleted, takes it, one left keeping its history keeps it; a profile of schema 51
 opens with none; the backup carries none (rule 31); and the store takes a chat id alone.
 */
final class GroupPhotoStoreTests: XCTestCase {
    private static let selfKey = String(repeating: "5E", count: 32)
    private static let moderatorKey = String(repeating: "22", count: 32)
    private static let memberKey = String(repeating: "44", count: 32)
    private static let observerKey = String(repeating: "66", count: 32)

    private var bed: GroupTestBed?
    private var dataSource: PhotoDataSource?
    private var groups: OCTSubmanagerGroupsImpl?
    private var square = Data()
    private var wide = Data()

    override func setUpWithError() throws {
        try super.setUpWithError()
        let pictures = try XCTUnwrap(try AppearanceCascadeTests.json("tools/groups/group_photo_vectors.json")["pictures"]
            as? [String: Any])
        square = try XCTUnwrap(OCTNewMemberHistory.data(hex: pictures["square"] as? String ?? ""))
        wide = try XCTUnwrap(OCTNewMemberHistory.data(hex: pictures["wide"] as? String ?? ""))
    }

    override func tearDown() {
        groups = nil
        dataSource = nil
        bed?.remove()
        bed = nil
        super.tearDown()
    }

    // MARK: - What comes (rules 14, 18, 29 and 37)

    func testAStateAndItsPhotoComeByEitherPathAndAreKeptOnTheChat() throws {
        let (bed, tox, groups) = try start()
        let now = UInt64(Date().timeIntervalSince1970)
        let first = OCTGroupPhotoState.photo(square, setAt: now - 60)
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupPhoto.statePacket(change: false, state: first))
        XCTAssertEqual(UInt64(bitPattern: bed.chat.groupPhotoSetAt), first.setAt)
        XCTAssertEqual(bed.chat.groupPhotoSize, Int32(square.count))
        XCTAssertEqual(bed.chat.groupPhotoHash, first.digest)
        XCTAssertNil(bed.chat.groupPhotoData, "a JPEG kept before it came")
        XCTAssertEqual(tox.privates.map { $0.peer }, [1])
        XCTAssertEqual(OCTGroupPhoto.readAsk(try XCTUnwrap(tox.privates.first).packet), first.digest)
        XCTAssertEqual(try lines(in: bed).count, 0, "a state that is no change wrote a line")

        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupPhoto.photoPacket(digest: first.digest, jpeg: square))
        XCTAssertEqual(bed.chat.groupPhotoData, square)

        // An ask of another member is answered with it, to that member alone.
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 2,
                   data: OCTGroupPhoto.askPacket(digest: first.digest))
        XCTAssertEqual(tox.privates.map { $0.peer }, [1, 2])
        XCTAssertEqual(OCTGroupPhoto.readPhoto(tox.privates[1].packet).jpeg, square)
        // An observer's too: the packets of the photo are read before the check of an observer (rule 18).
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 3,
                   data: OCTGroupPhoto.askPacket(digest: first.digest))
        XCTAssertEqual(tox.privates.map { $0.peer }, [1, 2, 3])

        // A change by the private path, its JPEG by the public one, handed on by the observer: a JPEG is taken by its
        // hash, whoever brings it (rule 23), before the check of an observer; the line names the moderator.
        let second = OCTGroupPhotoState.photo(wide, setAt: now)
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupPhoto.statePacket(change: true, state: second))
        XCTAssertEqual(bed.chat.groupPhotoHash, second.digest)
        XCTAssertNil(bed.chat.groupPhotoData, "the JPEG of the state before stayed with the new one")
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 3,
                   data: OCTGroupPhoto.photoPacket(digest: second.digest, jpeg: wide))
        XCTAssertEqual(bed.chat.groupPhotoData, wide)
        try assertLine(try XCTUnwrap(try lines(in: bed).last), "group_system_peer_changed_photo", key: Self.moderatorKey)

        // An observer's state is no state; a member's neither.
        for peer: UInt32 in [2, 3] {
            groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: peer,
                       data: OCTGroupPhoto.statePacket(change: true, state: OCTGroupPhotoState.removed(at: now + 1)))
        }
        XCTAssertEqual(bed.chat.groupPhotoData, wide)
        XCTAssertEqual(try lines(in: bed).count, 1)

        // The founder's removal: the chat shows none at once.
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 4,
                   data: OCTGroupPhoto.statePacket(change: true, state: OCTGroupPhotoState.removed(at: now + 1)))
        XCTAssertNil(bed.chat.groupPhotoData)
        XCTAssertEqual(bed.chat.groupPhotoSize, 0)
        XCTAssertEqual(bed.chat.groupPhotoHash, Data(count: 32))
        try assertLine(try XCTUnwrap(try lines(in: bed).last), "group_system_peer_removed_photo", key: Self.founderKey)
        XCTAssertTrue(tox.group.isEmpty, "a member's photo was sent on to the group")
    }

    /// Rules 19 and 21: a change whose JPEG does not follow it to the group asks a sender of its state once its grace
    /// ends, one toxcore has confirmed. The moderator it lists again, unconfirmed, while it tries to reach them takes
    /// no packet: the founder who sent the same state is asked at once, not after the wait for an answer.
    func testAnAskGoesAtOnceToTheNextSenderPastOneToxcoreHasNotConfirmed() throws {
        let (bed, tox, groups) = try start(selfRole: .user)
        let change = OCTGroupPhotoState.photo(square, setAt: UInt64(Date().timeIntervalSince1970))
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupPhoto.statePacket(change: true, state: change))
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 4,
                   data: OCTGroupPhoto.statePacket(change: false, state: change))
        XCTAssertTrue(tox.privates.isEmpty, "an ask went in the grace of a change")

        // The moderator drops: toxcore lists them again, unconfirmed, while it tries to reach them.
        tox.unconfirm(1)
        // The grace is 10 s (kOCTGroupPhotoAskWaitSeconds), and so is the wait for an answer.
        let asked = expectation(for: NSPredicate { _, _ in !tox.privates.isEmpty }, evaluatedWith: nil)
        wait(for: [asked], timeout: 15)
        XCTAssertEqual(tox.privates.map { $0.peer }, [4])
        XCTAssertEqual(OCTGroupPhoto.readAsk(try XCTUnwrap(tox.privates.first).packet), change.digest)
    }

    // MARK: - Ours (rules 1 to 8, 13, 19 and 26)

    func testOurPhotoIsSetCleanSentAndRemoved() throws {
        let (bed, tox, _) = try start()
        let api = try self.api()
        api.groupPhotoClean = { try? MediaMetadata.strip($0) }
        XCTAssertTrue(api.canEditGroupPhoto(in: bed.chat))
        XCTAssertEqual(set(picture(600, 400), in: bed), .done)
        let jpeg = try XCTUnwrap(bed.chat.groupPhotoData)
        XCTAssertTrue(MediaMetadata.isClean(jpeg), "the JPEG of the group's photo keeps metadata")
        XCTAssertLessThanOrEqual(jpeg.count, Int(kOCTGroupPhotoMaxBytes))
        XCTAssertEqual(bed.chat.groupPhotoSize, Int32(jpeg.count))
        XCTAssertEqual(bed.chat.groupPhotoHash, OCTGroupPhoto.sha256(jpeg))
        let setAt = UInt64(bitPattern: bed.chat.groupPhotoSetAt)
        XCTAssertEqual(Double(setAt), Date().timeIntervalSince1970, accuracy: 5)
        XCTAssertEqual(tox.group.map { OCTGroupPhoto.packetId(of: $0) }, [kOCTGroupPhotoPacketState, kOCTGroupPhotoPacketPhoto])
        XCTAssertTrue(OCTGroupPhoto.readState(tox.group[0]).change)
        XCTAssertEqual(OCTGroupPhoto.readPhoto(tox.group[1]).jpeg, jpeg)
        try assertLine(try XCTUnwrap(try lines(in: bed).last), "group_system_peer_changed_photo", key: Self.selfKey)

        XCTAssertEqual(api.removeGroupPhoto(in: bed.chat), .done)
        XCTAssertNil(bed.chat.groupPhotoData)
        XCTAssertEqual(bed.chat.groupPhotoSize, 0)
        XCTAssertGreaterThan(UInt64(bitPattern: bed.chat.groupPhotoSetAt), setAt, "the removal is no newer than the photo")
        XCTAssertEqual(tox.group.count, 2, "a change went within 30 s of the one before")
        try assertLine(try XCTUnwrap(try lines(in: bed).last), "group_system_peer_removed_photo", key: Self.selfKey)

        XCTAssertEqual(set(picture(63, 400), in: bed), .tooSmall)
        XCTAssertNil(bed.chat.groupPhotoData)
        tox.selfRole = .user
        XCTAssertFalse(api.canEditGroupPhoto(in: bed.chat))
        XCTAssertEqual(set(picture(600, 400), in: bed), .notAllowed)
        XCTAssertEqual(api.removeGroupPhoto(in: bed.chat), .notAllowed)
        tox.selfRole = .moderator
        tox.connected = false
        XCTAssertEqual(api.groupPhotoEditCheck(in: bed.chat), .notConnected)
        XCTAssertNil(bed.chat.groupPhotoData)
        XCTAssertEqual(tox.group.count, 2)
    }

    // MARK: - Gone with the group (rule 30)

    func testAGroupDeletedTakesItsPhotoAndOneLeftKeepingItsHistoryKeepsIt() throws {
        let (bed, _, _) = try start()
        let api = try self.api()
        try hold(square, in: bed)
        let chatIdHex = try XCTUnwrap(bed.chat.groupChatIdHex)

        api.removeAllMessages(in: bed.chat, removeChat: false, leaveGroup: false)
        XCTAssertEqual(bed.chat.groupPhotoData, square, "a cleared history took the group's photo")
        try api.leaveGroupKeepingHistory(in: bed.chat)
        XCTAssertEqual(bed.chat.groupPhotoData, square, "a group left keeping its history lost its photo")
        XCTAssertEqual(bed.chat.groupPhotoHash, OCTGroupPhoto.sha256(square))

        api.removeAllMessages(in: bed.chat, removeChat: true, leaveGroup: false)
        XCTAssertTrue(bed.chat.isInvalidated)
        XCTAssertNil(bed.realmManager.chat(withGroupChatIdHex: chatIdHex))
        XCTAssertEqual(try chats(in: bed.realmManager).filter { $0.value(forKey: "groupPhotoData") != nil }.count, 0)
    }

    // MARK: - The profile (rules 29 and 31)

    /// A profile the app wrote before the photo (schema 51) opens at the schema of today (53 since a message keeps the
    /// words its edits replaced, EditHistoryTests) with no photo on its groups, and keeps one then.
    func testAProfileOfSchema51OpensWithNoPhoto() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("group-photo-51-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer { try? FileManager.default.removeItem(at: directory) }
        let url = directory.appendingPathComponent("schema51.realm")
        let chatIdHex = String(repeating: "A7", count: 32)
        try writeSchema51Profile(at: url) { realm in
            let chat = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self).init()
            chat.uniqueIdentifier = "chat-51"
            chat.isGroup = true
            chat.groupChatIdHex = chatIdHex
            chat.groupNumber = -1
            realm.add(chat)
        }

        let manager = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url, encryptionKey: nil))
        // 53 since a message keeps the words its edits replaced (EditHistoryTests), 54 since a contact and a member keep
        // whether they ask not to be shown online (OnlineSeenVectorsTests), 55 since a member's text keeps its author's
        // signature and a row of the history who relayed it (GroupLiveSignatureTests), 56 since a member's file keeps its
        // author's signature its record proved (GroupFileRecordClientTests), 57 since a member keeps when this device
        // first saw it online (GroupKnownMembersTests), 58 since a row of a group keeps where it stands and a group
        // with topics the times of its rows (ForumTopicStoreTests), 59 since a text of a group keeps the whole it is a
        // part of (GroupWholeLiveTests), 60 since a row of a caption that came in the fields of a BEGIN keeps the row
        // of its file and the file the hash of the tail it came in (GroupBeginCaptionTests).
        // KHANDAQ (task 57): 61 since a text of a person keeps whether it stands as a row from a push (PushRowsTests).
        XCTAssertEqual(manager.realm.configuration.schemaVersion, 61)
        let chat = try XCTUnwrap(manager.chat(withGroupChatIdHex: chatIdHex), "the group of the profile of schema 51 is gone")
        XCTAssertEqual(chat.uniqueIdentifier, "chat-51")
        XCTAssertEqual(chat.groupPhotoSetAt, 0)
        XCTAssertEqual(chat.groupPhotoSize, 0)
        XCTAssertNil(chat.groupPhotoHash)
        XCTAssertNil(chat.groupPhotoData)

        let state = OCTGroupPhotoState.photo(square, setAt: 1_765_843_200)
        XCTAssertTrue(manager.setGroupPhoto(setAt: state.setAt, size: state.size, hash: state.digest, jpeg: square, for: chat))
        XCTAssertEqual(chat.groupPhotoData, square)
        XCTAssertEqual(UInt64(bitPattern: chat.groupPhotoSetAt), state.setAt)
    }

    /// Rule 31: the backup of a profile carries no photo of a group: its code names none, and a chat line that brings one
    /// is read without it.
    func testTheBackupCarriesNoPhotoOfAGroup() throws {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("Antidote")
        let files = try FileManager.default.contentsOfDirectory(atPath: root.path).filter {
            $0.hasPrefix("ProfileBackup") && $0.hasSuffix(".swift")
        }
        XCTAssertGreaterThanOrEqual(files.count, 5)
        for file in files {
            let source = try String(contentsOf: root.appendingPathComponent(file), encoding: .utf8)
            XCTAssertFalse(source.contains("groupPhoto"), "\(file) reads the photo of a group")
            XCTAssertFalse(source.contains("objectSchema"), "\(file) reads every property of a row")
        }
        var line = KQJSONObject([("chat", .string("group")), ("key", .string(String(repeating: "A7", count: 32)))])
        line["groupPhotoData"] = .string(OCTNewMemberHistory.upperHex(square))
        line["groupPhotoHash"] = .string(OCTNewMemberHistory.upperHex(OCTGroupPhoto.sha256(square)))
        line["photo"] = .string(OCTNewMemberHistory.upperHex(square))
        let read = try ProfileBackup.readChatHeader(ProfileBackup.jsonBytes(.object(line))).header
        XCTAssertEqual(Set(read.keys), ["chat", "key"])
    }

    // MARK: - A chat id alone (rule 29)

    /// The store and the API take a chat id alone: for "../x", "", 63 and 65 characters, no hex, a 64-character "../" or
    /// "/../", a digit of another script or a "g", a chat planted under that id is neither read nor written, nothing is
    /// made or deleted, and nothing goes; nor for packets of a group whose id toxcore gives so.
    func testTheStoreTakesAChatIdAloneAndTouchesNoOtherPath() throws {
        let (bed, tox, groups) = try start()
        let api = try self.api()
        let good = try XCTUnwrap(bed.chat.groupChatIdHex).uppercased()
        let refused: [String] = ["../x", "", String(good.dropFirst()), good + "A", "ZZ" + String(good.dropFirst(2)),
                                 "../" + String(good.dropFirst(3)), String(good.prefix(60)) + "/../",
                                 "\u{0663}" + String(good.dropFirst()), String(good.prefix(63)) + "g"]
        let state = OCTGroupPhotoState.photo(square, setAt: 100)
        let other = OCTGroupPhotoState.photo(wide, setAt: 200)
        // What each would reach were it taken: a group's chat under that id, with a photo.
        let chatClass = try GroupTestBed.appClass("OCTChat", as: OCTChat.Type.self)
        var planted: [OCTChat] = []
        for (index, id) in refused.enumerated() {
            let chat = chatClass.init()
            chat.uniqueIdentifier = "planted-\(index)"
            chat.isGroup = true
            chat.groupChatIdHex = id
            chat.groupNumber = -1
            chat.groupPhotoSetAt = Int64(state.setAt)
            chat.groupPhotoSize = Int32(state.size)
            chat.groupPhotoHash = state.digest
            chat.groupPhotoData = square
            bed.realmManager.add(chat)
            planted.append(chat)
        }
        let before = try snapshot(bed)
        XCTAssertEqual(before.chats.count, refused.count + 1)

        for (id, chat) in zip(refused, planted) {
            XCTAssertFalse(OCTGroupPhoto.isChatId(id), id)
            XCTAssertNil(groups.groupPhotoState(chatId: id), id)
            XCTAssertNil(groups.groupPhotoJpeg(chatId: id), id)
            XCTAssertFalse(groups.groupPhotoPut(state: other, jpeg: wide, chatId: id), id)
            XCTAssertEqual(groups.groupPhotoGroupNumber(chatId: id), -1, id)
            XCTAssertFalse(bed.realmManager.setGroupPhoto(setAt: other.setAt, size: other.size, hash: other.digest, jpeg: wide,
                                                         for: chat), id)
            let photos = groups.groupPhotos
            XCTAssertEqual(photos.allowed(chatId: id), OCTGroupPhotoResult.notAllowed.rawValue, id)
            XCTAssertEqual(photos.change(chatId: id, jpeg: wide), OCTGroupPhotoResult.notAllowed.rawValue, id)
            photos.forget(chatId: id)
            XCTAssertEqual(api.groupPhotoEditCheck(in: chat), .notAllowed, id)
            XCTAssertFalse(api.canEditGroupPhoto(in: chat), id)
            XCTAssertEqual(set(picture(300, 300), in: bed, chat: chat), .notAllowed, id)
            XCTAssertEqual(api.removeGroupPhoto(in: chat), .notAllowed, id)
        }
        // A group toxcore names so: nothing of it is taken, answered or sent.
        tox.chatIdOverride = "../x"
        groups.tox(tox, groupCustomPacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupPhoto.statePacket(change: true, state: other))
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 1,
                   data: OCTGroupPhoto.photoPacket(digest: other.digest, jpeg: wide))
        groups.tox(tox, groupCustomPrivatePacketWithGroupNumber: bed.group, peerId: 2,
                   data: OCTGroupPhoto.askPacket(digest: state.digest))
        groups.groupPhotos.peerJoined(groupNumber: bed.group, peerId: 3)

        XCTAssertTrue(tox.group.isEmpty)
        XCTAssertTrue(tox.privates.isEmpty)
        XCTAssertEqual(try lines(in: bed).count, 0)
        XCTAssertEqual(try snapshot(bed), before, "the store read or wrote under an id that is no chat id")
        XCTAssertEqual(bed.chat.groupPhotoSetAt, 0)
    }

    // MARK: - The bed

    private static let founderKey = String(repeating: "88", count: 32)

    private func start(selfRole: OCTToxGroupRole = .founder) throws -> (GroupTestBed, PhotoTox, OCTSubmanagerGroupsImpl) {
        let bed = try GroupTestBed(peerName: "This phone")
        self.bed = bed
        let members = MembersTox(real: bed.tox, selfKey: Self.selfKey, peers: [
            MembersTox.Peer(peerId: 1, key: Self.moderatorKey, name: "Moderator", role: .moderator, online: true),
            MembersTox.Peer(peerId: 2, key: Self.memberKey, name: "Member", role: .user, online: true),
            MembersTox.Peer(peerId: 3, key: Self.observerKey, name: "Reader", role: .observer, online: true),
            MembersTox.Peer(peerId: 4, key: Self.founderKey, name: "Founder", role: .founder, online: true),
        ])
        let tox = PhotoTox(members: members, real: bed.tox, selfKey: Self.selfKey, selfRole: selfRole)
        let dataSource = PhotoDataSource(tox: tox, realmManager: bed.realmManager)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        // The data source is weak: the test keeps it.
        groups.setValue(dataSource, forKey: "dataSource")
        self.dataSource = dataSource
        self.groups = groups
        try showGroupSystemLines(bed)
        return (bed, tox, groups)
    }

    /// The bed's API is the submanager the test made, with its stand-in for Tox.
    private func api() throws -> OCTSubmanagerGroups {
        return try XCTUnwrap(groups) as AnyObject as! OCTSubmanagerGroups
    }

    private func set(_ image: UIImage, in bed: GroupTestBed, chat: OCTChat? = nil) -> OCTGroupPhotoResult? {
        let done = expectation(description: "the photo set")
        var result: OCTGroupPhotoResult?
        guard let groups = try? api() else {
            return nil
        }
        groups.setGroupPhoto(image, in: chat ?? bed.chat) { outcome in
            result = outcome
            done.fulfill()
        }
        wait(for: [done], timeout: 20)
        return result
    }

    private func hold(_ jpeg: Data, in bed: GroupTestBed) throws {
        let state = OCTGroupPhotoState.photo(jpeg, setAt: UInt64(Date().timeIntervalSince1970) - 60)
        XCTAssertTrue(bed.realmManager.setGroupPhoto(setAt: state.setAt, size: state.size, hash: state.digest, jpeg: jpeg,
                                                     for: bed.chat))
    }

    private func picture(_ width: Int, _ height: Int) -> UIImage {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format).image { context in
            UIColor(red: 0.1, green: 0.5, blue: 0.3, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        }
    }

    /// The service lines of the bed's group, oldest first, of the app's copy of the class read through the tests'.
    private func lines(in bed: GroupTestBed) throws -> [OCTMessageAbstract] {
        let messageClass: AnyClass = try GroupTestBed.appClass("OCTMessageAbstract", as: AnyClass.self)
        let rows = bed.realmManager.objects(with: messageClass,
                                            predicate: NSPredicate(format: "chatUniqueIdentifier == %@ AND groupSystemMessage == YES",
                                                                   bed.chat.uniqueIdentifier))
            .sortedResults(usingKeyPath: "dateInterval", ascending: true)
        return (0..<rows.count).map { unsafeBitCast(rows.object(at: $0) as AnyObject, to: OCTMessageAbstract.self) }
            .filter { ($0.messageText?.groupSystemPayload ?? "").contains("photo") }
    }

    /// A line of rule 37: its words are the template's with the name it keeps, the member's key kept with the name.
    private func assertLine(_ row: OCTMessageAbstract, _ key: String, key memberKey: String,
                            file: StaticString = #filePath, line: UInt = #line) throws {
        let payload = try XCTUnwrap(row.messageText?.groupSystemPayload, file: file, line: line)
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(payload.utf8)) as? [String: Any], file: file, line: line)
        XCTAssertEqual(json["format"] as? String, key, file: file, line: line)
        let names = try XCTUnwrap(json["names"] as? [[String: String]], file: file, line: line)
        XCTAssertEqual(names.first?["key"]?.uppercased(), memberKey, file: file, line: line)
        let name = try XCTUnwrap(names.first?["name"], file: file, line: line)
        let template = Bundle.main.localizedString(forKey: key, value: "", table: nil)
        XCTAssertTrue(template.contains("%@"), "\(key) has no words in the app", file: file, line: line)
        XCTAssertEqual(row.messageText?.text, String(format: template, name), file: file, line: line)
        XCTAssertFalse(template.hasSuffix("."), "a service line ends with a full stop", file: file, line: line)
    }

    private func chats(in realmManager: OCTRealmManager) throws -> [AnyObject] {
        let chatClass: AnyClass = try GroupTestBed.appClass("OCTChat", as: AnyClass.self)
        let rows = try XCTUnwrap(realmManager.objects(with: chatClass, predicate: NSPredicate(value: true)))
        return (0..<rows.count).map { rows.object(at: $0) as AnyObject }
    }

    struct Snapshot: Equatable {
        var chats: [String: String]
        var files: [String: Int]
    }

    /// Every chat of the profile with its id and photo, and every file under the bed's folder but the profile's own.
    private func snapshot(_ bed: GroupTestBed) throws -> Snapshot {
        var byId: [String: String] = [:]
        for chat in try chats(in: bed.realmManager) {
            let id = chat.value(forKey: "uniqueIdentifier") as? String ?? ""
            let photo = (chat.value(forKey: "groupPhotoData") as? Data).map { OCTNewMemberHistory.upperHex($0) } ?? "-"
            let hash = (chat.value(forKey: "groupPhotoHash") as? Data).map { OCTNewMemberHistory.upperHex($0) } ?? "-"
            byId[id] = "\(chat.value(forKey: "groupChatIdHex") ?? "-") \(chat.value(forKey: "groupPhotoSetAt") ?? "-") "
                + "\(chat.value(forKey: "groupPhotoSize") ?? "-") \(hash) \(photo)"
        }
        var files: [String: Int] = [:]
        if let walk = FileManager.default.enumerator(atPath: bed.directory.path) {
            for case let name as String in walk where !name.hasPrefix("profile.realm") {
                let attributes = try FileManager.default.attributesOfItem(atPath: bed.directory.appendingPathComponent(name).path)
                files[name] = (attributes[.type] as? FileAttributeType) == .typeDirectory ? -1 : (attributes[.size] as? Int ?? 0)
            }
        }
        return Snapshot(chats: byId, files: files)
    }

    private func showGroupSystemLines(_ bed: GroupTestBed) throws {
        let settings = try XCTUnwrap((bed.realmManager as NSObject).value(forKey: "settingsStorage") as? NSObject)
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        settings.setValue(true, forKey: "groupShowSystemMessages")
        try realm.commitWriteTransaction()
    }

    /// A profile as the app before the photo wrote it (schema 51): today's classes with OCTChat without its four fields.
    private func writeSchema51Profile(at url: URL, rows: (RLMRealm) throws -> Void) throws {
        let today = try XCTUnwrap(GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
            .init(databaseFileURL: url.deletingLastPathComponent().appendingPathComponent("today.realm"), encryptionKey: nil))
        let schema = today.realm.schema.copy() as AnyObject
        let objectSchemas = try XCTUnwrap(schema.value(forKey: "objectSchema") as? [AnyObject])
        let chatSchema = try XCTUnwrap(objectSchemas.first { ($0.value(forKey: "className") as? String) == "OCTChat" })
        let properties = try XCTUnwrap(chatSchema.value(forKey: "properties") as? [AnyObject])
        let photo: Set<String> = ["groupPhotoSetAt", "groupPhotoSize", "groupPhotoHash", "groupPhotoData"]
        let before = properties.filter { !photo.contains(($0.value(forKey: "name") as? String) ?? "") }
        XCTAssertEqual(before.count, properties.count - 4, "today's chat keeps no photo of a group")
        chatSchema.setValue(before, forKey: "properties")

        let configuration = try GroupTestBed.appClass("RLMRealmConfiguration", as: RLMRealmConfiguration.Type.self).default()
        configuration.fileURL = url
        configuration.schemaVersion = 51
        configuration.deleteRealmIfMigrationNeeded = false
        configuration.migrationBlock = nil
        (configuration as AnyObject).setValue(schema, forKey: "customSchema")
        let realmClass: AnyClass = try XCTUnwrap(NSClassFromString("RLMRealm"))
        try autoreleasepool {
            let opened = (realmClass as AnyObject).perform(NSSelectorFromString("realmWithConfiguration:error:"), with: configuration, with: nil)
            let realm = unsafeBitCast(try XCTUnwrap(opened?.takeUnretainedValue(), "the profile of schema 51 did not open"),
                                      to: RLMRealm.self)
            realm.beginWriteTransaction()
            do {
                try rows(realm)
            }
            catch {
                realm.cancelWriteTransaction()
                throw error
            }
            try realm.commitWriteTransaction()
        }
    }
}

/// Stands in for OCTTox: the members (MembersTox), a group connected while `connected`, our role and key in it, the
/// numbers of the members by key, the group's chat id as toxcore gives it (`chatIdOverride`), and the packets of the
/// photo that go, to the group and to one member, or the ones `keeps` takes instead. Read from the tox queue: locked.
final class PhotoTox: NSObject {
    private let members: MembersTox
    private let real: OCTTox
    private let selfKey: String
    private let lock = NSLock()
    private var sentToGroup: [Data] = []
    private var sentToPeer: [(peer: UInt32, packet: Data)] = []
    private var role: OCTToxGroupRole
    private var reached = true
    private var chatId: String?
    private var kept: (Data) -> Bool = { OCTGroupPhotos.isGroupPhotoPacket($0) }
    private var reaching: [MembersTox.Peer] = []

    init(members: MembersTox, real: OCTTox, selfKey: String, selfRole: OCTToxGroupRole) {
        self.members = members
        self.real = real
        self.selfKey = selfKey
        self.role = selfRole
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }

    var group: [Data] {
        return locked { sentToGroup }
    }

    var privates: [(peer: UInt32, packet: Data)] {
        return locked { sentToPeer }
    }

    var selfRole: OCTToxGroupRole {
        get { return locked { role } }
        set { locked { role = newValue } }
    }

    var connected: Bool {
        get { return locked { reached } }
        set { locked { reached = newValue } }
    }

    var chatIdOverride: String? {
        get { return locked { chatId } }
        set { locked { chatId = newValue } }
    }

    /// toxcore lists the member `peerId` again, unconfirmed, while it tries to reach them: it finds them by key and
    /// gives them a connection, and MembersTox the role of a member, as toxcore gives one it has not confirmed. A
    /// packet to them fails, as before the handshake, and is not kept.
    func unconfirm(_ peerId: UInt32) {
        guard let peer = members.peers.first(where: { $0.peerId == peerId }) else {
            return
        }
        members.peers.removeAll { $0.peerId == peerId }
        locked { reaching.append(peer) }
    }

    /// toxcore confirms a member again: it lists `peer`, with its role.
    func confirm(_ peer: MembersTox.Peer) {
        locked { reaching.removeAll { $0.peerId == peer.peerId } }
        members.peers.append(peer)
    }

    private func isReaching(_ peerId: UInt32) -> Bool {
        return locked { reaching.contains { $0.peerId == peerId } }
    }

    /// The packets it keeps of those that go: the photo's, unless a test of another packet names its own
    /// (GroupHiddenListStoreTests).
    var keeps: (Data) -> Bool {
        get { return locked { kept } }
        set { locked { kept = newValue } }
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return connected ? 1 : 0
    }

    @objc(groupPeerCountForGroupNumber:error:)
    func groupPeerCount(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        return connected ? 5 : 0
    }

    @objc(groupSelfRoleForGroupNumber:error:)
    func groupSelfRole(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> OCTToxGroupRole {
        return selfRole
    }

    @objc(groupSelfPublicKeyHexForGroupNumber:error:)
    func groupSelfPublicKeyHex(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        return selfKey
    }

    @objc(groupChatIdHexForGroupNumber:error:)
    func groupChatIdHex(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> String? {
        if let chatId = chatIdOverride {
            return chatId
        }
        return try? real.groupChatIdHex(forGroupNumber: groupNumber)
    }

    @objc(groupPeerIdForPublicKeyHex:groupNumber:error:)
    func groupPeerId(publicKeyHex: String, groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> UInt32 {
        let listedAgain = locked { reaching }
        let found = members.peers + listedAgain
        guard let peer = found.first(where: { $0.key.caseInsensitiveCompare(publicKeyHex) == .orderedSame }) else {
            error?.pointee = NSError(domain: "PhotoTox", code: 1, userInfo: nil)
            return 0
        }
        return peer.peerId
    }

    @objc(groupSendCustomPacket:groupNumber:lossless:error:)
    func groupSendCustomPacket(_ data: Data, groupNumber: OCTToxGroupNumber, lossless: Bool, error: NSErrorPointer) -> Bool {
        if keeps(data) {
            locked { sentToGroup.append(data) }
        }
        return true
    }

    @objc(groupPeerConnectionStatusForGroupNumber:peerId:error:)
    func groupPeerConnectionStatus(groupNumber: OCTToxGroupNumber, peerId: UInt32, error: NSErrorPointer) -> OCTToxConnectionStatus {
        if isReaching(peerId) {
            return .TCP
        }
        return members.groupPeerConnectionStatus(groupNumber: groupNumber, peerId: peerId, error: error)
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        if isReaching(peerId) {
            error?.pointee = NSError(domain: "PhotoTox", code: 2, userInfo: nil)
            return false
        }
        if keeps(data) {
            locked { sentToPeer.append((peerId, data)) }
        }
        return true
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource), with the stand-in for Tox.
final class PhotoDataSource: NSObject {
    private let tox: PhotoTox
    private let realmManager: OCTRealmManager
    private let notificationCenter = NotificationCenter()

    init(tox: PhotoTox, realmManager: OCTRealmManager) {
        self.tox = tox
        self.realmManager = realmManager
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return tox.connected
    }

    @objc func managerSaveTox() {
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }

    @objc func managerGetChats() -> NSObject? {
        return nil
    }

    /// No file storage: a group deleted here has no folder of files to take.
    @objc func managerGetFileStorage() -> NSObject? {
        return nil
    }
}
