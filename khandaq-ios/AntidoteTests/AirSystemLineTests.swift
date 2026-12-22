// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (owner, 30.11.2026, system rows): a line of a group's log that names a member is made from its template and
 the names objcTox kept with the row (OCTMessageText.groupSystemPayload), each name where its placeholder stands, in
 an isolate of its own, opening that member by the key the row kept; and it is drawn on a service plate, the name in the
 member's tone a step bolder, two lines at most with an ellipsis inside a long name, close to the line next to it.
 */
final class AirSystemLineTests: XCTestCase {
    private let amina = String(repeating: "A1", count: 32)
    private let bilal = String(repeating: "B2", count: 32)
    private let you = String(repeating: "5E", count: 32)
    private let namedLines = ["group_system_peer_joined", "group_system_peer_left", "group_system_peer_kicked", "group_system_peer_renamed",
                              "group_system_peer_changed_photo", "group_system_peer_removed_photo",
                              // GRP-31 (docs/GROUP-HIDDEN-LIST.md rule 26): the member list hidden and shown.
                              "group_system_peer_hid_list", "group_system_peer_showed_list"]

    // MARK: - The name where its placeholder stands

    /// Every line that names a member, in every language of the app: the name stands where the template's placeholder
    /// does (in Arabic in the middle of "تمت إزالة %@ من المجموعة"), the words around it are the template's, and the
    /// line without its isolates is the row's words as objcTox stored them.
    func testEveryLineThatNamesAMemberHasTheNameWhereItsPlaceholderStandsInEveryLanguage() throws {
        for language in ["en", "ru", "ar", "zh"] {
            let bundle = try lproj(language)
            for key in namedLines {
                let template = try XCTUnwrap(AirSystemLine.template(forKey: key, in: bundle), "\(key) in \(language)")
                let stored = String(format: template, "Amina")
                let line = AirSystemLine.make(text: stored, payload: payload(key, [("Amina", amina)]), bundle: bundle)
                let name = try XCTUnwrap(line.names.first, "\(key) in \(language)")
                XCTAssertEqual(line.names.count, 1)
                XCTAssertEqual(name.name, "Amina")
                XCTAssertEqual(name.key, amina)

                let text = line.text as NSString
                let placeholder = (template as NSString).range(of: "%@")
                XCTAssertEqual(text.substring(with: name.range), "\u{2068}Amina\u{2069}", "\(key) in \(language)")
                XCTAssertEqual(text.substring(to: name.range.location), (template as NSString).substring(to: placeholder.location))
                XCTAssertEqual(text.substring(from: NSMaxRange(name.range)), (template as NSString).substring(from: NSMaxRange(placeholder)))
                XCTAssertEqual(line.spokenText, stored, "\(key) in \(language)")
                XCTAssertEqual(line.rightToLeft, language == "ar", "\(key) in \(language)")
            }
        }
        let kicked = AirSystemLine.make(text: "", payload: payload("group_system_peer_kicked", [("Amina", amina)]), bundle: try lproj("ar"))
        XCTAssertGreaterThan(kicked.names.first?.range.location ?? 0, 0, "the Arabic name stands in the middle of its line")
    }

    /// A line of two names, its arguments in either order, as a translation may put them, in the four languages.
    func testTwoNamesStandWhereTheirPlaceholdersStandInEitherOrder() throws {
        let members = [member("Amina", amina), member("Bilal", bilal)]
        let cases: [(template: String, keys: [String], spoken: String, rightToLeft: Bool)] = [
            ("%1$@ added %2$@", [amina, bilal], "Amina added Bilal", false),
            ("%2$@ was added by %1$@", [bilal, amina], "Bilal was added by Amina", false),
            ("%1$@ добавил(а) %2$@", [amina, bilal], "Amina добавил(а) Bilal", false),
            ("أضاف %1$@ العضو %2$@", [amina, bilal], "أضاف Amina العضو Bilal", true),
            ("%2$@ 被 %1$@ 移出了群组", [bilal, amina], "Bilal 被 Amina 移出了群组", false),
            ("%@ added %@", [amina, bilal], "Amina added Bilal", false),
        ]
        for item in cases {
            let line = try XCTUnwrap(AirSystemLine.make(template: item.template, members: members), item.template)
            XCTAssertEqual(line.names.map { $0.key }, item.keys, item.template)
            XCTAssertEqual(line.spokenText, item.spoken, item.template)
            XCTAssertEqual(line.rightToLeft, item.rightToLeft, item.template)
            for name in line.names {
                XCTAssertEqual((line.text as NSString).substring(with: name.range), AirSystemLine.insertedName(name.name), item.template)
            }
            if line.names.count == 2 {
                XCTAssertLessThan(NSMaxRange(line.names[0].range), line.names[1].range.location, item.template)
            }
        }
    }

    /// Two members of one name are two names of their own keys, and a member whose name is a word of the line is where
    /// the placeholder is, not where the word is.
    func testTwoMembersOfOneNameAndANameThatIsAWordOfTheLineStayApart() throws {
        let twins = try XCTUnwrap(AirSystemLine.make(template: "%1$@ added %2$@", members: [member("Amina", amina), member("Amina", bilal)]))
        XCTAssertEqual(twins.names.map { $0.key }, [amina, bilal])
        if twins.names.count == 2 {
            XCTAssertNotEqual(twins.names[0].range, twins.names[1].range)
        }

        let english = AirSystemLine.make(text: "", payload: payload("group_system_peer_joined", [("joined", amina)]), bundle: try lproj("en"))
        XCTAssertEqual(english.names.first?.range.location, 0)
        XCTAssertEqual(english.spokenText, "joined joined the group")

        let arabic = AirSystemLine.make(text: "", payload: payload("group_system_peer_kicked", [("المجموعة", amina)]), bundle: try lproj("ar"))
        let name = try XCTUnwrap(arabic.names.first)
        let template = try XCTUnwrap(AirSystemLine.template(forKey: "group_system_peer_kicked", in: try lproj("ar"))) as NSString
        XCTAssertEqual(name.range.location, template.range(of: "%@").location, "the name was looked for among the words")
    }

