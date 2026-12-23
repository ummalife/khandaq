// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13): what stands over the bubble of a row of a group
/// nobody confirmed, by the cases the clients share (tools/relayed-rows/relayed_row_vectors.json, read where the
/// repository keeps them), its words in every language, and the line of a row as this device keeps it, with the members
/// it knows, and the notes of a file of such a row in every language. The screen, the preview of a long press, the list
/// of chats, a search, the gallery of the chat and the notes of a file on the screen: GroupRelayedRowLineScreenTests.
final class GroupRelayedRowLineTests: XCTestCase {
    private static let amina = String(repeating: "0A", count: 29) + "A1B2C3"
    private static let yusuf = String(repeating: "0B", count: 29) + "D4E5F6"
    private static let ours = String(repeating: "0C", count: 29) + "E1E2E3"

    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
        AppLanguage.set("en")
    }

    override func tearDown() {
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    /// Every case of the vectors, in English and in Russian: what the line shows, the name it gives, the line and what
    /// VoiceOver says.
    func testEveryCaseOfTheRelayedRowLine() throws {
        let cases = try XCTUnwrap(try Self.vectors()["cases"] as? [[String: Any]], "the vectors have no cases")
        XCTAssertEqual(cases.count, 18)
        for language in ["en", "ru"] {
            let words = GroupRelayedRowLine.Words.of(language: language)
            for item in cases {
                let what = "\(language): \(item["case"] as? String ?? "?")"
                let known = item["known"] as? [String: [String: String]] ?? [:]
                let line = GroupRelayedRowLine.of(proved: item["proved"] as? Bool ?? false,
                                                  claims: item["claims"] as? String,
                                                  via: item["via"] as? String,
                                                  ours: item["ours"] as? String,
                                                  members: { key in
                                                      known.first { $0.key.caseInsensitiveCompare(key) == .orderedSame }
                                                          .map { GroupRelayedRowLine.Known(alias: $0.value["alias"],
                                                                                           name: $0.value["name"]) }
                                                  },
                                                  words: words)
                XCTAssertEqual(line.shows.rawValue, item["shows"] as? String, what)
                XCTAssertEqual(line.name, item["name"] as? String, what)
                XCTAssertEqual(line.line, (item["line"] as? [String: String])?[language], what)
                XCTAssertEqual(line.spoken, (item["spoken"] as? [String: String])?[language], what)
            }
        }
    }

    /// The words of the app are those of the vectors, in English and in Russian, under the keys both phones have; every
    /// language of the app has them, with their names where the English has them.
    func testTheWordsAreThoseOfTheVectors() throws {
        let vectors = try Self.vectors()
        let keys = try XCTUnwrap(vectors["keys"] as? [String: String])
        let said = try XCTUnwrap(vectors["words"] as? [String: [String: String]])
        XCTAssertEqual(keys.count, 5)
        for language in ["en", "ru"] {
            for (what, key) in keys {
                let words = AppStrings.string(key, language: language)
                    .replacingOccurrences(of: "%1$@", with: "%1")
                    .replacingOccurrences(of: "%2$@", with: "%2")
                XCTAssertEqual(words, said[language]?[what], "\(language) \(key)")
            }
        }
        for language in AppLanguageList.offered {
            // The language's own table: AppStrings.string falls back to English for a key a language lacks.
            let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                        forLocalization: language)
            let table = path.flatMap { NSDictionary(contentsOfFile: $0) as? [String: String] } ?? [:]
            for key in keys.values {
                let english = AppStrings.string(key, language: "en")
                let words = try XCTUnwrap(table[key], "\(language) has no \(key)")
                XCTAssertFalse(words.isEmpty, "\(language) \(key)")
                for name in ["%1$@", "%2$@"] {
                    XCTAssertEqual(words.contains(name), english.contains(name), "\(language) \(key) \(name)")
                }
            }
        }
    }

    /// A row its author relayed is theirs as it comes (rule 1). One this device still keeps as naming nobody, as it
    /// kept such a row before 05.12.2026, still says "Author not confirmed", without the member that relayed it.
    func testARowItsAuthorRelayedIsTheirsAndOneKeptBefore0512StillNamesNobody() {
        let words = GroupRelayedRowLine.Words.of(language: "en")
        let members: (String) -> GroupRelayedRowLine.Known? = { _ in
            GroupRelayedRowLine.Known(alias: nil, name: "Amina")
        }

        let comes = GroupRelayedRowLine.of(proved: false, claims: Self.amina, via: Self.amina.lowercased(),
                                           ours: Self.ours, members: members, words: words)
        XCTAssertEqual(comes, GroupRelayedRowLine(shows: .author, name: nil, line: nil, spoken: nil))

        let kept = GroupRelayedRowLine.ofStored(claims: Self.amina, via: Self.amina, ours: Self.ours, members: members,
                                                words: words)
        XCTAssertEqual(kept, GroupRelayedRowLine(shows: .notConfirmed, name: nil, line: "Author not confirmed",
                                                 spoken: "Author not confirmed"))
        let keptAlone = GroupRelayedRowLine.ofStored(claims: Self.amina, via: nil, ours: Self.ours, members: members,
                                                     words: words)
        XCTAssertEqual(keptAlone.line, "Author not confirmed")
        let relayed = GroupRelayedRowLine.ofStored(claims: Self.amina, via: Self.yusuf, ours: Self.ours,
                                                   members: members, words: words)
        XCTAssertEqual(relayed.shows, .claimedVia)
    }

    /// In a language written right to left each name stays isolated and the label of a key keeps its sign and its
    /// letters: no digit of a name or of a key is written in the digits of the language.
    func testInALanguageWrittenRightToLeftTheNamesAndTheKeyKeepTheirLetters() {
        let words = GroupRelayedRowLine.Words.of(language: "ar")
        let line = GroupRelayedRowLine.of(proved: false, claims: Self.amina, via: Self.yusuf, ours: Self.ours,
                                          members: { key in
                                              key == Self.amina
                                                  ? GroupRelayedRowLine.Known(alias: nil, name: "Amina 2") : nil
                                          },
                                          words: words)
        let shown = line.line ?? ""
        XCTAssertEqual(line.shows, .claimedVia)
        XCTAssertTrue(shown.hasPrefix(KhandaqNames.isolate("Amina 2")), shown)
        XCTAssertTrue(shown.contains(KhandaqNames.isolate("#D4E5F6")), shown)
        XCTAssertNotEqual(words.claimedVia, AppStrings.string("air_group_author_claimed_via", language: "en"))
        for digit in ["\u{0662}", "\u{0664}", "\u{0665}", "\u{0666}"] {
            XCTAssertFalse(shown.contains(digit), shown)
        }
    }

    /// The line of a row of this device: the names are those the members list has (toxcore's, cleaned), never the
    /// name the row came with; whoever uses the device has none, by its row in the list or by its key; a member the
    /// list has without a name is the label of their key.
    func testTheLineOfARowIsByTheNamesOfTheMembersList() throws {
        let members = [
            AirGroupMember(peerId: 1, name: "You", publicKey: Self.ours, role: .user, isOnline: true, lastSeen: 0,
                           isSelf: true, cleanName: "Karim"),
            AirGroupMember(peerId: 3, name: "Amina #A1B2C3", publicKey: Self.amina, role: .user, isOnline: true,
                           lastSeen: 0, isSelf: false, cleanName: "Amina"),
            AirGroupMember(peerId: 5, name: "Member #D4E5F6", publicKey: Self.yusuf, role: .user, isOnline: false,
                           lastSeen: 0, isSelf: false, cleanName: ""),
        ]
        let came = try row(claims: Self.amina, came: "Teacher", via: Self.yusuf)
        XCTAssertEqual(GroupRelayedRowLine.ofRow(came, members: members, ours: Self.ours).line,
                       KhandaqNames.isolate("Amina") + "? (via " + KhandaqNames.isolate("Member #D4E5F6") + ")")
        // A list made without the cleaned names (cleanName nil) has each name in `name`.
        let plain = [AirGroupMember(peerId: 3, name: "Amina", publicKey: Self.amina, role: .user, isOnline: true,
                                    lastSeen: 0, isSelf: false)]
        XCTAssertEqual(GroupRelayedRowLine.ofRow(came, members: plain, ours: Self.ours).line,
                       KhandaqNames.isolate("Amina") + "? (via " + KhandaqNames.isolate("Member #D4E5F6") + ")")

        let ofYours = try row(claims: Self.ours, came: "Karim", via: Self.amina)
        for ours in [Self.ours, nil] {
            XCTAssertEqual(GroupRelayedRowLine.ofRow(ofYours, members: members, ours: ours).line,
                           "Author not confirmed (via " + KhandaqNames.isolate("Amina") + ")", "\(ours ?? "no key")")
        }

        let relayedByYou = try row(claims: Self.amina, came: "Amina", via: Self.ours)
        XCTAssertEqual(GroupRelayedRowLine.ofRow(relayedByYou, members: members, ours: Self.ours).line,
                       KhandaqNames.isolate("Amina") + "? (via " + KhandaqNames.isolate("Member #E1E2E3") + ")")

        let keptAlone = try row(claims: Self.amina, came: "Amina", via: nil)
        XCTAssertEqual(GroupRelayedRowLine.ofRow(keptAlone, members: members, ours: Self.ours).line,
                       "Author not confirmed")
    }

    /// The three notes of a file of such a row, which name nobody but "its sender" (section 13, rule 5;
    /// docs/LARGE-FILES.md sections 10 and 11.2), in every language of the app: each in the language's own words, with
    /// no place for a name, and not the note by name.
    func testTheNotesThatNameNobodyAreInEveryLanguage() throws {
        let keys = ["air_file_stopped_sender_offline", "air_file_stopped_silence", "air_file_not_sent_again"]
        XCTAssertEqual(keys.map { AppStrings.string($0, language: "en") },
                       ["Its sender is offline. Download it again when they are back.",
                        "Nothing came from its sender for a minute.",
                        "Its sender did not send it again. It may no longer be on their device."])
        XCTAssertEqual(keys.map { AppStrings.string($0, language: "ru") },
                       ["Отправитель не в сети. Скачайте снова, когда он вернётся в сеть.",
                        "От отправителя ничего не приходило целую минуту.",
                        "Отправитель не прислал файл снова. Возможно, его уже нет на устройстве."])
        XCTAssertEqual(AppLanguageList.offered.count, 37)
        for language in AppLanguageList.offered {
            // The language's own table: AppStrings.string falls back to English for a key a language lacks.
            let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil,
                                        forLocalization: language)
            let table = path.flatMap { NSDictionary(contentsOfFile: $0) as? [String: String] } ?? [:]
            for key in keys {
                let words = try XCTUnwrap(table[key], "\(language) has no \(key)")
                XCTAssertFalse(words.isEmpty, "\(language) \(key)")
                XCTAssertFalse(words.contains("%"), "\(language) \(key)")
                XCTAssertNotEqual(words, table[key + "_format"], "\(language) \(key)")
                if language != "en" {
                    XCTAssertNotEqual(words, AppStrings.string(key, language: "en"), "\(language) \(key)")
                }
            }
        }
    }

    // MARK: - Helpers

    /// tools/relayed-rows/relayed_row_vectors.json in the checkout the tests were built from.
    private static func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/relayed-rows/relayed_row_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable from here")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    /// A text of the group the history brought, outside any Realm, as objcTox keeps it: the author it claims and the
    /// name it came with on the text, the member whose packet stored it on the row.
    private func row(claims: String, came: String, via: String?) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = "Salam"
        text.groupPeerName = came
        text.groupSenderPubkey = claims
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.groupSenderPeerId = 7
        message.groupHistorySync = true
        message.groupRelayerPubkey = via
        message.messageText = text
        return message
    }
}
