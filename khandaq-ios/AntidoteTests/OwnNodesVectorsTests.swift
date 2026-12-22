// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 45, NET-08, docs/NETWORK.md rules 53 to 59): the rules of a person's own bootstrap nodes against every
 case of tools/own-nodes/own_nodes_vectors.json, read from the checkout the tests were built from: the four fields of a
 node, the list of 8, Delete, what a pass takes of a node, its state, the value of row 6, the line of none answering and
 the save toxcore starts with under Only my nodes (OwnNodes, OCTToxSaveSections), and the words of each code. The cases
 of Android alone (Tor, Direct connections only, marked "android") and the old keys of Android's debug builds (rule 61,
 "migrations") are not iOS's. Every family is counted: a case the file gains or loses shows here.
 */
final class OwnNodesVectorsTests: XCTestCase {
    /// The cases of each family, as tools/own-nodes/build_own_nodes_vectors.py prints them.
    private static let familyCounts: [String: Int] = [
        "inputs": 63, "lists": 12, "deletes": 4, "uses": 13, "states": 13, "rows": 5, "noneAnswers": 7, "saves": 10,
        "migrations": 8,
    ]

    func testEveryFamilyHasItsNumberOfCases() throws {
        let all = try XCTUnwrap(try vectors()["cases"] as? [String: Any])
        XCTAssertEqual(Set(all.keys), Set(OwnNodesVectorsTests.familyCounts.keys), "a family the tests do not know")
        for (family, count) in OwnNodesVectorsTests.familyCounts {
            XCTAssertEqual((all[family] as? [Any])?.count, count, family)
        }
    }

    func testTheLimitAndThePlaceOfTheseTestsAreTheContracts() throws {
        let file = try vectors()
        XCTAssertEqual((file["maxNodes"] as? NSNumber)?.intValue, OwnNodes.maxNodes)
        let tests = try XCTUnwrap(file["tests"] as? [String: String])
        XCTAssertEqual(tests["ios"], "khandaq-ios/AntidoteTests/OwnNodesVectorsTests.swift")
    }

    // MARK: - Rule 53: the fields and the list

    func testTheFourFieldsMakeANodeOrSayWhichOfThemAreAtFault() throws {
        for item in try cases("inputs") {
            let says = try XCTUnwrap(item["says"] as? String)
            let input = OwnNodes.node(address: try text(item, "address"), port: try text(item, "port"),
                                      key: try text(item, "key"), tcpPort: try text(item, "tcpPort"),
                                      ownProxy: try flag(item, "ownProxy"))
            let gives = try XCTUnwrap(item["gives"] as? [String: Any], says)
            if let node = gives["node"] {
                XCTAssertEqual(input, .node(try ownNode(node)), says)
            }
            else {
                let codes = try XCTUnwrap(gives["refused"] as? [String], says)
                XCTAssertEqual(input, .refused(try codes.map { try refusal($0) }), says)
            }
        }
    }

    func testTheListTakesANodeOrRefusesItWhole() throws {
        for item in try cases("lists") {
            let says = try XCTUnwrap(item["says"] as? String)
            let list = try nodes(item["list"])
            let put = OwnNodes.put(try ownNode(item["put"]), in: list,
                                   replacing: (item["replacing"] as? NSNumber)?.intValue)
            let gives = try XCTUnwrap(item["gives"] as? [String: Any], says)
            if let code = gives["refused"] as? String {
                XCTAssertEqual(put, .refused(try refusal(code)), says)
            }
            else {
                XCTAssertEqual(put, .list(try nodes(gives["list"])), says)
            }
        }
    }

    // MARK: - Rule 54: Delete

    func testDeleteAsksItsQuestionAndTheLastNodeTakesOnlyMyNodesWithIt() throws {
        for item in try cases("deletes") {
            let says = try XCTUnwrap(item["says"] as? String)
            let index = try XCTUnwrap((item["index"] as? NSNumber)?.intValue, says)
            let deleted = OwnNodes.delete(at: index, from: try nodes(item["list"]),
                                          onlyMine: try flag(item, "onlyMine"))
            let gives = try XCTUnwrap(item["gives"] as? [String: Any], says)
            XCTAssertEqual(deleted.asks.rawValue, gives["asks"] as? String, says)
            XCTAssertEqual(deleted.list, try nodes(gives["list"]), says)
            XCTAssertEqual(deleted.onlyMine, try flag(gives, "onlyMine"), says)
        }
    }

    // MARK: - Rules 56 and 58: what a pass takes, the states, the row and the line

