// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (task 16, stage 5): a JSON value as the import of an appearance reads it (design/DESIGN.md, "Export and
/// import, in detail", step 2): an object keeps its keys in the order they came, once each, the last of two equal keys
/// winning; a number keeps whether it was written whole (without a point or an exponent), as Python's json.loads tells
/// an int from a float.
enum KQJSON: Equatable {
    case null
    case bool(Bool)
    case number(Double, whole: Bool)
    case string(String)
    case array([KQJSON])
    case object(KQJSONObject)

    /// Two values alike as the reference compares them: an object by its keys whatever their order, a number by its
    /// value (1 equals 1.0, as in Python).
    static func == (lhs: KQJSON, rhs: KQJSON) -> Bool {
        switch (lhs, rhs) {
            case (.null, .null):
                return true
            case (.bool(let a), .bool(let b)):
                return a == b
            case (.number(let a, _), .number(let b, _)):
                return a == b
            case (.string(let a), .string(let b)):
                return a == b
            case (.array(let a), .array(let b)):
                return a == b
            case (.object(let a), .object(let b)):
                return a == b
            default:
                return false
        }
    }

    var object: KQJSONObject? {
        if case .object(let value) = self {
            return value
        }
        return nil
    }

    var string: String? {
        if case .string(let value) = self {
            return value
        }
        return nil
    }
}

/// The keys of an object in their order, each once.
struct KQJSONObject: Equatable {
    private(set) var keys: [String] = []
    private var values: [String: KQJSON] = [:]

    init() {
    }

    init(_ pairs: [(String, KQJSON)]) {
        for (key, value) in pairs {
            self[key] = value
        }
    }

    subscript(key: String) -> KQJSON? {
        get {
            return values[key]
        }
        set {
            if let value = newValue {
                if values.updateValue(value, forKey: key) == nil {
                    keys.append(key)
                }
            } else if values.removeValue(forKey: key) != nil {
                keys.removeAll { $0 == key }
            }
        }
    }

    func contains(_ key: String) -> Bool {
        return values[key] != nil
    }

    var pairs: [(String, KQJSON)] {
        return keys.map { ($0, values[$0] ?? .null) }
    }

    static func == (lhs: KQJSONObject, rhs: KQJSONObject) -> Bool {
        return lhs.values == rhs.values
    }
}

/// KHANDAQ (task 16, stage 5): the strict reading of JSON of the import, as Python's json.loads reads it (the reference
/// is tools/appearance/exchange.py): strict UTF-8, JSON's white space only, no NaN or Infinity, the last of two equal
/// keys, whole numbers told from the others, a number beyond a double infinite, a lone surrogate escaped in a string
/// kept as U+FFFD (a character no name has, as Python's lone surrogate is). JSONSerialization keeps the first of two
/// equal keys and refuses 1e999 and a lone surrogate (macOS 27, 09.12.2026), so it is not used here. Nesting is capped
/// before this runs (KQExchange.depth), so the recursion stays shallow.
enum KQStrictJSON {
    struct Failure: Error {
        let detail: String
    }

    /// The deepest nesting of [ and { outside strings, read over the bytes before any parser runs (exchange._depth).
    static func depth(_ bytes: [UInt8]) -> Int {
        var depth = 0
        var deepest = 0
        var inString = false
        var escaped = false
        for byte in bytes {
            if inString {
                if escaped {
                    escaped = false
                } else if byte == 0x5C {
                    escaped = true
                } else if byte == 0x22 {
                    inString = false
                }
            } else if byte == 0x22 {
                inString = true
            } else if byte == 0x5B || byte == 0x7B {
                depth += 1
                deepest = max(deepest, depth)
            } else if byte == 0x5D || byte == 0x7D {
                depth -= 1
            }
        }
        return deepest
    }

    /// Well-formed UTF-8 (The Unicode Standard, table 3-7): no overlong form, no surrogate, nothing above U+10FFFF.
    static func isStrictUTF8(_ bytes: [UInt8]) -> Bool {
        var i = 0
        let count = bytes.count
        func continuation(_ at: Int, _ low: UInt8 = 0x80, _ high: UInt8 = 0xBF) -> Bool {
            return at < count && bytes[at] >= low && bytes[at] <= high
        }
        while i < count {
            let lead = bytes[i]
            switch lead {
                case 0x00...0x7F:
                    i += 1
                case 0xC2...0xDF:
                    guard continuation(i + 1) else {
                        return false
                    }
                    i += 2
                case 0xE0:
                    guard continuation(i + 1, 0xA0, 0xBF), continuation(i + 2) else {
                        return false
                    }
                    i += 3
                case 0xE1...0xEC, 0xEE...0xEF:
                    guard continuation(i + 1), continuation(i + 2) else {
                        return false
                    }
                    i += 3
                case 0xED:
                    guard continuation(i + 1, 0x80, 0x9F), continuation(i + 2) else {
                        return false
                    }
                    i += 3
                case 0xF0:
                    guard continuation(i + 1, 0x90, 0xBF), continuation(i + 2), continuation(i + 3) else {
                        return false
                    }
                    i += 4
                case 0xF1...0xF3:
                    guard continuation(i + 1), continuation(i + 2), continuation(i + 3) else {
                        return false
                    }
                    i += 4
                case 0xF4:
                    guard continuation(i + 1, 0x80, 0x8F), continuation(i + 2), continuation(i + 3) else {
                        return false
                    }
                    i += 4
                default:
                    return false
            }
        }
        return true
    }

    /// One JSON value and nothing after it but white space. The bytes are strict UTF-8 already.
    static func parse(_ bytes: [UInt8]) throws -> KQJSON {
        var lone = Set<String>()
        return try parse(bytes, loneSurrogates: &lone)
    }

    /// As `parse`, and every string that held a lone surrogate (kept as U+FFFD) put in `loneSurrogates`: the backup
    /// refuses such a string where it checks a text (KHANDAQ PRF-02, profile_backup._text, which cannot encode it).
    static func parse(_ bytes: [UInt8], loneSurrogates: inout Set<String>) throws -> KQJSON {
        var reader = Reader(bytes: bytes)
        reader.skipSpace()
        let value = try reader.value()
        reader.skipSpace()
        guard reader.atEnd else {
            throw Failure(detail: "json")
        }
        loneSurrogates.formUnion(reader.loneSurrogates)
        return value
    }

    private struct Reader {
        /// The deepest nesting the reader itself follows: the nesting cap runs before it (KQExchange.depthMax), this
        /// only keeps the recursion off the end of the stack whatever comes.
        static let deepest = 64

        let bytes: [UInt8]
        var at = 0
        var depth = 0
        /// The strings that held a lone surrogate.
        var loneSurrogates = Set<String>()

        init(bytes: [UInt8]) {
            self.bytes = bytes
        }

