// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import XCTest
@testable import Antidote

/// The names contract v1 (docs/NAMES.md §12.1): every vector of tools/names/name_vectors.json, copied into the test
/// bundle, through the Swift port (KhandaqNames). The copies of the vectors and of the class table must be the files of
/// tools/names byte for byte, and the push extension must carry the table too.
final class NameRulesTests: XCTestCase {
    private struct VectorFile: Decodable {
        let contractVersion: Int
        let fallbackPublicKey: String
        let cases: [NameCase]
        let displayTextCases: [DisplayTextCase]
        let fileNameCases: [FileNameCase]
        let handleCases: [HandleCase]
        let sharedNameCases: [SharedNameCase]

        enum CodingKeys: String, CodingKey {
            case contractVersion = "contract_version"
            case fallbackPublicKey = "fallback_public_key"
            case cases
            case displayTextCases = "display_text_cases"
            case fileNameCases = "file_name_cases"
            case handleCases = "handle_cases"
            case sharedNameCases = "shared_name_cases"
        }
    }

    private enum ParamValue: Decodable, Equatable {
        case text(String)
        case number(Int)

        init(from decoder: Decoder) throws {
            let container = try decoder.singleValueContainer()
            if let number = try? container.decode(Int.self) {
                self = .number(number)
            }
            else {
                self = .text(try container.decode(String.self))
            }
        }
    }

    private struct Verdict: Decodable {
        let valid: Bool
        let code: String?
        let params: [String: ParamValue]
        let normalized: String?
        let messageRu: String?
        let messageEn: String?

        enum CodingKeys: String, CodingKey {
            case valid, code, params, normalized
            case messageRu = "message_ru"
            case messageEn = "message_en"
        }
    }

    private struct Incoming: Decodable {
        let name: String
        let fallback: Bool
        let displayEn: String?
        let displayRu: String?
        let handle: String?

        enum CodingKeys: String, CodingKey {
            case name, fallback, handle
            case displayEn = "display_en"
            case displayRu = "display_ru"
        }
    }

    private struct NameCase: Decodable {
        let id: String
        let input: String?
        let inputHex: String?
        let inputUtf16: [UInt16]?
        let own: Verdict?
        let username: Verdict?
        let incoming: Incoming

        enum CodingKeys: String, CodingKey {
            case id, input, own, username, incoming
            case inputHex = "input_hex"
            case inputUtf16 = "input_utf16"
        }
    }

    private struct DisplayTextCase: Decodable {
        let id: String
        let input: String?
        let inputHex: String?
        let display: String

        enum CodingKeys: String, CodingKey {
            case id, input, display
            case inputHex = "input_hex"
        }
    }

    /// §8: the name a file's entry shows; "" where the word File stands.
    private struct FileNameCase: Decodable {
        let id: String
        let input: String?
        let inputHex: String?
        let shows: String

        enum CodingKeys: String, CodingKey {
            case id, input, shows
            case inputHex = "input_hex"
        }
    }

    private struct SharedNameCase: Decodable {
        let id: String
        let names: [String]
        let same: Bool
    }

    private struct HandleCase: Decodable {
        let id: String
        let handle: String
        let result: String?
    }

    // MARK: - Helpers

    /// Code points, not Swift's canonical equivalence: the contract compares code points.
    static func scalars(_ text: String?) -> [UInt32]? {
        return text.map { $0.unicodeScalars.map { $0.value } }
    }

