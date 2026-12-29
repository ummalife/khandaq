// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 16, stage 5, design/DESIGN.md "Export and import, in detail"): the port of tools/appearance/exchange.py
/// against every vector of tools/appearance/exchange_vectors.json: the limits, the numbers of a compact look, the
/// exports (the look, the link character for character, the code, this client's own file read back to the same look),
/// the files and the links with their refusals, what Apply writes, the edge of the code and the sizes of JPEG frame
/// headers. And the reading itself: strict JSON as json.loads reads it, where JSONSerialization does not.
final class KQExchangeTests: XCTestCase {
    private var vectors: [String: Any] = [:]

    override func setUpWithError() throws {
        try super.setUpWithError()
        vectors = try AppearanceCascadeTests.json("tools/appearance/exchange_vectors.json")
    }

    override func tearDown() {
        ThemeAppearance.closeProfile()
        KQPalette.current = KQPalette(theme: "air", black: false)
        super.tearDown()
    }

    /// A value of JSONSerialization as the port compares it: true and false told from numbers.
    static func json(_ value: Any?) -> KQJSON {
        guard let value = value, !(value is NSNull) else {
            return .null
        }
        if let number = value as? NSNumber {
            if CFGetTypeID(number) == CFBooleanGetTypeID() {
                return .bool(number.boolValue)
            }
            return .number(number.doubleValue, whole: !CFNumberIsFloatType(number))
        }
        if let text = value as? String {
            return .string(text)
        }
        if let items = value as? [Any] {
            return .array(items.map { json($0) })
        }
        if let object = value as? [String: Any] {
            return .object(KQJSONObject(object.map { ($0.key, json($0.value)) }))
        }
        return .string("\(type(of: value))")
    }

    private func section(_ name: String) throws -> [[String: Any]] {
        let items = try XCTUnwrap(vectors[name] as? [[String: Any]], name)
        XCTAssertFalse(items.isEmpty, name)
        return items
    }

    /// A section of the vectors "app" (task 56: a person's bars and screens).
    private func appSection(_ name: String) throws -> [[String: Any]] {
        let app = try XCTUnwrap(vectors["app"] as? [String: Any], "app")
        let items = try XCTUnwrap(app[name] as? [[String: Any]], "app.\(name)")
        XCTAssertFalse(items.isEmpty, "app.\(name)")
        return items
    }

    private var clean: Data {
        let jpegs = vectors["jpegs"] as? [String: String] ?? [:]
        return Data(base64Encoded: jpegs["clean"] ?? "") ?? Data()
    }

    /// The bytes of a file vector (build_exchange_vectors.py: "utf8", "base64", "picture_bytes", "pad_spaces").
    private func bytes(_ spec: [String: Any]) throws -> Data {
        var data: Data
        if let text = spec["utf8"] as? String {
            data = Data(text.utf8)
        } else {
            data = try XCTUnwrap(Data(base64Encoded: try XCTUnwrap(spec["base64"] as? String)))
        }
        if let size = spec["picture_bytes"] as? Int {
            var object = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
            var picture = clean
            picture.append(Data(count: size - clean.count))
            object["picture"] = picture.base64EncodedString()
            data = try JSONSerialization.data(withJSONObject: object, options: [.prettyPrinted])
        }
        if let pad = spec["pad_spaces"] as? Int {
            data.append(Data(repeating: 0x20, count: pad))
        }
        return data
    }

    // MARK: - The vectors

    func testTheLimitsAreThoseOfTheTokens() throws {
        let limits = try XCTUnwrap(vectors["limits"] as? [String: Any])
        XCTAssertEqual(limits["file-max-bytes"] as? Int, KQExchange.fileMaxBytes)
        XCTAssertEqual(limits["depth-max"] as? Int, KQExchange.depthMax)
        XCTAssertEqual(limits["link-payload-max-bytes"] as? Int, KQExchange.linkPayloadMaxBytes)
        XCTAssertEqual(limits["link-qr-max-chars"] as? Int, KQExchange.linkQrMaxChars)
    }

    func testEveryNumber() throws {
        for item in try section("numbers") {
            let value = try XCTUnwrap(item["value"] as? NSNumber).doubleValue
            XCTAssertEqual(KQExchange.numberText(value), item["text"] as? String, "\(value)")
        }
    }

    func testEveryExport() throws {
        try exports(try section("exports"))
    }