    func testAPassTakesOfANodeWhatUseUDPUseIPv6AndTheOwnProxyLet() throws {
        var ran = 0
        for item in try cases("uses") where !(item["android"] as? Bool ?? false) {
            let says = try XCTUnwrap(item["says"] as? String)
            // iOS has neither Tor nor Direct connections only: a case of either is Android's.
            let proxy = try XCTUnwrap(item["proxy"] as? String, says)
            XCTAssertTrue(["none", "own"].contains(proxy), says)
            XCTAssertFalse(try flag(item, "directOnly"), says)
            let use = OwnNodes.use(kind: try kind(item["kind"]), udp: try flag(item, "udp"),
                                   ipv6: try flag(item, "ipv6"), ownProxy: proxy == "own")
            XCTAssertEqual(use, try ownNodeUse(item["gives"]), says)
            ran += 1
        }
        XCTAssertEqual(ran, 10, "the cases of iOS")
    }

    func testTheStateUnderANode() throws {
        for item in try cases("states") {
            let says = try XCTUnwrap(item["says"] as? String)
            let lookup = try XCTUnwrap(OwnNodeLookup(rawValue: try text(item, "lookup")), says)
            let state = OwnNodes.state(use: try ownNodeUse(item["use"]), kind: try kind(item["kind"]), lookup: lookup,
                                       connected: try flag(item, "connected"),
                                       unanswered: try XCTUnwrap((item["unanswered"] as? NSNumber)?.intValue, says))
            XCTAssertEqual(state.rawValue, item["gives"] as? String, says)
        }
    }

    func testTheValueOfRowSix() throws {
        for item in try cases("rows") {
            let says = try XCTUnwrap(item["says"] as? String)
            let count = try XCTUnwrap((item["count"] as? NSNumber)?.intValue, says)
            XCTAssertEqual(OwnNodes.row(count: count, onlyMine: try flag(item, "onlyMine")).rawValue,
                           item["gives"] as? String, says)
        }
    }

    func testTheLineOfNoneAnswering() throws {
        for item in try cases("noneAnswers") {
            let says = try XCTUnwrap(item["says"] as? String)
            let codes = try XCTUnwrap(item["states"] as? [String], says)
            let states = try codes.map { try XCTUnwrap(OwnNodeState(rawValue: $0), $0) }
            XCTAssertEqual(OwnNodes.noneAnswers(onlyMine: try flag(item, "onlyMine"), online: try flag(item, "online"),
                                                states: states),
                           try flag(item, "gives"), says)
        }
    }

    // MARK: - Rule 55: the save

    func testTheSaveLosesTheNodesOfTheLastRunAndNothingElse() throws {
        XCTAssertEqual(OCTToxSaveSections.networkTypes.map { $0.intValue }, [2, 10, 11])
        XCTAssertNil(OCTToxSaveSections.withoutNetworkSections(nil, parsed: nil))
        for item in try cases("saves") {
            let says = try XCTUnwrap(item["says"] as? String)
            let save = try unhex(try text(item, "save"))
            let gives = try XCTUnwrap(item["gives"] as? [String: Any], says)
            var parsed: ObjCBool = false
            let cut = try XCTUnwrap(OCTToxSaveSections.withoutNetworkSections(save, parsed: &parsed), says)
            XCTAssertEqual(hex(cut), gives["bytes"] as? String, says)
            XCTAssertEqual(parsed.boolValue, try flag(gives, "parsed"), says)
        }
    }

    // MARK: - The words (tools/settings/settings_words.json)

