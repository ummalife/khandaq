// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import CryptoKit
import Foundation

/// KHANDAQ (links, task 11): the link contract of every Khandaq client and the site (docs/LINKS.md, reference and
/// vectors in tools/links/). One parser for every way a link comes in, one builder for what the profile shares, and
/// the search of a link in pasted text:
///
///     https://khandaq.org/<kind>#<body>     what is shared, copied and put in the QR code
///     khandaq://<kind>/<body>               "Open in Khandaq" on the invitation page
///     tox:<ID>, khandaq:group:<key>, ...    the links of before, read into the same targets
///
/// The parser takes the raw text and never decodes anything: no URL class touches the body (LINKS §4, platform
/// notes). Everything here is pure; the router (KhandaqLinkRouter) decides what the app does with a result.
enum KhandaqLink {
    static let host = "khandaq.org"
    static let appScheme = "khandaq"
    static let legacyScheme = "tox"
    static let maxInputChars = 2048
    static let checkHexChars = 6
    static let pendingTTLSeconds: Int64 = 7 * 24 * 3600
    static let toxIdHex = 76
    static let keyHex = 64
    static let labelHex = 6

    struct KindSpec: Equatable {
        let maxVersion: Int
        let idHex: Int
        let nameMaxBytes: Int
    }

    /// The kinds this client reads. A letter that is not here parses as `unsupported_kind` ("update Khandaq").
    static let kinds: [String: KindSpec] = [
        "u": KindSpec(maxVersion: 1, idHex: toxIdHex, nameMaxBytes: 64),
        "g": KindSpec(maxVersion: 1, idHex: keyHex, nameMaxBytes: 48),
    ]
    /// Letters kept for later kinds (a call, a message, a section of the app): they parse like any unknown letter.
    static let reservedKinds = ["c", "m", "s"]

    enum Form: String {
        case web
        case scheme
        case tox
        case khandaqGroup = "khandaq_group"
        case khandaqAdd = "khandaq_add"
    }

    /// Why a text is not a link this client opens; the raw values are the codes of the contract.
    enum Refusal: String {
        case empty
        case badChars = "bad_chars"
        case tooLong = "too_long"
        case notALink = "not_a_link"
        case foreignScheme = "foreign_scheme"
        case foreignHost = "foreign_host"
        case damaged
        case unsupportedKind = "unsupported_kind"
        case unsupportedVersion = "unsupported_version"
        case unsupportedForm = "unsupported_form"
        /// find(_:) only: the pasted text holds none of our links.
        case noLink = "no_link"

        /// What the app says (LINKS §4.1); nil: nothing at all.
        var message: Message? {
            switch self {
                case .empty:
                    return nil
                case .badChars, .tooLong, .damaged:
                    return .damaged
                case .unsupportedKind, .unsupportedVersion, .unsupportedForm:
                    return .update
                case .notALink, .foreignScheme, .foreignHost, .noLink:
                    return .notKhandaq
            }
        }

        /// One of our links that this client refuses: kept until the profile is open, so it can say why then.
        var isOurs: Bool {
            switch self {
                case .damaged, .unsupportedKind, .unsupportedVersion, .unsupportedForm:
                    return true
                default:
                    return false
            }
        }
    }

    /// What is wrong with a damaged link: for logs and QA, never for the screen.
    enum Damage: String {
        case body
        case check
        case segments
        case id
        case toxChecksum = "tox_checksum"
        case name
    }

    enum Message: String {
        case damaged
        case update
        case notKhandaq = "not_khandaq"

        var text: String {
            return String(localized: "link_error_" + rawValue)
        }
    }

    /// A link that parsed: a person (`u`) or a group (`g`).
    struct Target: Equatable {
        let kind: String
        let version: Int
        let form: Form
        /// `u`: the Tox ID, 76 upper-case hex digits; `g`: the group's chat id, 64.
        let ident: String
        /// The name the link gives, as it is in the link: a hint, shown only through `displayName`.
        let nameHint: String?

        /// The 64 hex digits of the key: the person's public key, or the group's chat id.
        var publicKey: String {
            return String(ident.prefix(KhandaqLink.keyHex))
        }

        /// The antispam of a person's ID.
        var nospam: String? {
            guard kind == "u" else {
                return nil
            }
            return String(ident.dropFirst(KhandaqLink.keyHex).prefix(8))
        }

