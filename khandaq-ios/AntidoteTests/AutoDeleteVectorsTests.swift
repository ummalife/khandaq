// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/// KHANDAQ (task 31, docs/AUTO-DELETE.md): the rules of auto-delete against every case of
/// tools/auto-delete/auto_delete_vectors.json, read from the checkout the tests were built from: the periods and their
/// names, the three packets byte by byte and the ones a reader drops, who has a timer, the timer of a chat with a person
/// (a packet that comes, a change made here, two devices run through changes and deliveries), our own timer in a group,
/// the end of a message, which of two ends is kept, the ends sent again to a member who joins, the time left, serves and
/// backups, the default timer of a chat that begins, and which relayed end of a group is taken (version 2.1)
/// (OCTAutoDelete). Every family is counted: a case the file gains or loses shows here.
final class AutoDeleteVectorsTests: XCTestCase {
    /// The cases of each family, as tools/auto-delete/build_auto_delete_vectors.py prints them.
    private static let familyCounts: [String: Int] = [
        "periods": 38, "packets": 8, "drops": 22, "may": 12, "person": 14, "set": 9, "scenarios": 8, "expiry": 23,
        "ends": 5, "resend": 2, "remaining": 10, "serve": 7, "newChat": 10, "privateEnds": 16, "relayed": 10,
    ]

    func testEveryFamilyHasItsNumberOfCases() throws {
        let all = try XCTUnwrap(try vectors()["cases"] as? [String: Any])
        XCTAssertEqual(Set(all.keys), Set(Self.familyCounts.keys), "a family the tests do not know, or one gone")
        for (family, count) in Self.familyCounts {
            XCTAssertEqual((all[family] as? [Any])?.count, count, family)
        }
    }

    func testTheConstantsAreTheContracts() throws {
        let c = try XCTUnwrap(try vectors()["constants"] as? [String: Any])
        XCTAssertEqual(int(c["minPeriod"]), kOCTAutoDeleteMinPeriod)
        XCTAssertEqual(int(c["maxPeriod"]), kOCTAutoDeleteMaxPeriod)
        XCTAssertEqual(int(c["hour"]), kOCTAutoDeleteHour)
        XCTAssertEqual(int(c["day"]), kOCTAutoDeleteDay)
        XCTAssertEqual(int(c["week"]), kOCTAutoDeleteWeek)
        XCTAssertEqual(int(c["month"]), kOCTAutoDeleteMonth)
        XCTAssertEqual(int(c["year"]), kOCTAutoDeleteYear)
        XCTAssertEqual((c["offered"] as? [NSNumber])?.map { $0.int64Value }, OCTAutoDelete.offered.map { $0.int64Value })
        XCTAssertEqual((c["other"] as? [NSNumber])?.map { $0.int64Value }, OCTAutoDelete.other.map { $0.int64Value })
        XCTAssertEqual(int(c["serveMarginMs"]), kOCTAutoDeleteServeMarginMs)
        XCTAssertEqual(int(c["keptChanges"]), Int64(kOCTAutoDeleteKeptChanges))
        XCTAssertEqual(int(c["resendMost"]), Int64(kOCTAutoDeleteResendMost))
        XCTAssertEqual(int(c["resendWindowMs"]), kOCTAutoDeleteResendWindowMs)
        XCTAssertEqual(int(c["unconfirmedAfterMs"]), kOCTAutoDeleteUnconfirmedAfterMs)
        XCTAssertEqual(int(c["personSettingId"]), Int64(kOCTAutoDeleteTimerPacketId))
        XCTAssertEqual(int(c["personTagId"]), Int64(kOCTAutoDeleteEndPacketId))
        XCTAssertEqual(int(c["groupTagId"]), Int64(kOCTAutoDeleteGroupEndPacketId))
        XCTAssertEqual(int(c["relayWindowMs"]), kOCTAutoDeleteRelayWindowMs)
        XCTAssertEqual(c["lines"] as? [String], [kOCTAutoDeleteLineOurSet, kOCTAutoDeleteLineOurOff, kOCTAutoDeleteLineOurDefault,
                                                 kOCTAutoDeleteLineTheirSet, kOCTAutoDeleteLineTheirOff,
                                                 kOCTAutoDeleteLineTheirDefault, kOCTAutoDeleteLineOwnSet,
                                                 kOCTAutoDeleteLineOwnOff, kOCTAutoDeleteLineOwnDefault])
    }