        var atEnd: Bool {
            return at >= bytes.count
        }

        mutating func skipSpace() {
            while at < bytes.count, bytes[at] == 0x20 || bytes[at] == 0x09 || bytes[at] == 0x0A || bytes[at] == 0x0D {
                at += 1
            }
        }

        func fail() -> Failure {
            return Failure(detail: "json")
        }

        mutating func value() throws -> KQJSON {
            guard at < bytes.count else {
                throw fail()
            }
            switch bytes[at] {
                case 0x7B:
                    return try object()
                case 0x5B:
                    return try array()
                case 0x22:
                    return .string(try string())
                case 0x74:
                    try literal("true")
                    return .bool(true)
                case 0x66:
                    try literal("false")
                    return .bool(false)
                case 0x6E:
                    try literal("null")
                    return .null
                case 0x2D, 0x30...0x39:
                    return try number()
                default:
                    // NaN, Infinity and anything else that is not JSON.
                    throw fail()
            }
        }

        mutating func literal(_ word: String) throws {
            let expected = Array(word.utf8)
            guard at + expected.count <= bytes.count, Array(bytes[at..<(at + expected.count)]) == expected else {
                throw fail()
            }
            at += expected.count
        }

        mutating func object() throws -> KQJSON {
            depth += 1
            defer {
                depth -= 1
            }
            guard depth <= Reader.deepest else {
                throw fail()
            }
            at += 1
            var out = KQJSONObject()
            skipSpace()
            if at < bytes.count, bytes[at] == 0x7D {
                at += 1
                return .object(out)
            }
            while true {
                skipSpace()
                guard at < bytes.count, bytes[at] == 0x22 else {
                    throw fail()
                }
                let key = try string()
                skipSpace()
                guard at < bytes.count, bytes[at] == 0x3A else {
                    throw fail()
                }
                at += 1
                skipSpace()
                // The last of two equal keys wins.
                out[key] = try value()
                skipSpace()
                guard at < bytes.count else {
                    throw fail()
                }
                if bytes[at] == 0x2C {
                    at += 1
                    continue
                }
                guard bytes[at] == 0x7D else {
                    throw fail()
                }
                at += 1
                return .object(out)
            }
        }

        mutating func array() throws -> KQJSON {
            depth += 1
            defer {
                depth -= 1
            }
            guard depth <= Reader.deepest else {
                throw fail()
            }
            at += 1
            var out: [KQJSON] = []
            skipSpace()
            if at < bytes.count, bytes[at] == 0x5D {
                at += 1
                return .array(out)
            }
            while true {
                skipSpace()
                out.append(try value())
                skipSpace()
                guard at < bytes.count else {
                    throw fail()
                }
                if bytes[at] == 0x2C {
                    at += 1
                    continue
                }
                guard bytes[at] == 0x5D else {
                    throw fail()
                }
                at += 1
                return .array(out)
            }
        }

        /// A string from its opening quote: escapes read, a raw control character refused (json.loads is strict).
        mutating func string() throws -> String {
            at += 1
            var out: [UInt8] = []
            var lone = false
            while true {
                let start = at
                while at < bytes.count, bytes[at] != 0x22, bytes[at] != 0x5C, bytes[at] >= 0x20 {
                    at += 1
                }
                out.append(contentsOf: bytes[start..<at])
                guard at < bytes.count else {
                    throw fail()
                }
                let byte = bytes[at]
                if byte == 0x22 {
                    at += 1
                    let text = String(decoding: out, as: UTF8.self)
                    if lone {
                        loneSurrogates.insert(text)
                    }
                    return text
                }
                guard byte == 0x5C, at + 1 < bytes.count else {
                    throw fail()
                }
                let escape = bytes[at + 1]
                at += 2
                switch escape {
                    case 0x22, 0x5C, 0x2F:
                        out.append(escape)
                    case 0x62:
                        out.append(0x08)
                    case 0x66:
                        out.append(0x0C)
                    case 0x6E:
                        out.append(0x0A)
                    case 0x72:
                        out.append(0x0D)
                    case 0x74:
                        out.append(0x09)
                    case 0x75:
                        var scalar = try hex4()
                        if (0xD800...0xDBFF).contains(scalar), at + 6 <= bytes.count, bytes[at] == 0x5C,
                           bytes[at + 1] == 0x75 {
                            // A pair of surrogates is one character, as json.loads joins them.
                            let saved = at
                            at += 2
                            let low = try hex4()
                            if (0xDC00...0xDFFF).contains(low) {
                                scalar = 0x10000 + ((scalar - 0xD800) << 10) + (low - 0xDC00)
                            } else {
                                at = saved
                            }
                        }
                        // A lone surrogate is a character no name has: U+FFFD stands for it.
                        if Unicode.Scalar(scalar) == nil {
                            lone = true
                        }
                        let character = Unicode.Scalar(scalar) ?? Unicode.Scalar(0xFFFD as UInt32)!
                        out.append(contentsOf: Array(String(Character(character)).utf8))
                    default:
                        throw fail()
                }
            }
        }

        mutating func hex4() throws -> UInt32 {
            guard at + 4 <= bytes.count else {
                throw fail()
            }
            var value: UInt32 = 0
            for byte in bytes[at..<(at + 4)] {
                let digit: UInt32
                switch byte {
                    case 0x30...0x39:
                        digit = UInt32(byte - 0x30)
                    case 0x41...0x46:
                        digit = UInt32(byte - 0x41 + 10)
                    case 0x61...0x66:
                        digit = UInt32(byte - 0x61 + 10)
                    default:
                        throw fail()
                }
                value = value << 4 | digit
            }
            at += 4
            return value
        }

        /// -?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][-+]?[0-9]+)?, whole without a point or an exponent; a number beyond a
        /// double is infinite, as Python's float() makes it.
        mutating func number() throws -> KQJSON {
            let start = at
            if bytes[at] == 0x2D {
                at += 1
            }
            guard at < bytes.count, isDigit(bytes[at]) else {
                throw fail()
            }
            if bytes[at] == 0x30 {
                at += 1
            } else {
                while at < bytes.count, isDigit(bytes[at]) {
                    at += 1
                }
            }
            var whole = true
            if at + 1 < bytes.count, bytes[at] == 0x2E, isDigit(bytes[at + 1]) {
                whole = false
                at += 1
                while at < bytes.count, isDigit(bytes[at]) {
                    at += 1
                }
            }
            if at < bytes.count, bytes[at] == 0x65 || bytes[at] == 0x45 {
                var next = at + 1
                if next < bytes.count, bytes[next] == 0x2B || bytes[next] == 0x2D {
                    next += 1
                }
                if next < bytes.count, isDigit(bytes[next]) {
                    whole = false
                    at = next
                    while at < bytes.count, isDigit(bytes[at]) {
                        at += 1
                    }
                }
            }
            let text = String(decoding: bytes[start..<at], as: UTF8.self)
            // strtod gives the nearest double, an infinity beyond them; a whole number of many digits too.
            let value = strtod(text, nil)
            return .number(value, whole: whole)
        }

