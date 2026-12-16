// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (SEC-08, GRP-21): every case of tools/group-contacts/member_proof_vectors.json, the shared vectors of
 docs/DESIGN-group-member-proof.md, through objcTox's OCTGroupMemberProof: the subject, the packets, the answer about
 ourselves, every event of the exchange, every answer of a contact, the asking, the quiet day, the silent offers and the
 limit of answers; and since GRP-23 (section 13) the offer to a contact (63), what it makes its member do and whether a
 why 01 starts it. And the store of the exchange: a claim is no link until its contact's yes, a member kept before the
 proof is a claim, a claim goes after 30 days and with its contact, a denial is kept for its day.
 */
final class GroupMemberProofTests: XCTestCase {
    private var beds: [GroupTestBed] = []

    override func tearDown() {
        beds.forEach { $0.remove() }
        beds.removeAll()
        super.tearDown()
    }

    func testTheConstantsAreTheContracts() throws {
        let v = try Self.vectors()
        XCTAssertEqual(v["packetSize"] as? Int, Int(kOCTGroupMemberProofPacketLength))
        XCTAssertEqual((v["quietMs"] as? Double).map { $0 / 1000 }, kOCTGroupMemberProofQuietInterval)
        XCTAssertEqual((v["answerWindowMs"] as? Double).map { $0 / 1000 }, kOCTGroupMemberProofAnswerWindow)
        XCTAssertEqual(v["answerLimit"] as? Int, Int(kOCTGroupMemberProofAnswerLimit))
        XCTAssertEqual(String(data: Self.bytes(v["prefixHex"] as? String ?? ""), encoding: .ascii), "KQ member proof 1")
    }

    func testEverySubjectIsTheSame() throws {
        let all = try XCTUnwrap(try Self.vectors()["hashes"] as? [[String: Any]])
        XCTAssertEqual(all.count, 4)
        for one in all {
            let subject = OCTGroupMemberProof.subject(chatIdHex: one["chatId"] as? String ?? "",
                                                      memberPublicKeyHex: one["memberKey"] as? String ?? "")
            XCTAssertEqual(subject, Self.bytes(one["subject"] as? String ?? ""), one["name"] as? String ?? "")
        }
        XCTAssertNil(OCTGroupMemberProof.subject(chatIdHex: String(repeating: "11", count: 31),
                                                 memberPublicKeyHex: String(repeating: "22", count: 32)))
    }

    func testEveryPacketIsBuiltAndReadBackAndEveryOtherDropped() throws {
        let packets = try XCTUnwrap(try Self.vectors()["packets"] as? [String: Any])
        let valid = try XCTUnwrap(packets["valid"] as? [[String: Any]])
        XCTAssertEqual(valid.count, 3)
        for one in valid {
            let why = try XCTUnwrap(OCTGroupMemberProofWhy(rawValue: UInt8(one["why"] as? Int ?? 0)))
            let subject = Self.bytes(one["subject"] as? String ?? "")
            let bytes = Self.bytes(one["hex"] as? String ?? "")
            XCTAssertEqual(OCTGroupMemberProof.packet(why: why, subject: subject), bytes)
            let read = try XCTUnwrap(Self.parse(bytes), one["name"] as? String ?? "")
            XCTAssertEqual(read.why, why)
            XCTAssertEqual(read.subject, subject)
        }
        let dropped = (packets["invalid"] as? [[String: Any]] ?? []) + (packets["kept"] as? [[String: Any]] ?? [])
        XCTAssertEqual(dropped.count, 12)
        for one in dropped {
            XCTAssertNil(Self.parse(Self.bytes(one["hex"] as? String ?? "")), one["name"] as? String ?? "")
        }
        XCTAssertNil(OCTGroupMemberProof.packet(why: .yes, subject: Data(count: 31)))
    }

