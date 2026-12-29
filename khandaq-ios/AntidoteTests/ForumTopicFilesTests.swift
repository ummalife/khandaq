// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2, 12.4 rules 12 and 13, rules 53 and 56): what a file of ours
 sent in a topic carries. Its id carries the topic, read as the send is confirmed and before the reply it takes; its
 caption and the notice of a large file open with the block of the topic. A voice note, a circle and a picked file take
 their topic in the source the screen runs, which these pin; the ids, a send of picked media, a caption and the notice
 are tested on what they make. A file of General keeps its id, its caption has no block.
 */
final class ForumTopicFilesTests: ForumTopicTestCase {
    private static let topic = "91afa260d5159acd"
    private static let block = "[KQ|t|91afa260d5159acd]\n"
    /// Ids of General of the vectors: a new file's, an album's item, a forwarded file's, a forwarded circle's.
    private static let random = "1C462251CABBF5ED9038FD00B3A0E84BC2C0F4F8A4770AC26D04D50CE281CB34"
    private static let album = "4B51410140985C6A599A1F0B010301015AD0BD2575179C0731176A824928CA3A"
    private static let forward = "4B514601563474138F14438F0000E7578DD79368CD1BB9B2E4497A9348A63DEA"
    private static let circle = "4B51560100002EE002800100563474138F14438F9ED84F8A6AC42850FD7EDFF5"
    /// A file of ours in the topic, under the topic tag: "KQT", version 1, the topic, 20 random bytes.
    private static let topicFile = "4B51540191AFA260D5159ACD" + String(random.dropFirst(24))
    private static let header = "[KQ|7|ABCDEF12|1731370000000|Family]\nHello\n[KQ/end]\n"
    private static let words = "\u{2068}lesson.mp4\u{2069} (209.7 MB): update Khandaq to get this file."

    private var kept: [AnyObject] = []
    private var sentFiles: [String] = []
    private var folder: URL?
    private var logs: [NoticeLog] = []

    override func tearDown() {
        logs.forEach { $0.close() }
        logs = []
        sentFiles.forEach { try? FileManager.default.removeItem(atPath: $0) }
        sentFiles = []
        if let folder = folder {
            try? FileManager.default.removeItem(at: folder)
        }
        // What the test made goes before its profile, which the case removes.
        kept = []
        super.tearDown()
    }

    // MARK: - The id of a file (12.4 rules 12 and 13)

