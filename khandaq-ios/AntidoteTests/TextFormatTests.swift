// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (X-6, docs/TEXT-FORMATTING.md, MSG-32): every case of tools/text-formatting/format_vectors.json, read from the
 repository, through TextFormat (the runs of each choice, the limits, the ink of a name, the tables of section 3.1); the
 formatting on the words of a bubble (BubbleView.showText) under each choice; the two choices of Settings > Chats; and
 where the app asks for it. iOS drew no mark and no quote line: a message bold on the computer showed its stars here.
 */
final class TextFormatTests: XCTestCase {
    private var suite: UserDefaults!
    private var savedDefaults = UserDefaults.standard

    override func setUp() {
        super.setUp()
        suite = UserDefaults(suiteName: "TextFormatTests")
        suite.removePersistentDomain(forName: "TextFormatTests")
        savedDefaults = ChatWordsLook.defaults
        ChatWordsLook.defaults = suite
    }

    override func tearDown() {
        ChatWordsLook.defaults = savedDefaults
        suite.removePersistentDomain(forName: "TextFormatTests")
        super.tearDown()
    }

    private static let repository = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()      // AntidoteTests
        .deletingLastPathComponent()      // khandaq-ios
        .deletingLastPathComponent()      // repository

    private func vectors() throws -> [String: Any] {
        let url = TextFormatTests.repository.appendingPathComponent("tools/text-formatting/format_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    private static let styleNames: [(String, TextFormat.Styles)] = [
        ("bold", .bold), ("italic", .italic), ("underline", .underline), ("strike", .strike), ("code", .code),
    ]

    // MARK: - The vectors

    func testEveryFormatCaseDrawsTheRunsOfTheContract() throws {
        let cases = try XCTUnwrap((try vectors()["cases"] as? [String: Any])?["format"] as? [[String: Any]])
        XCTAssertEqual(cases.count, 119)
        var failures: [String] = []
        var checks = 0
        for one in cases {
            let text = one["text"] as? String ?? ""
            var links: [NSRange] = []
            var hrefs: [String] = []
            for link in one["links"] as? [[Any]] ?? [] {
                let start = link[0] as? Int ?? 0
                links.append(NSRange(location: start, length: (link[1] as? Int ?? 0) - start))
                hrefs.append(link[2] as? String ?? "")
            }
            let mentions = (one["mentions"] as? [[Int]] ?? []).map { NSRange(location: $0[0], length: $0[1] - $0[0]) }
            for (key, mode) in [("off", TextFormat.Mode.off), ("keep", .keep), ("hide", .hide)] {
                checks += 1
                let expected = (one[key] as? [[String: Any]] ?? []).map { run in
                    describe(run["text"] as? String ?? "", styles: run["styles"] as? [String] ?? [],
                             link: run["link"] as? String, mention: run["mention"] as? Int,
                             quote: run["quote"] as? Bool ?? false)
                }
                let drawn = runs(TextFormat.shown(text, links: links, mentions: mentions, mode: mode), links: links,
                                 hrefs: hrefs, mentions: mentions)
                if drawn != expected {
                    failures.append("\(one["name"] ?? "") \(key): \(expected) but \(drawn)")
                }
            }
        }
        XCTAssertEqual(checks, 357)
        XCTAssertEqual(failures, [])
    }

    func testTheLimitsOfTheWordsAndOfABlock() throws {
        let doc = try vectors()
        let limits = try XCTUnwrap((doc["cases"] as? [String: Any])?["limits"] as? [[String: Any]])
        XCTAssertEqual(limits.count, 5)
        for limit in limits {
            let words = String(repeating: limit["unit"] as? String ?? "", count: limit["times"] as? Int ?? 0)
            let text = limit["fenced"] as? Bool == true ? "```" + words + "```" : words
            let formatted = TextFormat.shown(text, mode: .keep).styles.contains { !$0.isEmpty }
            XCTAssertEqual(formatted, limit["formatted"] as? Bool, "\(limit["name"] ?? "")")
        }
        XCTAssertEqual(doc["blockMax"] as? Int, TextFormat.blockMax)
        XCTAssertEqual(doc["wordsMax"] as? Int, TextFormat.wordsMax)
    }

    func testTheInkOfANameInAGroupAndInAChat() throws {
        let names = try XCTUnwrap((try vectors()["cases"] as? [String: Any])?["names"] as? [[String: Any]])
        XCTAssertEqual(names.count, 14)
        for name in names {
            let ink = TextFormat.nameInk(inGroup: name["chat"] as? String == "group",
                                         coloredNames: name["coloredNames"] as? Bool ?? true,
                                         nobody: name["author"] as? String == "nobody")
            XCTAssertEqual(ink.rawValue, name["ink"] as? String, "\(name["name"] ?? "")")
        }
    }

    func testTheTablesOfSection31AreThoseOfTheVectors() throws {
        let doc = try vectors()
        XCTAssertEqual(doc["whiteSpace"] as? [String], TextFormat.whiteSpace.map { String(format: "%04X", $0) })
        let after = try XCTUnwrap(doc["after"] as? [String: Any])
        let emoji = try XCTUnwrap(after["emoji"] as? [[String]])
        XCTAssertEqual(emoji.count, TextFormat.emojiRanges.count)
        for (index, range) in emoji.enumerated() {
            XCTAssertEqual(UInt32(range[0], radix: 16), TextFormat.emojiRanges[index].0)
            XCTAssertEqual(UInt32(range[1], radix: 16), TextFormat.emojiRanges[index].1)
        }
        XCTAssertEqual((after["keycapBases"] as? [String])?.joined(), TextFormat.keycapBases)
        let marks = try XCTUnwrap(doc["marks"] as? [[String: String]])
        XCTAssertEqual(marks.map { $0["sign"] ?? "" }, TextFormat.marks.map { $0.sign })
        XCTAssertEqual(doc["quoteSigns"] as? [String], [">", "\u{FF1E}"])
    }

    // MARK: - The bubble

    private let page = "https://example.com/page"
    private var words: String {
        return "say *hi* to `make` at " + page
    }

    private func bubble(_ text: String, formatted: Bool = true) -> NSAttributedString {
        let view = BubbleView()
        view.show(side: .own, runPlace: .alone, fill: .own)
        view.showText(text, formatted: formatted)
        return view.attributedText ?? NSAttributedString()
    }

    func testKeepTheMarksStylesEachSpanWithItsMarks() {
        ChatWordsLook.setTextFormatting(.keep)
        let shown = bubble(words)
        XCTAssertEqual(shown.string, words)
        let bold = (words as NSString).range(of: "*hi*")
        let font = shown.attribute(.font, at: bold.location + 1, effectiveRange: nil) as? UIFont
        XCTAssertEqual(font?.fontName, KQTypeScale.messageFont(ThemeAppearance.text, weight: 600).fontName)
        let code = (words as NSString).range(of: "make")
        XCTAssertEqual((shown.attribute(.font, at: code.location, effectiveRange: nil) as? UIFont)?.fontName, "IBMPlexMono")
        XCTAssertEqual(shown.attribute(.backgroundColor, at: code.location, effectiveRange: nil) as? UIColor,
                       AirBubbleFill.own.plate)
        XCTAssertNil(shown.attribute(.backgroundColor, at: 0, effectiveRange: nil))
    }

    func testHideTheMarksTakesThemOutAndTheLinkMovesWithTheWords() {
        ChatWordsLook.setTextFormatting(.hide)
        let shown = bubble(words)
        let drawn = "say hi to make at " + page
        XCTAssertEqual(shown.string, drawn)
        let link = (drawn as NSString).range(of: page)
        var range = NSRange()
        XCTAssertNotNil(shown.attribute(.link, at: link.location + 3, effectiveRange: &range))
        XCTAssertEqual(range, link, "the link of the words as typed, moved with them")
    }

    func testOffDrawsTheWordsAsTypedAndTheQuoteLines() {
        ChatWordsLook.setTextFormatting(.off)
        let text = "> a *quote*\nand *more*"
        let shown = bubble(text)
        XCTAssertEqual(shown.string, text)
        XCTAssertEqual(shown.attribute(.foregroundColor, at: 0, effectiveRange: nil) as? UIColor, AirBubbleFill.own.meta)
        let more = (text as NSString).range(of: "more")
        XCTAssertEqual(shown.attribute(.foregroundColor, at: more.location, effectiveRange: nil) as? UIColor,
                       AirBubbleFill.own.ink)
        XCTAssertEqual((shown.attribute(.font, at: more.location, effectiveRange: nil) as? UIFont)?.fontName,
                       KQTypeScale.messageFont(ThemeAppearance.text).fontName)
    }

    func testWordsNotAskedToBeFormattedAreDrawnAsTyped() {
        ChatWordsLook.setTextFormatting(.hide)
        XCTAssertEqual(bubble(words, formatted: false).string, words)
        XCTAssertEqual(bubble("> no quote", formatted: false).attribute(.foregroundColor, at: 0, effectiveRange: nil) as? UIColor,
                       AirBubbleFill.own.ink)
    }

    // MARK: - The choices

    func testTheChoicesAndTheirDefaults() {
        XCTAssertEqual(ChatWordsLook.textFormatting, .keep)
        XCTAssertTrue(ChatWordsLook.coloredNamesInGroups)
        var changes = 0
        ChatWordsLook.setTextFormatting(.off) { changes += 1 }
        ChatWordsLook.setTextFormatting(.off) { changes += 1 }
        XCTAssertEqual(changes, 1, "the same choice again changes nothing")
        XCTAssertEqual(suite.integer(forKey: "user-info/text-formatting"), 0)
        suite.set(7, forKey: "user-info/text-formatting")
        XCTAssertEqual(ChatWordsLook.textFormatting, .keep, "a value out of 0 to 2 is the default")
        ChatWordsLook.setColoredNamesInGroups(false) { changes += 1 }
        XCTAssertEqual(changes, 2)
        XCTAssertFalse(ChatWordsLook.coloredNamesInGroups)
    }

    func testColoredNamesOffDrawsAGroupsNamesInTheInk() {
        let tone = UIColor.blue
        XCTAssertEqual(AirBubbleFill.other.nameColor(tone: tone, inGroup: true), tone)
        ChatWordsLook.setColoredNamesInGroups(false)
        XCTAssertEqual(AirBubbleFill.other.nameColor(tone: tone, inGroup: true), AirBubbleFill.other.ink)
        XCTAssertEqual(AirBubbleFill.other.nameColor(tone: tone, inGroup: false), tone, "a chat with a person keeps its tones")
        XCTAssertEqual(AirBubbleFill.other.nameColor(tone: nil, inGroup: true), AirBubbleFill.other.meta)
    }

    func testTheAppAsksForItWhereTheContractSays() throws {
        let app = TextFormatTests.repository.appendingPathComponent("khandaq-ios/Antidote")
        func source(_ name: String) throws -> String {
            return try String(contentsOf: app.appendingPathComponent(name), encoding: .utf8)
        }
        XCTAssertTrue(try source("AirTranscriptCell.swift").contains("hiddenNote: entry.hiddenNote, formatted: true)"))
        // KHANDAQ (17.12.2026): the call that shows a caption, found by its start and asked for the formatting at its end,
        // so that an argument put between them (the search of a conversation, MSG-13, #1646) leaves it checked.
        let caption = try source("ChatGenericFileCell.swift").components(separatedBy: "\n")
            .filter { $0.contains("bubbleView.showText(shownCaption ?? \"\"") }
        XCTAssertEqual(caption.count, 1, "\(caption)")
        XCTAssertTrue(caption.allSatisfy { $0.hasSuffix("formatted: true)") }, "\(caption)")
        XCTAssertTrue(try source("ChatGroupController+Air.swift").contains("entry.inGroup = true"))
        XCTAssertTrue(try source("ChatBaseTextCell.swift").contains("inGroup: textModel.inGroup)"))
        XCTAssertTrue(try source("ChatGenericFileCell.swift").contains("inGroup: fileModel.inGroup)"))
        XCTAssertTrue(try source("ChatReplyQuoteView.swift").contains("nameLabel.textColor = fill.nameColor(tone: tone, inGroup: inGroup)"))
    }

    // MARK: - Runs

    private func runs(_ shown: TextFormat.Shown, links: [NSRange], hrefs: [String], mentions: [NSRange]) -> [String] {
        let units = Array(shown.text.utf16)
        var out: [String] = []
        var buffer: [UInt16] = []
        var current: (TextFormat.Styles, String?, Int?, Bool)?
        func flush() {
            if let run = current, !buffer.isEmpty {
                out.append(describe(String(decoding: buffer, as: UTF16.self),
                                    styles: TextFormatTests.styleNames.filter { run.0.contains($0.1) }.map { $0.0 },
                                    link: run.1, mention: run.2, quote: run.3))
            }
            buffer = []
        }
        for index in 0..<units.count where !shown.hidden[index] {
            let link = links.firstIndex { index >= $0.location && index < NSMaxRange($0) }.map { hrefs[$0] }
            let mention = mentions.firstIndex { index >= $0.location && index < NSMaxRange($0) }
            let key = (shown.styles[index], link, mention, shown.quote[index])
            if let run = current, run.0 != key.0 || run.1 != key.1 || run.2 != key.2 || run.3 != key.3 {
                flush()
            }
            current = key
            buffer.append(units[index])
        }
        flush()
        return out
    }

    private func describe(_ text: String, styles: [String], link: String?, mention: Int?, quote: Bool) -> String {
        return "[\(text)]\(styles.joined(separator: ","))" + (link.map { " L=\($0)" } ?? "")
            + (mention.map { " M=\($0)" } ?? "") + (quote ? " Q" : "")
    }
}