        func isDigit(_ byte: UInt8) -> Bool {
            return byte >= 0x30 && byte <= 0x39
        }
    }
}

/// KHANDAQ (task 16, stage 5): the look a person carries from one device to another (design/DESIGN.md, "What travels:
/// the look"): the portable keys of the appearance document as a device reads them; never the per-chat map, a key this
/// version does not know or a derived colour.
struct KQLook: Equatable {
    /// A person's colours as seeds: one set for both sides, or a set per side (either may be empty, not both).
    struct Colours: Equatable {
        var base: String
        var light: [String: String]
        var dark: [String: String]
        /// Whether they travel as a set per side rather than one set at the top.
        var perSide: Bool

        /// One set at the top when both sides hold the same, else a set per side (exchange._custom_out); nil when
        /// neither holds one.
        static func made(base: String, light: [String: String], dark: [String: String]) -> Colours? {
            if light.isEmpty && dark.isEmpty {
                return nil
            }
            return Colours(base: base, light: light, dark: dark, perSide: light != dark)
        }

        var json: KQJSON {
            var out = KQJSONObject([("base", .string(base))])
            func seeds(_ side: [String: String]) -> KQJSONObject {
                return KQJSONObject(KQExchange.seeds.compactMap { seed in
                    side[seed].map { (seed, KQJSON.string($0)) }
                })
            }
            if perSide {
                if !light.isEmpty {
                    out["light"] = .object(seeds(light))
                }
                if !dark.isEmpty {
                    out["dark"] = .object(seeds(dark))
                }
            } else {
                for (key, value) in seeds(light).pairs {
                    out[key] = value
                }
            }
            return .object(out)
        }

        /// As the document stores them (AppearanceDocument.colours reads both forms).
        var document: [String: Any] {
            var out: [String: Any] = ["base": base]
            if perSide {
                if !light.isEmpty {
                    out["light"] = light
                }
                if !dark.isEmpty {
                    out["dark"] = dark
                }
            } else {
                for (key, value) in light {
                    out[key] = value
                }
            }
            return out
        }

        /// The seeds of a side for the derivation: the side's own, or the set of both.
        func seeds(dark isDark: Bool) -> KQSeeds {
            return KQSeeds(document: isDark ? dark : light)
        }
    }

    /// The wallpaper of every chat as it travels: a photo with its settings only beside its picture, else as `photo`
    /// alone, which tells the receiver to keep its own.
    enum Wallpaper: Equatable {
        case none
        case solid(light: String, dark: String, brightness: Double)
        case gradient(form: String, brightness: Double)
        case pattern(id: String, intensity: Double, scale: Double, brightness: Double)
        case photoKept
        case photo(dimLight: Double, dimDark: Double, blur: Int)

        /// A stored wallpaper as derive.read_background reads it; a photo with its settings or without.
        init(_ background: KQBackground, includePhoto: Bool) {
            switch background.kind {
                case .none:
                    self = .none
                case .solid:
                    self = .solid(light: background.colourLight ?? "", dark: background.colourDark ?? "",
                                  brightness: background.brightness ?? 0)
                case .gradient:
                    self = .gradient(form: background.gradient ?? "linear", brightness: background.brightness ?? 0)
                case .pattern:
                    self = .pattern(id: background.pattern ?? "", intensity: background.intensity ?? 0,
                                    scale: background.scale ?? 1, brightness: background.brightness ?? 0)
                case .photo:
                    self = includePhoto
                        ? .photo(dimLight: background.dimLight ?? KQBackgroundTokens.defaults.dimLight,
                                 dimDark: background.dimDark ?? KQBackgroundTokens.defaults.dimDark,
                                 blur: background.blur ?? 0)
                        : .photoKept
            }
        }

        var json: KQJSON {
            var out = KQJSONObject()
            switch self {
                case .none:
                    out["kind"] = .string("none")
                case .solid(let light, let dark, let brightness):
                    out["kind"] = .string("solid")
                    out["colour"] = .object(KQJSONObject([("light", .string(light)), ("dark", .string(dark))]))
                    out["brightness"] = .number(brightness, whole: false)
                case .gradient(let form, let brightness):
                    out["kind"] = .string("gradient")
                    out["gradient"] = .string(form)
                    out["brightness"] = .number(brightness, whole: false)
                case .pattern(let id, let intensity, let scale, let brightness):
                    out["kind"] = .string("pattern")
                    out["pattern"] = .string(id)
                    out["intensity"] = .number(intensity, whole: false)
                    out["scale"] = .number(scale, whole: false)
                    out["brightness"] = .number(brightness, whole: false)
                case .photoKept:
                    out["kind"] = .string("photo")
                case .photo(let dimLight, let dimDark, let blur):
                    out["kind"] = .string("photo")
                    out["dim"] = .object(KQJSONObject([("light", .number(dimLight, whole: false)),
                                                       ("dark", .number(dimDark, whole: false))]))
                    out["blur"] = .number(Double(blur), whole: true)
            }
            return .object(out)
        }

        /// What the screens draw for it: a photo's id is the one written at Apply; nil for a photo that did not
        /// travel (the device keeps its own).
        func background(photo id: String? = nil) -> KQBackground? {
            switch self {
                case .none:
                    return KQBackground.none
                case .solid(let light, let dark, let brightness):
                    return KQBackground.solid(light: light, dark: dark, brightness: brightness)
                case .gradient(let form, let brightness):
                    return KQBackground.gradient(radial: form == "radial", brightness: brightness)
                case .pattern(let id, let intensity, let scale, let brightness):
                    return KQBackground.pattern(id, intensity: intensity, scale: scale, brightness: brightness)
                case .photoKept:
                    return nil
                case .photo(let dimLight, let dimDark, let blur):
                    return KQBackground(kind: .photo, photo: id, dimLight: dimLight, dimDark: dimDark, blur: blur)
            }
        }

        var photoTravels: Bool {
            if case .photo = self {
                return true
            }
            return false
        }
    }

    /// The text settings; `interface` only where the document holds it (the phones).
    struct Text: Equatable {
        var message: Double = 1
        var interface: Double?
        var weight = "regular"
        var spacing = "normal"
        var latin = "plex"
        var arabic = "plex"

        var json: KQJSON {
            var out = KQJSONObject([("message", .number(message, whole: false))])
            if let interface = interface {
                out["interface"] = .number(interface, whole: false)
            }
            out["weight"] = .string(weight)
            out["spacing"] = .string(spacing)
            out["families"] = .object(KQJSONObject([("latin", .string(latin)), ("arabic", .string(arabic))]))
            return .object(out)
        }

