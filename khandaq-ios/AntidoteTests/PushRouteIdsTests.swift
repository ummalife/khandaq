// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UserNotifications
import XCTest
@testable import Antidote

/**
 KHANDAQ (task 18 R1; docs/PUSH_RELAY.md, Route ids; docs/PUSH_PREVIEWS.md, A call): a contact's push address may be a
 route id, https://push.khandaq.org/wake?r=<32 lowercase hex>, which this client wakes as it wakes a token address,
 with the route id in the body where the token was; and a preview may be a call, which says "Incoming call" by the
 level. Nothing here publishes a route id: that is R2. No request leaves the device.
 */
final class PushRouteIdsTests: XCTestCase {
    private let route = "0123456789abcdef0123456789abcdef"
    private let cap = "3q2-796tvu_erb7v3q2-796tvu_erb7v3q2-796tvu8"
    private let sender = "AABBCCDDEEFF00112233445566778899AABBCCDDEEFF00112233445566778899"
    private let masterKey = data("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f")
    private let publicKey = "7E5A6B1C2D3E4F50617283940A1B2C3D4E5F60718293A4B5C6D7E8F901122334"
    private let contactKey = data("76437c9f9a1e86d7731ab94a0b7329c55129122bd40e4f05c71c22a7b3d88e75")
    private let sentAt: TimeInterval = 1763571600

    private var address: String {
        return "https://push.khandaq.org/wake?r=" + route
    }

    // MARK: The address

    func testARouteAddressIsAccepted() {
        XCTAssertTrue(OCTPushUrlValidator.isAllowedPushURL(address))
        XCTAssertTrue(OCTPushUrlValidator.isAllowedPushURL(address + "&cap=" + cap), "with the contact's capability")
        XCTAssertEqual(OCTPushUrlValidator.routeId(inPushURL: address + "&cap=" + cap), route)
        XCTAssertEqual(OCTPushUrlValidator.routeId(inPushURL: "https://push.khandaq.org/wake?cap=\(cap)&r=\(route)"), route)
        XCTAssertTrue(KhandaqPush.isAllowedPushURL(address))
        XCTAssertEqual(KhandaqPush.routeId(in: address + "&cap=" + cap), route)
        XCTAssertEqual(KhandaqPush.routeURLPrefix + route, address)
    }

    func testATokenAddressIsStillAccepted() {
        for url in ["https://push.khandaq.org/toxfcm/fcm.php?id=fcm-token-value-12&type=1",
                    "https://tox.zoff.xyz/toxfcm/fcm.php?id=fcm-token-value-12"] {
            XCTAssertTrue(OCTPushUrlValidator.isAllowedPushURL(url), url)
            XCTAssertNil(OCTPushUrlValidator.routeId(inPushURL: url), url)
        }
    }

    func testNothingElseIsARoute() {
        let refused = [
            "https://push.khandaq.org/wake",
            "https://push.khandaq.org/wake?r=",
            "https://push.khandaq.org/wake?r=" + route.uppercased(),
            "https://push.khandaq.org/wake?r=" + String(route.dropFirst()),
            "https://push.khandaq.org/wake?r=" + route + "0",
            "https://push.khandaq.org/wake?r=" + route.replacingOccurrences(of: "a", with: "g"),
            address + "&r=" + route,
            address + "&id=fcm-token-value-12",
            "https://push.khandaq.org/wake?id=fcm-token-value-12",
            "https://push.khandaq.org/route?r=" + route,
            "https://PUSH.khandaq.org/wake?r=" + route,
            "https://push.khandaq.org.evil.example/wake?r=" + route,
            "https://tox.zoff.xyz/wake?r=" + route,
            "http://push.khandaq.org/wake?r=" + route,
            "https://x@push.khandaq.org/wake?r=" + route,
            address + "#x",
            address + " ",
        ]
        for url in refused {
            XCTAssertFalse(OCTPushUrlValidator.isAllowedPushURL(url), url)
            XCTAssertNil(OCTPushUrlValidator.routeId(inPushURL: url), url)
            XCTAssertFalse(KhandaqPush.isAllowedPushURL(url), "Swift: " + url)
        }
    }

    // MARK: The wake

