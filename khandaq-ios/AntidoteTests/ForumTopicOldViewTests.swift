// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.11 and 12.4 rule 15): what a client shows of a topic when it reads
/// it as every client reads it today, held to tools/topics/topic_vectors.json: the vectors "oldView" through the reader
/// of a group text as every build before topics has it (GroupMentionHelper.withMentions over
/// MessageReplyHelper.parseAfterBlock, the reader that MessageReplyHelper.parse runs once a block is gone), and the ids
/// of "fileIds" with what each reader of a file id of today takes them for (MediaAlbum.readTag, ForwardLine.readTag,
/// VideoMessage.readTag). An older client never reads the block of a topic as a reply, shows the words after it, still
/// reads the mentions, and takes the file of a topic for the file it is.
final class ForumTopicOldViewTests: XCTestCase {
    private func family(_ name: String) throws -> [[String: Any]] {
        let vectors = try AppearanceCascadeTests.json("tools/topics/topic_vectors.json")
        let cases = try XCTUnwrap(vectors[name] as? [[String: Any]], name)
        XCTAssertFalse(cases.isEmpty, "\(name) has cases")
        return cases
    }

    func testAnOlderClientShowsTheWordsOfATopicAndReadsItsMentions() throws {
        let cases = try family("oldView")
        for one in cases {
            let id = try XCTUnwrap(one["id"] as? String)
            let text = try XCTUnwrap(one["text"] as? String, id)
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], id)
            let today = MessageReplyHelper.parseAfterBlock(text)
            XCTAssertEqual(today.reply != nil, expect["reply"] as? Bool, "\(id): never read as a reply")
            let parsed = GroupMentionHelper.withMentions(today)
            XCTAssertNil(parsed.reply, "\(id): no reply")
            if (expect["unknownFormat"] as? Bool) == true {
                // Nothing after the markup: readableBody says so in words.
                XCTAssertEqual(parsed.bodyText, String(localized: "air_message_unknown_format"), "\(id): markup alone")
                XCTAssertEqual(expect["words"] as? String, "", id)
                XCTAssertTrue(parsed.mentions.isEmpty, id)
                continue
            }
            XCTAssertEqual(parsed.bodyText, expect["words"] as? String, "\(id): the words")
            XCTAssertEqual(parsed.mentions.map { $0.pubkey.uppercased() },
                           (expect["mentions"] as? [String] ?? []).map { $0.uppercased() }, "\(id): the mentions")
        }
    }

    func testAnOlderClientTakesTheFileOfATopicForTheFileItIs() throws {
        for one in try family("fileIds") {
            let id = try XCTUnwrap(one["id"] as? String)
            let hex = try XCTUnwrap(one["hex"] as? String, id)
            let today = try XCTUnwrap((one["expect"] as? [String: Any])?["today"] as? [String: Any], id)
            let album = MediaAlbum.readTag(hex, at: .file)
            let forward = ForwardLine.readTag(hex: hex)
            let circle = VideoMessage.readTag(hex: hex)
            switch today["kind"] as? String {
                case "ordinary"?:
                    XCTAssertNil(album, "\(id): no album")
                    XCTAssertEqual(forward.kind, ForwardLine.Tag.Kind.none, "\(id): no forward")
                    XCTAssertNil(circle, "\(id): no circle")
                case "album"?:
                    let item = try XCTUnwrap(album, "\(id): an item of an album")
                    XCTAssertEqual(item.album.lowercased(), (today["album"] as? String)?.lowercased(), id)
                    XCTAssertEqual(item.index, today["index"] as? Int, id)
                    XCTAssertEqual(item.count, today["count"] as? Int, id)
                    XCTAssertEqual(item.videos, today["videos"] as? Int, id)
                    XCTAssertEqual(item.hasCaption, today["caption"] as? Bool, id)
                    XCTAssertEqual(forward.kind, .album, id)
                    XCTAssertEqual(forward.forwarded, today["forwarded"] as? Bool, "\(id): forwarded")
                    XCTAssertNil(circle, id)
                case "forward"?:
                    XCTAssertNil(album, id)
                    XCTAssertEqual(forward.kind, .forward, id)
                    XCTAssertEqual(forward.forwardId?.lowercased(), (today["forward"] as? String)?.lowercased(), id)
                    XCTAssertEqual(forward.index, today["index"] as? Int, id)
                    XCTAssertNil(circle, id)
                case "circle"?:
                    XCTAssertNil(album, id)
                    let tag = try XCTUnwrap(circle, "\(id): a circle")
                    XCTAssertEqual(tag.durationMs, today["lengthMs"] as? Int, id)
                    XCTAssertEqual(tag.side, today["side"] as? Int, id)
                    XCTAssertEqual(forward.kind, .circle, id)
                    XCTAssertEqual(forward.forwarded, today["forwarded"] as? Bool, "\(id): forwarded")
                    if (today["forwarded"] as? Bool) == true {
                        XCTAssertEqual(forward.forwardId?.lowercased(), (today["forward"] as? String)?.lowercased(), id)
                    }
                default:
                    XCTFail("\(id): a kind of today this test does not know: \(today["kind"] ?? "nil")")
            }
        }
    }
}