        var document: [String: Any] {
            var out: [String: Any] = ["message": message, "weight": weight, "spacing": spacing,
                                      "families": ["latin": latin, "arabic": arabic]]
            if let interface = interface {
                out["interface"] = interface
            }
            return out
        }

        /// The settings the screens draw: the interface size the device's own where the look holds none.
        func settings(interfaceOf device: CGFloat) -> AppearanceText {
            var text = AppearanceText()
            text.messageSize = KQTypeScale.size(CGFloat(message), .message)
            text.interfaceSize = interface.map { KQTypeScale.size(CGFloat($0), .interface) } ?? device
            text.heavier = weight == "heavier"
            text.spacing = KQTypeScale.Spacing(rawValue: spacing) ?? .normal
            text.latin = latin
            text.arabic = arabic
            return text
        }
    }

    var mode = "system"
    var theme = "air"
    var black = false
    var custom: Colours?
    var background = Wallpaper.none
    var density: String?
    var type = Text()

    /// The look in the order of the reference: mode, theme, black, custom, background, density, type.
    var json: KQJSON {
        var out = KQJSONObject([("mode", .string(mode)), ("theme", .string(theme)), ("black", .bool(black)),
                                ("custom", custom?.json ?? .null), ("background", background.json)])
        if let density = density {
            out["density"] = .string(density)
        }
        out["type"] = type.json
        return .object(out)
    }
}

/// KHANDAQ (task 16, stage 5): what the import logs (design/DESIGN.md, "Privacy"): the step that failed, the refusal's
/// code and a size in bytes, never a path, a file name, a link or a colour of a look. A test listens through `sink`.
enum KQExchangeLog {
    static var sink: ((String) -> Void)?

    static func note(_ line: String) {
        if let sink = sink {
            sink(line)
        } else {
            log(line)
        }
    }
}

/// KHANDAQ (task 16, stage 5): export and import of the appearance (design/DESIGN.md, "Export and import, in detail"),
/// the port of tools/appearance/exchange.py, tested against every vector of tools/appearance/exchange_vectors.json:
/// the look of a stored document, the file, the link and its QR code, the reading of a file or a link as untrusted
/// input in the order of the reference (a size cap before anything is decoded, a nesting cap before anything is
/// parsed, known keys only, each of its type and in its range, a name or a version from the future as `newer`), the
/// size a JPEG's frame header gives, and what Apply writes.
enum KQExchange {
    static let format = "khandaq-appearance"
    static let version = 1
    /// KHANDAQ (task 56, design/DESIGN.md "Colours of the whole app"): the version of a file whose custom holds seeds
    /// of the whole app only (bars and screens) and none of the conversation's (exchange.APP_ONLY_VERSION,
    /// fileVersion), so that a client that knows only the conversation's seeds refuses it as newer, not as damaged. A
    /// file reader takes every version up to this one.
    static let appOnlyVersion = 2
    /// The seeds of a person's colours that travel, in the order of derive.Model.SEEDS: the four of the conversation,
    /// then bars and screens (task 56).
    static let seeds: [String] = KQSeed.allCases.map { $0.rawValue } + KQAppSeed.allCases.map { $0.rawValue }
    static let linkKind = "a"
    static let linkVersion = 1
    /// tokens.json `exchange` (the tests hold them to the vectors' "limits").
    static let fileMaxBytes = 2_162_688
    static let depthMax = 6
    static let linkPayloadMaxBytes = 1500
    static let linkQrMaxChars = 660
    static let fileExtension = "khandaq-appearance"

    static let modes = ["system", "light", "dark"]
    static let densities = ["regular", "compact"]
    static let weights = ["regular", "heavier"]
    static let spacings = ["compact", "normal", "relaxed"]
    static let latinFaces = ["plex", "system"]
    static let arabicFaces = ["plex", "naskh", "system"]

    /// The refusals of a file (and of a look in a link): too_large, not_appearance, damaged, newer, photo.
    enum Code: String {
        case tooLarge = "too_large"
        case notAppearance = "not_appearance"
        case damaged
        case newer
        case photo
    }

    struct Refused: Error {
        let code: String
        let detail: String?

        init(_ code: Code, _ detail: String? = nil) {
            self.code = code.rawValue
            self.detail = detail
        }

        init(code: String, detail: String?) {
            self.code = code
            self.detail = detail
        }
    }

    /// What reading a file or a link gives: the look and the picture that came with it, or the refusal's code (of a
    /// link, the codes of docs/LINKS.md too).
    enum Read: Equatable {
        case look(KQLook, picture: Data?)
        case refused(code: String, detail: String?)

        var look: KQLook? {
            if case .look(let look, _) = self {
                return look
            }
            return nil
        }

        var code: String? {
            if case .refused(let code, _) = self {
                return code
            }
            return nil
        }
    }

    // MARK: - Numbers as the link writes them

    /// A number of a compact look: printf "%.4f", then its trailing zeros and point taken off; "-0" as "0".
    static func numberText(_ value: Double) -> String {
        var text = String(format: "%.4f", value)
        while text.hasSuffix("0") {
            text.removeLast()
        }
        if text.hasSuffix(".") {
            text.removeLast()
        }
        return text == "-0" || text.isEmpty ? "0" : text
    }

    /// The JSON of a value: compact (no spaces), or readable with `indent` spaces a level, keys in their order,
    /// numbers by numberText, strings as Python's json.dumps writes them with ensure_ascii.
    static func jsonText(_ value: KQJSON, indent: Int? = nil, level: Int = 0) -> String {
        switch value {
            case .null:
                return "null"
            case .bool(let flag):
                return flag ? "true" : "false"
            case .number(let number, _):
                return numberText(number)
            case .string(let text):
                return quoted(text)
            case .array(let items):
                guard !items.isEmpty else {
                    return "[]"
                }
                let parts = items.map { jsonText($0, indent: indent, level: level + 1) }
                return wrap("[", parts, "]", indent: indent, level: level)
            case .object(let object):
                guard !object.keys.isEmpty else {
                    return "{}"
                }
                let separator = indent == nil ? ":" : ": "
                let parts = object.pairs.map { quoted($0.0) + separator + jsonText($0.1, indent: indent, level: level + 1) }
                return wrap("{", parts, "}", indent: indent, level: level)
        }
    }

    private static func wrap(_ open: String, _ parts: [String], _ close: String, indent: Int?, level: Int) -> String {
        guard let indent = indent else {
            return open + parts.joined(separator: ",") + close
        }
        let inner = "\n" + String(repeating: " ", count: indent * (level + 1))
        let outer = "\n" + String(repeating: " ", count: indent * level)
        return open + inner + parts.joined(separator: "," + inner) + outer + close
    }