    func testAPeriodIsTakenAndNamedAsTheContractSays() throws {
        for item in try cases("periods") {
            let seconds = int(item["seconds"])
            let valid = try XCTUnwrap(item["valid"] as? Bool)
            XCTAssertEqual(seconds == 0 || OCTAutoDelete.isValid(period: seconds), valid, "valid \(seconds)")
            if valid {
                let label = try XCTUnwrap(item["label"] as? [String: Any])
                let name = OCTAutoDelete.name(period: seconds)
                XCTAssertEqual(name.unit, label["unit"] as? String, "unit of \(seconds)")
                XCTAssertEqual(name.count, int(label["count"]), "count of \(seconds)")
            }
        }
    }

    func testEachPacketIsBuiltAndReadByteForByte() throws {
        for item in try cases("packets") {
            let id = item["id"] as? String ?? ""
            let f = try XCTUnwrap(item["fields"] as? [String: Any], id)
            let r = try XCTUnwrap(item["read"] as? [String: Any], id)
            let hex = try XCTUnwrap(item["hex"] as? String, id)
            let data = try XCTUnwrap(Self.unhex(hex), id)
            switch item["kind"] as? String {
                case "personSetting":
                    let built = OCTAutoDelete.timerPacket(period: int(f["period"]), version: int(f["version"]),
                                                          atMs: int(f["at"]), byReceiver: f["byReceiver"] as? Bool ?? false,
                                                          byDefault: f["default"] as? Bool ?? false)
                    XCTAssertEqual(OCTAutoDelete.hex(built), hex, id)
                    let t = try XCTUnwrap(OCTAutoDelete.readTimer(data), id)
                    XCTAssertEqual(t.period, int(r["period"]), id)
                    XCTAssertEqual(t.version, int(r["version"]), id)
                    XCTAssertEqual(t.atMs, int(r["at"]), id)
                    XCTAssertEqual(t.byReceiver, r["byReceiver"] as? Bool, id)
                    XCTAssertEqual(t.byDefault, r["default"] as? Bool, id)
                case "personTag":
                    let kind: OCTAutoDeleteKind = (f["kind"] as? String) == "text" ? .text : .file
                    let anchor = try XCTUnwrap(OCTAutoDelete.anchor(hex: f["anchor"] as? String), id)
                    let built = try XCTUnwrap(OCTAutoDelete.endPacket(kind: kind, anchor: anchor,
                                                                      sentSeconds: int(f["sent"]),
                                                                      period: int(f["period"])), id)
                    XCTAssertEqual(OCTAutoDelete.hex(built), hex, id)
                    let t = try XCTUnwrap(OCTAutoDelete.readEnd(data), id)
                    XCTAssertEqual(Int64(t.kind.rawValue), int(r["kind"]), id)
                    XCTAssertEqual(t.anchorHex, r["anchor"] as? String, id)
                    XCTAssertEqual(t.sentSeconds, int(r["sent"]), id)
                    XCTAssertEqual(t.period, int(r["period"]), id)
                case "groupTag":
                    let text = (f["kind"] as? String) == "text"
                    let anchor = text ? OCTAutoDelete.textAnchor(groupMessageId: UInt32(int(f["messageId"])))
                                      : try XCTUnwrap(OCTAutoDelete.anchor(hex: f["anchor"] as? String), id)
                    let author = try XCTUnwrap(OCTAutoDelete.anchor(hex: f["author"] as? String), id)
                    let built = try XCTUnwrap(OCTAutoDelete.groupEndPacket(kind: text ? .text : .file, anchor: anchor,
                                                                           author: author, sentSeconds: int(f["sent"]),
                                                                           period: int(f["period"])), id)
                    XCTAssertEqual(OCTAutoDelete.hex(built), hex, id)
                    let t = try XCTUnwrap(OCTAutoDelete.readGroupEnd(data), id)
                    XCTAssertEqual(Int64(t.kind.rawValue), int(r["kind"]), id)
                    XCTAssertEqual(t.anchorHex, r["anchor"] as? String, id)
                    XCTAssertEqual(t.authorHex, r["author"] as? String, id)
                    XCTAssertEqual(t.sentSeconds, int(r["sent"]), id)
                    XCTAssertEqual(t.period, int(r["period"]), id)
                default:
                    XCTFail("an unknown kind of packet: \(id)")
            }
        }
    }