    static func data(hex: String) -> Data {
        var data = Data()
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            data.append(UInt8(hex[index..<next], radix: 16)!)
            index = next
        }
        return data
    }

    private func loadVectors() throws -> VectorFile {
        let url = try XCTUnwrap(Bundle(for: NameRulesTests.self).url(forResource: "name_vectors", withExtension: "json"))
        // JSONDecoder, not JSONSerialization: the latter drops a leading U+FEFF from a string (vector bom-first).
        return try JSONDecoder().decode(VectorFile.self, from: Data(contentsOf: url))
    }

    private func assertVerdict(_ got: KhandaqNames.Verdict, _ want: Verdict, _ label: String, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(got.isValid, want.valid, "\(label): valid", file: file, line: line)
        XCTAssertEqual(got.code, want.code, "\(label): code", file: file, line: line)
        XCTAssertEqual(got.params.count, want.params.count, "\(label): params \(got.params)", file: file, line: line)
        for (name, value) in want.params {
            switch (got.params[name], value) {
                case (.text(let a)?, .text(let b)):
                    XCTAssertEqual(Self.scalars(a), Self.scalars(b), "\(label): param \(name)", file: file, line: line)
                case (.number(let a)?, .number(let b)):
                    XCTAssertEqual(a, b, "\(label): param \(name)", file: file, line: line)
                default:
                    XCTFail("\(label): param \(name) = \(String(describing: got.params[name]))", file: file, line: line)
            }
        }
        if let normalized = want.normalized {
            XCTAssertEqual(Self.scalars(got.normalized), Self.scalars(normalized), "\(label): normalized", file: file, line: line)
        }
        if let message = want.messageRu {
            XCTAssertEqual(Self.scalars(got.message(language: "ru")), Self.scalars(message), "\(label): ru", file: file, line: line)
        }
        if let message = want.messageEn {
            XCTAssertEqual(Self.scalars(got.message(language: "en")), Self.scalars(message), "\(label): en", file: file, line: line)
        }
    }

    // MARK: - The vectors

    func testEveryVector() throws {
        XCTAssertTrue(KhandaqNames.table.isLoaded, "name_char_classes.json is not in the app bundle")
        let vectors = try loadVectors()
        XCTAssertEqual(vectors.contractVersion, KhandaqNames.contractVersion)
        let key = vectors.fallbackPublicKey
        var checked = 0
        for item in vectors.cases {
            // A lone surrogate cannot be a Swift string (contract §12.1).
            if item.inputUtf16 != nil {
                continue
            }
            checked += 1
            let bytes = item.inputHex.map { Self.data(hex: $0) }
            let raw = item.input ?? KhandaqNames.decodeWire(bytes!)
            if let own = item.own, let text = item.input {
                assertVerdict(KhandaqNames.validateOwnName(text), own, item.id + " own")
            }
            if let username = item.username, let text = item.input {
                assertVerdict(KhandaqNames.validateOwnName(text, kind: .username), username, item.id + " username")
            }
            let cleaned = bytes.map { KhandaqNames.sanitizeIncomingName(bytes: $0) } ?? KhandaqNames.sanitizeIncomingName(raw)
            XCTAssertEqual(Self.scalars(cleaned), Self.scalars(item.incoming.name), item.id + " incoming")
            XCTAssertEqual(cleaned.isEmpty, item.incoming.fallback, item.id + " fallback")
            if let display = item.incoming.displayEn {
                XCTAssertEqual(Self.scalars(KhandaqNames.displayName(raw: raw, publicKey: key, role: .member, language: "en")),
                               Self.scalars(display), item.id + " display_en")
            }
            if let display = item.incoming.displayRu {
                XCTAssertEqual(Self.scalars(KhandaqNames.displayName(raw: raw, publicKey: key, role: .member, language: "ru")),
                               Self.scalars(display), item.id + " display_ru")
            }
            if let handle = item.incoming.handle {
                XCTAssertEqual(Self.scalars(KhandaqNames.mentionHandle(cleanName: cleaned, publicKey: key)), Self.scalars(handle),
                               item.id + " handle")
            }
            // What every client relies on: idempotent, and a cleaned name is a valid own name.
            XCTAssertEqual(Self.scalars(KhandaqNames.sanitizeIncomingName(cleaned)), Self.scalars(cleaned), item.id + " idempotent")
            if !cleaned.isEmpty {
                XCTAssertTrue(KhandaqNames.validateOwnName(cleaned).isValid, item.id + " cleaned is valid")
            }
            if let text = item.input, let normalized = KhandaqNames.validateOwnName(text).normalized {
                XCTAssertEqual(Self.scalars(cleaned), Self.scalars(normalized), item.id + " a valid name changes when received")
            }
        }
        for item in vectors.displayTextCases {
            checked += 1
            let got = item.inputHex.map { KhandaqNames.sanitizeDisplayText(bytes: Self.data(hex: $0)) }
                ?? KhandaqNames.sanitizeDisplayText(item.input ?? "")
            XCTAssertEqual(Self.scalars(got), Self.scalars(item.display), item.id)
        }
        for item in vectors.fileNameCases {
            checked += 1
            let got = item.inputHex.map { KhandaqNames.shownFileName(bytes: Self.data(hex: $0)) }
                ?? KhandaqNames.shownFileName(item.input ?? "")
            XCTAssertEqual(Self.scalars(got), Self.scalars(item.shows), item.id)
        }
        for item in vectors.handleCases {
            checked += 1
            XCTAssertEqual(Self.scalars(KhandaqNames.incomingHandle(item.handle)), Self.scalars(item.result), item.id)
        }
        // §5.5, as a list of contacts or members shows the pair: both with the end of their key, or none.
        let keys = [String(repeating: "A1", count: 32), String(repeating: "B2", count: 32)]
        for item in vectors.sharedNameCases {
            checked += 1
            let names = Dictionary(uniqueKeysWithValues: zip(keys, item.names))
            let shown = NameDisplay.disambiguated(names)
            for (key, suffix) in zip(keys, [" #A1A1A1", " #B2B2B2"]) {
                let name = names[key] ?? ""
                XCTAssertEqual(shown[key], item.same ? name + suffix : name, item.id)
                XCTAssertEqual(Self.scalars(KhandaqNames.sanitizeIncomingName(name)), Self.scalars(name), item.id)
            }
            XCTAssertEqual(KhandaqNames.sharedNameKey(item.names[0]) == KhandaqNames.sharedNameKey(item.names[1]), item.same, item.id)
        }
        // 331 vectors less the lone surrogate.
        XCTAssertEqual(checked, 330)
        XCTAssertEqual(checked, vectors.cases.count + vectors.displayTextCases.count + vectors.fileNameCases.count
                                + vectors.handleCases.count + vectors.sharedNameCases.count - 1)
    }

    // MARK: - The copies

    private static func sha256(_ data: Data) -> String {
        return SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    /// tools/names in the checkout the tests were built from; nil where the checkout cannot be read (a device).
    private static func toolsFile(_ name: String) -> URL? {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/names/" + name)
        return FileManager.default.isReadableFile(atPath: url.path) ? url : nil
    }

    func testCopiesAreTheContractsFilesByteForByte() throws {
        guard let vectorsSource = Self.toolsFile("name_vectors.json"), let tableSource = Self.toolsFile("name_char_classes.json") else {
            throw XCTSkip("tools/names is not readable from here")
        }
        let vectorsCopy = try XCTUnwrap(Bundle(for: NameRulesTests.self).url(forResource: "name_vectors", withExtension: "json"))
        XCTAssertEqual(Self.sha256(try Data(contentsOf: vectorsCopy)), Self.sha256(try Data(contentsOf: vectorsSource)),
                       "AntidoteTests/name_vectors.json differs from tools/names/name_vectors.json")
        let tableCopy = try XCTUnwrap(Bundle.main.url(forResource: KhandaqNames.tableResourceName, withExtension: "json"))
        XCTAssertEqual(Self.sha256(try Data(contentsOf: tableCopy)), Self.sha256(try Data(contentsOf: tableSource)),
                       "Antidote/name_char_classes.json differs from tools/names/name_char_classes.json")
    }

    func testPushExtensionCarriesTheTable() throws {
        let plugIns = try XCTUnwrap(Bundle.main.builtInPlugInsURL)
        let appTable = try XCTUnwrap(Bundle.main.url(forResource: KhandaqNames.tableResourceName, withExtension: "json"))
        let extensionTable = plugIns.appendingPathComponent("pushextension.appex/" + KhandaqNames.tableResourceName + ".json")
        XCTAssertEqual(Self.sha256(try Data(contentsOf: extensionTable)), Self.sha256(try Data(contentsOf: appTable)))
    }

    // MARK: - The port's own choices

    /// Foundation's precomposedStringWithCanonicalMapping is wrong on these; ICU's NFC is what the reference does.
    func testNFCIsUnicodeNFCNotFoundations() {
        let hangul: [Unicode.Scalar] = ["\u{AC00}", "\u{11B5}"]
        XCTAssertEqual(KhandaqNames.nfc(hangul).map { $0.value }, [0xAC0E])
        let supplementary: [Unicode.Scalar] = ["\u{10048}", "\u{0323}"]
        XCTAssertEqual(KhandaqNames.nfc(supplementary).map { $0.value }, [0x10048, 0x0323])
        let archaicVowel: [Unicode.Scalar] = ["\u{1111}", "\u{1176}"]
        XCTAssertEqual(KhandaqNames.nfc(archaicVowel).map { $0.value }, [0x1111, 0x1176])
        let latin: [Unicode.Scalar] = ["e", "\u{0301}"]
        XCTAssertEqual(KhandaqNames.nfc(latin).map { $0.value }, [0xE9])
    }

    func testIsolateWrapsInFSIAndPDI() {
        XCTAssertEqual(Self.scalars(KhandaqNames.isolate("Ali")), [0x2068, 0x41, 0x6C, 0x69, 0x2069])
    }

    func testFallbackLabelUsesTheLastSixHexOfTheKey() {
        let key = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123a1b2c3"
        XCTAssertEqual(KhandaqNames.fallbackLabel(publicKey: key, role: .member, language: "en"), "Member #A1B2C3")
        XCTAssertEqual(KhandaqNames.fallbackLabel(publicKey: key, role: .contact, language: "ru"), "Контакт #A1B2C3")
        XCTAssertEqual(KhandaqNames.fallbackLabel(publicKey: key, role: .member, language: "ar"), "عضو #A1B2C3")
        XCTAssertEqual(KhandaqNames.fallbackLabel(publicKey: key, role: .contact, language: "zh"), "联系人 #A1B2C3")
        // A language the app does not ship (Swedish, outside the set) reads English.
        XCTAssertEqual(KhandaqNames.fallbackLabel(publicKey: key, role: .contact, language: "sv"), "Contact #A1B2C3")
    }

    /// Every message in every shipped language, its value isolated, and a value never read again as a placeholder.
    func testMessagesInFourLanguages() {
        let verdict = KhandaqNames.validateOwnName("Ali\u{00B2}")
        XCTAssertEqual(verdict.code, "digit")
        for language in KhandaqNames.languages {
            let words = verdict.message(language: language) ?? ""
            XCTAssertTrue(words.contains(KhandaqNames.isolate("\u{00B2}")), language + ": " + words)
            XCTAssertFalse(words.contains("{char}"), language)
        }
        let codes = ["empty", "too_long", "markup", "digit", "punctuation", "symbol", "emoji", "space", "double_space", "invisible",
                     "unsupported", "mark_without_letter", "too_many_marks", "compat_char", "mixed_script",
                     "no_letter", "mixed_digits", "username_space"]
        for language in KhandaqNames.languages {
            for code in codes {
                let words = KhandaqNames.message(code: code, params: ["remove": .number(2), "max": .number(4),
                                                                      "char": .text("{word}"), "word": .text("x")],
                                                 language: language)
                XCTAssertNotEqual(words, code, "\(language) has no words for \(code)")
                XCTAssertFalse(words.contains("{remove}") || words.contains("{max}"), "\(language) \(code)")
            }
        }
        let inserted = KhandaqNames.message(code: "digit", params: ["char": .text("{char}")], language: "en")
        XCTAssertTrue(inserted.contains(KhandaqNames.isolate("{char}")), inserted)
    }

    /// KHANDAQ (contract v2): a decimal digit has the script of its system, a styled one is folded, any other number
    /// is refused; the connectors stay punctuation, the rules keep them between two letters.
    func testTheTableTellsDigitsNumbersAndConnectors() {
        XCTAssertEqual(KhandaqNames.classify("7"), .digit)
        XCTAssertEqual(KhandaqNames.table.scriptName(KhandaqNames.table.script("7")), "Common")
        XCTAssertEqual(KhandaqNames.table.digitSystem("7"), 0x30)
        XCTAssertEqual(KhandaqNames.classify("\u{0667}"), .digit)
        XCTAssertEqual(KhandaqNames.table.scriptName(KhandaqNames.table.script("\u{0667}")), "Arabic")
        XCTAssertEqual(KhandaqNames.table.digitSystem("\u{0667}"), 0x660)
        XCTAssertEqual(KhandaqNames.table.digitSystem("\u{06F7}"), 0x6F0)
        XCTAssertEqual(KhandaqNames.classify("\u{FF17}"), .compat)
        XCTAssertEqual(KhandaqNames.classify("\u{00B2}"), .number)
        XCTAssertEqual(KhandaqNames.classify("\u{2168}"), .number)
        XCTAssertNil(KhandaqNames.table.digitSystem("\u{00B2}"))
        XCTAssertNil(KhandaqNames.table.digitSystem("a"))
        for connector in ["-", "\u{2010}", "'", "\u{2019}"] as [Unicode.Scalar] {
            XCTAssertEqual(KhandaqNames.classify(connector), .punctuation)
        }
    }

    func testMarkupFollowsTheReferencePattern() {
        XCTAssertEqual(KhandaqNames.validateOwnName("Ali &amp; Isa").code, "markup")
        XCTAssertEqual(KhandaqNames.validateOwnName("Ali &#x1F; Isa").code, "markup")
        XCTAssertEqual(KhandaqNames.validateOwnName("JaVaScRiPt\u{000B}:").code, "markup")
        // Python's re folds ſ to s and İ / ı to i in (?i).
        XCTAssertEqual(KhandaqNames.validateOwnName("javaſcrıpt :").code, "markup")
        // An ampersand without a whole entity is punctuation.
        XCTAssertEqual(KhandaqNames.validateOwnName("Ali &amp Isa").code, "punctuation")
    }
}