    private static func quoted(_ text: String) -> String {
        var out = "\""
        for unit in text.utf16 {
            switch unit {
                case 0x22:
                    out += "\\\""
                case 0x5C:
                    out += "\\\\"
                case 0x0A:
                    out += "\\n"
                case 0x0D:
                    out += "\\r"
                case 0x09:
                    out += "\\t"
                case 0x08:
                    out += "\\b"
                case 0x0C:
                    out += "\\f"
                case 0x20...0x7E:
                    out.unicodeScalars.append(Unicode.Scalar(unit)!)
                default:
                    out += String(format: "\\u%04x", unit)
            }
        }
        return out + "\""
    }

    /// The compact JSON of a value (exchange.compact_json).
    static func compactJSON(_ value: KQJSON) -> String {
        return jsonText(value)
    }

    // MARK: - Export

    private static func isTrue(_ value: Any?) -> Bool {
        guard let number = value as? NSNumber, CFGetTypeID(number) == CFBooleanGetTypeID() else {
            return false
        }
        return number.boolValue
    }

    /// A number of a stored document: an NSNumber that is not true or false.
    private static func storedNumber(_ value: Any?) -> Double? {
        guard let number = value as? NSNumber, CFGetTypeID(number) != CFBooleanGetTypeID() else {
            return nil
        }
        return number.doubleValue
    }

    /// "#" and six hexadecimal digits, in any case.
    static func isHex(_ text: String) -> Bool {
        let scalars = Array(text.unicodeScalars)
        guard scalars.count == 7, scalars[0] == "#" else {
            return false
        }
        return scalars.dropFirst().allSatisfy { ("0"..."9").contains($0) || ("a"..."f").contains($0) || ("A"..."F").contains($0) }
    }

    private static func storedSeeds(_ raw: Any?) -> [String: String] {
        guard let side = raw as? [String: Any] else {
            return [:]
        }
        var out: [String: String] = [:]
        for seed in seeds {
            if let value = side[seed] as? String, isHex(value) {
                out[seed] = value.lowercased()
            }
        }
        return out
    }

    /// A person's colours as they travel (exchange._custom_out).
    private static func customOut(_ raw: Any?) -> KQLook.Colours? {
        guard let custom = raw as? [String: Any] else {
            return nil
        }
        let stored = custom["base"] as? String
        let base = stored.flatMap { KQPalette.themes.contains($0) ? $0 : nil } ?? "air"
        if custom["light"] is [String: Any] || custom["dark"] is [String: Any] {
            return KQLook.Colours.made(base: base, light: storedSeeds(custom["light"]), dark: storedSeeds(custom["dark"]))
        }
        let both = storedSeeds(custom)
        return KQLook.Colours.made(base: base, light: both, dark: both)
    }

    /// A size of the document taken into its range and to its step (exchange._step).
    private static func step(_ value: Any?, low: Double, high: Double, step: Double, fallback: Double) -> Double {
        guard let number = storedNumber(value), number.isFinite else {
            return fallback
        }
        let kept = max(low, min(number, high))
        return KQBackgrounds.round4((kept / step).rounded(.toNearestOrEven) * step)
    }

    private static func typeOut(_ raw: Any?, keepInterface: Bool) -> KQLook.Text {
        let type = raw as? [String: Any] ?? [:]
        typealias T = KQTypeScaleTokens
        var out = KQLook.Text()
        out.message = step(type["message"], low: Double(T.messageMin), high: Double(T.messageMax),
                           step: Double(T.messageStep), fallback: 1)
        if keepInterface, storedNumber(type["interface"]) != nil {
            out.interface = step(type["interface"], low: Double(T.interfaceMin), high: Double(T.interfaceMax),
                                 step: Double(T.interfaceStep), fallback: 1)
        }
        out.weight = (type["weight"] as? String).flatMap { weights.contains($0) ? $0 : nil } ?? "regular"
        out.spacing = (type["spacing"] as? String).flatMap { spacings.contains($0) ? $0 : nil } ?? "normal"
        let families = type["families"] as? [String: Any] ?? [:]
        out.latin = (families["latin"] as? String).flatMap { latinFaces.contains($0) ? $0 : nil } ?? "plex"
        out.arabic = (families["arabic"] as? String).flatMap { arabicFaces.contains($0) ? $0 : nil } ?? "plex"
        return out
    }

    /// The look a device exports from its stored document, read as it reads it (exchange.look_of): the portable keys
    /// only; a photo wallpaper with its settings when the person includes the photo, else as `photo` alone;
    /// type.interface only where the document holds it.
    static func lookOf(_ document: [String: Any], includePhoto: Bool = false) -> KQLook {
        var look = KQLook()
        look.mode = (document["mode"] as? String).flatMap { modes.contains($0) ? $0 : nil } ?? "system"
        let theme = document["theme"] as? String
        look.theme = theme.flatMap { KQPalette.themes.contains($0) || $0 == "custom" ? $0 : nil } ?? "air"
        look.black = isTrue(document["black"])
        look.custom = customOut(document["custom"])
        if look.theme == "custom" && look.custom == nil {
            look.theme = "air"
        }
        look.background = KQLook.Wallpaper(KQBackgrounds.read(document["background"]), includePhoto: includePhoto)
        look.density = (document["density"] as? String).flatMap { densities.contains($0) ? $0 : nil }
        let type = document["type"] as? [String: Any]
        look.type = typeOut(document["type"], keepInterface: type?["interface"] != nil)
        return look
    }

    /// KHANDAQ (task 56, exchange.file_version): the version of a file of this look: appOnlyVersion when its theme is
    /// custom and its colours hold seeds of the whole app only, at the top or on a side, and none of the
    /// conversation's; else version. With an authored theme an older client reads such a file as it is, passing them
    /// over.
    static func fileVersion(_ look: KQLook) -> Int {
        guard look.theme == "custom", let custom = look.custom else {
            return version
        }
        let held = Set(custom.light.keys).union(custom.dark.keys).intersection(seeds)
        let conversation = Set(KQSeed.allCases.map { $0.rawValue })
        return !held.isEmpty && held.isDisjoint(with: conversation) ? appOnlyVersion : version
    }

    /// A file: the format, the version (fileVersion), the look and the picture (standard base64, padded) when given;
    /// readable JSON, which any client reads back to the same look.
    static func fileBytes(_ look: KQLook, picture: Data? = nil) -> Data {
        var object = KQJSONObject([("format", .string(format)),
                                   ("version", .number(Double(fileVersion(look)), whole: true))])
        for (key, value) in look.json.object?.pairs ?? [] {
            object[key] = value
        }
        if let picture = picture {
            object["picture"] = .string(picture.base64EncodedString())
        }
        return Data((jsonText(.object(object), indent: 2) + "\n").utf8)
    }