    func testAReaderDropsWhatTheContractDrops() throws {
        var kept = 0
        for item in try cases("drops") {
            let id = item["id"] as? String ?? ""
            let why = item["why"] as? String ?? ""
            let data = try XCTUnwrap(Self.unhex(try XCTUnwrap(item["hex"] as? String, id)), id)
            let read: AnyObject?
            switch item["kind"] as? String {
                case "personSetting":
                    read = OCTAutoDelete.readTimer(data)
                case "personTag":
                    read = OCTAutoDelete.readEnd(data)
                case "groupTag":
                    read = OCTAutoDelete.readGroupEnd(data)
                default:
                    XCTFail("an unknown kind of packet: \(id)")
                    continue
            }
            if item["read"] is NSNull || item["read"] == nil {
                XCTAssertNil(read, "\(id): \(why)")
            }
            else {
                XCTAssertNotNil(read, "\(id): \(why)")
                kept += 1
            }
        }
        XCTAssertEqual(kept, 1, "one packet whose unknown flag bits are ignored")
    }

    func testWhoHasATimer() throws {
        for item in try cases("may") {
            let f = try XCTUnwrap(item["facts"] as? [String: Any])
            let chat = f["chat"] as? String
            let offers = OCTAutoDelete.offersTimer(person: chat == "person", saved: chat == "saved",
                                                   community: f["community"] as? Bool ?? false,
                                                   contact: f["contact"] as? Bool ?? true,
                                                   blocked: f["blocked"] as? Bool ?? false,
                                                   member: f["member"] as? Bool ?? true, role: f["role"] as? String)
            XCTAssertEqual(offers, (item["expect"] as? String) == "control", item["name"] as? String ?? "")
        }
    }

    func testAPacket165ThatComes() throws {
        for item in try cases("person") {
            let name = item["name"] as? String ?? ""
            let data = try XCTUnwrap(Self.unhex(try XCTUnwrap(item["hex"] as? String)), name)
            let got = OCTAutoDelete.take(held: try timer(item["held"]), packet: data,
                                         meKeyLower: try XCTUnwrap(item["meKeyLower"] as? Bool, name))
            let x = try XCTUnwrap(item["expect"] as? [String: Any], name)
            XCTAssertEqual(got.held, try timer(x["held"]), name)
            XCTAssertEqual(got.line, x["line"] as? String, name)
            XCTAssertEqual(got.sends, x["answers"] as? Bool, name)
            XCTAssertEqual(got.confirmed?.boolValue, x["confirmed"] as? Bool, name)
        }
    }

    func testAChangeMadeHere() throws {
        for item in try cases("set") {
            let name = item["name"] as? String ?? ""
            let x = try XCTUnwrap(item["expect"] as? [String: Any], name)
            let period = int(item["period"])
            let byDefault = try XCTUnwrap(item["default"] as? Bool, name)
            if (item["chat"] as? String) == "person" {
                let got = OCTAutoDelete.set(held: try timer(item["held"]), period: period, nowMs: int(item["now"]),
                                            byDefault: byDefault)
                XCTAssertEqual(got.held, try timer(x["held"]), name)
                XCTAssertEqual(got.line, x["line"] as? String, name)
                XCTAssertEqual(got.sends, x["sends"] as? Bool, name)
            }
            else {
                let held = int(item["held"])
                let got = OCTAutoDelete.ownLine(from: held, to: period, byDefault: byDefault)
                XCTAssertEqual(got, x["line"] as? String, name)
                XCTAssertEqual(got == nil ? held : period, int(x["held"]), name)
                XCTAssertEqual(x["sends"] as? Bool, false, "\(name): our own timer sends nothing")
            }
        }
    }