    /// Each id of the vectors that names a topic is what fileIdIn makes, for that topic, of the id of General it
    /// differs from only where the topic goes: the bit and the topic of a tag, the first 12 bytes of a topic tag.
    func testAFileOfOursInATopicCarriesItInItsIdAsTheVectorsHaveIt() throws {
        let vectors = try AppearanceCascadeTests.json("tools/topics/topic_vectors.json")
        let cases = try XCTUnwrap(vectors["fileIds"] as? [[String: Any]])
        var written = 0
        for one in cases {
            let name = try XCTUnwrap(one["id"] as? String)
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], name)
            guard one["chat"] as? String == "group", let topic = expect["topic"] as? String else {
                continue
            }
            let hex = try XCTUnwrap(one["hex"] as? String, name)
            let general = try Self.ofGeneral(hex)
            XCTAssertNil(OCTForumTopicRules.fileTopic(ofId: general, inGroup: true), name)
            XCTAssertEqual(ForwardLine.readTag(hex: general).kind, ForwardLine.readTag(hex: hex).kind, name)
            XCTAssertEqual(OCTForumTopicRules.fileIdIn(general, topic: topic), hex, name)
            XCTAssertEqual(OCTForumTopicRules.fileIdIn(general, topic: nil), general, name)
            written += 1
        }
        XCTAssertEqual(written, 6, "a topic tag, two album items, a forwarded file, two circles")
    }

    /// The tag of each kind keeps what its document reads in it, and rule 14 reads the topic back; any other id is the
    /// topic tag with the 20 bytes it ended with. No topic, an id that is no topic id, and an id that is not one of 32
    /// bytes leave the id as it is.
    func testATagKeepsWhatItSaysAndAnyOtherIdBecomesTheTopicTag() throws {
        let up = Self.topic.uppercased()
        let fileIdIn = { (id: String?) in OCTForumTopicRules.fileIdIn(id, topic: Self.topic) }
        XCTAssertEqual(fileIdIn(Self.random), "4B515401" + up + Self.suffix(Self.random, from: 24))
        XCTAssertEqual(fileIdIn(Self.random), Self.topicFile)
        XCTAssertEqual(fileIdIn(Self.album),
                       Self.prefix(Self.album, 30) + "05" + up + Self.suffix(Self.album, from: 48))
        XCTAssertEqual(fileIdIn(Self.forward),
                       Self.prefix(Self.forward, 26) + "01" + up + Self.suffix(Self.forward, from: 44))
        XCTAssertEqual(fileIdIn(Self.circle), Self.prefix(Self.circle, 20) + "03"
                       + Self.slice(Self.circle, 22 ..< 40) + up + Self.suffix(Self.circle, from: 56))
        for id in [Self.random, Self.album, Self.forward, Self.circle] {
            let inTopic = try XCTUnwrap(fileIdIn(id), id)
            XCTAssertEqual(OCTForumTopicRules.fileTopic(ofId: inTopic, inGroup: true), Self.topic, id)
            XCTAssertNil(OCTForumTopicRules.fileTopic(ofId: inTopic, inGroup: false), id)
            XCTAssertEqual(fileIdIn(id.lowercased()), inTopic, id)
            for none in [nil, "91AFA260D5159ACD", "0000000000000000", "91afa260d5159ac"] as [String?] {
                XCTAssertEqual(OCTForumTopicRules.fileIdIn(id, topic: none), id, "\(id) in \(none ?? "none")")
            }
        }
        let album = try XCTUnwrap(MediaAlbum.readTag(fileIdIn(Self.album), at: .file))
        XCTAssertEqual(album.album, "40985c6a599a1f0b")
        XCTAssertEqual(album.index, 1)
        XCTAssertEqual(album.count, 3)
        XCTAssertEqual(album.videos, 1)
        XCTAssertTrue(album.hasCaption)
        let circle = try XCTUnwrap(VideoMessage.readTag(hex: fileIdIn(Self.circle)))
        XCTAssertEqual(circle.durationMs, 12000)
        XCTAssertEqual(circle.side, 640)
        XCTAssertEqual(ForwardLine.readTag(hex: fileIdIn(Self.circle)).forwardId, "563474138F14438F")
        XCTAssertEqual(fileIdIn("ABCD"), "ABCD")
        XCTAssertNil(fileIdIn(nil))
    }

    /// A file of ours goes under the id it would take in General with the topic in it; one with no id of its own (a
    /// photo, a voice note, a file) under the topic tag of 32 random bytes, a new one for each file.
    func testTheIdOfAFileOfATopicIsMadeFromTheOneItWouldTakeInGeneral() throws {
        XCTAssertEqual(ForumTopicWriting.fileId(Self.album, in: Self.topic),
                       OCTForumTopicRules.fileIdIn(Self.album, topic: Self.topic))
        XCTAssertEqual(ForumTopicWriting.fileId(Self.circle, in: Self.topic),
                       OCTForumTopicRules.fileIdIn(Self.circle, topic: Self.topic))
        let first = try XCTUnwrap(ForumTopicWriting.fileId(nil, in: Self.topic))
        let second = try XCTUnwrap(ForumTopicWriting.fileId(nil, in: Self.topic))
        for id in [first, second] {
            XCTAssertEqual(id.utf8.count, 64, id)
            XCTAssertTrue(id.hasPrefix("4B515401" + Self.topic.uppercased()), id)
            XCTAssertEqual(id, id.uppercased())
            XCTAssertEqual(OCTForumTopicRules.fileTopic(ofId: id, inGroup: true), Self.topic, id)
        }
        XCTAssertNotEqual(first, second)
        XCTAssertEqual(ForumTopicWriting.fileId(Self.album, in: "91AFA260D5159ACD"), Self.album)
        XCTAssertNil(ForumTopicWriting.fileId(nil, in: "0000000000000000"))
        XCTAssertEqual(ForumTopicWriting.open(["Lesson", "at five"], in: Self.topic),
                       [Self.block + "Lesson", Self.block + "at five"])
    }

    /// Passes on the code before this level: a file of General keeps its id, none letting the core make its random
    /// one, and its caption opens with no block.
    func testAFileOfGeneralKeepsItsIdAsBefore() throws {
        XCTAssertNil(ForumTopicWriting.fileId(nil, in: nil))
        for id in [Self.random, Self.album, Self.forward, Self.circle] {
            XCTAssertEqual(ForumTopicWriting.fileId(id, in: nil), id)
            XCTAssertEqual(OCTForumTopicRules.fileIdIn(id, topic: nil), id)
        }
        XCTAssertEqual(ForumTopicWriting.open(["Lesson", "at five"], in: nil), ["Lesson", "at five"])

        let bed = try makeBed("files-general")
        let groups = FileSendRecorder()
        let manager = field(of: bed, over: groups)
        manager.fileReplyHeaderTaker = { Self.header }
        manager.sendConfirmedPreviewItems(Self.twoPictures(),
                                          caption: "Lesson at five")
        try waitForFiles(2, of: groups)
        XCTAssertEqual(groups.sentFileMsgIds, [nil, nil])
        XCTAssertEqual(groups.sentFileReplyHeaders, [Self.header, nil])
        XCTAssertEqual(groups.heldCaptions, [["Lesson at five"]])

        let x = { (count: Int) in String(repeating: "x", count: count) }
        manager.sendCaptionAsText(x(1400), topic: nil)
        XCTAssertEqual(groups.texts, [[[x(1372), x(28)]]])
    }

    // MARK: - A send of files (rule 53, 12.4)

    /// Every file of a send of picked media goes into its topic, read as the send is confirmed, before the bar gives
    /// its reply, which only the first takes; each file under a topic tag of its own, and its caption opens with the
    /// block, each part in the room left after it.
    func testEveryFileOfASendGoesIntoItsTopicAndOnlyTheFirstTakesItsReply() throws {
        let bed = try makeBed("files-send")
        let groups = FileSendRecorder()
        let manager = field(of: bed, over: groups)
        var asked: [String] = []
        manager.outgoingTopic = {
            asked.append("topic")
            return Self.topic
        }
        manager.fileReplyHeaderTaker = {
            asked.append("reply")
            return Self.header
        }
        let caption = String(repeating: "Is the lesson at five? ", count: 70)
        manager.sendConfirmedPreviewItems(Self.twoPictures(),
                                          caption: caption)
        try waitForFiles(2, of: groups)

        XCTAssertEqual(asked, ["topic", "reply"])
        XCTAssertEqual(groups.sentFileReplyHeaders, [Self.header, nil])
        let ids = groups.sentFileMsgIds.compactMap { $0 }
        XCTAssertEqual(ids.count, 2)
        for id in ids {
            XCTAssertTrue(id.hasPrefix("4B515401" + Self.topic.uppercased()), id)
            XCTAssertEqual(OCTForumTopicRules.fileTopic(ofId: id, inGroup: true), Self.topic, id)
        }
        XCTAssertNotEqual(ids.first, ids.last)
        let trimmed = caption.trimmingCharacters(in: .whitespacesAndNewlines)
        let parts = AirComposeLimit.parts(ofComposed: trimmed, body: trimmed, maxBytes: 1348)
        XCTAssertEqual(parts.count, 2)
        XCTAssertEqual(groups.heldCaptions, [parts.map { Self.block + $0 }])
        for part in groups.heldCaptions.joined() {
            XCTAssertLessThanOrEqual(part.utf8.count, 1372)
        }
    }

    /// 12.4 rule 13: an album sent in a topic keeps its tag, the item and the album it says, with bit 2 of its flags
    /// and the topic in it.
    func testTheItemsOfAnAlbumOfATopicKeepTheirTagWithTheTopicInIt() throws {
        let bed = try makeBed("files-album")
        let groups = FileSendRecorder()
        let manager = field(of: bed, over: groups)
        manager.outgoingTopic = { Self.topic }
        manager.sendConfirmedPreviewItems(Self.twoPictures(),
                                          caption: "", asAlbum: true)
        try waitForFiles(2, of: groups)

        let ids = groups.sentFileMsgIds.compactMap { $0 }
        XCTAssertEqual(ids.count, 2)
        let tags = ids.map { MediaAlbum.readTag($0, at: .file) }
        XCTAssertEqual(tags.map { $0?.index }, [0, 1] as [Int?])
        XCTAssertNotNil(tags.first??.album)
        XCTAssertEqual(tags.first??.album, tags.last??.album)
        for id in ids {
            XCTAssertEqual(OCTForumTopicRules.fileTopic(ofId: id, inGroup: true), Self.topic, id)
            let flags = try XCTUnwrap(MediaAlbum.bytes(fromHex: id), id)[15]
            XCTAssertEqual(flags & 0x04, 0x04, id)
        }
    }

    /// 12.2 rule 2: a caption sent after its file opens every part with the block of the topic of its file, in the room
    /// a part has after it; one whose files were all refused goes as a text into that topic.
    func testACaptionOpensEveryPartWithTheBlockOfTheTopicOfItsFile() throws {
        let bed = try makeBed("files-caption")
        let groups = FileSendRecorder()
        let manager = field(of: bed, over: groups)
        let caption = String(repeating: "\u{0423}\u{0440}\u{043e}\u{043a} \u{0432} \u{043f}\u{044f}\u{0442}\u{044c}? ",
                             count: 200)
        manager.sendCaptionMessage(caption, topic: Self.topic)
        let parts = AirComposeLimit.parts(ofComposed: caption, body: caption, maxBytes: 1348).map { Self.block + $0 }
        XCTAssertGreaterThan(parts.count, 1)
        runMainLoop(seconds: 10) { groups.sentTexts.count == parts.count }
        XCTAssertEqual(groups.sentTexts, parts)
        for part in groups.sentTexts {
            XCTAssertLessThanOrEqual(part.utf8.count, 1372)
        }

        let x = { (count: Int) in String(repeating: "x", count: count) }
        manager.sendCaptionAsText(x(1400), topic: Self.topic)
        XCTAssertEqual(groups.texts, [[[Self.block + x(1348), Self.block + x(52)]]])
    }

    /// 12.2 rules 2 and 3 (docs/LONG-TEXTS.md 7.1): the room each file of a send keeps after it for its caption counts
    /// the rows the caption is written in, every part with the block of the topic of its files, in the room a part
    /// has after it: a caption that two messages of General hold takes three in a topic. Counted without the block, a
    /// text of ours sent while the files go could be dated among the rows of the caption.
    func testTheRoomASendKeepsForItsCaptionCountsItsRowsWithTheBlockOfItsTopic() throws {
        let bed = try makeBed("files-caption-room")
        let manager = field(of: bed, over: FileSendRecorder())
        let x = { (count: Int) in String(repeating: "x", count: count) }
        let caption = x(2 * 1372)

        XCTAssertEqual(manager.captionParts(caption, topic: nil), [x(1372), x(1372)])
        let rows = manager.captionParts(caption, topic: Self.topic)
        XCTAssertEqual(rows.count, 3, "the rows of a caption of a topic are not counted with the block")
        XCTAssertEqual(rows, [Self.block + x(1348), Self.block + x(1348), Self.block + x(48)])

        let source = try ForumTopicWiringTests.source("Antidote/ChatGroupInputViewManager.swift")
        try ForumTopicWiringTests.assertInOrder(
            try Self.body(of: "func sendConfirmedPreviewItems(_ items: [MediaSendPreviewItem], caption: String, "
                          + "asAlbum: Bool = false) {", in: source),
            ["let topic: String? = outgoingTopic?() ?? nil",
             "let room = GroupWholeSend.filesWithCaption(rows: captionParts(trimmedCaption, topic: topic).count,"])
    }

    /// The screen's paths of a file take the topic before the reply: a send of picked media, a voice note, a circle and
    /// a file picked with File; the caption of a send goes with its topic, held, sent after its file or as a text.
    func testEveryFileOfTheFieldTakesItsTopicBeforeItsReply() throws {
        let source = try ForumTopicWiringTests.source("Antidote/ChatGroupInputViewManager.swift")
        let topic = "let topic: String? = outgoingTopic?() ?? nil"
        try ForumTopicWiringTests.assertInOrder(
            try Self.body(of: "func sendConfirmedPreviewItems(_ items: [MediaSendPreviewItem], caption: String, "
                          + "asAlbum: Bool = false) {", in: source),
            [topic, "let replyHeader = fileReplyHeaderTaker?()",
             "msgIdHex: ForumTopicWriting.fileId(plan?.itemIds[index], in: topic)",
             "holdCaptionRows(caption, topic: topic)", "holdCaptionRows(caption, topic: topic)",
             "sendCaptionMessage(caption, topic: topic)", "sendCaptionAsText(caption, topic: topic)"])
        try ForumTopicWiringTests.assertInOrder(
            try Self.body(of: "func chatInputViewVoiceRecordDidEnd(_ view: ChatInputView, cancelled: Bool) {",
                          in: source),
            ["let topic: String? = self.outgoingTopic?() ?? nil", "replyHeader: self.fileReplyHeaderTaker?(),",
             "msgIdHex: ForumTopicWriting.fileId(nil, in: topic)"])
        try ForumTopicWiringTests.assertInOrder(
            try Self.body(of: "fileprivate func sendCircle(_ circle: VideoMessageOutgoing) {", in: source),
            [topic, "replyHeader: fileReplyHeaderTaker?(),",
             "msgIdHex: ForumTopicWriting.fileId(circle.tagHex, in: topic)"])
        try ForumTopicWiringTests.assertInOrder(
            try Self.body(of: "private func sendPickedFile(at url: URL) {", in: source),
            [topic, "let replyHeader = fileReplyHeaderTaker?()", "msgIdHex: ForumTopicWriting.fileId(nil, in: topic)"])
    }

    // MARK: - A caption whose rows were not written, under rule 7 (GRP-28, 29.12.2026)

    /// DESIGN-ngc-signed-history-sync.md section 12 rule 7: the caption of a send whose rows the core did not write
    /// held goes, once the last file of the send settled, to the core first as a caption under rule 7: under that
    /// file, by the id the core gave it, in the rows it is written in, waking as the caption of its send wakes, nobody
    /// for an album. The core taking it, nothing else of it goes; not taking it, it goes as before: the caption of an
    /// album is held once more, then sent after its file.
    func testACaptionWhoseRowsWereNotWrittenGoesUnderRule7UnderTheLastFileOfItsSend() throws {
        let caption = "Is the lesson at five?"
        for (album, takes) in [(false, false), (false, true), (true, true), (true, false)] {
            let bed = try makeBed("files-rule7")
            let groups = FileSendRecorder()
            groups.writesCaptions = false
            groups.settlesFiles = true
            groups.takesCaptionsUnderRule7 = takes
            let manager = field(of: bed, over: groups)
            manager.sendConfirmedPreviewItems(Self.twoPictures(), caption: caption, asAlbum: album)
            try waitForFiles(2, of: groups)
            runMainLoop(seconds: 10) { !groups.rule7Captions.isEmpty || !groups.sentTexts.isEmpty }
            runMainLoop(seconds: 0.3) { false }

            let parts = manager.captionParts(caption, topic: nil)
            let said = groups.rule7Captions.map { taken -> String in
                let what = taken.parts == parts ? "its parts" : "\(taken.parts)"
                let under = taken.file == groups.rowIds.last ? "its last file" : taken.file ?? "no file"
                let wakes = taken.wakeAway ? "waking" : "waking nobody"
                return what + " under " + under + ", " + wakes
            }
            let sent: String
            if groups.sentTexts.isEmpty {
                sent = "nothing"
            }
            else {
                sent = groups.sentTexts == parts ? "as before" : "\(groups.sentTexts)"
            }
            let expected = ["its parts under its last file, " + (album ? "waking nobody" : "waking"),
                            "held " + (album && !takes ? "2" : "1"), "sent " + (takes ? "nothing" : "as before")]
            XCTAssertEqual(said + ["held \(groups.heldCaptions.count)", "sent " + sent], expected,
                           "album: \(album), taken: \(takes)")
        }
    }

    // MARK: - The notice of a large file (rule 56)

    /// The notice for old members of our large file in a topic opens with the block of the topic its id names, and the
    /// BEGIN names the hash of the notice as it goes, the block with it.
    func testTheNoticeOfALargeFileOfATopicOpensWithItsBlockAndItsBeginNamesThat() throws {
        let path = try sparse("lesson.mp4")
        let log = NoticeLog()
        logs.append(log)
        let transfer = try largeFileSender(log)
        let msgIdHex = Self.topicFile
        log.firstChunk = { transfer.cancelSend(forMsgIdHex: msgIdHex) }
        var ended = false
        transfer.sendFile(atPath: path, groupNumber: 0, msgIdHex: msgIdHex, offered: nil, progress: nil) { _, _ in
            ended = true
        }
        runMainLoop(seconds: 60) { ended }
        XCTAssertTrue(ended, "the send did not end")

        XCTAssertEqual(log.notices, [Self.block + Self.words])
        let begin = try XCTUnwrap(log.begin)
        XCTAssertEqual(begin.count, 355)
        if begin.count == 355 {
            XCTAssertEqual(begin.subdata(in: 347 ..< 355), OCTLargeFileRules.noticeHash(text: Self.block + Self.words))
        }
    }

    /// A notice made again for a BEGIN after a restart, which the device did not keep, opens with the block of the
    /// topic the id of its file names, and the BEGIN names its hash.
    func testTheNoticeMadeAgainAfterARestartOpensWithTheBlockOfItsFile() throws {
        let path = try sparse("lesson.mp4")
        let log = NoticeLog()
        logs.append(log)
        let transfer = try largeFileSender(log)
        transfer.sentFileLookupBlock = { _, _, reply in reply(path) }
        let msgIdHex = Self.topicFile
        let msgId = try XCTUnwrap(MediaAlbum.bytes(fromHex: msgIdHex))
        var request = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x02, 0x14])
        request.append(contentsOf: msgId)
        request.append(contentsOf: [0, 0, 0, 0])
        transfer.handleIncomingPacket(withGroupNumber: 0, peerId: 4,
                                      peerPublicKeyHex: String(repeating: "D4", count: 32), data: request)
        runMainLoop(seconds: 60) { log.privateBegin != nil }
        let begin = try XCTUnwrap(log.privateBegin, "no BEGIN to the member")
        transfer.cancelSend(forMsgIdHex: msgIdHex)
        XCTAssertEqual(begin.count, 355)
        if begin.count == 355 {
            XCTAssertEqual(begin.subdata(in: 347 ..< 355), OCTLargeFileRules.noticeHash(text: Self.block + Self.words))
        }
        XCTAssertTrue(log.notices.isEmpty, "no notice with a BEGIN again")
    }

    // MARK: - Helpers

    /// The id of General that an id of a topic of the vectors is made from (12.4): other bytes where the topic goes.
    private static func ofGeneral(_ hex: String) throws -> String {
        var id = try XCTUnwrap(MediaAlbum.bytes(fromHex: hex))
        let at: Int
        if hex.hasPrefix("4B515401") {
            id.replaceSubrange(0 ..< 12, with: try XCTUnwrap(MediaAlbum.bytes(fromHex: Self.random)).prefix(12))
            return MediaAlbum.hex(id, uppercase: true)
        }
        else if hex.hasPrefix("4B514101") {
            id[15] &= ~0x04
            at = 16
        }
        else if hex.hasPrefix("4B514601") {
            id[13] &= ~0x01
            at = 14
        }
        else {
            id[10] &= ~0x02
            at = 20
        }
        for index in at ..< at + 8 {
            id[index] = UInt8(truncatingIfNeeded: 0x5A + index)
        }
        return MediaAlbum.hex(id, uppercase: true)
    }

    private static func prefix(_ text: String, _ count: Int) -> String {
        return String(text.prefix(count))
    }

    private static func suffix(_ text: String, from start: Int) -> String {
        return String(text.dropFirst(start))
    }

    private static func slice(_ text: String, _ range: Range<Int>) -> String {
        return String(text.dropFirst(range.lowerBound).prefix(range.count))
    }

    /// The body of the function that `signature` opens in `source`, up to its closing brace.
    private static func body(of signature: String, in source: String) throws -> String {
        let start = try XCTUnwrap(source.range(of: signature), signature)
        let end = try XCTUnwrap(source.range(of: "\n    }\n", range: start.upperBound ..< source.endIndex), signature)
        return String(source[start.upperBound ..< end.lowerBound])
    }

    /// Two photos of the preview, as a send of picked media takes them.
    private static func twoPictures() -> [MediaSendPreviewItem] {
        return (0 ..< 2).map { _ -> MediaSendPreviewItem in
            let picture = UIGraphicsImageRenderer(size: CGSize(width: 8, height: 8)).image { context in
                UIColor.red.setFill()
                context.fill(CGRect(x: 0, y: 0, width: 8, height: 8))
            }
            return .image(picture, fileName: nil)
        }
    }

    /// The field of the group of `bed` over `groups`, as the group's screen makes it; the test keeps it.
    private func field(of bed: ForumTopicBed, over groups: OCTSubmanagerGroupsMock) -> ChatGroupInputViewManager {
        let objects = OCTSubmanagerObjectsMock(realm: bed.realm)
        let input = ChatInputView(theme: ThemeAppearance.resolvedTheme())
        input.useAirStyle()
        let presenter = UIViewController()
        let manager = ChatGroupInputViewManager(inputView: input,
                                                chat: bed.chat,
                                                submanagerGroups: groups,
                                                submanagerObjects: objects,
                                                presentingViewController: presenter)
        kept += [objects, groups, input, presenter, manager]
        return manager
    }

    /// Waits for `count` files handed to the core; the files written for them go with the test.
    private func waitForFiles(_ count: Int, of groups: FileSendRecorder) throws {
        runMainLoop(seconds: 20) { groups.sentFilePaths.count >= count }
        sentFiles += groups.sentFilePaths
        XCTAssertEqual(groups.sentFilePaths.count, count, "not every file of the send was handed to the core")
    }

    private func runMainLoop(seconds: TimeInterval, until condition: () -> Bool) {
        let deadline = Date().addingTimeInterval(seconds)
        while !condition() && Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.02))
        }
    }

    /// A file of zeros one byte over what every member takes, sparse, as a file of v2 goes.
    private func sparse(_ name: String) throws -> String {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("topic-files-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        folder = directory
        let path = directory.appendingPathComponent(name).path
        XCTAssertTrue(FileManager.default.createFile(atPath: path, contents: nil))
        let handle = try FileHandle(forWritingTo: URL(fileURLWithPath: path))
        try handle.truncate(atOffset: UInt64(LargeFileRules.v1GroupCapBytes) + 1)
        try handle.close()
        return path
    }

    /// A sender of group files of v2 to group 0 whose pace never waits, the words of its notice those of the test.
    private func largeFileSender(_ log: NoticeLog) throws -> OCTNgcGroupFileTransfer {
        let directory = FileManager.default.temporaryDirectory.path
        let transfer = OCTNgcGroupFileTransfer(
            sendPacketBlock: { _, packet, _ in
                log.packet(packet, toPeer: false)
                return true
            },
            incomingFilesDirectory: { _ in directory },
            incomingBegin: nil,
            incomingComplete: { _, _, _, _, _, _, _, _, _ in },
            transferProgressBlock: nil)
        for setter in ["setV2SendOn:", "setLargeFileNoticeTextBlock:", "setLargeFileNoticeWentBlock:",
                       "setLargeFileNoticeSendBlock:", "setNowMsBlock:", "setSleepMsBlock:"]
            where !transfer.responds(to: NSSelectorFromString(setter)) {
            throw XCTSkip("the transfer has no \(setter)")
        }
        transfer.sendPrivatePacketBlock = { _, _, packet, _ in
            log.packet(packet, toPeer: true)
            return true
        }
        var clock: UInt64 = 1_000_000
        let clockLock = NSLock()
        transfer.nowMsBlock = {
            clockLock.lock()
            defer {
                clockLock.unlock()
            }
            clock += 60_000
            return clock
        }
        transfer.sleepMsBlock = { _ in }
        transfer.v2SendOn = true
        transfer.largeFileNoticeTextBlock = { _, _ in Self.words }
        transfer.largeFileNoticeWentBlock = { _ in false }
        transfer.largeFileNoticeSendBlock = { _, text in
            log.notice(text)
            return true
        }
        return transfer
    }

    /// What a sender of the test sent of a large file: its BEGIN to the group and to a member, and its notices. Written
    /// on the transfer's queues, read on the main thread; closed as the test ends.
    private final class NoticeLog {
        private let lock = NSLock()
        private var open = true
        private var storedBegin: Data?
        private var storedPrivateBegin: Data?
        private var storedNotices: [String] = []
        private var chunks = 0
        var firstChunk: (() -> Void)?

        private func locked<T>(_ body: () -> T) -> T {
            lock.lock()
            defer {
                lock.unlock()
            }
            return body()
        }

        var begin: Data? { return locked { storedBegin } }
        var privateBegin: Data? { return locked { storedPrivateBegin } }
        var notices: [String] { return locked { storedNotices } }

        func packet(_ data: Data, toPeer: Bool) {
            guard data.count > 7 else {
                return
            }
            let first: Bool = locked {
                guard open else {
                    return false
                }
                if data[7] == 0x12 {
                    if toPeer {
                        storedPrivateBegin = storedPrivateBegin ?? data
                    }
                    else {
                        storedBegin = storedBegin ?? data
                    }
                }
                else if data[7] == 0x13 {
                    chunks += 1
                    return chunks == 1
                }
                return false
            }
            if first {
                firstChunk?()
            }
        }

        func notice(_ text: String) {
            locked {
                if open {
                    storedNotices.append(text)
                }
            }
        }

        func close() {
            locked {
                open = false
            }
            firstChunk = nil
        }
    }
}