    func testEveryQuestionIsAnsweredAboutOurselvesOnly() throws {
        let all = try XCTUnwrap(try Self.vectors()["answers"] as? [[String: Any]])
        XCTAssertEqual(all.count, 8)
        for one in all {
            var groups: [String: [String]] = [:]
            for group in one["groups"] as? [[String: Any]] ?? [] {
                let chatId = (group["chatId"] as? String ?? "").lowercased()
                groups[chatId] = [group["selfKey"] as? String ?? ""] + (group["formerKeys"] as? [String] ?? [])
            }
            XCTAssertEqual(OCTGroupMemberProof.answersYes(subject: Self.bytes(one["subject"] as? String ?? ""), heldGroups: groups),
                           (one["expect"] as? String) == "yes", one["name"] as? String ?? "")
        }
    }

    func testEveryEventOfTheExchangeDoesWhatTheTableSays() throws {
        let all = try XCTUnwrap(try Self.vectors()["claims"] as? [[String: Any]])
        XCTAssertEqual(all.count, 13)
        let events: [String: OCTGroupMemberProofEvent] = ["offer": .offer, "cardAccept": .cardAccept, "accept": .accept,
                                                          "request": .request]
        let fields = Self.claimFields
        for one in all {
            let name = one["name"] as? String ?? ""
            let event = try XCTUnwrap(events[one["event"] as? String ?? ""], name)
            let got = OCTGroupMemberProof.actions(event: event,
                                                  contact: one["contact"] as? Bool ?? false,
                                                  linked: one["linked"] as? Bool ?? false,
                                                  offerMatches: one["offerMatches"] as? Bool ?? false,
                                                  claimWithoutId: one["claimWithoutId"] as? Bool ?? false)
            let expect = try XCTUnwrap(one["expect"] as? [String: Bool], name)
            XCTAssertEqual(expect.count, fields.count, name)
            for (field, flag) in fields {
                XCTAssertEqual(got.contains(flag), expect[field], "\(name): \(field)")
            }
        }
    }

    func testEveryAnswerOfAContactDoesWhatTheContractSays() throws {
        let all = try XCTUnwrap(try Self.vectors()["answered"] as? [[String: Any]])
        XCTAssertEqual(all.count, 48)
        let fields: [(String, OCTGroupMemberProofAnswerActions)] = [
            ("link", .link), ("keepId", .keepId), ("acceptNow", .acceptNow), ("acceptStillWaits", .acceptStillWaits),
            ("drop", .drop), ("removeContact", .removeContact), ("quiet", .quiet),
        ]
        for one in all {
            let name = one["name"] as? String ?? ""
            let got = OCTGroupMemberProof.actions(answerYes: (one["answer"] as? String) == "yes",
                                                  acceptWaits: one["acceptWaits"] as? Bool ?? false,
                                                  memberOnline: one["memberOnline"] as? Bool ?? false,
                                                  madeByExchange: one["madeByExchange"] as? Bool ?? false,
                                                  otherLinks: one["otherLinks"] as? Bool ?? false,
                                                  idKnown: one["idKnown"] as? Bool ?? false)
            let expect = try XCTUnwrap(one["expect"] as? [String: Bool], name)
            XCTAssertEqual(expect.count, fields.count, name)
            for (field, flag) in fields {
                XCTAssertEqual(got.contains(flag), expect[field], "\(name): \(field)")
            }
        }
    }

    func testAQuestionGoesOnceAConnectionAndADeniedClaimWaitsADay() throws {
        let v = try Self.vectors()
        let asking = try XCTUnwrap(v["asking"] as? [[String: Any]])
        XCTAssertEqual(asking.count, 8)
        for one in asking {
            XCTAssertEqual(OCTGroupMemberProof.mayAsk(online: one["online"] as? Bool ?? false,
                                                      askedThisConnection: one["askedThisConnection"] as? Bool ?? false,
                                                      linked: one["linked"] as? Bool ?? false),
                           one["expect"] as? Bool, one["name"] as? String ?? "")
        }
        let arrival = try XCTUnwrap(v["arrival"] as? [[String: Any]])
        XCTAssertEqual(arrival.count, 6)
        for one in arrival {
            let ago = (one["deniedMsAgo"] as? Double).map { $0 / 1000 } ?? -1
            XCTAssertEqual(OCTGroupMemberProof.keptOnArrival(deniedAgo: ago), one["expect"] as? Bool,
                           one["name"] as? String ?? "")
        }
    }