    /// The look as a link carries it (exchange._compact_look): a key at its default left out (density and
    /// type.interface written whenever the look has them), a photo wallpaper as `photo` alone.
    static func compactLook(_ look: KQLook) -> KQJSON {
        var out = KQJSONObject()
        if look.mode != "system" {
            out["mode"] = .string(look.mode)
        }
        if look.theme != "air" {
            out["theme"] = .string(look.theme)
        }
        if look.black {
            out["black"] = .bool(true)
        }
        if let custom = look.custom {
            out["custom"] = custom.json
        }
        let background: KQLook.Wallpaper = look.background.photoTravels ? .photoKept : look.background
        if background != .none {
            out["background"] = background.json
        }
        if let density = look.density {
            out["density"] = .string(density)
        }
        let defaults = KQLook.Text()
        var type = KQJSONObject()
        for (key, value) in look.type.json.object?.pairs ?? [] {
            let atDefault: Bool
            switch key {
                case "message":
                    atDefault = look.type.message == defaults.message
                case "interface":
                    atDefault = false
                case "weight":
                    atDefault = look.type.weight == defaults.weight
                case "spacing":
                    atDefault = look.type.spacing == defaults.spacing
                default:
                    atDefault = look.type.latin == defaults.latin && look.type.arabic == defaults.arabic
            }
            if !atDefault {
                type[key] = value
            }
        }
        if !type.keys.isEmpty {
            out["type"] = .object(type)
        }
        return .object(out)
    }

    /// The link of a look (exchange.link_of): the web form of kind `a` version 1 of docs/LINKS.md, its one field the
    /// compact JSON in unpadded base64url.
    static func linkOf(_ look: KQLook) -> String {
        let payload = base64url(Data(compactJSON(compactLook(look)).utf8))
        let head = "\(linkVersion).\(payload)"
        return KhandaqLink.web(linkKind, head + "." + KhandaqLink.linkCheck(kind: linkKind, head: head))
    }

    /// Whether the link is shown as a QR code: at most link-qr-max-chars (a code of version 20 at level M).
    static func qrOffered(_ link: String) -> Bool {
        return link.utf8.count <= linkQrMaxChars
    }

    static func base64url(_ data: Data) -> String {
        var text = data.base64EncodedString()
        text = text.replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
        while text.hasSuffix("=") {
            text.removeLast()
        }
        return text
    }

    // MARK: - Import

    private static func parseJSON(_ bytes: [UInt8]) throws -> KQJSON {
        guard KQStrictJSON.depth(bytes) <= depthMax else {
            throw Refused(.damaged, "depth")
        }
        guard KQStrictJSON.isStrictUTF8(bytes) else {
            throw Refused(.damaged, "utf8")
        }
        if bytes.starts(with: [0xEF, 0xBB, 0xBF]) {
            throw Refused(.damaged, "bom")
        }
        do {
            return try KQStrictJSON.parse(bytes)
        } catch {
            throw Refused(.damaged, "json")
        }
    }

    /// A number of its range, never clamped (exchange._number): rounded to four places.
    private static func number(_ value: KQJSON?, _ low: Double, _ high: Double, _ what: String) throws -> Double {
        guard case .number(let number, _)? = value, number.isFinite,
              number >= low - 1e-9, number <= high + 1e-9 else {
            throw Refused(.damaged, what)
        }
        return KQBackgrounds.round4(number)
    }

    /// An enumerated value: not a string is damaged; a string this version does not know was written by a newer one.
    private static func name(_ value: KQJSON?, _ choices: [String], _ what: String) throws -> String {
        guard case .string(let text)? = value else {
            throw Refused(.damaged, what)
        }
        guard choices.contains(text) else {
            throw Refused(.newer, what)
        }
        return text
    }

    private static func colour(_ value: KQJSON?, _ what: String) throws -> String {
        guard case .string(let text)? = value, isHex(text) else {
            throw Refused(.damaged, what)
        }
        return text.lowercased()
    }

    private static func customIn(_ raw: KQJSON?) throws -> KQLook.Colours? {
        guard let raw = raw, raw != .null else {
            return nil
        }
        guard let custom = raw.object else {
            throw Refused(.damaged, "custom")
        }
        let base = try name(custom["base"] ?? .string("air"), KQPalette.themes, "custom.base")
        func seeds(_ value: KQJSON, _ what: String) throws -> [String: String] {
            guard let side = value.object else {
                throw Refused(.damaged, what)
            }
            var out: [String: String] = [:]
            for seed in KQExchange.seeds {
                if let given = side[seed], given != .null {
                    out[seed] = try colour(given, "\(what).\(seed)")
                }
            }
            return out
        }
        if custom.contains("light") || custom.contains("dark") {
            let light = try seeds(custom["light"] ?? .object(KQJSONObject()), "custom.light")
            let dark = try seeds(custom["dark"] ?? .object(KQJSONObject()), "custom.dark")
            if light.isEmpty && dark.isEmpty {
                return nil
            }
            return KQLook.Colours(base: base, light: light, dark: dark, perSide: true)
        }
        let both = try seeds(raw, "custom")
        return both.isEmpty ? nil : KQLook.Colours(base: base, light: both, dark: both, perSide: false)
    }