    /// Two devices of one chat, A with the lower key, as the reference runs them.
    private final class Pair {
        var held: [String: OCTAutoDeleteTimer] = ["A": OCTAutoDeleteTimer.unset, "B": OCTAutoDeleteTimer.unset]
        var lines: [String: [String]] = ["A": [], "B": []]
        var confirmed: [String: Bool?] = ["A": nil, "B": nil]
        var wire: [String: [Data]] = ["A": [], "B": []]
        var connected = true

        static func other(_ d: String) -> String {
            return d == "A" ? "B" : "A"
        }

        func step(_ s: [String: Any]) throws {
            let who = try XCTUnwrap(s["who"] as? String)
            let now = AutoDeleteVectorsTests.int(s["now"])
            switch s["do"] as? String {
                case "set":
                    let o = OCTAutoDelete.set(held: held[who]!, period: AutoDeleteVectorsTests.int(s["period"]), nowMs: now,
                                              byDefault: s["default"] as? Bool ?? false)
                    held[who] = o.held
                    if let line = o.line {
                        lines[who]!.append(line)
                        confirmed[who] = false
                    }
                    if o.sends && connected {
                        wire[Pair.other(who)]!.append(OCTAutoDelete.timerPacket(of: o.held))
                    }
                case "deliver":
                    guard !wire[who]!.isEmpty else {
                        break
                    }
                    let packet = wire[who]!.removeFirst()
                    let o = OCTAutoDelete.take(held: held[who]!, packet: packet, meKeyLower: who == "A")
                    held[who] = o.held
                    if let line = o.line {
                        lines[who]!.append(line)
                    }
                    if let c = o.confirmed {
                        confirmed[who] = c.boolValue
                    }
                    if o.sends {
                        wire[Pair.other(who)]!.append(OCTAutoDelete.timerPacket(of: o.held))
                    }
                case "forget":
                    held[who] = OCTAutoDeleteTimer.unset
                    confirmed[who] = .some(nil)
                case "disconnect":
                    connected = false
                    wire["A"] = []
                    wire["B"] = []
                case "connect":
                    connected = true
                    for d in ["A", "B"] where held[d]!.version > 0 {
                        wire[Pair.other(d)]!.append(OCTAutoDelete.timerPacket(of: held[d]!))
                    }
                default:
                    XCTFail("an unknown step \(s)")
            }
        }

        func check(_ name: String, _ d: String, _ x: [String: Any]) {
            let t = held[d]!
            XCTAssertEqual(t.period, AutoDeleteVectorsTests.int(x["period"]), "\(name) \(d) period")
            XCTAssertEqual(t.version, AutoDeleteVectorsTests.int(x["version"]), "\(name) \(d) version")
            let changer: String? = t.changer == .nobody ? nil : (t.changer == .me ? d : Pair.other(d))
            XCTAssertEqual(changer, x["changer"] as? String, "\(name) \(d) changer")
            XCTAssertEqual(lines[d]!, x["lines"] as? [String] ?? [], "\(name) \(d) lines")
            XCTAssertEqual(confirmed[d]!, x["confirmed"] as? Bool, "\(name) \(d) confirmed")
            XCTAssertEqual(Int64(wire[d]!.count), AutoDeleteVectorsTests.int(x["waiting"]), "\(name) \(d) waiting")
        }
    }

    func testTwoDevicesSettleOnOneTimer() throws {
        for item in try cases("scenarios") {
            let name = item["name"] as? String ?? ""
            let pair = Pair()
            for s in try XCTUnwrap(item["steps"] as? [[String: Any]], name) {
                try pair.step(s)
            }
            let x = try XCTUnwrap(item["expect"] as? [String: Any], name)
            pair.check(name, "A", try XCTUnwrap(x["A"] as? [String: Any], name))
            pair.check(name, "B", try XCTUnwrap(x["B"] as? [String: Any], name))
        }
    }