    func testARouteIsWokenWithTheRouteInTheBody() throws {
        let request = try XCTUnwrap(OCTSubmanagerChatsImpl.khandaqWakeRequest(forPushURL: address + "&cap=\(cap)&from=\(sender)",
                                                                             previewFields: nil))
        XCTAssertEqual(request.url?.absoluteString, "https://push.khandaq.org/wake")
        XCTAssertEqual(request.httpMethod, "POST")
        let body = try self.body(of: request)
        XCTAssertEqual(body["r"] as? String, route)
        XCTAssertEqual(body["sender"] as? String, sender)
        XCTAssertEqual(body["cap"] as? String, cap, "the contact's capability goes along")
        XCTAssertNil(body["token"], "a route wake names no token")
        XCTAssertFalse(request.url?.absoluteString.contains(route) ?? true, "the route id leaves the URL as the token did")
    }

    func testARouteWakeCarriesAPreview() throws {
        let fields = ["preview": "AQABAgMEBQYHCAkKC0cuZhE-761wu62F31CwYSNfERS9", "pid": "f7c7d2c8db7e2f187cad5b14889dfd07"]
        let request = try XCTUnwrap(OCTSubmanagerChatsImpl.khandaqWakeRequest(forPushURL: address + "&from=\(sender)",
                                                                             previewFields: fields))
        let body = try self.body(of: request)
        XCTAssertEqual(body["preview"] as? String, fields["preview"])
        XCTAssertEqual(body["pid"] as? String, fields["pid"])
    }

    func testATokenAddressIsWokenAsBefore() throws {
        let request = try XCTUnwrap(OCTSubmanagerChatsImpl.khandaqWakeRequest(
            forPushURL: "https://push.khandaq.org/toxfcm/fcm.php?id=fcm-token-value-12&type=1&from=\(sender)", previewFields: nil))
        let body = try self.body(of: request)
        XCTAssertEqual(body["token"] as? String, "fcm-token-value-12")
        XCTAssertNil(body["r"])
    }

    // MARK: A call in a preview

    func testACallPreviewIsRead() throws {
        let preview = try XCTUnwrap(decoded(["k": "call", "n": "Isa"]), "a call must be read, not dropped to the generic wake")
        XCTAssertEqual(preview.kind, .call)
        XCTAssertEqual(preview.senderName, "Isa")
        XCTAssertEqual(preview.sentAt, sentAt)
    }

    func testACallSaysNothingButWhoCalls() throws {
        let preview = try XCTUnwrap(decoded(["k": "call", "b": "secret words", "n": "Isa", "g": "Team",
                                             "gid": String(repeating: "0F", count: 32)]))
        XCTAssertNil(preview.body)
        XCTAssertNil(preview.groupId)
        XCTAssertNil(preview.groupName)
        for level in [NotifyLevel.noText, .noSender, .normal] {
            let shown = PushPreviewText.content(for: preview, showsContent: true, language: "en", level: level)
            XCTAssertFalse(shown.title.contains("Team") || shown.body.contains("secret"), "\(level)")
        }
    }

    func testACallShowsByTheLevel() throws {
        let preview = try XCTUnwrap(decoded(["k": "call", "n": "Isa"]))
        let incoming = AppStrings.string("air_call_incoming", language: "en")
        XCTAssertEqual(incoming, "Incoming call")
        let noText = PushPreviewText.content(for: preview, showsContent: false, language: "en", level: .noText)
        XCTAssertEqual(noText.title, "Isa")
        XCTAssertEqual(noText.body, incoming)
        let noSender = PushPreviewText.content(for: preview, showsContent: true, language: "en", level: .noSender)
        XCTAssertEqual(noSender.title, "Khandaq")
        XCTAssertEqual(noSender.body, incoming)
        let normal = PushPreviewText.content(for: preview, showsContent: true, language: "en", level: .normal)
        XCTAssertEqual(normal.title, "Isa")
        XCTAssertEqual(normal.body, incoming)
        XCTAssertEqual(PushPreviewText.content(for: preview, showsContent: true, language: "ru", level: .normal).body,
                       "Входящий звонок")
    }

    func testTheExtensionShowsACallUnderTheCallersName() throws {
        let content = UNMutableNotificationContent()
        let sealed = try seal(["k": "call", "n": "Isa", "ts": NSNumber(value: Int64(sentAt))])
        XCTAssertTrue(PushPreviewPresenter.apply(to: content,
                                                 userInfo: ["khq_pv": sealed, "sender_pubkey": publicKey],
                                                 masterKey: masterKey,
                                                 allowedSenders: data(publicKey),
                                                 level: .normal,
                                                 language: "en",
                                                 names: nil,
                                                 now: Date(timeIntervalSince1970: sentAt + 60)))
        XCTAssertEqual(content.title, "Isa")
        XCTAssertEqual(content.body, "Incoming call")
        XCTAssertEqual(content.threadIdentifier, publicKey)
    }