    private static func backgroundIn(_ raw: KQJSON, hasPicture: Bool) throws -> KQLook.Wallpaper {
        typealias T = KQBackgroundTokens
        guard let entry = raw.object else {
            throw Refused(.damaged, "background")
        }
        let kind = try name(entry["kind"], KQBackground.Kind.allCases.map { $0.rawValue }, "background.kind")
        if kind == "none" {
            return .none
        }
        let brightness = try number(entry["brightness"] ?? .number(T.defaults.brightness, whole: false),
                                    T.brightnessRange.low, T.brightnessRange.high, "background.brightness")
        switch kind {
            case "gradient":
                return .gradient(form: try name(entry["gradient"] ?? .string("linear"), ["linear", "radial"],
                                                 "background.gradient"),
                                 brightness: brightness)
            case "pattern":
                let pattern = try name(entry["pattern"], T.order, "background.pattern")
                let intensity = try number(entry["intensity"] ?? .number(KQBackgrounds.defaultIntensity(pattern), whole: false),
                                           T.intensityRange.low, T.intensityRange.high, "background.intensity")
                let scale = try number(entry["scale"] ?? .number(T.defaults.scale, whole: false),
                                       T.scaleRange.low, T.scaleRange.high, "background.scale")
                return .pattern(id: pattern, intensity: intensity, scale: scale, brightness: brightness)
            case "solid":
                let given = entry["colour"]
                if let sides = given?.object {
                    let light = try colour(sides["light"], "background.colour.light")
                    let dark = try colour(sides["dark"], "background.colour.dark")
                    return .solid(light: light, dark: dark, brightness: brightness)
                }
                let one = try colour(given, "background.colour")
                return .solid(light: one, dark: one, brightness: brightness)
            default:
                // A photo: its settings travel only with its picture; without one the receiver keeps its own.
                guard hasPicture else {
                    return .photoKept
                }
                let blur = entry["blur"] ?? .number(T.defaults.blur, whole: true)
                guard case .number(let blurValue, let whole) = blur,
                      whole || (blurValue.isFinite && blurValue == blurValue.rounded()) else {
                    throw Refused(.damaged, "background.blur")
                }
                let dim = entry["dim"] ?? .object(KQJSONObject([("light", .number(T.defaults.dimLight, whole: false)),
                                                                ("dark", .number(T.defaults.dimDark, whole: false))]))
                let sides = dim.object ?? KQJSONObject([("light", dim), ("dark", dim)])
                let dimLight = try number(sides["light"] ?? .number(T.defaults.dimLight, whole: false),
                                          T.dimRange.low, T.dimRange.high, "background.dim.light")
                let dimDark = try number(sides["dark"] ?? .number(T.defaults.dimDark, whole: false),
                                         T.dimRange.low, T.dimRange.high, "background.dim.dark")
                let blurKept = try number(.number(blurValue, whole: true), T.blurRange.low, T.blurRange.high,
                                          "background.blur")
                return .photo(dimLight: dimLight, dimDark: dimDark, blur: Int(blurKept))
        }
    }

    private static func typeIn(_ raw: KQJSON) throws -> KQLook.Text {
        typealias T = KQTypeScaleTokens
        guard let type = raw.object else {
            throw Refused(.damaged, "type")
        }
        var out = KQLook.Text()
        out.message = try number(type["message"] ?? .number(1, whole: false), Double(T.messageMin),
                                 Double(T.messageMax), "type.message")
        if type.contains("interface") {
            out.interface = try number(type["interface"], Double(T.interfaceMin), Double(T.interfaceMax),
                                       "type.interface")
        }
        out.weight = try name(type["weight"] ?? .string("regular"), weights, "type.weight")
        out.spacing = try name(type["spacing"] ?? .string("normal"), spacings, "type.spacing")
        let defaults = KQJSON.object(KQJSONObject([("latin", .string("plex")), ("arabic", .string("plex"))]))
        guard let families = (type["families"] ?? defaults).object else {
            throw Refused(.damaged, "type.families")
        }
        out.latin = try name(families["latin"] ?? .string("plex"), latinFaces, "type.families.latin")
        out.arabic = try name(families["arabic"] ?? .string("plex"), arabicFaces, "type.families.arabic")
        return out
    }

    /// A look read from what a file or a link gives, already parsed (exchange.look_in): the portable keys of their
    /// types and in their ranges; every other key passed over; a key left out at its default, density and
    /// type.interface left out as they are (the device keeps its own).
    static func lookIn(_ value: KQJSON, hasPicture: Bool) throws -> KQLook {
        guard let object = value.object else {
            throw Refused(.notAppearance)
        }
        var look = KQLook()
        look.mode = try name(object["mode"] ?? .string("system"), modes, "mode")
        look.theme = try name(object["theme"] ?? .string("air"), KQPalette.themes + ["custom"], "theme")
        let black = object["black"] ?? .bool(false)
        guard case .bool(let flag) = black else {
            throw Refused(.damaged, "black")
        }
        look.black = flag
        look.custom = try customIn(object["custom"])
        if look.theme == "custom" && look.custom == nil {
            throw Refused(.damaged, "custom")
        }
        look.background = try backgroundIn(object["background"] ?? .object(KQJSONObject([("kind", .string("none"))])),
                                           hasPicture: hasPicture)
        if object.contains("density") {
            look.density = try name(object["density"], densities, "density")
        }
        look.type = try typeIn(object["type"] ?? .object(KQJSONObject()))
        return look
    }

    /// The picture of a file (exchange._picture): canonical padded standard base64 of a JPEG of at most the photo's
    /// limit whose frame header gives a size. iOS decodes a JPEG at a smaller size, so none is refused for its pixels.
    private static func picture(_ raw: KQJSON?) throws -> Data {
        guard case .string(let text)? = raw else {
            throw Refused(.photo, "base64")
        }
        let bytes = Array(text.utf8)
        var padding = 0
        for byte in bytes {
            let alphabet = (byte >= 0x41 && byte <= 0x5A) || (byte >= 0x61 && byte <= 0x7A) || (byte >= 0x30 && byte <= 0x39)
                || byte == 0x2B || byte == 0x2F
            if byte == 0x3D {
                padding += 1
            } else if !alphabet || padding > 0 {
                throw Refused(.photo, "base64")
            }
        }
        guard bytes.count % 4 == 0, padding <= 2, let data = Data(base64Encoded: text),
              data.base64EncodedString() == text else {
            throw Refused(.photo, "base64")
        }
        guard data.count <= KQBackgroundTokens.photo.mostBytes else {
            throw Refused(.photo, "bytes")
        }
        guard let size = jpegSize(data) else {
            throw Refused(.photo, "jpeg")
        }
        if KQPhotos.photoTooLarge(width: size.width, height: size.height, decodesSmaller: true) {
            throw Refused(.photo, "pixels")
        }
        return data
    }

    /// The width and height of a JPEG from its first frame header (SOF0 to SOF15 but DHT, JPG and DAC), or nil
    /// (exchange.jpeg_size).
    static func jpegSize(_ data: Data) -> (width: Int, height: Int)? {
        let bytes = [UInt8](data)
        guard bytes.count >= 3, bytes[0] == 0xFF, bytes[1] == 0xD8, bytes[2] == 0xFF else {
            return nil
        }
        var i = 2
        while i + 4 <= bytes.count {
            guard bytes[i] == 0xFF else {
                return nil
            }
            let marker = bytes[i + 1]
            if marker == 0xD8 || marker == 0x01 || (0xD0...0xD7).contains(marker) {
                i += 2
                continue
            }
            let length = Int(bytes[i + 2]) << 8 | Int(bytes[i + 3])
            if (0xC0...0xCF).contains(marker) && marker != 0xC4 && marker != 0xC8 && marker != 0xCC {
                guard i + 9 <= bytes.count else {
                    return nil
                }
                let height = Int(bytes[i + 5]) << 8 | Int(bytes[i + 6])
                let width = Int(bytes[i + 7]) << 8 | Int(bytes[i + 8])
                return width > 0 && height > 0 ? (width, height) : nil
            }
            if marker == 0xDA || marker == 0xD9 || length < 2 {
                return nil
            }
            i += 2 + length
        }
        return nil
    }