        /// The web form of the same target and hint: what is kept as pending and what Copy puts.
        var canonical: String {
            return KhandaqLink.web(kind, KhandaqLink.body(kind, ident, nameHint))
        }

        /// "#A1B2C3", the short label of docs/NAMES.md §5.2: to recognise a key, never a security check.
        var label: String {
            return "#" + String(publicKey.suffix(KhandaqLink.labelHex))
        }

        /// The hint as the app shows it (docs/NAMES.md §5 for a person, §8 for a group); "" shows the label.
        var displayName: String {
            guard let hint = nameHint else {
                return ""
            }
            return kind == "u" ? KhandaqNames.sanitizeIncomingName(hint) : KhandaqNames.sanitizeDisplayText(hint)
        }
    }

    enum Parsed: Equatable {
        case link(Target)
        case refused(Refusal, Damage?)

        var target: Target? {
            if case .link(let target) = self {
                return target
            }
            return nil
        }
    }

    enum BuildError: Error, Equatable {
        case unknownKind
        case badId
        case badChecksum

        /// The words of the reference builder, which the vectors expect.
        var contractText: String {
            switch self {
                case .unknownKind:
                    return "unknown kind"
                case .badId:
                    return "bad id"
                case .badChecksum:
                    return "bad Tox ID checksum"
            }
        }
    }
}

// MARK: - Parse

extension KhandaqLink {
    /// One link, whatever brought it (LINKS §4). The order of the tests is part of the contract.
    static func parse(_ text: String) -> Parsed {
        let trimmed = trimmedScalars(text)
        guard !trimmed.isEmpty else {
            return .refused(.empty, nil)
        }
        guard trimmed.allSatisfy({ $0.value >= 0x21 && $0.value <= 0x7E }) else {
            return .refused(.badChars, nil)
        }
        guard trimmed.count <= maxInputChars else {
            return .refused(.tooLong, nil)
        }
        let s = trimmed.map { UInt8($0.value) }
        guard let colon = s.firstIndex(of: Ascii.colon), colon > 0, isScheme(Array(s[..<colon])) else {
            return .refused(.notALink, nil)
        }
        let scheme = lowered(Array(s[..<colon]))
        let rest = Array(s[(colon + 1)...])
        switch scheme {
            case "https":
                return parseWeb(rest)
            case appScheme:
                return parseApp(rest)
            case legacyScheme:
                return parseTox(rest)
            default:
                return .refused(.foreignScheme, nil)
        }
    }

    private static func parseWeb(_ rest: [UInt8]) -> Parsed {
        guard rest.starts(with: Ascii.slashes) else {
            return .refused(.notALink, nil)
        }
        let afterSlashes = Array(rest.dropFirst(2))
        let end = firstIndex(in: afterSlashes, of: Ascii.pathEnds)
        // No userinfo, no port, no trailing dot, no other host: the authority as a whole, without case.
        guard lowered(Array(afterSlashes[..<end])) == host else {
            return .refused(.foreignHost, nil)
        }
        let tail = Array(afterSlashes[end...])
        let hash = tail.firstIndex(of: Ascii.hash)
        let fragment = hash.map { Array(tail[($0 + 1)...]) }
        let beforeFragment = hash.map { Array(tail[..<$0]) } ?? tail
        // The query is dropped unread, whatever it holds.
        let path = Array(beforeFragment[..<(beforeFragment.firstIndex(of: Ascii.question) ?? beforeFragment.endIndex)])
        let kind: String
        if path.count == 2, path[0] == Ascii.slash, isKindLetter(path[1]) {
            kind = string(Array(path[1...]))
        }
        else if path.count >= 3, path[0] == Ascii.slash, isKindLetter(path[1]), path[2] == Ascii.slash {
            // /<kind>/<alias>: kept for short aliases (LINKS §12), so this version already says "update".
            return .refused(.unsupportedForm, nil)
        }
        else {
            return .refused(.notALink, nil)
        }
        guard let body = fragment, !body.isEmpty else {
            return .refused(.damaged, .body)
        }
        return parseBody(kind: kind, body: body, form: .web)
    }