/// The groups of the mock profile with what a send of files handed over: the files (OCTSubmanagerGroupsMock keeps
/// their ids, paths and replies), the parts of a caption held for its file and of one sent after it, and the messages
/// of each text handed over whole.
private final class FileSendRecorder: OCTSubmanagerGroupsMock {
    private(set) var heldCaptions: [[String]] = []
    private(set) var sentTexts: [String] = []
    private(set) var texts: [[[String]]] = []
    /// KHANDAQ (GRP-28, rule 7, 29.12.2026): whether the rows of a caption held are written; when not, none is.
    var writesCaptions = true
    /// Whether each file handed over settles at once, its row told to its success block with the id the core gives
    /// it: the one given, in upper case, or one of its own; those ids, in order.
    var settlesFiles = false
    private(set) var rowIds: [String] = []
    /// What the core says to a caption under rule 7, and each it was handed: its parts, its file, whether it wakes.
    var takesCaptionsUnderRule7 = false
    private(set) var rule7Captions: [(parts: [String], file: String?, wakeAway: Bool)] = []

    override func addHeldGroupCaption(withParts parts: [String]!, to chat: OCTChat!) -> [String]? {
        heldCaptions.append(parts ?? [])
        return writesCaptions ? ["held caption"] : nil
    }

    override func sendFile(atPath filePath: String!, to chat: OCTChat!, moveToUploads: Bool, replyHeader: String?,
                           msgIdHex: String?, offeredBlock: ((OCTMessageAbstract?) -> Void)?,
                           successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        super.sendFile(atPath: filePath, to: chat, moveToUploads: moveToUploads, replyHeader: replyHeader,
                       msgIdHex: msgIdHex, offeredBlock: offeredBlock, successBlock: successBlock,
                       failureBlock: failureBlock)
        guard settlesFiles else {
            return
        }
        let id = msgIdHex?.uppercased() ?? String(repeating: "0", count: 62) + String(format: "%02X", rowIds.count + 1)
        rowIds.append(id)
        let row = try? GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        let file = try? GroupTestBed.appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file?.groupMsgIdHashHex = id
        row?.messageFile = file
        successBlock?(row)
    }

    override func sendGroupCaptionUnderRule7(withParts parts: [String], ofFileWithMsgIdHex msgIdHex: String,
                                             to chat: OCTChat, wakeAway: Bool) -> Bool {
        rule7Captions.append((parts: parts, file: msgIdHex, wakeAway: wakeAway))
        return takesCaptionsUnderRule7
    }

    override func sendMessage(to chat: OCTChat!, text: String!, type: OCTToxMessageType,
                              successBlock: ((OCTMessageAbstract?) -> Void)!, failureBlock: ((Error?) -> Void)!) {
        sentTexts.append(text ?? "")
        successBlock?(nil)
    }

    override func sendText(to chat: OCTChat, messages: [[String]], writtenMs: Int64,
                           successBlock: (([OCTMessageAbstract]) -> Void)?, failureBlock: ((UInt, Error?) -> Void)?) {
        texts.append(messages)
        successBlock?([])
    }
}