    /// KHANDAQ (inbox #161, sections 6 and 8): a claim kept before the proof has the line on the member's own page; a
    /// link, a claim made since and no record have none.
    func testOnlyALinkKeptBeforeTheProofHasItsLine() throws {
        let all = try XCTUnwrap(try Self.vectors()["shown"] as? [[String: Any]])
        XCTAssertEqual(all.count, 5)
        for one in all {
            let name = one["name"] as? String ?? ""
            let exists = one["exists"] as? Bool ?? false
            let confirmed = one["confirmed"] as? Bool ?? false
            let since = (one["sinceMs"] as? Double ?? -1) / 1000
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], name)
            XCTAssertEqual(OCTGroupMemberProof.keptLine(exists: exists, confirmed: confirmed, since: since),
                           expect["keptLine"] as? Bool, name)
            XCTAssertEqual(exists && confirmed, expect["contact"] as? Bool, name)
        }
    }

    func testALinkOffersSilentlyOnceOurKeyChanged() throws {
        let all = try XCTUnwrap(try Self.vectors()["reoffers"] as? [[String: Any]])
        XCTAssertEqual(all.count, 5)
        for one in all {
            let name = one["name"] as? String ?? ""
            var after: NSString?
            let goes = OCTGroupMemberProof.reoffer(linked: one["linked"] as? Bool ?? false,
                                                   contact: one["contact"] as? Bool ?? false,
                                                   keptSelfKey: one["keptSelfKey"] as? String ?? "",
                                                   selfKeyNow: one["selfKeyNow"] as? String ?? "",
                                                   keptSelfKeyAfter: &after)
            let expect = try XCTUnwrap(one["expect"] as? [String: Any], name)
            XCTAssertEqual(goes, expect["reoffer"] as? Bool, name)
            XCTAssertEqual(after as String?, expect["keptSelfKeyAfter"] as? String, name)
        }
    }

    func testAtMostThirtyAnswersAMinuteToOneContact() throws {
        let all = try XCTUnwrap(try Self.vectors()["answering"] as? [[String: Any]])
        XCTAssertEqual(all.count, 3)
        for one in all {
            let gate = OCTGroupMemberProofAnswerGate()
            let times = one["times"] as? [Double] ?? []
            let expect = one["expect"] as? [Bool] ?? []
            XCTAssertEqual(times.count, expect.count)
            for (index, time) in times.enumerated() {
                XCTAssertEqual(gate.admit(contact: "A", at: time / 1000), expect[index], "\(one["name"] ?? "") #\(index)")
            }
            XCTAssertTrue(gate.admit(contact: "B", at: (times.last ?? 0) / 1000), "another contact has a window of their own")
        }
    }

    // MARK: - A contact who joins by our invitation (GRP-23, section 13)

    /// The offer to a contact (63) is built from an address and a nonce and read back; every byte string of the `grp23`
    /// packets is dropped as one: a length of 53 and 55, another magic, version 02 (where 63 is the voice note of the
    /// history for new members), the ids 60 and 64, an address whose checksum does not hold and nothing at all.
    func testTheOfferToAContactIsBuiltAndReadBackAndEveryOtherDropped() throws {
        let grp23 = try XCTUnwrap(try Self.vectors()["grp23"] as? [String: Any])
        XCTAssertEqual(grp23["packetId"] as? Int, Int(OCTGroupContactPacketKind.offerToContact.rawValue))
        XCTAssertEqual(grp23["packetSize"] as? Int, Int(kOCTGroupContactPacketLength))
        XCTAssertEqual((grp23["invitedKeepMs"] as? Double).map { $0 / 1000 }, kOCTGroupMemberProofInvitationLifetime)
        let packets = try XCTUnwrap(grp23["packets"] as? [String: Any])
        let valid = try XCTUnwrap(packets["valid"] as? [[String: Any]])
        XCTAssertEqual(valid.count, 1)
        for one in valid {
            let name = one["name"] as? String ?? ""
            let address = one["address"] as? String ?? ""
            let nonce = one["nonce"] as? String ?? ""
            let bytes = Self.bytes(one["hex"] as? String ?? "")
            let built = OCTGroupContactExchange.packet(with: .offerToContact, addressHex: address, nonceHex: nonce)
            XCTAssertEqual(built, bytes, name)
            XCTAssertTrue(OCTGroupContactExchange.isContactPacket(bytes), name)
            let read = try XCTUnwrap(OCTGroupContactExchange.parsePacket(bytes), name)
            XCTAssertEqual(read.kind, .offerToContact, name)
            XCTAssertEqual(read.addressHex, address.uppercased(), name)
            XCTAssertEqual(read.nonceHex, nonce.lowercased(), name)
            XCTAssertFalse(OCTNewMemberHistory.isNewMemberHistoryPacket(bytes),
                           "\(name): taken for the history of new members")
        }
        let invalid = try XCTUnwrap(packets["invalid"] as? [[String: Any]])
        XCTAssertEqual(invalid.count, 8)
        for one in invalid {
            let read = OCTGroupContactExchange.parsePacket(Self.bytes(one["hex"] as? String ?? ""))
            XCTAssertNil(read, one["name"] as? String ?? "")
        }
    }

    /// What a 63 makes its member do: the rows of section 3 for an offer from a member whose ID is a contact, and
    /// nothing, no card above all, from one whose ID is no contact.
    func testAnOfferToAContactDoesWhatSection13Says() throws {
        let grp23 = try XCTUnwrap(try Self.vectors()["grp23"] as? [String: Any])
        let all = try XCTUnwrap(grp23["receives"] as? [[String: Any]])
        XCTAssertEqual(all.count, 4)
        for one in all {
            let name = one["name"] as? String ?? ""
            let got = OCTGroupMemberProof.actionsForOfferToContact(contact: one["contact"] as? Bool ?? false,
                                                                   linked: one["linked"] as? Bool ?? false)
            let expect = try XCTUnwrap(one["expect"] as? [String: Bool], name)
            XCTAssertEqual(expect.count, Self.claimFields.count, name)
            for (field, flag) in Self.claimFields {
                XCTAssertEqual(got.contains(flag), expect[field], "\(name): \(field)")
            }
        }
    }

    /// Whether a packet 162 of the contact starts the offer to a contact and takes our record of their invitation.
    func testAWhyOneOfAnInvitedContactStartsTheOfferAndTakesTheRecord() throws {
        let grp23 = try XCTUnwrap(try Self.vectors()["grp23"] as? [String: Any])
        let all = try XCTUnwrap(grp23["starts"] as? [[String: Any]])
        XCTAssertEqual(all.count, 10)
        for one in all {
            let name = one["name"] as? String ?? ""
            let ago = one["invitedMsAgo"] as? Double
            var takes: ObjCBool = false
            let offer = OCTGroupMemberProof.startsOfferToContact(why: UInt8(one["why"] as? Int ?? 0),
                                                                 recorded: ago != nil,
                                                                 invitedAgo: (ago ?? 0) / 1000,
                                                                 linked: one["linked"] as? Bool ?? false,
                                                                 offerWaits: one["offerWaits"] as? Bool ?? false,
                                                                 blocked: one["blocked"] as? Bool ?? false,
                                                                 hidden: one["hidden"] as? Bool ?? false,
                                                                 takesRecord: &takes)
            let expect = try XCTUnwrap(one["expect"] as? [String: Bool], name)
            XCTAssertEqual(offer, expect["offer"], name)
            XCTAssertEqual(takes.boolValue, expect["takesRecord"], name)
        }
    }

    // MARK: - The store of the exchange

    /// A claim is shown as nothing: no link, no members of the contact, no contacts of the group's members; it becomes a
    /// link only by its contact's yes, with our key in the group.
    func testAClaimIsNoLinkUntilItsContactSaysYes() throws {
        let store = try contactStore()
        let chatId = String(repeating: "6e", count: 32)
        let member = String(repeating: "a1", count: 32)
        let contact = String(repeating: "3C", count: 32)
        XCTAssertTrue(store.save(try claim(chatId: chatId, member: member, contact: contact), at: 1000))
        XCTAssertNil(store.link(forMember: member, inGroup: chatId))
        XCTAssertTrue(store.contactKeysByMember(inGroup: chatId).isEmpty)
        XCTAssertTrue(store.membersByGroup(forContact: contact).isEmpty)
        XCTAssertEqual(store.claims(ofContact: contact).count, 1)
        XCTAssertTrue(store.links(inGroup: chatId).isEmpty)

        store.confirm(try XCTUnwrap(store.claims(ofContact: contact).first), selfKeyHex: String(repeating: "0e", count: 32))
        XCTAssertEqual(store.link(forMember: member, inGroup: chatId)?.value(forKey: "contactPublicKeyHex") as? String, contact)
        XCTAssertEqual(store.contactKeysByMember(inGroup: chatId)[member], contact)
        XCTAssertTrue(store.claims(ofContact: contact).isEmpty)
        XCTAssertEqual(store.links(inGroup: chatId).first?.selfKeyHex, String(repeating: "0E", count: 32))
        // A link is no claim to drop.
        store.dropClaim(forMember: member, inGroup: chatId)
        XCTAssertNotNil(store.link(forMember: member, inGroup: chatId))
    }

    /// A member a client of before kept (a row of kqgclink without the mark of the proof) is a claim, which waits for its
    /// answer for good; a new claim lives in a row of its own, and goes after 30 days and with its contact.
    func testAMemberKeptBeforeTheProofIsAClaimAndClaimsGo() throws {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Proof", privacy: .public)
        beds.append(bed)
        let store: OCTGroupContactStore = try GroupTestBed.appClass("OCTGroupContactStore", as: OCTGroupContactStore.Type.self)
            .init(realmManager: bed.realmManager)
        let chatId = String(repeating: "6e", count: 32)
        let member = String(repeating: "a1", count: 32)
        let contact = String(repeating: "3C", count: 32)
        _ = bed.realmManager.setNgcValue("{\"c\":\"\(contact)\",\"a\":\"\"}", forKey: "kqgclink|\(chatId)|\(member)")
        XCTAssertNil(store.link(forMember: member, inGroup: chatId))
        let kept = try XCTUnwrap(store.claims(ofContact: contact).first)
        XCTAssertEqual(kept.since, 0)
        store.pruneClaims(at: 1000 + 400 * 86_400)
        XCTAssertEqual(store.claims(ofContact: contact).count, 1, "a member kept before the proof went")

        let other = String(repeating: "b2", count: 32)
        XCTAssertTrue(store.save(try claim(chatId: chatId, member: other, contact: contact, since: 1000), at: 1000))
        XCTAssertEqual(bed.realmManager.ngcValues(withKeyPrefix: "kqgcclaim|").count, 1)
        store.pruneClaims(at: 1000 + kOCTGroupMemberProofClaimLifetime - 60)
        XCTAssertEqual(store.claims(ofContact: contact).count, 2)
        store.pruneClaims(at: 1000 + kOCTGroupMemberProofClaimLifetime + 60)
        XCTAssertEqual(store.claims(ofContact: contact).count, 1)
        store.removeClaims(ofContact: contact)
        XCTAssertTrue(store.claims(ofContact: contact).isEmpty)
    }

    /// A no starts the quiet day: a claim of the same member and contact is dropped as it comes, for a day.
    func testADeniedClaimIsDroppedForADay() throws {
        let store = try contactStore()
        let chatId = String(repeating: "6e", count: 32)
        let member = String(repeating: "a1", count: 32)
        let contact = String(repeating: "3C", count: 32)
        store.noteDenial(ofMember: member, inGroup: chatId, byContact: contact, at: 1000)
        XCTAssertEqual(store.deniedAgo(ofMember: member, inGroup: chatId, byContact: contact, at: 1005), 5)
        XCTAssertFalse(store.save(try claim(chatId: chatId, member: member, contact: contact), at: 1000 + 3600))
        XCTAssertTrue(store.claims(ofContact: contact).isEmpty)
        XCTAssertTrue(store.save(try claim(chatId: chatId, member: member, contact: contact), at: 1000 + 86_400))
        XCTAssertLessThan(store.deniedAgo(ofMember: member, inGroup: String(repeating: "7e", count: 32),
                                          byContact: contact, at: 1000), 0)
    }

    // MARK: - Helpers

    /// The fields of what an event of the exchange makes the client do, as the vectors name them.
    private static let claimFields: [(String, OCTGroupMemberProofClaimActions)] = [
        ("card", .card), ("plainRequest", .plainRequest), ("acceptNow", .acceptNow), ("request", .request),
        ("addContact", .addContact), ("takeOffer", .takeOffer), ("claim", .claim), ("acceptWaits", .acceptWaits),
        ("madeByExchange", .madeByExchange), ("ask", .ask), ("keepId", .keepId), ("fillId", .fillId),
    ]

    private func contactStore() throws -> OCTGroupContactStore {
        let bed = try GroupTestBed(peerName: "AZ iOS", groupName: "Proof", privacy: .public)
        beds.append(bed)
        return try GroupTestBed.appClass("OCTGroupContactStore", as: OCTGroupContactStore.Type.self).init(realmManager: bed.realmManager)
    }

    private func claim(chatId: String, member: String, contact: String, since: TimeInterval = 1000) throws -> OCTGroupContactClaim {
        return try GroupTestBed.appClass("OCTGroupContactClaim", as: OCTGroupContactClaim.Type.self)
            .init(groupChatIdHex: chatId, memberPublicKeyHex: member, contactPublicKeyHex: contact, contactAddressHex: nil,
                  memberName: "Maryam", nonceHex: "0102030405060708", acceptWaits: false, madeByExchange: false,
                  since: since, confirmed: false, selfKeyHex: "")
    }

    private static func parse(_ bytes: Data) -> OCTGroupMemberProofPacket? {
        return bytes.withUnsafeBytes { raw -> OCTGroupMemberProofPacket? in
            guard let base = raw.bindMemory(to: UInt8.self).baseAddress else {
                return OCTGroupMemberProof.parse(bytes: [UInt8](), length: 0)
            }
            return OCTGroupMemberProof.parse(bytes: base, length: bytes.count)
        }
    }

    private static func bytes(_ hex: String) -> Data {
        var data = Data()
        var index = hex.startIndex
        while index < hex.endIndex, let next = hex.index(index, offsetBy: 2, limitedBy: hex.endIndex) {
            data.append(UInt8(hex[index..<next], radix: 16) ?? 0)
            index = next
        }
        return data
    }

    /// tools/group-contacts/member_proof_vectors.json in the checkout the tests were built from (GroupPacketCopiesTests
    /// drives the `grp23` events through the submanagers with it).
    static func vectors() throws -> [String: Any] {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .deletingLastPathComponent()      // the repository
            .appendingPathComponent("tools/group-contacts/member_proof_vectors.json")
        let object = try JSONSerialization.jsonObject(with: Data(contentsOf: url))
        return try XCTUnwrap(object as? [String: Any])
    }
}