    private static func parseApp(_ rest: [UInt8]) -> Parsed {
        if rest.count >= 6, lowered(Array(rest[..<6])) == "group:" {
            return legacyGroup(Array(rest[6...]), form: .khandaqGroup)
        }
        guard rest.starts(with: Ascii.slashes) else {
            return .refused(.notALink, nil)
        }
        let afterSlashes = Array(rest.dropFirst(2))
        let end = firstIndex(in: afterSlashes, of: Ascii.pathEnds)
        let hostBytes = Array(afterSlashes[..<end]).map(lowerByte)
        let tail = Array(afterSlashes[end...])
        if hostBytes.count == 1, isKindLetter(hostBytes[0]) {
            guard tail.first == Ascii.slash else {
                return .refused(.damaged, .body)
            }
            let body = Array(tail.dropFirst())
            guard !body.isEmpty, firstIndex(in: body, of: Ascii.pathEnds) == body.endIndex else {
                return .refused(.damaged, .body)
            }
            return parseBody(kind: string(hostBytes), body: body, form: .scheme)
        }
        switch string(hostBytes) {
            case "group":
                let path = Array(tail[..<firstIndex(in: tail, of: Ascii.queryEnds)])
                guard path.first == Ascii.slash else {
                    return .refused(.damaged, .id)
                }
                let key = path.count > 1 && path.last == Ascii.slash ? Array(path[1..<(path.count - 1)]) : Array(path[1...])
                return legacyGroup(key, form: .khandaqGroup)
            case "add":
                let path = Array(tail[..<firstIndex(in: tail, of: Ascii.queryEnds)])
                guard path.isEmpty || path == [Ascii.slash] else {
                    return .refused(.damaged, .id)
                }
                var query: [UInt8] = []
                if let question = tail.firstIndex(of: Ascii.question) {
                    let afterQuestion = Array(tail[(question + 1)...])
                    query = Array(afterQuestion[..<(afterQuestion.firstIndex(of: Ascii.hash) ?? afterQuestion.endIndex)])
                }
                var value: [UInt8]?
                for rawPair in query.split(separator: Ascii.ampersand, omittingEmptySubsequences: false) {
                    let pair = Array(rawPair)
                    let equals = pair.firstIndex(of: Ascii.equals)
                    let name = equals.map { Array(pair[..<$0]) } ?? pair
                    if lowered(name) == "id" {
                        value = equals.map { Array(pair[($0 + 1)...]) } ?? []
                        break
                    }
                }
                guard let id = value else {
                    return .refused(.damaged, .id)
                }
                return legacyContact(id, form: .khandaqAdd)
            default:
                // khandaq://share, khandaq://qa/... are routes of the platform, dispatched before the router.
                return .refused(.notALink, nil)
        }
    }

    private static func parseTox(_ rest: [UInt8]) -> Parsed {
        var payload = rest.starts(with: Ascii.slashes) ? Array(rest.dropFirst(2)) : rest
        payload = Array(payload[..<firstIndex(in: payload, of: Ascii.queryEnds)])
        while payload.last == Ascii.slash {
            payload.removeLast()
        }
        switch payload.count {
            case toxIdHex:
                return legacyContact(payload, form: .tox)
            case keyHex:
                // Android has always read tox:<64 hex> as a public group (ToxLink.java); kept.
                return legacyGroup(payload, form: .tox)
            default:
                return .refused(.damaged, .id)
        }
    }

    private static func legacyContact(_ bytes: [UInt8], form: Form) -> Parsed {
        guard bytes.count == toxIdHex, bytes.allSatisfy(isAnyHex) else {
            return .refused(.damaged, .id)
        }
        let id = string(bytes).uppercased()
        guard AirToxId.checkMatches(id) else {
            return .refused(.damaged, .toxChecksum)
        }
        return .link(Target(kind: "u", version: 1, form: form, ident: id, nameHint: nil))
    }

    private static func legacyGroup(_ bytes: [UInt8], form: Form) -> Parsed {
        guard bytes.count == keyHex, bytes.allSatisfy(isAnyHex) else {
            return .refused(.damaged, .id)
        }
        return .link(Target(kind: "g", version: 1, form: form, ident: string(bytes).uppercased(), nameHint: nil))
    }