    /// The exports of the vectors: the look, the link character for character, the code, the version of the file
    /// where the vector names one, and this client's own file read back to the same look.
    private func exports(_ items: [[String: Any]]) throws {
        for item in items {
            let name = item["case"] as? String ?? ""
            let document = try XCTUnwrap(item["document"] as? [String: Any], name)
            let include = item["include_photo"] as? Bool ?? false
            let look = KQExchange.lookOf(document, includePhoto: include)
            XCTAssertEqual(look.json, KQExchangeTests.json(item["look"]), name)
            let link = KQExchange.linkOf(look)
            XCTAssertEqual(link, item["link"] as? String, name)
            XCTAssertEqual(KQExchange.qrOffered(link), item["qr"] as? Bool, name)
            XCTAssertEqual(KQExchange.readLink(link).look?.json, KQExchangeTests.json(item["link_look"]), name)
            let bytes = KQExchange.fileBytes(look, picture: include ? clean : nil)
            if let version = item["file_version"] as? Int {
                let file = try XCTUnwrap(try JSONSerialization.jsonObject(with: bytes) as? [String: Any], name)
                XCTAssertEqual(file["version"] as? Int, version, name)
            }
            // This client's own file reads back to the same look, its picture with it.
            let read = KQExchange.readFile(bytes)
            XCTAssertEqual(read, .look(look, picture: look.background.photoTravels ? clean : nil), name)
        }
    }

    func testEveryFile() throws {
        try files(try section("files"))
    }

    /// The files of the vectors: the look and whether a picture came with it, or the refusal's code.
    private func files(_ items: [[String: Any]]) throws {
        for item in items {
            let name = item["case"] as? String ?? ""
            let read = KQExchange.readFile(try bytes(try XCTUnwrap(item["input"] as? [String: Any], name)))
            if item["ok"] as? Bool == true {
                XCTAssertEqual(read.look?.json, KQExchangeTests.json(item["look"]), name)
                guard case .look(_, let picture) = read else {
                    XCTFail("refused \(read): \(name)")
                    continue
                }
                XCTAssertEqual(picture != nil, item["picture"] as? Bool, name)
            } else {
                XCTAssertEqual(read.code, item["code"] as? String, name)
            }
        }
    }

    func testEveryLink() throws {
        for item in try section("links") {
            let name = item["case"] as? String ?? ""
            let read = KQExchange.readLink(try XCTUnwrap(item["input"] as? String, name))
            if item["ok"] as? Bool == true {
                XCTAssertEqual(read.look?.json, KQExchangeTests.json(item["look"]), name)
            } else {
                XCTAssertEqual(read.code, item["code"] as? String, name)
            }
        }
    }

    /// What Apply writes, exactly; the look of each case read as a file gives it (the vectors hold the look read).
    func testEveryApply() throws {
        try applies(try section("applies"))
    }

    private func applies(_ items: [[String: Any]]) throws {
        for item in items {
            let name = item["case"] as? String ?? ""
            let look = try lookOfVector(item)
            let photo = (item["photo_id"] as? String).map { (id: $0, samples: item["samples"] as? [String] ?? []) }
            let written = KQExchange.applyLook(try XCTUnwrap(item["document"] as? [String: Any], name), look, photo: photo)
            XCTAssertEqual(KQExchangeTests.json(written), KQExchangeTests.json(item["written"]), name)
        }
    }

    private func lookOfVector(_ item: [String: Any]) throws -> KQLook {
        var object = try XCTUnwrap(item["look"] as? [String: Any])
        object["format"] = KQExchange.format
        object["version"] = KQExchange.version
        let parsed = try KQStrictJSON.parse([UInt8](try JSONSerialization.data(withJSONObject: object)))
        return try KQExchange.lookIn(parsed, hasPicture: item["photo_id"] is String)
    }

    // MARK: - Colours of the whole app (task 56, APP-15 level 1)

    /// KHANDAQ (task 56, design/DESIGN.md "Colours of the whole app"): a person's bars and screens travel beside the
    /// seeds of the conversation, in the look, the link and the file; the file is of version 2 when they are all its
    /// custom holds, so that a client that knows only the conversation's seeds says it is newer
    /// (exchange.file_version).
    func testEveryExportOfBarsAndScreens() throws {
        try exports(try appSection("exports"))
    }

    /// KHANDAQ (task 56): files with bars and screens read with them, a file of version 2 among them; bars or screens
    /// that are no colour are damaged.
    func testEveryFileOfBarsAndScreens() throws {
        try files(try appSection("files"))
    }

    /// KHANDAQ (task 56): Apply writes the look's bars and screens with it, and a look of an authored theme takes the
    /// device's away with the rest of custom.
    func testEveryApplyOfBarsAndScreens() throws {
        try applies(try appSection("applies"))
    }

    func testTheEdgeOfTheCode() throws {
        for item in try section("qr") {
            let chars = try XCTUnwrap(item["chars"] as? Int)
            XCTAssertEqual(KQExchange.qrOffered(String(repeating: "x", count: chars)), item["offered"] as? Bool, "\(chars)")
        }
    }