    /// KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md, A call): a call's wake that comes more than 90 s after its ts waited in
    /// the push service: it says "Missed call"; at 90 s it still rings.
    func testACallThatComesMoreThan90sLateIsAMissedCall() throws {
        let sealed = try seal(["k": "call", "n": "Isa", "ts": NSNumber(value: Int64(sentAt))])
        let shown = { (after: TimeInterval, level: NotifyLevel) -> UNMutableNotificationContent in
            let content = UNMutableNotificationContent()
            XCTAssertTrue(PushPreviewPresenter.apply(to: content,
                                                     userInfo: ["khq_pv": sealed, "sender_pubkey": self.publicKey],
                                                     masterKey: self.masterKey,
                                                     allowedSenders: data(self.publicKey),
                                                     level: level,
                                                     language: "en",
                                                     names: nil,
                                                     now: Date(timeIntervalSince1970: self.sentAt + after)))
            return content
        }
        XCTAssertEqual(shown(90, .normal).body, "Incoming call")
        let late = shown(91, .normal)
        XCTAssertEqual(late.title, "Isa")
        XCTAssertEqual(late.body, "Missed call")
        XCTAssertEqual(shown(91, .noSender).title, "Khandaq")
        XCTAssertEqual(shown(91, .noSender).body, "Missed call")
        XCTAssertEqual(shown(91, .noText).body, "Missed call")
        // A caller's clock ahead of ours: ringing still.
        XCTAssertEqual(shown(-60, .normal).body, "Incoming call")
        let preview = try XCTUnwrap(decoded(["k": "call", "n": "Isa"]))
        XCTAssertEqual(PushPreviewText.content(for: preview, showsContent: true, language: "ru", level: .normal,
                                               late: true).body, "Пропущенный звонок")
    }

    /// KHANDAQ (NOT-03, docs/WAKE.md W10): the call preview a call's wake carries, under the call's own event id.
    func testACallsWakeCarriesTheCallUnderItsEventId() throws {
        let callId = OCTPushPreview.newCallEventId()
        XCTAssertEqual(callId.count, 32)
        XCTAssertNil(callId.range(of: "[^0-9a-f]", options: .regularExpression))
        XCTAssertNotEqual(callId, OCTPushPreview.newCallEventId())
        let plaintext = try XCTUnwrap(OCTPushPreview.plaintext(withFields: ["k": kOCTPushPreviewKindCall, "n": "Isa",
                                                                            "ts": NSNumber(value: 1763571600)]))
        XCTAssertEqual(String(decoding: plaintext, as: UTF8.self),
                       "{\"v\":1,\"k\":\"call\",\"n\":\"Isa\",\"ts\":1763571600}")
    }

    func testAnUnknownKindIsStillDropped() {
        XCTAssertNil(decoded(["k": "ring", "n": "Isa"]))
    }

    // MARK: Helpers

    private func decoded(_ fields: [String: Any]) -> PushPreview? {
        var all = fields
        all["v"] = 1
        all["ts"] = NSNumber(value: Int64(sentAt))
        guard let plaintext = try? JSONSerialization.data(withJSONObject: all, options: []) else {
            return nil
        }
        return PushPreviewCrypto.decode(plaintext)
    }

    private func seal(_ fields: [String: Any]) throws -> String {
        let plaintext = try XCTUnwrap(OCTPushPreview.plaintext(withFields: fields))
        return try XCTUnwrap(OCTPushPreview.sealPlaintext(plaintext, key: contactKey, nonce: nil))
    }

    private func body(of request: URLRequest) throws -> [String: Any] {
        let data = try XCTUnwrap(request.httpBody)
        return try XCTUnwrap(try JSONSerialization.jsonObject(with: data, options: []) as? [String: Any])
    }
}

private func data(_ hex: String) -> Data {
    var bytes = [UInt8]()
    var index = hex.startIndex
    while index < hex.endIndex {
        let next = hex.index(index, offsetBy: 2)
        bytes.append(UInt8(hex[index..<next], radix: 16) ?? 0)
        index = next
    }
    return Data(bytes)
}