    /// The body every kind and version keeps: <version>.<field>[.<field>...].<check> (LINKS §2, §4 step 8).
    private static func parseBody(kind: String, body: [UInt8], form: Form) -> Parsed {
        guard !body.isEmpty, body.allSatisfy(isBodyByte) else {
            return .refused(.damaged, .body)
        }
        let segments = body.split(separator: Ascii.dot, omittingEmptySubsequences: false).map { Array($0) }
        guard segments.count >= 3, !segments.contains(where: { $0.isEmpty }), isVersion(segments[0]) else {
            return .refused(.damaged, .body)
        }
        let check = segments[segments.count - 1]
        guard check.count == checkHexChars, check.allSatisfy(isUpperHex) else {
            return .refused(.damaged, .body)
        }
        // The check covers the whole body, so a cut or an edit anywhere is caught here, before the kind and the
        // version are looked at: an old client still tells "damaged" from "too new for me".
        guard string(check) == linkCheck(kind: kind, head: string(Array(body[..<(body.count - checkHexChars - 1)]))) else {
            return .refused(.damaged, .check)
        }
        guard let spec = kinds[kind] else {
            return .refused(.unsupportedKind, nil)
        }
        guard let version = Int(string(segments[0])), version <= spec.maxVersion else {
            return .refused(.unsupportedVersion, nil)
        }
        let fields = Array(segments[1..<(segments.count - 1)])
        guard fields.count == 1 || fields.count == 2 else {
            return .refused(.damaged, .segments)
        }
        guard fields[0].count == spec.idHex, fields[0].allSatisfy(isUpperHex) else {
            return .refused(.damaged, .id)
        }
        let ident = string(fields[0])
        if kind == "u", !AirToxId.checkMatches(ident) {
            return .refused(.damaged, .toxChecksum)
        }
        var hint: String?
        if fields.count == 2 {
            guard let decoded = decodeNameHint(string(fields[1]), maxBytes: spec.nameMaxBytes) else {
                return .refused(.damaged, .name)
            }
            hint = decoded
        }
        return .link(Target(kind: kind, version: version, form: form, ident: ident, nameHint: hint))
    }
}

// MARK: - Build

extension KhandaqLink {
    /// The canonical link of a target: the web form (shared, copied, the QR code) or the scheme form.
    static func build(kind: String, ident: String, name: String?, form: Form = .web) throws -> String {
        let id = try checkedIdent(kind: kind, ident: ident)
        let body = KhandaqLink.body(kind, id, nameHint(kind: kind, name: name))
        return form == .scheme ? scheme(kind, body) : web(kind, body)
    }

    /// The link of the open profile, for You and the last page of first launch. A Tox ID that does not check out
    /// (never the case for toxcore's own) gives the ID itself, as the QR code held before links.
    static func ownLink(address: String, name: String?) -> String {
        return (try? build(kind: "u", ident: address, name: name)) ?? address
    }

    /// KHANDAQ (task 46, LINKS §5): the link of an open group, as its dossier copies it, shares it and shows it as a
    /// QR code, with its name as the hint; nil for an ID that is no group's key.
    static func groupLink(chatId: String, name: String?) -> String? {
        return try? build(kind: "g", ident: chatId, name: name)
    }

    /// What goes into a link for `name`: "" means no name field (LINKS §5).
    /// `u`: the name as other clients show it, then whole words while they fit in 64 UTF-8 bytes.
    /// `g`: the group's name as shown, cut at a code point to 48 bytes, spaces trimmed.
    static func nameHint(kind: String, name: String?) -> String {
        guard let name = name, !name.isEmpty, let spec = kinds[kind] else {
            return ""
        }
        if kind == "u" {
            var kept: [String] = []
            for word in KhandaqNames.sanitizeIncomingName(name).components(separatedBy: " ") {
                guard !word.isEmpty, (kept + [word]).joined(separator: " ").utf8.count <= spec.nameMaxBytes else {
                    break
                }
                kept.append(word)
            }
            return kept.joined(separator: " ")
        }
        var scalars = Array(KhandaqNames.sanitizeDisplayText(name).unicodeScalars)
        while String(String.UnicodeScalarView(scalars)).utf8.count > spec.nameMaxBytes {
            scalars.removeLast()
        }
        while scalars.first == " " {
            scalars.removeFirst()
        }
        while scalars.last == " " {
            scalars.removeLast()
        }
        return String(String.UnicodeScalarView(scalars))
    }

    /// The last segment of every body: SHA-256 of "<kind>#<body before the check>", first three bytes, upper-case
    /// hex. The same rule for every kind and version.
    static func linkCheck(kind: String, head: String) -> String {
        let digest = SHA256.hash(data: Data((kind + "#" + head).utf8))
        return digest.prefix(checkHexChars / 2).map { String(format: "%02X", $0) }.joined()
    }

    static func body(_ kind: String, _ ident: String, _ hint: String?) -> String {
        var parts = ["1", ident]
        if let hint = hint, !hint.isEmpty {
            parts.append(base64url(Data(hint.utf8)))
        }
        let head = parts.joined(separator: ".")
        return head + "." + linkCheck(kind: kind, head: head)
    }