    /// Each code of the vectors has the words the contract names for it: the key iOS gives them in
    /// settings_words.json, translated into every language the app ships.
    func testEveryCodeHasTheWordsOfTheContract() throws {
        let words = try XCTUnwrap(try vectors()["words"] as? [String: Any])
        let ios = try iosKeys()
        func key(_ id: Any?) throws -> String {
            let name = try XCTUnwrap(id as? String)
            return try XCTUnwrap(ios[name], "\(name) has no key of iOS")
        }
        var keys: [String] = []
        for (code, id) in try XCTUnwrap(words["refusals"] as? [String: Any]) {
            XCTAssertEqual(try refusal(code).wordKey, try key(id), code)
            keys.append(try key(id))
        }
        for (code, id) in try XCTUnwrap(words["states"] as? [String: Any]) {
            XCTAssertEqual(try XCTUnwrap(OwnNodeState(rawValue: code), code).wordKey, try key(id), code)
            keys.append(try key(id))
        }
        for (code, id) in try XCTUnwrap(words["rows"] as? [String: Any]) {
            XCTAssertEqual(try XCTUnwrap(OwnNodesRow(rawValue: code), code).wordKey, try key(id), code)
            keys.append(try key(id))
        }
        for (code, id) in try XCTUnwrap(words["questions"] as? [String: Any]) {
            XCTAssertEqual(try XCTUnwrap(OwnNodesQuestion(rawValue: code), code).wordKey, try key(id), code)
            keys.append(try key(id))
        }
        XCTAssertEqual(OwnNodes.noneAnswersWordKey, try key(words["noneAnswers"]))
        keys.append(OwnNodes.noneAnswersWordKey)
        // Every word of the screens, beside those of the codes.
        let screens = ios.filter { $0.key.hasPrefix("network.own_nodes") }.map { $0.value }
        XCTAssertEqual(screens.count, 31, "the words of network.own_nodes")
        assertTranslated(Array(Set(keys + screens)).sorted())
    }

    // MARK: - Reading the vectors

    private func ownNode(_ any: Any?) throws -> OwnNode {
        let fields = try XCTUnwrap(any as? [String: Any])
        return OwnNode(address: try text(fields, "address"), kind: try kind(fields["kind"]),
                       port: try XCTUnwrap((fields["port"] as? NSNumber)?.intValue),
                       key: try text(fields, "key"),
                       tcpPort: try XCTUnwrap((fields["tcpPort"] as? NSNumber)?.intValue))
    }

    private func nodes(_ any: Any?) throws -> [OwnNode] {
        let list = try XCTUnwrap(any as? [Any])
        return try list.map { try ownNode($0) }
    }

    private func kind(_ any: Any?) throws -> OwnNodeKind {
        let name = try XCTUnwrap(any as? String)
        return try XCTUnwrap(OwnNodeKind(rawValue: name), name)
    }

    private func refusal(_ code: String) throws -> OwnNodeRefusal {
        return try XCTUnwrap(OwnNodeRefusal(rawValue: code), code)
    }

    /// {"bootstrap": true, "udp": x, "relay": y} or {"notUsed": state}.
    private func ownNodeUse(_ any: Any?) throws -> OwnNodeUse {
        let fields = try XCTUnwrap(any as? [String: Any])
        if let state = fields["notUsed"] as? String {
            return .notUsed(try XCTUnwrap(OwnNodeState(rawValue: state), state))
        }
        XCTAssertEqual(fields["bootstrap"] as? Bool, true, "a node that is used is bootstrapped")
        return .used(udp: try flag(fields, "udp"), relay: try flag(fields, "relay"))
    }

    private func text(_ item: [String: Any], _ name: String) throws -> String {
        return try XCTUnwrap(item[name] as? String, name)
    }

    private func flag(_ item: [String: Any], _ name: String) throws -> Bool {
        return try XCTUnwrap(item[name] as? Bool, name)
    }

    private func hex(_ data: Data) -> String {
        return data.map { String(format: "%02x", $0) }.joined()
    }

    private func unhex(_ text: String) throws -> Data {
        let digits = Array(text.utf8)
        XCTAssertEqual(digits.count % 2, 0, text)
        var data = Data()
        var index = 0
        while index + 1 < digits.count {
            let pair = String(decoding: digits[index...(index + 1)], as: UTF8.self)
            data.append(try XCTUnwrap(UInt8(pair, radix: 16), pair))
            index += 2
        }
        return data
    }

    private func cases(_ family: String) throws -> [[String: Any]] {
        let all = try XCTUnwrap(try vectors()["cases"] as? [String: Any])
        let list = try XCTUnwrap(all[family] as? [[String: Any]], family)
        XCTAssertFalse(list.isEmpty, "\(family) has cases")
        return list
    }

    /// The repository the tests were built from.
    private func repository() -> URL {
        return URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
    }

    private func vectors() throws -> [String: Any] {
        let url = repository().appendingPathComponent("tools/own-nodes/own_nodes_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    /// The key iOS gives each word of tools/settings/settings_words.json, by the word's id.
    private func iosKeys() throws -> [String: String] {
        let url = repository().appendingPathComponent("tools/settings/settings_words.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        let file = try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        let words = try XCTUnwrap(file["words"] as? [[String: Any]])
        var keys: [String: String] = [:]
        for word in words {
            if let id = word["id"] as? String, let key = word["ios"] as? String {
                keys[id] = key
            }
        }
        return keys
    }
}