    /// A template with any conversion but %@, a placeholder without a member or a member without a placeholder is no
    /// line of names; %% is a percent sign.
    func testATemplateThatDoesNotFitItsMembersIsNoLineOfNames() {
        let one = [member("Amina", amina)]
        XCTAssertNil(AirSystemLine.make(template: "%d joined", members: one))
        XCTAssertNil(AirSystemLine.make(template: "%@ and %@", members: one))
        XCTAssertNil(AirSystemLine.make(template: "Group created", members: one))
        XCTAssertNil(AirSystemLine.make(template: "%2$@ joined", members: one))
        XCTAssertNil(AirSystemLine.make(template: "%0$@ joined", members: one))
        XCTAssertNil(AirSystemLine.make(template: "%1234$@ joined", members: one))
        XCTAssertNil(AirSystemLine.make(template: "%@ joined 100%", members: one))
        XCTAssertNil(AirSystemLine.make(template: "%@ joined", members: one + [member("Bilal", bilal)]))
        XCTAssertEqual(AirSystemLine.make(template: "%@ is 100%% in", members: one)?.spokenText, "Amina is 100% in")
        XCTAssertEqual(AirSystemLine.make(template: "%1$@ and %1$@", members: one)?.names.count, 2)
    }

    // MARK: - What a row kept

    /// A row without what it is made of, or with anything this build cannot read whole, is its words: no name in it
    /// opens anybody, and it goes by its first letter, as before.
    func testARowWithoutWhatItIsMadeOfIsItsWordsAndNamesNobody() throws {
        let english = try lproj("en")
        let stored = "Amina joined the group"
        let unreadable: [String?] = [
            nil,
            "",
            "Amina",
            "{}",
            #"{"v":2,"format":"group_system_peer_joined","names":[{"name":"Amina","key":"\#(amina)"}]}"#,
            #"{"v":1,"format":"air_group_author_not_here_format","names":[{"name":"Amina","key":"\#(amina)"}]}"#,
            #"{"v":1,"format":"group_system_nothing_like_it","names":[{"name":"Amina","key":"\#(amina)"}]}"#,
            #"{"v":1,"format":"group_system_peer_joined","names":[]}"#,
            #"{"v":1,"format":"group_system_peer_joined","names":[{"name":""}]}"#,
            #"{"v":1,"format":"group_system_peer_joined","names":[{"name":"Amina"},{"name":"Bilal"}]}"#,
            #"{"v":1,"format":"group_system_group_created","names":[{"name":"Amina","key":"\#(amina)"}]}"#,
        ]
        for payload in unreadable {
            let line = AirSystemLine.make(text: stored, payload: payload, bundle: english)
            XCTAssertEqual(line, AirSystemLine.plain(stored), payload ?? "nil")
            XCTAssertTrue(line.names.isEmpty)
            XCTAssertNil(line.rightToLeft)
            XCTAssertEqual(line.spokenText, stored)
        }
    }

    /// A key is 64 hex digits in upper case or none: a name whose key is anything else is words of the line.
    func testAKeyThatIsNoKeyIsKeptEmptyAndALowerCaseKeyInUpperCase() throws {
        let english = try lproj("en")
        let keys: [(String?, String)] = [
            (amina.lowercased(), amina),
            (nil, ""),
            ("", ""),
            (String(amina.dropLast()), ""),
            (amina + "0", ""),
            (String(amina.dropLast()) + "G", ""),
            (" " + String(amina.dropLast()), ""),
        ]
        for (raw, kept) in keys {
            let entry: [String: String] = raw.map { ["name": "Amina", "key": $0] } ?? ["name": "Amina"]
            let json = try JSONSerialization.data(withJSONObject: ["v": 1, "format": "group_system_peer_joined", "names": [entry]])
            let line = AirSystemLine.make(text: "", payload: String(data: json, encoding: .utf8), bundle: english)
            XCTAssertEqual(line.names.first?.key, kept, raw ?? "nil")
            let style = AirSystemLineNameStyle.of(try XCTUnwrap(line.names.first), selfKey: you)
            XCTAssertEqual(style.opens, !kept.isEmpty, raw ?? "nil")
        }
    }