    static func web(_ kind: String, _ body: String) -> String {
        return "https://" + host + "/" + kind + "#" + body
    }

    static func scheme(_ kind: String, _ body: String) -> String {
        return appScheme + "://" + kind + "/" + body
    }

    private static func checkedIdent(kind: String, ident: String) throws -> String {
        guard let spec = kinds[kind] else {
            throw BuildError.unknownKind
        }
        let id = ident.uppercased()
        guard id.utf8.count == spec.idHex, id.utf8.allSatisfy(isUpperHex) else {
            throw BuildError.badId
        }
        if kind == "u", !AirToxId.checkMatches(id) {
            throw BuildError.badChecksum
        }
        return id
    }
}

// MARK: - Find in pasted text, and the pending rule

extension KhandaqLink {
    /// Unicode White_Space: what separates the words of pasted text (LINKS §6).
    private static let whiteSpace: Set<UInt32> = Set<UInt32>([0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x20, 0x85, 0xA0, 0x1680, 0x2028,
                                                              0x2029, 0x202F, 0x205F, 0x3000]).union(UInt32(0x2000)...UInt32(0x200A))
    private static let leadingWrappers = Set("<([{\"'«“‘„".unicodeScalars)
    private static let trailingWrappers = Set(">)]}\"'».,;:!?“”’".unicodeScalars)

    /// The first link in `text` that parses; else the first of our links that does not (so the app can say why);
    /// else `no_link`. A word counts only if it starts with one of our schemes once the wrappers around it are
    /// gone: a link glued to a word or inside another address is not dug out.
    static func find(_ text: String) -> Parsed {
        return findWord(text).parsed
    }

    /// What `find` gives, and the word it read that from once the wrappers around it are gone: the link as the text
    /// holds it, for the router (KHANDAQ, parity CNT-03: the codes of a picture, AirQrCodes); nil with `no_link`.
    static func findWord(_ text: String) -> (parsed: Parsed, word: String?) {
        var refused: (parsed: Parsed, word: String?)?
        for word in words(text) {
            var scalars = word
            while let first = scalars.first, leadingWrappers.contains(first) {
                scalars.removeFirst()
            }
            while let last = scalars.last, trailingWrappers.contains(last) {
                scalars.removeLast()
            }
            let candidate = String(String.UnicodeScalarView(scalars))
            let lower = candidate.lowercased()
            guard lower.hasPrefix("https://") || lower.hasPrefix(appScheme + ":") || lower.hasPrefix(legacyScheme + ":") else {
                continue
            }
            let result = parse(candidate)
            switch result {
                case .link:
                    return (result, candidate)
                case .refused(let refusal, _):
                    if refused == nil, refusal.isOurs {
                        refused = (result, candidate)
                    }
            }
        }
        if let refused = refused {
            return refused
        }
        return (.refused(.noLink, nil), nil)
    }

    /// Whether a link kept before the profile was open is still delivered: younger than the TTL by the wall clock.
    /// A time in the future means the clock went back, and is not trusted.
    static func pendingIsDue(storedAt: Int64, now: Int64) -> Bool {
        let age = now - storedAt
        return age >= 0 && age < pendingTTLSeconds
    }

    private static func words(_ text: String) -> [[Unicode.Scalar]] {
        var result: [[Unicode.Scalar]] = []
        var word: [Unicode.Scalar] = []
        for scalar in text.unicodeScalars {
            if whiteSpace.contains(scalar.value) {
                if !word.isEmpty {
                    result.append(word)
                    word = []
                }
            }
            else {
                word.append(scalar)
            }
        }
        if !word.isEmpty {
            result.append(word)
        }
        return result
    }
}

// MARK: - Bytes

private extension KhandaqLink {
    enum Ascii {
        static let colon = UInt8(ascii: ":")
        static let slash = UInt8(ascii: "/")
        static let question = UInt8(ascii: "?")
        static let hash = UInt8(ascii: "#")
        static let dot = UInt8(ascii: ".")
        static let ampersand = UInt8(ascii: "&")
        static let equals = UInt8(ascii: "=")
        static let slashes: [UInt8] = [slash, slash]
        static let pathEnds: Set<UInt8> = [slash, question, hash]
        static let queryEnds: Set<UInt8> = [question, hash]
    }