    func testWhenAMessageGoes() throws {
        for item in try cases("expiry") {
            let name = item["name"] as? String ?? ""
            let f = try XCTUnwrap(item["facts"] as? [String: Any], name)
            let chat = f["chat"] as? String
            let ours = try XCTUnwrap(f["ours"] as? Bool, name)
            let time = Self.int(f["time"])
            let arrived = f["arrived"] == nil ? time : Self.int(f["arrived"])
            var end: OCTAutoDeleteEndPacket?
            if let tag = f["tag"] as? [String: Any] {
                end = OCTAutoDeleteEndPacket(kind: .text, anchor: Data(count: 32), author: nil,
                                             sentSeconds: Self.int(tag["sent"]), period: Self.int(tag["period"]))
            }
            let changes = (f["changes"] as? [[String: Any]] ?? []).map {
                OCTAutoDeleteChange(version: Self.int($0["version"]), period: Self.int($0["period"]), atMs: Self.int($0["at"]))
            }
            let expires: Int64
            switch chat {
                case "saved":
                    expires = 0
                case "group":
                    expires = OCTAutoDelete.groupEnd(ours: ours, arrivedMs: arrived, end: end)
                default:
                    expires = OCTAutoDelete.personEnd(ours: ours, timeMs: time, arrivedMs: arrived, end: end, changes: changes)
            }
            let x = try XCTUnwrap(item["expect"] as? [String: Any], name)
            XCTAssertEqual(expires, x["expires"] is NSNull ? 0 : Self.int(x["expires"]), name)
            XCTAssertEqual(OCTAutoDelete.keeps(expiresMs: expires, nowMs: Self.int(f["now"])), x["keep"] as? Bool, name)
        }
    }

    func testADeviceKeepsTheNewestChangesOfAChatWithAPerson() throws {
        // objcTox is in the app and in this bundle: its arrays are read by key, never bridged to the class (OCTAutoDelete).
        var kept: [OCTAutoDeleteChange] = []
        for v in stride(from: Int64(20), through: 1, by: -1) {
            let taken = OCTAutoDeleteChange(version: v, period: v * kOCTAutoDeleteHour, atMs: 1000 * v)
            kept = OCTAutoDelete.keep(kept, taken: taken).map { unsafeBitCast($0 as AnyObject, to: OCTAutoDeleteChange.self) }
        }
        let constants = try XCTUnwrap(try vectors()["constants"] as? [String: Any])
        let versions = kept.map { ($0.value(forKey: "version") as? NSNumber)?.int64Value ?? -1 }
        XCTAssertEqual(Int64(versions.count), Self.int(constants["keptChanges"]))
        XCTAssertEqual(versions.first, 5, "the oldest kept is version 5")
        XCTAssertEqual(versions.last, 20, "the newest kept is version 20")
    }

    func testTheAuthorsEndIsFinal() throws {
        func end(_ any: Any?) -> OCTAutoDeleteHeldEnd? {
            guard let o = any as? [String: Any] else {
                return nil
            }
            return OCTAutoDeleteHeldEnd(firstHand: o["firstHand"] as? Bool ?? false, expiresMs: Self.int(o["expires"]))
        }
        for item in try cases("ends") {
            let name = item["name"] as? String ?? ""
            let got = OCTAutoDelete.takeEnd(held: end(item["held"]), incoming: try XCTUnwrap(end(item["incoming"]), name))
            let want = try XCTUnwrap(end(item["expect"]), name)
            XCTAssertEqual(got.firstHand, want.firstHand, name)
            XCTAssertEqual(got.expiresMs, want.expiresMs, name)
        }
    }

    func testTheEndsSentAgainToAMemberWhoJoins() throws {
        for item in try cases("resend") {
            let own = (item["own"] as? [[String: Any]] ?? []).map {
                OCTAutoDeleteOwn(identifier: $0["id"] as? String ?? "", sentSeconds: Self.int($0["sent"]),
                                 expiresMs: Self.int($0["expires"]))
            }
            XCTAssertEqual(OCTAutoDelete.resend(own, nowMs: Self.int(item["now"])).map { ($0 as AnyObject).value(forKey: "identifier") as? String ?? "?" },
                           item["expect"] as? [String] ?? ["?"], item["name"] as? String ?? "")
        }
    }