    /// A file read for the preview (exchange.read_file): its size capped before anything is decoded, its nesting
    /// before anything is parsed, then the format, the version, the picture and the look in that order; the first
    /// that fails decides.
    static func readFile(_ data: Data) -> Read {
        do {
            guard data.count <= fileMaxBytes else {
                throw Refused(.tooLarge)
            }
            let parsed = try parseJSON([UInt8](data))
            guard let object = parsed.object, object["format"] == .string(format) else {
                throw Refused(.notAppearance)
            }
            guard case .number(let given, let whole)? = object["version"], whole, given >= 1 else {
                throw Refused(.damaged, "version")
            }
            if given > Double(appOnlyVersion) {
                throw Refused(.newer, "version")
            }
            var picture = object.contains("picture") ? try self.picture(object["picture"]) : nil
            let look = try lookIn(parsed, hasPicture: picture != nil)
            if !look.background.photoTravels {
                picture = nil
            }
            return .look(look, picture: picture)
        } catch let refused as Refused {
            return .refused(code: refused.code, detail: refused.detail)
        } catch {
            return .refused(code: Code.damaged.rawValue, detail: nil)
        }
    }

    /// The kind letter and the body of a link docs/LINKS.md §4 took apart up to its check (exchange._kind_and_body).
    private static func kindAndBody(_ text: String) -> (kind: String, body: String)? {
        let trimmed = KhandaqLinkRoute.trimmed(text)
        guard let colon = trimmed.firstIndex(of: ":") else {
            return nil
        }
        let scheme = trimmed[..<colon].lowercased()
        let rest = String(trimmed[trimmed.index(after: colon)...].dropFirst(2))
        let ends: Set<Character> = ["/", "?", "#"]
        let end = rest.firstIndex { ends.contains($0) } ?? rest.endIndex
        if scheme == "https" {
            let pathAndMore = rest[end...]
            guard pathAndMore.count > 1, let hash = pathAndMore.firstIndex(of: "#") else {
                return nil
            }
            return (String(pathAndMore[pathAndMore.index(after: pathAndMore.startIndex)]),
                    String(pathAndMore[pathAndMore.index(after: hash)...]))
        }
        let body = end < rest.endIndex ? String(rest[rest.index(after: end)...]) : ""
        return (rest[..<end].lowercased(), body)
    }

    /// A link read for the preview (exchange.read_link): the envelope and its check by docs/LINKS.md, then kind `a`
    /// version 1: one field, canonical unpadded base64url of at most link-payload-max-bytes, strict UTF-8 JSON, the
    /// look. A refusal of the envelope keeps the code of LINKS; a look refused for its content is damaged or newer.
    static func readLink(_ text: String) -> Read {
        switch KhandaqLink.parse(text) {
            case .link(let target):
                return .refused(code: Code.notAppearance.rawValue, detail: target.kind)
            case .refused(let refusal, let damage):
                guard refusal == .unsupportedKind else {
                    return .refused(code: refusal.rawValue, detail: damage?.rawValue)
                }
        }
        guard let (kind, body) = kindAndBody(text), kind == linkKind else {
            return .refused(code: KhandaqLink.Refusal.unsupportedKind.rawValue, detail: nil)
        }
        let segments = body.components(separatedBy: ".")
        guard let first = segments.first, let given = Int(first), given <= linkVersion else {
            return .refused(code: KhandaqLink.Refusal.unsupportedVersion.rawValue, detail: nil)
        }
        let fields = Array(segments.dropFirst().dropLast())
        do {
            guard fields.count == 1, let payload = fields.first, !payload.isEmpty, payload.utf8.count % 4 != 1,
                  payload.utf8.allSatisfy({ ($0 >= 0x41 && $0 <= 0x5A) || ($0 >= 0x61 && $0 <= 0x7A)
                      || ($0 >= 0x30 && $0 <= 0x39) || $0 == 0x2D || $0 == 0x5F }) else {
                throw Refused(.damaged, "payload")
            }
            var standard = payload.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
            standard += String(repeating: "=", count: (4 - standard.utf8.count % 4) % 4)
            guard let data = Data(base64Encoded: standard), base64url(data) == payload,
                  data.count <= linkPayloadMaxBytes else {
                throw Refused(.damaged, "payload")
            }
            let parsed = try parseJSON([UInt8](data))
            guard parsed.object != nil else {
                throw Refused(.damaged, "payload")
            }
            return .look(try lookIn(parsed, hasPicture: false), picture: nil)
        } catch let refused as Refused {
            return .refused(code: refused.code, detail: refused.detail)
        } catch {
            return .refused(code: Code.damaged.rawValue, detail: nil)
        }
    }

    /// What docs/LINKS.md §4.1 says for a link's refusal, a look's own included (damaged, update); nil for nothing.
    static func linkMessage(_ code: String) -> KhandaqLink.Message? {
        switch code {
            case Code.newer.rawValue:
                return .update
            case Code.damaged.rawValue:
                return .damaged
            default:
                return KhandaqLink.Refusal(rawValue: code)?.message
        }
    }

    // MARK: - Applying

    /// What Apply writes (exchange.apply_look): the device's document with the look's portable keys in place of its
    /// own, the look as a whole; kept as they were: `chats`, every key this version does not know, density and
    /// type.interface where the look leaves them out, and the wallpaper of every chat where the look's photo did not
    /// travel. A photo that travelled is written under the new id of `photo`, with its samples taken again; without
    /// one the wallpaper stays as it was.
    static func applyLook(_ document: [String: Any], _ look: KQLook,
                          photo: (id: String, samples: [String])? = nil) -> [String: Any] {
        var out = document
        out["format"] = format
        out["version"] = version
        out["mode"] = look.mode
        out["theme"] = look.theme
        out["black"] = look.black
        if let custom = look.custom {
            out["custom"] = custom.document
        } else {
            out.removeValue(forKey: "custom")
        }
        switch look.background {
            case .photoKept:
                break
            case .photo(let dimLight, let dimDark, let blur):
                if let photo = photo {
                    out["background"] = KQBackgrounds.writeEntry(document["background"], [
                        "kind": "photo", "photo": photo.id, "dim": ["light": dimLight, "dark": dimDark], "blur": blur,
                        "samples": photo.samples])
                }
            default:
                if let background = look.background.background() {
                    out["background"] = KQBackgrounds.writeEntry(document["background"], background.fields)
                }
        }
        if let density = look.density {
            out["density"] = density
        }
        let stored = document["type"] as? [String: Any] ?? [:]
        var type = stored.filter { !["message", "interface", "weight", "spacing", "families"].contains($0.key) }
        if let interface = stored["interface"] {
            type["interface"] = interface
        }
        for (key, value) in look.type.document {
            type[key] = value
        }
        out["type"] = type
        return out
    }
}