    /// ASCII white space at both ends, nothing else (LINKS §4 step 1), by code point: "\r\n" is one Character.
    static func trimmedScalars(_ text: String) -> [Unicode.Scalar] {
        let space: Set<UInt32> = [0x20, 0x09, 0x0A, 0x0B, 0x0C, 0x0D]
        var scalars = Array(text.unicodeScalars)
        while let last = scalars.last, space.contains(last.value) {
            scalars.removeLast()
        }
        var start = 0
        while start < scalars.count, space.contains(scalars[start].value) {
            start += 1
        }
        return Array(scalars[start...])
    }

    static func firstIndex(in bytes: [UInt8], of set: Set<UInt8>) -> Int {
        return bytes.firstIndex(where: { set.contains($0) }) ?? bytes.endIndex
    }

    static func string(_ bytes: [UInt8]) -> String {
        return String(decoding: bytes, as: UTF8.self)
    }

    static func lowerByte(_ byte: UInt8) -> UInt8 {
        return byte >= 0x41 && byte <= 0x5A ? byte + 0x20 : byte
    }

    static func lowered(_ bytes: [UInt8]) -> String {
        return string(bytes.map(lowerByte))
    }

    static func isLetter(_ byte: UInt8) -> Bool {
        return (byte >= 0x41 && byte <= 0x5A) || (byte >= 0x61 && byte <= 0x7A)
    }

    static func isDigit(_ byte: UInt8) -> Bool {
        return byte >= 0x30 && byte <= 0x39
    }

    static func isKindLetter(_ byte: UInt8) -> Bool {
        return byte >= 0x61 && byte <= 0x7A
    }

    static func isUpperHex(_ byte: UInt8) -> Bool {
        return isDigit(byte) || (byte >= 0x41 && byte <= 0x46)
    }

    static func isAnyHex(_ byte: UInt8) -> Bool {
        return isUpperHex(byte) || (byte >= 0x61 && byte <= 0x66)
    }

    /// [A-Za-z0-9_-]: a field of a body, and base64url.
    static func isSegmentByte(_ byte: UInt8) -> Bool {
        return isLetter(byte) || isDigit(byte) || byte == UInt8(ascii: "-") || byte == UInt8(ascii: "_")
    }

    static func isBodyByte(_ byte: UInt8) -> Bool {
        return isSegmentByte(byte) || byte == Ascii.dot
    }

    /// [A-Za-z][A-Za-z0-9+.-]*
    static func isScheme(_ bytes: [UInt8]) -> Bool {
        guard let first = bytes.first, isLetter(first) else {
            return false
        }
        return bytes.allSatisfy { isLetter($0) || isDigit($0) || $0 == UInt8(ascii: "+") || $0 == Ascii.dot || $0 == UInt8(ascii: "-") }
    }

    /// 1..999 without a leading zero.
    static func isVersion(_ bytes: [UInt8]) -> Bool {
        guard let first = bytes.first, first != UInt8(ascii: "0"), bytes.count <= 3 else {
            return false
        }
        return bytes.allSatisfy(isDigit)
    }

    static func base64url(_ data: Data) -> String {
        var text = data.base64EncodedString()
        text = text.replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
        while text.hasSuffix("=") {
            text.removeLast()
        }
        return text
    }

    /// The bytes of `text` only when it is the one canonical unpadded base64url spelling of them.
    static func base64urlDecodeStrict(_ text: String) -> Data? {
        let bytes = Array(text.utf8)
        guard !bytes.isEmpty, bytes.count % 4 != 1, bytes.allSatisfy(isSegmentByte) else {
            return nil
        }
        let padded = text.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
            + String(repeating: "=", count: (4 - bytes.count % 4) % 4)
        guard let data = Data(base64Encoded: padded), base64url(data) == text else {
            return nil
        }
        return data
    }

    /// The name of a body: strict base64url, 1...max bytes, no NUL, strict UTF-8 (no overlong forms, no surrogates).
    static func decodeNameHint(_ segment: String, maxBytes: Int) -> String? {
        guard let data = base64urlDecodeStrict(segment), data.count >= 1, data.count <= maxBytes, !data.contains(0) else {
            return nil
        }
        var iterator = data.makeIterator()
        var decoder = UTF8()
        var scalars = String.UnicodeScalarView()
        while true {
            switch decoder.decode(&iterator) {
                case .scalarValue(let scalar):
                    scalars.append(scalar)
                case .emptyInput:
                    return String(scalars)
                case .error:
                    return nil
            }
        }
    }
}