    /// What objcTox keeps with a row: the template, the names in the order of its arguments, each with its key in upper
    /// case or none; nothing without a template or a name.
    func testObjcToxKeepsTheTemplateAndEachNameWithItsKey() throws {
        let kept = try XCTUnwrap(OCTSubmanagerGroupsImpl.groupSystemPayload(withFormatKey: "group_system_peer_joined",
                                                                             names: ["Amina", "<b>Bilal</b>"],
                                                                             publicKeys: [amina.lowercased(), "not a key"]))
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(kept.utf8)) as? [String: Any])
        XCTAssertEqual(json["v"] as? Int, 1)
        XCTAssertEqual(json["format"] as? String, "group_system_peer_joined")
        let names = try XCTUnwrap(json["names"] as? [[String: String]])
        XCTAssertEqual(names, [["name": "Amina", "key": amina], ["name": "<b>Bilal</b>", "key": ""]])

        XCTAssertNil(OCTSubmanagerGroupsImpl.groupSystemPayload(withFormatKey: "", names: ["Amina"], publicKeys: [amina]))
        XCTAssertNil(OCTSubmanagerGroupsImpl.groupSystemPayload(withFormatKey: "group_system_peer_joined", names: [], publicKeys: []))
        XCTAssertNil(OCTSubmanagerGroupsImpl.groupSystemPayload(withFormatKey: "group_system_peer_joined", names: ["Amina"], publicKeys: []))
        XCTAssertNil(OCTSubmanagerGroupsImpl.groupSystemPayload(withFormatKey: "group_system_peer_joined", names: [""], publicKeys: [amina]))

        // And the app reads it back; two names for a template of one are no line of names.
        XCTAssertTrue(AirSystemLine.make(text: "", payload: kept, bundle: try lproj("en")).names.isEmpty)
        let single = try XCTUnwrap(OCTSubmanagerGroupsImpl.groupSystemPayload(withFormatKey: "group_system_peer_left",
                                                                               names: ["Amina"], publicKeys: [amina]))
        XCTAssertEqual(AirSystemLine.make(text: "", payload: single, bundle: try lproj("en")).names.first?.key, amina)
    }

    // MARK: - The name is words

    /// A member named with a line break, markup, a right-to-left override and the markup of a Khandaq message (NAMES.md
    /// §5, §6): the name is shown cleaned (sanitize_incoming_name: words and single spaces), the line is one line, the
    /// override is gone, and the words after the name stand in their order, left to right.
    func testAHostileNameIsOneLineOfWordsAndTheWordsAfterItKeepTheirOrder() throws {
        let english = try lproj("en")
        let raw = "Amina\n<b>B</b>\u{202E}[KQ|1|AAAA|0|Admin]"
        let line = AirSystemLine.make(text: "", payload: payload("group_system_peer_joined", [(raw, amina)]), bundle: english)
        let name = try XCTUnwrap(line.names.first)
        XCTAssertEqual(name.name, "Amina b B b KQ 1 AAAA 0 Admin")
        XCTAssertEqual(name.key, amina)
        XCTAssertEqual(line.text, "\u{2068}Amina b B b KQ 1 AAAA 0 Admin\u{2069} joined the group")
        XCTAssertFalse(line.text.unicodeScalars.contains { CharacterSet.newlines.contains($0) || (0x202A...0x202E).contains($0.value) })

        let text = AirSystemLineLayout.attributed(line, styles: [.member(tone: 0)])
        XCTAssertEqual(text.string, line.text)
        text.enumerateAttributes(in: NSRange(location: 0, length: text.length), options: []) { attributes, _, _ in
            XCTAssertEqual(Set(attributes.keys), [.font, .foregroundColor, .paragraphStyle], "the line was read as markup")
        }
        XCTAssertEqual(AirSystemLineLayout.lineCount(text, width: 1000), 1)
        // Drawn, "joined" stands left of "group": the override in the name did not turn the words after it.
        let stack = AirSystemLineLayout.Stack(text, width: 1000)
        let words = line.text as NSString
        let joined = try XCTUnwrap(stack.rects(of: words.range(of: "joined")).first)
        let group = try XCTUnwrap(stack.rects(of: words.range(of: "group")).first)
        XCTAssertLessThan(joined.maxX, group.minX)
        let mark = try XCTUnwrap(stack.rects(of: words.range(of: "Admin")).first)
        XCTAssertLessThan(mark.maxX, joined.minX, "the name does not stand before the words after it")
    }

    /// Markup and direction marks in a name: the name is shown cleaned (NAMES.md §5), inside its isolate; nothing reads
    /// the markup, the controls are dropped, nothing in the name ends the isolate early, and the words after the name are
    /// the template's.
    func testMarkupAndDirectionMarksInANameAreWordsInsideItsIsolate() throws {
        let english = try lproj("en")
        let names: [(raw: String, shown: String)] = [
            ("<b>Amina</b>", "b Amina b"),
            ("<script>alert(1)</script>", "script alert 1 script"),
            ("Amina\u{202E}txt.exe", "Aminatxt exe"),
            ("**Amina** [x](https://example.org)", "Amina x https example org"),
            ("Amina\u{2069} tail", "Amina tail"),
            ("\u{2067}Amina\u{200F}", "Amina"),
            ("&lt;Amina&gt;", "lt Amina gt"),
            ("khandaq-location:41.0082,28.9784", "khandaq-location 41 0082 28 9784"),
            ("  Amina\r\n\tB\u{2028}C\u{0}  ", "Amina B C"),
        ]
        for (raw, shown) in names {
            let line = AirSystemLine.make(text: "", payload: payload("group_system_peer_joined", [(raw, amina)]), bundle: english)
            let name = try XCTUnwrap(line.names.first, raw)
            XCTAssertEqual(name.name, shown, raw)
            let inserted = (line.text as NSString).substring(with: name.range)
            XCTAssertEqual(inserted, "\u{2068}" + shown + "\u{2069}", raw)
            XCTAssertTrue(closesOnlyAtItsEnd(inserted), "\(raw): the isolate around the name closes before its end")
            XCTAssertEqual((line.text as NSString).substring(from: NSMaxRange(name.range)), " joined the group", raw)

            let text = AirSystemLineLayout.attributed(line, styles: [.member(tone: 0)])
            XCTAssertEqual(text.string, line.text, raw)
            text.enumerateAttributes(in: NSRange(location: 0, length: text.length), options: []) { attributes, _, _ in
                XCTAssertEqual(Set(attributes.keys), [.font, .foregroundColor, .paragraphStyle], raw)
            }
        }
        XCTAssertEqual(AirSystemLine.insertedName("Amina"), "\u{2068}Amina\u{2069}")
        XCTAssertEqual(AirSystemLine.insertedName("a\u{2069}b"), "\u{2068}ab\u{2069}")
        XCTAssertEqual(AirSystemLine.insertedName("\u{2067}x"), "\u{2068}x\u{2069}")
        XCTAssertEqual(AirSystemLine.insertedName("<script>"), "\u{2068}<script>\u{2069}")
        XCTAssertEqual(AirSystemLine.insertedName("Amina\nB"), "\u{2068}Amina B\u{2069}")
        // A name that is nothing once cleaned: the label of the key; without a key, the row is drawn from its words.
        let blank = AirSystemLine.make(text: "Peer 4 joined the group", payload: payload("group_system_peer_joined", [("\u{202E}\n", amina)]), bundle: english)
        XCTAssertEqual(blank.names.first?.name, "Member #A1A1A1")
        XCTAssertEqual(blank.text, "\u{2068}Member #A1A1A1\u{2069} joined the group")
        let keyless = AirSystemLine.make(text: "Peer 4 joined the group", payload: payload("group_system_peer_joined", [("\u{202E}\n", "")]), bundle: english)
        XCTAssertEqual(keyless, AirSystemLine.plain("Peer 4 joined the group"))
    }

    /// KHANDAQ (names, docs/NAMES.md §5): the raw name objcTox keeps with a row is shown cleaned, the stand-in "Peer N"
    /// objcTox writes for a member toxcore has no name for and an empty name are the label of the key, in the line's
    /// language; and the line holds one isolate around each name, no more.
    func testARowKeptByObjcToxWithAHostileRawNameShowsItCleanedAndAStandInIsTheLabelOfTheKey() throws {
        let raw = "<img src=x onerror=alert(1)>\u{202E}Bilal\u{200B}_2026\nAdmin"
        let kept = try XCTUnwrap(OCTSubmanagerGroupsImpl.groupSystemPayload(withFormatKey: "group_system_peer_joined",
                                                                             names: [raw], publicKeys: [bilal.lowercased()]))
        XCTAssertTrue(kept.contains("onerror"), "objcTox keeps the name as it came")
        let line = AirSystemLine.make(text: "", payload: kept, bundle: try lproj("en"))
        let name = try XCTUnwrap(line.names.first)
        XCTAssertEqual(name.name, KhandaqNames.sanitizeIncomingName(raw))
        XCTAssertEqual(name.name, "img src x onerror alert 1 Bilal 2026 Admin")
        XCTAssertEqual(name.key, bilal)
        XCTAssertEqual(line.text, "\u{2068}img src x onerror alert 1 Bilal 2026 Admin\u{2069} joined the group")
        XCTAssertEqual(line.text.unicodeScalars.filter { $0.value == 0x2068 }.count, 1, "the name was isolated twice")
        XCTAssertEqual(line.spokenText, "img src x onerror alert 1 Bilal 2026 Admin joined the group")

        for language in ["en", "ru", "ar", "zh"] {
            // KHANDAQ (task 25): as a screen shows it, "#A1B2C3" isolated in Arabic.
            let label = KhandaqNames.shownFallbackLabel(publicKey: bilal, role: .member, language: language)
            for stand in ["Peer 7", "", "\u{200B}"] {
                let made = AirSystemLine.make(text: "Peer 7 joined the group",
                                              payload: payload("group_system_peer_left", [(stand, bilal)]), bundle: try lproj(language))
                XCTAssertEqual(made.names.first?.name, label, "\(stand.debugDescription) in \(language)")
                XCTAssertEqual(made.names.first?.key, bilal)
                XCTAssertFalse(made.text.contains("Peer"), "\(stand.debugDescription) in \(language)")
            }
        }
        XCTAssertEqual(AirSystemLine.shownName("Peer 7", key: ""), "", "a stand-in of no key is no name")
        XCTAssertEqual(AirSystemLine.shownName("Bilal 7", key: ""), "Bilal 7")
    }

    /// An older row keeps the name as it came in its words: it is drawn on one line, without direction controls or
    /// control characters, and still names nobody.
    func testAnOlderRowIsOneLineWithoutDirectionControls() {
        let line = AirSystemLine.plain("Amina\n<b>B</b>\u{202E}[KQ|1|AAAA|0|Admin] joined the group\n")
        XCTAssertEqual(line.text, "Amina <b>B</b>[KQ|1|AAAA|0|Admin] joined the group")
        XCTAssertTrue(line.names.isEmpty)
        XCTAssertNil(line.rightToLeft)
        XCTAssertEqual(AirSystemLine.plain("Group created").text, "Group created")
        XCTAssertEqual(AirSystemLine.plain("\u{2068}أمينة\u{2069} انضم إلى المجموعة").text, "أمينة انضم إلى المجموعة")
    }

    // MARK: - Who a name opens

    /// Another member's name opens them, in their tone (the tone of their name over their entries); yours is in the tone
    /// of "You" and opens nothing, as your own name there; a name without a key is words of the line.
    func testANameOpensItsMemberByTheKeyAloneYoursAndOneWithoutAKeyOpenNobody() {
        let range = NSRange(location: 0, length: 7)
        let theirs = AirSystemLineNameStyle.of(.init(range: range, name: "Amina", key: amina), selfKey: you)
        XCTAssertEqual(theirs, .member(tone: AirTone.index(for: amina)))
        XCTAssertTrue(theirs.opens)
        XCTAssertEqual(AirSystemLineNameStyle.of(.init(range: range, name: "Amina", key: amina), selfKey: nil), .member(tone: AirTone.index(for: amina)))
        let yours = AirSystemLineNameStyle.of(.init(range: range, name: "AZ", key: you), selfKey: you.lowercased())
        XCTAssertEqual(yours, .you)
        XCTAssertFalse(yours.opens)
        let unknown = AirSystemLineNameStyle.of(.init(range: range, name: "Amina", key: ""), selfKey: you)
        XCTAssertEqual(unknown, .plain)
        XCTAssertFalse(unknown.opens)
        XCTAssertEqual(AirSystemLineMetrics.ink(.you), AirTone.you)
        XCTAssertEqual(AirSystemLineMetrics.ink(.plain), KQColor.ink2)
        XCTAssertEqual(AirSystemLineMetrics.ink(.member(tone: 3)), AirTone.color(at: 3))
    }

    /// A tap on a name that opens a member opens that member; beside it, it is the log's.
    func testATapOnTheNameOpensItsMemberAndATapBesideItIsTheLogs() throws {
        var opened: [String] = []
        let cell = try cellOf(payload("group_system_peer_joined", [("Amina", amina)])) { opened.append($0.key) }
        let name = try XCTUnwrap(cell.lineView.rects(ofName: 0).first)
        let onName = cell.lineView.convert(CGPoint(x: name.midX, y: name.midY), to: cell)
        let onWords = cell.lineView.convert(CGPoint(x: name.maxX + 40, y: name.midY), to: cell)
        XCTAssertEqual(cell.openingName(at: onName), 0)
        XCTAssertNil(cell.openingName(at: onWords), "the words after the name open the member")
        XCTAssertTrue(cell.open(nameAt: 0))
        XCTAssertEqual(opened, [amina])

        cell.setEditing(true, animated: false)
        XCTAssertFalse(cell.open(nameAt: 0), "a name opened while the log selects messages")
        XCTAssertEqual(opened, [amina])
    }

    /// An older row, a line that names you and one whose key was not kept have no button, and say their words alone.
    func testAnOlderRowYourNameAndANameWithoutAKeyAreNoButtons() throws {
        var opened = 0
        let rows: [String?] = [
            nil,
            payload("group_system_peer_renamed", [("AZ", you)]),
            payload("group_system_peer_joined", [("Amina", "")]),
        ]
        for row in rows {
            let cell = try cellOf(row, text: "Amina joined the group") { _ in opened += 1 }
            XCTAssertTrue(cell.openingNames.isEmpty, row ?? "nil")
            XCTAssertTrue(cell.isAccessibilityElement, row ?? "nil")
            XCTAssertNil(cell.accessibilityElements, row ?? "nil")
            XCTAssertFalse(cell.open(nameAt: 0), row ?? "nil")
            let middle = CGPoint(x: cell.bounds.midX, y: cell.bounds.midY)
            XCTAssertNil(cell.openingName(at: middle), row ?? "nil")
        }
        XCTAssertEqual(opened, 0)
    }

    /// VoiceOver has the line, then a button for each name that opens a member: "Open menu for Amina".
    func testVoiceOverHasTheLineAndAButtonForEachName() throws {
        var opened: [String] = []
        let line = try XCTUnwrap(AirSystemLine.make(template: "%1$@ added %2$@", members: [member("Amina", amina), member("Bilal", bilal)]))
        let cell = AirSystemLineCell(style: .default, reuseIdentifier: nil)
        cell.show(line, selfKey: you, insets: AirSystemLineMetrics.insets(systemAbove: false, systemBelow: false)) { name, _, _ in
            opened.append(name.key)
        }
        layOut(cell)
        XCTAssertFalse(cell.isAccessibilityElement)
        let elements = try XCTUnwrap(cell.accessibilityElements as? [UIAccessibilityElement])
        XCTAssertEqual(elements.count, 3)
        XCTAssertEqual(elements[0].accessibilityLabel, "Amina added Bilal")
        XCTAssertEqual(elements[1].accessibilityLabel,
                       String(localized: "air_system_line_open_member_format", NameDisplay.isolate("Amina")))
        XCTAssertEqual(elements[2].accessibilityLabel,
                       String(localized: "air_system_line_open_member_format", NameDisplay.isolate("Bilal")))
        XCTAssertEqual(elements[1].accessibilityTraits, UIAccessibilityTraitButton)
        XCTAssertTrue(elements[2].accessibilityActivate())
        XCTAssertTrue(elements[1].accessibilityActivate())
        XCTAssertEqual(opened, [bilal, amina])
        // The buttons are kept while the row is the same, so VoiceOver keeps its place.
        let again = try XCTUnwrap(cell.accessibilityElements as? [UIAccessibilityElement])
        XCTAssertTrue(again[1] === elements[1])

        let expected = ["en": "Open menu for Amina", "ru": "Открыть меню: Amina", "ar": "فتح القائمة: Amina", "zh": "打开菜单：Amina"]
        for (language, label) in expected {
            let format = try lproj(language).localizedString(forKey: "air_system_line_open_member_format", value: nil, table: nil)
            XCTAssertEqual(String(format: format, "Amina"), label, language)
        }
    }

    // MARK: - The look

    /// The words are in the caption type (owner, 01.12.2026, bubbles), a name in the same size a step bolder.
    func testTheWordsAreInTheCaptionTypeAndANameAStepBolder() {
        let words = AirSystemLineMetrics.font()
        let name = AirSystemLineMetrics.nameFont()
        XCTAssertEqual(words.pointSize, KQFont.font(.caption).pointSize)
        XCTAssertEqual(name.pointSize, words.pointSize)
        XCTAssertNotEqual(name.fontName, words.fontName)
        XCTAssertEqual(AirSystemLineMetrics.maximumLines(.large), 2)
        XCTAssertEqual(AirSystemLineMetrics.maximumLines(.extraExtraExtraLarge), 2)
        XCTAssertEqual(AirSystemLineMetrics.maximumLines(.accessibilityLarge), 0)
    }

    /// A line stands 10 points from a bubble, as two runs do; two lines in a row stand 4 points apart (redesign v2,
    /// `spacing.between` and `spacing.related`; they were 8 and 2).
    func testALineStandsCloseToAnotherAndAsFarFromABubbleAsTwoRunsDo() {
        let alone = AirSystemLineMetrics.insets(systemAbove: false, systemBelow: false)
        XCTAssertEqual(alone.top + AirBubbleMetrics.rowInsets(.alone).bottom, 10)
        XCTAssertEqual(alone.bottom + AirBubbleMetrics.rowInsets(.alone).top, 10)
        let between = AirSystemLineMetrics.insets(systemAbove: true, systemBelow: true)
        XCTAssertEqual(between.top + between.bottom, 4)
        let first = AirSystemLineMetrics.insets(systemAbove: false, systemBelow: true)
        XCTAssertEqual(first.top, alone.top)
        XCTAssertEqual(first.bottom, between.bottom)
    }

    /// The plate is around its words: as wide as their longest line and its paddings, never wider than a bubble may be,
    /// in the middle of the log.
    func testTheLineStandsOnAPlateAroundItsWords() throws {
        let cell = try cellOf(payload("group_system_peer_joined", [("Amina", amina)])) { _ in }
        let plate = cell.lineView.frame
        XCTAssertEqual(cell.lineView.backgroundColor, KQColor.servicePlate)
        XCTAssertEqual(plate.midX, cell.contentView.bounds.midX, accuracy: 0.5)
        XCTAssertLessThanOrEqual(plate.width, AirServicePlate.widest(logWidth: 390))
        let words = AirSystemLineLayout.attributed(cell.lineView.line, styles: cell.lineView.styles)
        let size = words.boundingRect(with: CGSize(width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude),
                                      options: [.usesLineFragmentOrigin], context: nil).size
        XCTAssertEqual(plate.width, size.width + 2 * AirServicePlate.paddingX, accuracy: 1.5)
        XCTAssertEqual(cell.lineView.layer.cornerRadius, min(KQRadius.bubble, plate.height / 2))

        let long = AirSystemLine.plain(String(repeating: "Bilal joined the group ", count: 6))
        let wrapped = AirSystemLineCell(style: .default, reuseIdentifier: nil)
        wrapped.show(long, selfKey: you, insets: AirSystemLineMetrics.insets(systemAbove: false, systemBelow: false)) { _, _, _ in }
        layOut(wrapped)
        XCTAssertLessThanOrEqual(wrapped.lineView.frame.width, AirServicePlate.widest(logWidth: 390))
        XCTAssertGreaterThan(wrapped.lineView.frame.height, plate.height, "a long line is cut")
    }

    /// The words and every name read at AA (4.5:1) on the service plate in both themes.
    func testTheWordsAndEveryNameReadAtAAOnThePlateInBothThemes() {
        let inks = [AirSystemLineMetrics.ink, AirSystemLineMetrics.ink(.you)] + (0..<AirTone.colors.count).map { AirSystemLineMetrics.ink(.member(tone: $0)) }
        for style in [UIUserInterfaceStyle.light, .dark] {
            let traits = UITraitCollection(userInterfaceStyle: style)
            let ground = KQColor.servicePlate.resolvedColor(with: traits)
            for ink in inks {
                XCTAssertGreaterThanOrEqual(contrast(ink.resolvedColor(with: traits), ground), 4.5, "\(ink) in \(style.rawValue)")
            }
        }
    }

    /// A line too long for two lines has its long name cut inside the name, as little as it takes; the end of the line
    /// stays, and VoiceOver and the member's sheet have the whole name. An older row is never cut.
    func testALongNameIsCutInsideItselfAndTheLineKeepsItsEnd() throws {
        // In letters and spaces only and under 64 code points, so it is shown as it is (NAMES.md §5).
        let long = "Abdurrahman ibn Abdullah al Harithi of the Old City Library"
        let line = AirSystemLine.make(text: "", payload: payload("group_system_peer_joined", [(long, amina)]), bundle: try lproj("en"))
        let styles: [AirSystemLineNameStyle] = [.member(tone: 1)]
        let width: CGFloat = 200
        let whole = AirSystemLineLayout.attributed(line, styles: styles)
        XCTAssertGreaterThan(AirSystemLineLayout.lineCount(whole, width: width), 2, "the name fits whole: make it longer")

        let fitted = AirSystemLineLayout.fit(line, styles: styles, width: width, maximumLines: 2)
        XCTAssertLessThanOrEqual(AirSystemLineLayout.lineCount(fitted.text, width: width), 2)
        XCTAssertTrue(fitted.line.text.hasSuffix(" joined the group"))
        let name = try XCTUnwrap(fitted.line.names.first, "the line names nobody")
        let shown = (fitted.line.text as NSString).substring(with: name.range)
        XCTAssertTrue(shown.hasSuffix("\u{2026}\u{2069}"), shown)
        XCTAssertEqual(name.name, long)
        XCTAssertEqual(name.key, amina)
        XCTAssertTrue(fitted.line.spokenText.contains(long))
        // As little as it takes: the longest cut that fits.
        let longest = (1..<long.count).last { limit in
            AirSystemLineLayout.lineCount(AirSystemLineLayout.attributed(line.shortened(toCharacters: limit), styles: styles), width: width) <= 2
        }
        XCTAssertEqual(fitted.line.text, line.shortened(toCharacters: try XCTUnwrap(longest)).text)

        // A name longer than a name may be is shown cut to 64 code points by the cleaning, before any fitting.
        let longer = long + " Reading Circle and Study Group of Tuesdays"
        let overLimit = AirSystemLine.make(text: "", payload: payload("group_system_peer_joined", [(longer, amina)]), bundle: try lproj("en"))
        XCTAssertEqual(overLimit.names.first?.name, String(longer.prefix(64)).trimmingCharacters(in: .whitespaces))

        let short = AirSystemLine.make(text: "", payload: payload("group_system_peer_joined", [("Amina", amina)]), bundle: try lproj("en"))
        XCTAssertEqual(AirSystemLineLayout.fit(short, styles: styles, width: width, maximumLines: 2).line, short)
        XCTAssertEqual(AirSystemLineLayout.fit(line, styles: styles, width: width, maximumLines: 0).line, line)

        let older = AirSystemLine.plain(long + " joined the group")
        XCTAssertEqual(AirSystemLineLayout.fit(older, styles: [], width: width, maximumLines: 2).text.string, older.text)
    }

    // MARK: - In a table

    /// KHANDAQ (22.12.2026, found on the screen of a new group): in a real table a line is as tall as its plate in the
    /// width its row gets, with the room of its neighbours, and holds the plate whole, as the row of a bubble does
    /// (AirBubbleTableTests): in a log whose rows were laid out before it had its width, in Select and after it, on a phone
    /// on its side and on a narrow and a wide one, from one end of the log to the other. Measured in the width its content
    /// view had last, the newest line of a new group, in two lines, had the height of one, and the field cut its plate.
    func testALineIsAsTallAsItsPlateInTheWidthItsRowGets() throws {
        // Lines of one, two and many lines of words: a few points more or less of width move the words of a long one.
        let words = ["Your default timer applies here: your messages in this group are deleted 1 week after they are sent.",
                     "Your messages in this group are deleted 1 day after they are sent.",
                     "Bilal joined the group",
                     (1...40).map { "word\($0)" }.joined(separator: " "),
                     "You turned off auto-delete for your messages in this group.",
                     (1...25).map { "line\($0)" }.joined(separator: " "),
                     (1...60).map { "plate\($0)" }.joined(separator: " ")]
        let host = LineTableHost(log: LineLog(lines: (0..<42).map { AirSystemLine.plain(words[$0 % words.count]) }))
        host.loadViewIfNeeded()
        let table = host.tableView
        // As a screen may lay its log out before its own layout gives the log its width.
        table.bounds.size = CGSize(width: 0, height: 956)
        table.layoutIfNeeded()

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first, "the app has no scene")
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 440, height: 956)
        window.rootViewController = host
        window.isHidden = false
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }
        window.layoutIfNeeded()
        checkLines(table, "440 wide, laid out with no width first")
        let oneLine = AirSystemLineView()
        oneLine.show(AirSystemLine.plain("Off"), styles: [])
        let oneLineHeight = oneLine.plateSize(widest: AirServicePlate.widest(logWidth: 440)).height
        XCTAssertTrue(table.visibleCells.contains { ($0 as? AirSystemLineCell)?.lineView.frame.height ?? 0 > oneLineHeight },
                      "no line on the screen takes two lines: nothing of them is checked")

        table.airSetEditing(true, animated: false)
        table.layoutIfNeeded()
        checkLines(table, "Select")
        table.reloadData()
        checkLines(table, "Select, loaded anew")
        table.airSetEditing(false, animated: false)
        table.layoutIfNeeded()
        checkLines(table, "after Select")

        // A phone on its side, with its notch, a narrow phone and a wide one.
        for (size, notch) in [(CGSize(width: 956, height: 440), CGFloat(62)), (CGSize(width: 320, height: 568), 0),
                              (CGSize(width: 390, height: 844), 0), (CGSize(width: 440, height: 956), 0)] {
            host.additionalSafeAreaInsets = UIEdgeInsets(top: 0, left: notch, bottom: 0, right: notch)
            window.frame = CGRect(origin: .zero, size: size)
            window.layoutIfNeeded()
            checkLines(table, "\(size.width) wide")
            table.airSetEditing(true, animated: false)
            table.reloadData()
            checkLines(table, "Select, \(size.width) wide")
            table.airSetEditing(false, animated: false)
            table.reloadData()
            checkLines(table, "\(size.width) wide, after Select")
        }
    }

    /// The lines on the screen where the table stands, as the change before left them; then every line, from one end of
    /// the log to the other.
    private func checkLines(_ table: UITableView, _ what: String, file: StaticString = #filePath, line: UInt = #line) {
        table.layoutIfNeeded()
        _ = checkShownLines(table, "\(what), where it stood", file: file, line: line)
        // The table keeps in place the rows it shows while it measures the rows it had estimated: back to the start until
        // it stays there.
        var tries = 0
        repeat {
            table.contentOffset = .zero
            table.layoutIfNeeded()
            tries += 1
        } while table.contentOffset.y > 0.5 && tries < 10
        var seen = Set<Int>()
        var steps = 0
        while steps < 400 {
            steps += 1
            seen.formUnion(checkShownLines(table, what, file: file, line: line))
            let end = table.contentSize.height - table.bounds.height
            guard table.contentOffset.y < end - 0.5 else {
                break
            }
            table.contentOffset.y = min(table.contentOffset.y + 300, end)
            table.layoutIfNeeded()
        }
        XCTAssertEqual(seen.count, table.numberOfRows(inSection: 0),
                       "\(what): not every line was shown: \(seen.sorted()) in \(steps) steps, \(table.contentSize.height) tall",
                       file: file, line: line)
    }

    /// Every line on the screen is as tall as its plate in the width of its content view, with the room of its neighbours,
    /// and holds the plate whole; the rows checked.
    private func checkShownLines(_ table: UITableView, _ what: String, file: StaticString, line: UInt) -> Set<Int> {
        var shown = Set<Int>()
        let count = table.numberOfRows(inSection: 0)
        for case let cell as AirSystemLineCell in table.visibleCells {
            guard let row = table.indexPath(for: cell)?.row else {
                continue
            }
            shown.insert(row)
            let room = LineLog.insets(ofRow: row, count: count)
            let content = cell.contentView.bounds
            let plate = cell.lineView.plateSize(widest: AirServicePlate.widest(logWidth: content.width))
            let said = "\(what): row \(row), \(cell.bounds.width) wide, its content \(content.width)"
            XCTAssertEqual(content.height, room.top + plate.height + room.bottom, accuracy: 1, said, file: file, line: line)
            XCTAssertEqual(cell.lineView.frame.height, plate.height, accuracy: 0.5, said, file: file, line: line)
            XCTAssertEqual(cell.lineView.frame.minY, room.top, accuracy: 0.5, said, file: file, line: line)
            XCTAssertGreaterThanOrEqual(content.height - cell.lineView.frame.maxY, room.bottom - 0.5, "\(said): the row cuts its plate",
                                        file: file, line: line)
            XCTAssertGreaterThanOrEqual(cell.lineView.frame.minX, 0, said, file: file, line: line)
            XCTAssertLessThanOrEqual(cell.lineView.frame.maxX, content.width + 0.5, said, file: file, line: line)
        }
        return shown
    }

    // MARK: - Helpers

    private func lproj(_ language: String) throws -> Bundle {
        let path = try XCTUnwrap(Bundle.main.path(forResource: language, ofType: "lproj"), "no \(language).lproj")
        return try XCTUnwrap(Bundle(path: path))
    }

    private func member(_ name: String, _ key: String) -> AirSystemLine.Member {
        return AirSystemLine.Member(name: name, key: key)
    }

    private func payload(_ format: String, _ names: [(String, String)]) -> String {
        let entries = names.map { ["name": $0.0, "key": $0.1] }
        let data = try! JSONSerialization.data(withJSONObject: ["v": 1, "format": format, "names": entries], options: [.sortedKeys])
        return String(data: data, encoding: .utf8)!
    }

    /// A line of a row as the log shows it, in English, laid out at the width of a phone.
    private func cellOf(_ payload: String?, text: String = "", onOpen: @escaping (AirSystemLine.Name) -> Void) throws -> AirSystemLineCell {
        let line = AirSystemLine.make(text: text, payload: payload, bundle: try lproj("en"))
        let cell = AirSystemLineCell(style: .default, reuseIdentifier: nil)
        cell.show(line, selfKey: you, insets: AirSystemLineMetrics.insets(systemAbove: false, systemBelow: false)) { name, _, _ in
            onOpen(name)
        }
        layOut(cell)
        return cell
    }

    private func layOut(_ cell: UITableViewCell) {
        cell.frame = CGRect(x: 0, y: 0, width: 390, height: 100)
        cell.layoutIfNeeded()
        let size = cell.systemLayoutSizeFitting(CGSize(width: 390, height: UILayoutFittingCompressedSize.height),
                                                withHorizontalFittingPriority: .required,
                                                verticalFittingPriority: .fittingSizeLevel)
        cell.frame = CGRect(x: 0, y: 0, width: 390, height: ceil(size.height))
        cell.setNeedsLayout()
        cell.layoutIfNeeded()
    }

    /// Whether the isolate the words open first closes at their last character and nowhere before.
    private func closesOnlyAtItsEnd(_ words: String) -> Bool {
        let scalars = Array(words.unicodeScalars)
        var depth = 0
        for (index, scalar) in scalars.enumerated() {
            switch scalar.value {
                case 0x2066, 0x2067, 0x2068:
                    depth += 1
                case 0x2069:
                    depth -= 1
                    if depth == 0 && index != scalars.count - 1 {
                        return false
                    }
                default:
                    if depth == 0 {
                        return false
                    }
            }
        }
        return depth == 0
    }

    private func contrast(_ first: UIColor, _ second: UIColor) -> CGFloat {
        let one = luminance(first)
        let two = luminance(second)
        return (max(one, two) + 0.05) / (min(one, two) + 0.05)
    }

    private func luminance(_ color: UIColor) -> CGFloat {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        color.getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        func linear(_ channel: CGFloat) -> CGFloat {
            return channel <= 0.03928 ? channel / 12.92 : pow((channel + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(red) + 0.7152 * linear(green) + 0.0722 * linear(blue)
    }
}

/// A log of system lines in a real table, as a group's: turned over, each row turned back, two lines in a row closer
/// (ChatGroupController.systemLineCell).
private final class LineLog: NSObject, UITableViewDataSource, UITableViewDelegate {
    private let lines: [AirSystemLine]

    init(lines: [AirSystemLine]) {
        self.lines = lines
    }

    /// The room of the line at `row` among `count` lines: the log is turned over, so the row above it on the screen is the
    /// next one.
    static func insets(ofRow row: Int, count: Int) -> UIEdgeInsets {
        return AirSystemLineMetrics.insets(systemAbove: row + 1 < count, systemBelow: row > 0)
    }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return lines.count
    }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: AirSystemLineCell.reuseIdentifier, for: indexPath)
        (cell as? AirSystemLineCell)?.show(lines[indexPath.row], selfKey: nil,
                                           insets: LineLog.insets(ofRow: indexPath.row, count: lines.count), onOpen: nil)
        return cell
    }

    func tableView(_ tableView: UITableView, willDisplay cell: UITableViewCell, forRowAt indexPath: IndexPath) {
        cell.transform = tableView.transform
    }
}

/// The screen of the log: the table as big as the screen, placed by its bounds and centre, as a turned-over view is.
private final class LineTableHost: UIViewController {
    let tableView = UITableView(frame: .zero, style: .plain)
    private let log: LineLog

    init(log: LineLog) {
        self.log = log
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        tableView.transform = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: 0, ty: 0)
        tableView.separatorStyle = .none
        tableView.contentInsetAdjustmentBehavior = .never
        tableView.rowHeight = UITableViewAutomaticDimension
        tableView.estimatedRowHeight = AirBubbleMetrics.estimatedRowHeight
        tableView.allowsMultipleSelectionDuringEditing = true
        tableView.register(AirSystemLineCell.self, forCellReuseIdentifier: AirSystemLineCell.reuseIdentifier)
        tableView.dataSource = log
        tableView.delegate = log
        view.addSubview(tableView)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        tableView.bounds.size = view.bounds.size
        tableView.center = CGPoint(x: view.bounds.midX, y: view.bounds.midY)
    }
}