    func testEveryJpegSize() throws {
        for item in try section("jpeg_sizes") {
            let name = item["case"] as? String ?? ""
            let size = KQExchange.jpegSize(try XCTUnwrap(Data(base64Encoded: try XCTUnwrap(item["base64"] as? String))))
            XCTAssertEqual(size.map { [$0.width, $0.height] }, item["size"] as? [Int], name)
        }
    }

    // MARK: - The reading, beyond the vectors

    /// Why this client reads with its own reader: JSONSerialization keeps the first of two equal keys here (the
    /// contract: the last), and refuses a number beyond a double and an escaped lone surrogate, which json.loads takes.
    func testTheStrictReaderReadsAsJsonLoadsWhereJSONSerializationDoesNot() throws {
        let twice = Data(#"{"t":"rose","t":"emerald"}"#.utf8)
        XCTAssertEqual(try KQStrictJSON.parse([UInt8](twice)).object?["t"], .string("emerald"))
        // What the platform's parser does is written to the log, not asserted: it is the reason, not the contract.
        let system = (try? JSONSerialization.jsonObject(with: twice)) as? [String: Any]
        print("APP07 JSONSerialization of two equal keys keeps: \(system?["t"] as? String ?? "nothing")")
        print("APP07 JSONSerialization of 1e999: \((try? JSONSerialization.jsonObject(with: Data(#"{"x":1e999}"#.utf8))) == nil ? "refused" : "read")")
        XCTAssertEqual(try KQStrictJSON.parse([UInt8](#"{"x":1e999}"#.utf8)).object?["x"], .number(.infinity, whole: false))
        XCTAssertEqual(try KQStrictJSON.parse([UInt8](#"{"x":"\ud800"}"#.utf8)).object?["x"], .string("\u{FFFD}"))
        guard case .number(_, let whole)? = try KQStrictJSON.parse([UInt8](#"{"v":1.0}"#.utf8)).object?["v"] else {
            return XCTFail("1.0 is a number")
        }
        XCTAssertFalse(whole, "1.0 is not whole, as in Python")
    }

    /// No input crashes, hangs or reads past the cap: every refusal of the vectors and more garbage, each read whole.
    func testGarbageIsRefusedWithoutACrash() {
        let inputs: [[UInt8]] = [
            [], [0x00], [0xFF, 0xFE], Array("{".utf8), Array("[".utf8), Array("\"".utf8), Array("{\"a\":".utf8),
            Array(repeating: 0x5B, count: 100_000), Array(repeating: 0x7B, count: 7) + Array(repeating: 0x7D, count: 7),
            Array("{\"format\":\"khandaq-appearance\",\"version\":1,\"x\":\"\\u12\"}".utf8),
            Array("{\"format\":\"khandaq-appearance\",\"version\":-}".utf8),
            Array("{\"format\":\"khandaq-appearance\",\"version\":1e}".utf8),
            Array("{\"format\":\"khandaq-appearance\",\"version\":1.}".utf8),
            Array("{\"format\":\"khandaq-appearance\",\"version\":1,\"picture\":\"====\"}".utf8),
            Array("{\"format\":\"khandaq-appearance\",\"version\":1,\"background\":{\"kind\":\"photo\"},\"picture\":\"/9j/\"}".utf8),
        ]
        for input in inputs {
            if case .look = KQExchange.readFile(Data(input)) {
                XCTFail("taken: \(input.prefix(40))")
            }
        }
        XCTAssertEqual(KQExchange.readFile(Data(count: KQExchange.fileMaxBytes + 1)).code, "too_large")
        XCTAssertEqual(KQStrictJSON.depth(Array("{\"x\":\"[[[[[[[[\"}".utf8)), 1, "brackets in a string are not nesting")
        // The reader keeps its own recursion bounded, whatever the cap before it lets through.
        XCTAssertThrowsError(try KQStrictJSON.parse(Array(repeating: 0x5B, count: 100_000)))
        XCTAssertNoThrow(try KQStrictJSON.parse(Array(repeating: 0x5B, count: 64) + Array(repeating: 0x5D, count: 64)))
    }

    // MARK: - Apply on the device

    private final class Store {
        var kept: String?
    }

    private func open(_ document: [String: Any]) throws -> Store {
        var object = document
        object["format"] = AppearanceDocument.format
        let store = Store()
        store.kept = String(decoding: try JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]), as: UTF8.self)
        ThemeAppearance.openProfile(stored: store.kept, before: .system) { store.kept = $0 }
        return store
    }

    private func stored(_ store: Store) throws -> [String: Any] {
        let data = try XCTUnwrap(store.kept?.data(using: .utf8))
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    /// The real Apply writes what the port writes for every case of the vectors (the coordinator, APP-07 (d)), and
    /// the profile then reads every key the look holds: its mode, theme, black, colours, wallpaper, density and text.
    func testApplyOnTheDeviceWritesWhatThePortWritesAndReadsItBack() throws {
        for item in try section("applies") {
            let name = item["case"] as? String ?? ""
            let document = try XCTUnwrap(item["document"] as? [String: Any], name)
            let look = try lookOfVector(item)
            let photo = (item["photo_id"] as? String).map { (id: $0, samples: item["samples"] as? [String] ?? []) }
            let store = try open(document)
            XCTAssertTrue(ThemeAppearance.applyLook(look, photo: photo, announce: false), name)
            var opened = document
            opened["format"] = AppearanceDocument.format
            let expected = KQExchange.applyLook(opened, look, photo: photo)
            XCTAssertEqual(KQExchangeTests.json(try stored(store)), KQExchangeTests.json(expected), name)
            XCTAssertEqual(KQExchangeTests.json(try stored(store)), KQExchangeTests.json(item["written"]), name)
            let read = try XCTUnwrap(AppearanceDocument(json: try XCTUnwrap(store.kept)), name)
            XCTAssertEqual(read.mode.rawValue, look.mode, name)
            XCTAssertEqual(read.themeChoice, look.theme, name)
            XCTAssertEqual(read.black, look.black, name)
            if let density = look.density {
                XCTAssertEqual(read.density.rawValue, density, name)
            }
            XCTAssertEqual(Double(read.text.messageSize), look.type.message, accuracy: 1e-9, name)
            if let interface = look.type.interface {
                XCTAssertEqual(Double(read.text.interfaceSize), interface, accuracy: 1e-9, name)
            }
            XCTAssertEqual(read.text.heavier, look.type.weight == "heavier", name)
            XCTAssertEqual(read.text.spacing.rawValue, look.type.spacing, name)
            XCTAssertEqual(read.text.latin, look.type.latin, name)
            XCTAssertEqual(read.text.arabic, look.type.arabic, name)
            if let custom = look.custom {
                XCTAssertEqual(read.colours.base, custom.base, name)
                XCTAssertEqual(read.colours.light, custom.seeds(dark: false), name)
                XCTAssertEqual(read.colours.dark, custom.seeds(dark: true), name)
            }
            if let background = look.background.background(photo: photo?.id) {
                XCTAssertEqual(read.background, background, name)
            }
            XCTAssertEqual(ThemeAppearance.text, read.text, name)
            XCTAssertEqual(ThemeAppearance.preference.rawValue, look.mode, name)
            ThemeAppearance.closeProfile()
        }
    }

    /// Apply with no profile open writes nothing.
    func testApplyWithoutAProfileWritesNothing() {
        ThemeAppearance.closeProfile()
        XCTAssertFalse(ThemeAppearance.applyLook(KQLook(), announce: false))
    }

    /// A look without density or type.interface keeps the device's own; a photo that did not travel keeps the
    /// wallpaper; the per-chat map and a key of a newer version stay.
    func testWhatApplyKeeps() throws {
        let chat = String(repeating: "AB12", count: 16)
        let store = try open(["density": "compact", "type": ["interface": 1.2, "message": 1.3],
                              "background": ["kind": "pattern", "pattern": "dots", "intensity": 0.5, "scale": 1, "brightness": 0],
                              "chats": [chat: ["kind": "gradient", "gradient": "radial"]], "later": "kept"])
        let head = "1." + KQExchange.base64url(Data(#"{"theme":"emerald","background":{"kind":"photo"}}"#.utf8))
        let link = try XCTUnwrap(KQExchange.readLink("https://khandaq.org/a#" + head + "." +
            KhandaqLink.linkCheck(kind: "a", head: head)).look)
        XCTAssertEqual(link.background, .photoKept)
        XCTAssertNil(link.density)
        XCTAssertTrue(ThemeAppearance.applyLook(link, announce: false))
        let written = try stored(store)
        XCTAssertEqual(written["theme"] as? String, "emerald")
        XCTAssertEqual(written["density"] as? String, "compact")
        XCTAssertEqual((written["type"] as? [String: Any])?["interface"] as? Double, 1.2)
        XCTAssertEqual((written["type"] as? [String: Any])?["message"] as? Double, 1.0)
        XCTAssertEqual((written["background"] as? [String: Any])?["pattern"] as? String, "dots")
        XCTAssertNotNil((written["chats"] as? [String: Any])?[chat])
        XCTAssertEqual(written["later"] as? String, "kept")
    }
}