    /// Section 6, rules 2 and 3a: the end of a private text of a group, of kind 3, by the id its author gave it.
    func testTheEndsOfPrivateTexts() throws {
        let c = try XCTUnwrap(try vectors()["constants"] as? [String: Any])
        XCTAssertEqual(int(c["kindPrivate"]), Int64(OCTAutoDeleteKind(rawValue: 3)?.rawValue ?? 0))
        XCTAssertEqual(int(c["privateBindMs"]), kOCTAutoDeletePrivateBindMs)
        var counts: [String: Int] = [:]
        for item in try cases("privateEnds") {
            let name = item["name"] as? String ?? ""
            let type = item["type"] as? String ?? ""
            counts[type, default: 0] += 1
            switch type {
                case "packet":
                    let hex = try XCTUnwrap(item["hex"] as? String, name)
                    let data = try XCTUnwrap(Self.unhex(hex), name)
                    let read = (item["kind"] as? String) == "personTag" ? OCTAutoDelete.readEnd(data) : OCTAutoDelete.readGroupEnd(data)
                    guard let r = item["read"] as? [String: Any] else {
                        XCTAssertNil(read, "\(name): \(item["why"] as? String ?? "")")
                        continue
                    }
                    let t = try XCTUnwrap(read, name)
                    XCTAssertEqual(Int64(t.kind.rawValue), int(r["kind"]), name)
                    XCTAssertEqual(t.anchorHex, r["anchor"] as? String, name)
                    XCTAssertEqual(t.authorHex, r["author"] as? String, name)
                    XCTAssertEqual(t.sentSeconds, int(r["sent"]), name)
                    XCTAssertEqual(t.period, int(r["period"]), name)
                    let built = try XCTUnwrap(OCTAutoDelete.groupEndPacket(kind: t.kind, anchor: t.anchor,
                                                                           author: try XCTUnwrap(t.author, name),
                                                                           sentSeconds: t.sentSeconds, period: t.period), name)
                    XCTAssertEqual(OCTAutoDelete.hex(built), hex, name)
                case "bind":
                    let texts = (item["texts"] as? [[String: Any]] ?? []).map {
                        OCTAutoDeletePrivateText(arrivedMs: Self.int($0["arrived"]), anchorHex: $0["anchor"] as? String)
                    }
                    let end = try XCTUnwrap(item["end"] as? [String: Any], name)
                    let expect = try XCTUnwrap(item["expect"] as? [String: Any], name)
                    var takes: ObjCBool = false
                    let index = OCTAutoDelete.bindPrivateEnd(anchor: end["anchor"] as? String ?? "", arrivedMs: int(end["arrived"]),
                                                             privately: end["privately"] as? Bool ?? false,
                                                             firstHand: end["firstHand"] as? Bool ?? false,
                                                             texts: texts, takesAnchor: &takes)
                    XCTAssertEqual(index, (expect["binds"] as? NSNumber)?.intValue ?? -1, name)
                    XCTAssertEqual(takes.boolValue, expect["takesAnchor"] as? Bool ?? false, name)
                case "resend":
                    let own = (item["own"] as? [[String: Any]] ?? []).map {
                        OCTAutoDeleteOwn(identifier: $0["id"] as? String ?? "", sentSeconds: Self.int($0["sent"]),
                                         expiresMs: Self.int($0["expires"]), isPrivate: $0["private"] as? Bool ?? false)
                    }
                    XCTAssertEqual(OCTAutoDelete.resend(own, nowMs: Self.int(item["now"])).map {
                        ($0 as AnyObject).value(forKey: "identifier") as? String ?? "?"
                    }, item["expect"] as? [String] ?? ["?"], name)
                default:
                    XCTFail("an unknown case: \(name)")
            }
        }
        XCTAssertEqual(counts, ["packet": 5, "bind": 10, "resend": 1])
    }

    /// Section 8, rule 1 (version 2.1): a relayed end of a group only privately from the member whose serve stored that
    /// very row here, within 60 s of its storing; the author's own whatever brought the row.
    func testARelayedEndIsTakenOnlyFromTheMemberWhoServedItsRow() throws {
        var taken = 0
        let list = try cases("relayed")
        for item in list {
            let name = item["name"] as? String ?? ""
            let end = try XCTUnwrap(item["end"] as? [String: Any], name)
            let row = try XCTUnwrap(item["row"] as? [String: Any], name)
            let expect = try XCTUnwrap(item["expect"] as? Bool, name)
            let got = OCTAutoDelete.takesGroupEnd(from: try XCTUnwrap(end["from"] as? String, name),
                                                  author: try XCTUnwrap(end["author"] as? String, name),
                                                  privately: end["privately"] as? Bool ?? false,
                                                  arrivedMs: int(end["arrived"]),
                                                  servedBy: row["servedBy"] as? String,
                                                  storedMs: int(row["stored"]))
            XCTAssertEqual(got, expect, name)
            taken += got ? 1 : 0
        }
        XCTAssertEqual(list.count, 10)
        XCTAssertEqual(taken, 4)
    }

    func testTheTimeLeftUnderTheMenu() throws {
        for item in try cases("remaining") {
            let x = try XCTUnwrap(item["expect"] as? [String: Any])
            let got = OCTAutoDelete.remaining(until: Self.int(item["expires"]), now: Self.int(item["now"]))
            XCTAssertEqual(got.unit, x["unit"] as? String, "left \(Self.int(item["leftSeconds"]))")
            XCTAssertEqual(got.count, Self.int(x["count"]), "left \(Self.int(item["leftSeconds"]))")
        }
    }

    func testServesAndBackups() throws {
        for item in try cases("serve") {
            let name = item["name"] as? String ?? ""
            let expires = item["expires"] is NSNull ? 0 : Self.int(item["expires"])
            let now = Self.int(item["now"])
            XCTAssertEqual(OCTAutoDelete.serves(expiresMs: expires, nowMs: now), item["serves"] as? Bool, name)
            XCTAssertEqual(OCTAutoDelete.keeps(expiresMs: expires, nowMs: now), item["backup"] as? Bool, name)
        }
    }

    func testTheDefaultOfAChatThatBegins() throws {
        for item in try cases("newChat") {
            let kind = try XCTUnwrap(item["kind"] as? String)
            let period = Self.int(item["default"])
            let name = "\(kind) \(period)"
            let x = try XCTUnwrap(item["expect"] as? [String: Any], name)
            let person = OCTAutoDelete.defaultTimer(begins: kind, defaultPeriod: period, nowMs: Self.int(item["now"]))
            if x["person"] is NSNull {
                XCTAssertNil(person, name)
            }
            else {
                XCTAssertEqual(person, try timer(x["person"]), name)
            }
            let own = OCTAutoDelete.defaultOwn(begins: kind, defaultPeriod: period)
            XCTAssertEqual(own, x["own"] is NSNull ? 0 : Self.int(x["own"]), name)
            let line: String? = person != nil ? kOCTAutoDeleteLineOurDefault
                : (own != 0 ? OCTAutoDelete.ownLine(from: 0, to: own, byDefault: true) : nil)
            XCTAssertEqual(line, x["line"] as? String, name)
            XCTAssertEqual(person != nil, x["sends"] as? Bool, name)
        }
    }

    // MARK: - Reading the vectors

    static func int(_ any: Any?) -> Int64 {
        return (any as? NSNumber)?.int64Value ?? -1
    }

    private func int(_ any: Any?) -> Int64 {
        return Self.int(any)
    }

    static func unhex(_ hex: String) -> Data? {
        var data = Data(capacity: hex.count / 2)
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2, limitedBy: hex.endIndex) ?? hex.endIndex
            guard let byte = UInt8(hex[index..<next], radix: 16) else {
                return nil
            }
            data.append(byte)
            index = next
        }
        return data
    }

    private func timer(_ any: Any?) throws -> OCTAutoDeleteTimer {
        let o = try XCTUnwrap(any as? [String: Any])
        let changer: OCTAutoDeleteChanger
        switch o["changer"] as? String {
            case nil:
                changer = .nobody
            case "me":
                changer = .me
            default:
                changer = .them
        }
        return OCTAutoDeleteTimer(period: int(o["period"]), version: int(o["version"]), changer: changer,
                                  atMs: int(o["at"]), byDefault: o["default"] as? Bool ?? false)
    }

    private func cases(_ family: String) throws -> [[String: Any]] {
        let all = try XCTUnwrap(try vectors()["cases"] as? [String: Any])
        let list = try XCTUnwrap(all[family] as? [[String: Any]], family)
        XCTAssertFalse(list.isEmpty, "\(family) has cases")
        return list
    }

    private func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // repository
            .appendingPathComponent("tools/auto-delete/auto_delete_vectors.json")
        let data = try XCTUnwrap(FileManager.default.contents(atPath: url.path), "\(url.path) is not readable")
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    }
}
