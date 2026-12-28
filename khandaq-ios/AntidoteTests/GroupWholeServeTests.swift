// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): a member serves the map of a whole with the history, through the
 groups submanager of a profile of the test's own: the map its author sent the group, the author's key and the id of
 each part (02 6E), once a serve, right before the first of its parts that goes, for a whole whose every part is here
 under its id in its place. In the 130 minutes it goes after the authors' signed copies, which go first (K-01), and
 before all else that goes with that part; in their long part, one serve with them, before the newest of its parts
 that goes; in a new member's session before the first of its parts the session sends, counted in neither its rows
 nor its end; in the private part of the long catch-up of a private group (docs/NETWORK.md rule 74), a serve of its
 own, before the newest of its parts that goes and all that goes with it. Ten refusals of toxcore end a session with
 status 1; the other serves try it no more. A whole of ours goes with its map once each of its parts went and it is
 placed (7.1). The members and the maps are the reference's (tools/long-texts/long_text_vectors.json): A and B write,
 C asks; u01 is A's map m01 as the history serves it. As Android's GroupWholeServeTest, with the signed copies of the
 130 minutes, which go first here.
 */
final class GroupWholeServeTests: XCTestCase {
    /// The beds, the stand-ins for Tox, the data sources (the submanager holds its own weakly) and the submanagers.
    private var beds: [GroupTestBed] = []
    private var kept: [AnyObject] = []

    override func tearDown() {
        kept = []
        beds.forEach { $0.remove() }
        beds = []
        super.tearDown()
    }

    // MARK: - The 130 minutes

    /// The 130 minutes serve the map of a member's whole right before its first part, after what went before it: the
    /// map its author sent the group, their key and the ids of its parts, byte for byte the reference's u01. Its parts
    /// follow it, then what follows them.
    func testThe130MinutesServeTheMapOfAWholeRightBeforeItsFirstPartAsTheReferenceWritesIt() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.store("Before it", id: 0x0B00_0001, by: "B", at: now - 1_800)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 1_700, now - 1_699, now - 1_698])
        try world.store("After it", id: 0x0B00_0002, by: "B", at: now - 1_600)

        let packets = try world.recent(to: "C")
        XCTAssertEqual(Self.said(packets), ["01 02 0b000001", "02 6e 00000001,00000002,00000003", "01 02 00000001",
                                            "01 02 00000002", "01 02 00000003", "01 02 0b000002"])
        XCTAssertEqual(packets.count > 1 ? packets[1] : nil, world.reference.u01, "the map is not the reference's")
    }

    /// Parts stored in another order than theirs, as a long part brings them: the map goes before the first of them
    /// that goes, the oldest, and names the ids in the order of the parts.
    func testThe130MinutesServeTheMapOfAWholeStoredInAnotherOrderBeforeTheOldestOfItsParts() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 1_698, now - 1_699, now - 1_700])

        XCTAssertEqual(Self.said(try world.recent(to: "C")), ["02 6e 00000001,00000002,00000003", "01 02 00000003",
                                                              "01 02 00000002", "01 02 00000001"])
    }

    /// A whole of ours goes with our key: its signed copies first, as every signed copy of the 130 minutes, then its
    /// map, then its parts. The map is the one its first keeps, our key and the ids of its parts.
    func testThe130MinutesServeTheMapOfAWholeOfOursAfterTheSignedCopiesWithOurKey() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        let rows = [try world.store("Ours, the first part ", id: 0x0A00_0001, by: nil, at: now - 1_700),
                    try world.store("and the second", id: 0x0A00_0002, by: nil, at: now - 1_699)]
        // A map of two parts: the serve sends the map its first keeps as it is, read only for its form.
        world.bed.realmManager.bindOwnGroupWhole(rows: rows, map: world.reference.m02)
        XCTAssertEqual(rows.map { $0.groupWholeIndex }, [1, 2], "the whole of ours is not placed")

        let packets = try world.recent(to: "C")
        XCTAssertEqual(Self.said(packets), ["02 02 0a000001", "02 02 0a000002", "02 6e 0a000001,0a000002",
                                            "01 02 0a000001", "01 02 0a000002"])
        let selfKey = try world.bed.tox.groupSelfPublicKeyHex(forGroupNumber: world.bed.group)
        XCTAssertEqual(packets.count > 2 ? packets[2] : nil,
                       world.reference.m02 + Self.bytes(selfKey) + Self.bytes("0a0000010a000002"),
                       "the map of ours is not its map, our key and its ids")
    }

    /// The map goes with a part of its whole: none for a whole older than the 130 minutes, and for a whole whose first
    /// part is older than them, right before the first of its parts within them.
    func testThe130MinutesServeTheMapOfAWholeOnlyWithAPartBeforeTheFirstOfThemThatGoes() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.whole(ServeReference.m02Parts, ids: [0x0B00_0001, 0x0B00_0002], by: "B", map: world.reference.m02,
                        at: [now - 3 * 3_600, now - 3 * 3_600 + 1])
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 131 * 60, now - 129 * 60, now - 128 * 60])

        XCTAssertEqual(Self.said(try world.recent(to: "C")), ["02 6e 00000001,00000002,00000003", "01 02 00000002",
                                                              "01 02 00000003"])
    }

    /// A whole of ours goes without its map while a part of it waits for its id (7.1), and once that part went while
    /// the whole is not placed yet; its parts that went go all the same. Placed, it goes with its map. The member's
    /// whole before it goes with its own all along.
    func testThe130MinutesServeAWholeOfOursWithItsMapOnlyOnceEachPartWentAndItIsPlaced() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 1_800, now - 1_799, now - 1_798])
        let rows = [try world.store("Ours ", id: 0x0A00_0001, by: nil, at: now - 1_700),
                    try world.store("in three ", id: 0x0A00_0002, by: nil, at: now - 1_699),
                    try world.store("parts", id: 0, by: nil, at: now - 1_698, pending: true)]
        world.bed.realmManager.bindOwnGroupWhole(rows: rows, map: world.reference.m01)
        XCTAssertEqual(rows.map { $0.groupWholeIndex }, [0, 0, 0], "a whole of ours is placed while a part waits")
        let member = ["02 6e 00000001,00000002,00000003", "01 02 00000001", "01 02 00000002", "01 02 00000003"]
        XCTAssertEqual(Self.said(try world.recent(to: "C")),
                       ["02 02 0a000001", "02 02 0a000002"] + member + ["01 02 0a000001", "01 02 0a000002"],
                       "a whole of ours went with its map while a part of it waited")

        // The last part went, with its id; the whole is placed right after, not yet.
        try world.write {
            rows[2].groupPendingSend = false
            rows[2].messageText?.messageId = OCTToxMessageId(bitPattern: 0x0A00_0003)
            rows[2].messageText?.isDelivered = true
        }
        let ours = ["01 02 0a000001", "01 02 0a000002", "01 02 0a000003"]
        let copies = ["02 02 0a000001", "02 02 0a000002", "02 02 0a000003"]
        XCTAssertEqual(Self.said(try world.recent(to: "C")), copies + member + ours,
                       "a whole of ours went with its map before it was placed")

        world.bed.realmManager.completeOwnGroupWhole(ofRow: rows[2])
        XCTAssertEqual(rows.map { $0.groupWholeIndex }, [1, 2, 3], "the whole of ours is not placed")
        XCTAssertEqual(Self.said(try world.recent(to: "C")),
                       copies + member + ["02 6e 0a000001,0a000002,0a000003"] + ours)
    }

    /// No map goes for a whole whose first part keeps none, keeps one it cannot read or one of another count of parts
    /// than the whole: its parts go without one.
    func testThe130MinutesServeNoMapOfAWholeWhoseFirstPartKeepsNoneOrNotItsOwn() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        let m02 = world.reference.m02
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 1_800, now - 1_799, now - 1_798])
        let forgotten = try world.whole(ServeReference.m02Parts, ids: [0x0B00_0001, 0x0B00_0002], by: "B", map: m02,
                                        at: [now - 1_700, now - 1_699])
        try world.write {
            forgotten[0].messageText?.groupWholeMap = nil
        }
        try world.whole(ServeReference.m02Parts, ids: [0x0B00_0003, 0x0B00_0004], by: "B", map: m02.dropLast(),
                        at: [now - 1_600, now - 1_599])
        try world.whole(["x", "y"], ids: [0x11, 0x12], by: "A", map: world.reference.m01,
                        at: [now - 1_500, now - 1_499])

        XCTAssertEqual(Self.said(try world.recent(to: "C")),
                       ["02 6e 00000001,00000002,00000003", "01 02 00000001", "01 02 00000002", "01 02 00000003",
                        "01 02 0b000001", "01 02 0b000002", "01 02 0b000003", "01 02 0b000004", "01 02 00000011",
                        "01 02 00000012"])
    }

    /// No map goes for a whole a part of which is not here under its id: one gone, one that is a message private to
    /// the group, one of another author. What is left of it goes without one.
    func testThe130MinutesServeNoMapOfAWholeAPartOfWhichIsGonePrivateOrOfAnotherAuthor() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        let m02 = world.reference.m02
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 1_800, now - 1_799, now - 1_798])
        let gone = try world.whole(ServeReference.m02Parts, ids: [0x0B00_0001, 0x0B00_0002], by: "B", map: m02,
                                   at: [now - 1_700, now - 1_699])
        let privately = try world.whole(ServeReference.m02Parts, ids: [0x0B00_0003, 0x0B00_0004], by: "B", map: m02,
                                        at: [now - 1_600, now - 1_599])
        let another = try world.whole(ServeReference.m02Parts, ids: [0x0B00_0005, 0x0B00_0006], by: "B", map: m02,
                                      at: [now - 1_500, now - 1_499])
        let otherKey = try world.key("A").lowercased()
        world.bed.realmManager.delete(gone[1])
        try world.write {
            privately[1].groupPrivateMessage = true
            another[1].groupPrivatePeerPubkey = otherKey
        }

        XCTAssertEqual(Self.said(try world.recent(to: "C")),
                       ["02 6e 00000001,00000002,00000003", "01 02 00000001", "01 02 00000002", "01 02 00000003",
                        "01 02 0b000001", "01 02 0b000003", "01 02 0b000005", "01 02 0b000006"])
    }

    /// A member's request (01 01) gets the map through the sync, which asks of it as of its part right before it
    /// goes, to that member alone. A map toxcore refuses is not tried again, and the parts go all the same.
    func testARequestGetsTheMapToItsMemberAndAMapRefusedIsNotTriedAgain() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 1_700, now - 1_699, now - 1_698])
        world.groups.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(world.groups.histSync)
        let request = Data([0x66, 0x77, 0x88, 0x11, 0x34, 0x35, 0x01, 0x01])

        sync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: world.peer("C"), data: request)
        world.waitFor(4, to: "C")
        let toC = world.tox.packets(to: world.peer("C"))
        XCTAssertEqual(Self.said(toC), ["02 6e 00000001,00000002,00000003", "01 02 00000001", "01 02 00000002",
                                        "01 02 00000003"])
        XCTAssertEqual(toC.first, world.reference.u01)

        world.tox.refusesMaps = true
        sync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: world.peer("B"), data: request)
        world.waitFor(3, to: "B")
        XCTAssertEqual(Self.said(world.tox.packets(to: world.peer("B"))),
                       ["01 02 00000001", "01 02 00000002", "01 02 00000003"])
        XCTAssertEqual(world.tox.refused, 1, "a map refused was tried again, or never")
        XCTAssertTrue(world.tox.packets(to: world.peer("A")).isEmpty, "the author got a packet nobody asked for")
    }

    // MARK: - The long part

    /// The long part serves the map of a whole right before the newest of its parts, the first of them it sends; each
    /// part after its author's signed copy, newest first.
    func testTheLongPartServesTheMapOfAWholeRightBeforeTheNewestOfItsParts() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.firstSee("C", at: now - 2 * 86_400)
        try world.store("Newer", id: 0x0B00_0001, by: "B", at: now - 150 * 60, signed: true)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 3 * 3_600, now - 3 * 3_600 + 1, now - 3 * 3_600 + 2], signed: true)
        try world.store("Older", id: 0x0B00_0002, by: "B", at: now - 4 * 3_600, signed: true)

        let packets = try world.longPart(recent: false, to: "C", since: UInt64(now) - 86_400, now: now)
        XCTAssertEqual(Self.said(packets), ["02 02 0b000001", "01 02 0b000001", "02 6e 00000001,00000002,00000003",
                                            "02 02 00000003", "01 02 00000003", "02 02 00000002", "01 02 00000002",
                                            "02 02 00000001", "01 02 00000001", "02 02 0b000002", "01 02 0b000002"])
        XCTAssertEqual(packets.count > 2 ? packets[2] : nil, world.reference.u01, "the map is not the reference's")
    }

    /// The 130 minutes and their long part are one serve: a whole with parts in both goes with its map once, in the
    /// 130 minutes, and a whole of the long part alone goes with its own there.
    func testThe130MinutesAndTheirLongPartAreOneServeThatSendsTheMapOfAWholeOnce() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.firstSee("C", at: now - 2 * 86_400)
        try world.whole(ServeReference.m02Parts, ids: [0x0B00_0001, 0x0B00_0002], by: "B", map: world.reference.m02,
                        at: [now - 4 * 3_600, now - 4 * 3_600 + 1], signed: true)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 150 * 60, now - 30 * 60, now - 30 * 60 + 1], signed: true)

        XCTAssertEqual(Self.said(try world.longPart(recent: true, to: "C", since: UInt64(now) - 86_400, now: now)),
                       ["02 02 00000002", "02 02 00000003", "02 6e 00000001,00000002,00000003", "01 02 00000002",
                        "01 02 00000003", "02 02 00000001", "01 02 00000001", "02 6e 0b000001,0b000002",
                        "02 02 0b000002", "01 02 0b000002", "02 02 0b000001", "01 02 0b000001"])
    }

    // MARK: - The private part of a private group

    /// The private part of the long catch-up of a private group (docs/NETWORK.md rule 74), newest first up to now, the
    /// 130 minutes among them, serves the map of a whole right before the newest of its parts, before its signed copy,
    /// byte for byte the reference's u01. The map is a packet of the row of that part: the moderation asks of it what
    /// it asks of that row as it goes (GRP-33 rule 37).
    func testThePrivatePartServesTheMapOfAWholeRightBeforeTheNewestOfItsParts() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.firstSee("C", at: now - 2 * 86_400)
        try world.store("Newer", id: 0x0B00_0001, by: "B", at: now - 10 * 60, signed: true)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 3 * 3_600, now - 3 * 3_600 + 1, now - 3 * 3_600 + 2], signed: true)
        try world.store("Older", id: 0x0B00_0002, by: "B", at: now - 4 * 3_600, signed: true)

        let served = try world.privatePart(to: "C", since: UInt64(now) - 86_400, now: now)
        XCTAssertEqual(Self.said(served.map { $0.packet }),
                       ["02 02 0b000001", "01 02 0b000001", "02 6e 00000001,00000002,00000003", "02 02 00000003",
                        "01 02 00000003", "02 02 00000002", "01 02 00000002", "02 02 00000001", "01 02 00000001",
                        "02 02 0b000002", "01 02 0b000002"])
        XCTAssertEqual(served.count > 2 ? served[2].packet : nil, world.reference.u01, "the map is not the reference's")
        let map = try XCTUnwrap(served.count > 3 ? served[2] : nil)
        let part = served[3]
        XCTAssertNotNil(map.what, "the map is a packet of no row, which the moderation lets go")
        XCTAssertEqual(map.author, part.author, "the moderation asks of the map for another author than its part's")
        XCTAssertEqual(map.what, part.what, "the moderation asks of the map as of another kind of row")
        XCTAssertEqual(map.anchor, part.anchor, "the moderation asks of the map for another row than its part's")
        XCTAssertEqual(map.timeMs, part.timeMs, "the moderation asks of the map at another time than its part's")
    }

    /// The private part leaves out the newest part of a whole, whose signed copy is not kept here: the map goes right
    /// before the newest of the parts it sends.
    func testThePrivatePartServesTheMapBeforeTheNewestOfItsPartsThatGoes() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.firstSee("C", at: now - 2 * 86_400)
        let rows = try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                                   at: [now - 3 * 3_600, now - 3 * 3_600 + 1, now - 3 * 3_600 + 2], signed: true)
        try world.write {
            rows[2].messageText?.authorSig = nil
        }

        let packets = try world.privatePart(to: "C", since: UInt64(now) - 86_400, now: now).map { $0.packet }
        XCTAssertEqual(Self.said(packets), ["02 6e 00000001,00000002,00000003", "02 02 00000002", "01 02 00000002",
                                            "02 02 00000001", "01 02 00000001"])
    }

    /// No map goes in the private part for a whole a part of which is not here under its id: one gone, one that is a
    /// message private to the group, one of another author. What is left of it goes without one.
    func testThePrivatePartServesNoMapOfAWholeAPartOfWhichIsGonePrivateOrOfAnotherAuthor() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        let m02 = world.reference.m02
        try world.firstSee("C", at: now - 2 * 86_400)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 1_800, now - 1_799, now - 1_798], signed: true)
        let gone = try world.whole(ServeReference.m02Parts, ids: [0x0B00_0001, 0x0B00_0002], by: "B", map: m02,
                                   at: [now - 1_700, now - 1_699], signed: true)
        let privately = try world.whole(ServeReference.m02Parts, ids: [0x0B00_0003, 0x0B00_0004], by: "B", map: m02,
                                        at: [now - 1_600, now - 1_599], signed: true)
        let another = try world.whole(ServeReference.m02Parts, ids: [0x0B00_0005, 0x0B00_0006], by: "B", map: m02,
                                      at: [now - 1_500, now - 1_499], signed: true)
        let otherKey = try world.key("A").lowercased()
        world.bed.realmManager.delete(gone[1])
        try world.write {
            privately[1].groupPrivateMessage = true
            another[1].groupPrivatePeerPubkey = otherKey
        }

        let packets = try world.privatePart(to: "C", since: UInt64(now) - 86_400, now: now).map { $0.packet }
        XCTAssertEqual(Self.said(packets),
                       ["02 02 0b000006", "01 02 0b000006", "02 02 0b000005", "01 02 0b000005", "02 02 0b000003",
                        "01 02 0b000003", "02 02 0b000001", "01 02 0b000001", "02 6e 00000001,00000002,00000003",
                        "02 02 00000003", "01 02 00000003", "02 02 00000002", "01 02 00000002", "02 02 00000001",
                        "01 02 00000001"])
    }

    /// A whole none of whose parts the private part sends, as no signed copy of them is kept here, goes without its
    /// map; the text after it goes as before.
    func testThePrivatePartServesNoMapOfAWholeNoneOfWhosePartsGoes() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.firstSee("C", at: now - 2 * 86_400)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 3 * 3_600, now - 3 * 3_600 + 1, now - 3 * 3_600 + 2])
        try world.store("After it", id: 0x0B00_0001, by: "B", at: now - 2 * 3_600, signed: true)

        let packets = try world.privatePart(to: "C", since: UInt64(now) - 86_400, now: now).map { $0.packet }
        XCTAssertEqual(Self.said(packets), ["02 02 0b000001", "01 02 0b000001"])
    }

    /// A member's long request (01 01 of 16 bytes) in a private group gets the map through the sync (docs/NETWORK.md
    /// rule 74), right before the newest part of its whole, to that member alone. A map toxcore refuses is not tried
    /// again, and the parts go all the same.
    func testAPrivateRequestGetsTheMapToItsMemberAndAMapRefusedIsNotTriedAgain() throws {
        let world = try start(privacy: .private)
        let now = floor(Date().timeIntervalSince1970)
        try world.firstSee("C", at: now - 2 * 86_400)
        try world.firstSee("B", at: now - 2 * 86_400)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 3 * 3_600, now - 3 * 3_600 + 1, now - 3 * 3_600 + 2], signed: true)
        world.groups.setupHistSyncIfNeeded()
        let sync = try XCTUnwrap(world.groups.histSync)
        let request = OCTNgcHistoryCatchUp.longRequest(since: UInt64(now) - 6 * 3_600)

        sync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: world.peer("C"), data: request)
        world.waitFor(7, to: "C")
        let toC = world.tox.packets(to: world.peer("C"))
        XCTAssertEqual(Self.said(toC), ["02 6e 00000001,00000002,00000003", "02 02 00000003", "01 02 00000003",
                                        "02 02 00000002", "01 02 00000002", "02 02 00000001", "01 02 00000001"])
        XCTAssertEqual(toC.first, world.reference.u01)
        XCTAssertTrue(world.tox.packets(to: world.peer("A")).isEmpty, "the author got a packet nobody asked for")

        world.tox.refusesMaps = true
        sync.handleIncomingPrivatePacket(withGroupNumber: world.bed.group, peerId: world.peer("B"), data: request)
        world.waitFor(6, to: "B")
        XCTAssertEqual(Self.said(world.tox.packets(to: world.peer("B"))),
                       ["02 02 00000003", "01 02 00000003", "02 02 00000002", "01 02 00000002", "02 02 00000001",
                        "01 02 00000001"])
        XCTAssertEqual(world.tox.refused, 1, "a map refused was tried again, or never")
    }

    // MARK: - A new member's session

    /// A new member's session (docs/DESIGN-history-new-members.md rule 9) sends the map of a whole right before the
    /// first of its parts, byte for byte the reference's, to the member alone, counted in neither its rows nor its end.
    func testANewMembersSessionSendsTheMapOfAWholeBeforeItsFirstPartCountedNowhere() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 1_800, now - 1_799, now - 1_798])
        try world.store("After it", id: 0x0B00_0001, by: "B", at: now - 1_700)

        let session = try world.session(to: "C", most: 500)
        XCTAssertEqual(Self.said(session.packets),
                       ["02 61 verdict=0 rows=4", "02 6e 00000001,00000002,00000003", "01 02 00000001",
                        "01 02 00000002", "01 02 00000003", "01 02 0b000001", "02 65 status=0 rows=4"])
        XCTAssertEqual(session.packets.count > 1 ? session.packets[1] : nil, world.reference.u01)
        XCTAssertEqual(Set(session.peers), [try world.key("C")], "a packet of the session went to another member")
    }

    /// A session of the newest rows sends the map before the first part it sends, naming every part of the whole.
    func testANewMembersSessionOfItsNewestRowsSendsTheMapBeforeTheFirstPartItSends() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 1_800, now - 1_799, now - 1_798])

        XCTAssertEqual(Self.said(try world.session(to: "C", most: 2).packets),
                       ["02 61 verdict=0 rows=2", "02 6e 00000001,00000002,00000003", "01 02 00000002",
                        "01 02 00000003", "02 65 status=0 rows=2"])
    }

    /// toxcore refuses the map ten times over (rule 23): the session stops there, with status 1 and no row.
    func testTenRefusalsOfTheMapEndTheSessionWithStatusOne() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 1_800, now - 1_799, now - 1_798])

        let session = try world.session(to: "C", most: 500, refusingMaps: true)
        XCTAssertEqual(Self.said(session.packets), ["02 61 verdict=0 rows=3", "02 65 status=1 rows=0"])
        XCTAssertEqual(session.refused, 10)
    }

    /// A session sends no map of a whole whose first part keeps none; its parts go without one.
    func testANewMembersSessionSendsNoMapOfAWholeWhoseFirstPartKeepsNone() throws {
        let world = try start()
        let now = floor(Date().timeIntervalSince1970)
        try world.whole(ServeReference.m01Parts, ids: [1, 2, 3], by: "A", map: world.reference.m01,
                        at: [now - 1_800, now - 1_799, now - 1_798])
        let forgotten = try world.whole(ServeReference.m02Parts, ids: [0x0B00_0001, 0x0B00_0002], by: "B",
                                        map: world.reference.m02, at: [now - 1_700, now - 1_699])
        try world.write {
            forgotten[0].messageText?.groupWholeMap = nil
        }

        XCTAssertEqual(Self.said(try world.session(to: "C", most: 500).packets),
                       ["02 61 verdict=0 rows=5", "02 6e 00000001,00000002,00000003", "01 02 00000001",
                        "01 02 00000002", "01 02 00000003", "01 02 0b000001", "01 02 0b000002",
                        "02 65 status=0 rows=5"])
    }

    // MARK: - Helpers

    private func start(privacy: OCTToxGroupPrivacyState = .public) throws -> ServeWorld {
        let bed = try GroupTestBed(peerName: "This phone", privacy: privacy)
        beds.append(bed)
        let reference = try ServeReference.load()
        var peers: [MembersTox.Peer] = []
        for label in ["A", "B", "C"] {
            peers.append(MembersTox.Peer(peerId: try XCTUnwrap(ServeWorld.peers[label]),
                                         key: try XCTUnwrap(reference.keys[label]), name: label, role: .user,
                                         online: true))
        }
        let members = MembersTox(real: bed.tox, selfKey: try bed.tox.groupSelfPublicKeyHex(forGroupNumber: bed.group),
                                 peers: peers)
        let tox = ServeTox(members: members)
        let source = ServeSource(tox: tox, realmManager: bed.realmManager, folder: bed.directory.path)
        let groups = try GroupTestBed.appClass("OCTSubmanagerGroupsImpl", as: OCTSubmanagerGroupsImpl.Type.self).init()
        groups.setValue(source, forKey: "dataSource")
        let world = ServeWorld(bed: bed, tox: tox, groups: groups, reference: reference)
        kept += [tox, source, groups, world] as [AnyObject]
        return world
    }

    /// What each packet is, as Android's GroupWholeServeTest says it: a row (01 02) and an author's signed copy
    /// (02 02) by their ids, a map of the history (02 6E) by the ids it names, the answer (02 61) and the end (02 65)
    /// of a session by what they say.
    fileprivate static func said(_ packets: [Data]) -> [String] {
        return packets.map { packet in
            let bytes = [UInt8](packet)
            guard bytes.count >= 12 else {
                return "a packet of \(bytes.count) bytes"
            }
            let kind = String(format: "%02x %02x", bytes[6], bytes[7])
            switch kind {
            case "01 02", "02 02":
                return kind + " " + hex(bytes[8 ..< 12])
            case "02 6e":
                let count = Int(bytes[8]) << 8 | Int(bytes[9])
                let ids = 106 + 2 * count + 32
                guard bytes.count == ids + 4 * count else {
                    return kind + " of \(bytes.count) bytes"
                }
                return kind + " " + (0 ..< count).map { hex(bytes[ids + 4 * $0 ..< ids + 4 * $0 + 4]) }
                    .joined(separator: ",")
            case "02 61":
                guard let answer = OCTNewMemberHistory.readAnswer(packet) else {
                    return kind + " unread"
                }
                return kind + " verdict=\(answer.verdict.rawValue) rows=\(answer.rows)"
            case "02 65":
                guard let end = OCTNewMemberHistory.readEnd(packet) else {
                    return kind + " unread"
                }
                return kind + " status=\(end.status.rawValue) rows=\(end.rows)"
            default:
                return kind
            }
        }
    }

    fileprivate static func isMap(_ packet: Data) -> Bool {
        let bytes = [UInt8](packet.prefix(8))
        return bytes.count == 8 && bytes[6] == 0x02 && bytes[7] == 0x6E
    }

    private static func hex(_ bytes: ArraySlice<UInt8>) -> String {
        return bytes.map { String(format: "%02x", $0) }.joined()
    }

    private static func bytes(_ hex: String) -> Data {
        let digits = Array(hex.utf8)
        return Data(stride(from: 0, to: digits.count - 1, by: 2).compactMap {
            UInt8(String(decoding: digits[$0 ..< $0 + 2], as: UTF8.self), radix: 16)
        })
    }
}

/// What the tests take of the reference (tools/long-texts/long_text_vectors.json): the keys of its members in the
/// group, in capitals; A's map m01 and u01, the map of the history the reference writes of it with the ids 1 to 3; and
/// B's map m02 of two parts.
private struct ServeReference {
    /// The words of the parts of m01 and of m02.
    static let m01Parts = ["Peace be ", "upon you ", "all"]
    static let m02Parts = [String(repeating: "x", count: 1_372), "y"]

    let keys: [String: String]
    let m01: Data
    let u01: Data
    let m02: Data

    static func load() throws -> ServeReference {
        let group = try LongTextVectors.object(try LongTextVectors.load()["group"])
        var keys: [String: String] = [:]
        for (label, value) in try LongTextVectors.object(group["members"]) {
            keys[label] = try LongTextVectors.string(try LongTextVectors.object(value)["key"]).uppercased()
        }
        func named(_ name: String, of kind: String) throws -> [String: Any] {
            return try XCTUnwrap(try LongTextVectors.cases(kind).first { $0["name"] as? String == name }, name)
        }
        let u01 = try named("u01", of: "relayedWrites")
        let m01 = try LongTextVectors.data(u01["map"])
        XCTAssertEqual(m01, try LongTextVectors.data(try named("m01", of: "mapWrites")["packet"]), "u01 serves no m01")
        XCTAssertEqual(try LongTextVectors.string(u01["author"]), "A")
        XCTAssertEqual(try LongTextVectors.strings(u01["ids"]), ["00000001", "00000002", "00000003"])
        return ServeReference(keys: keys, m01: m01, u01: try LongTextVectors.data(u01["packet"]),
                              m02: try LongTextVectors.data(try named("m02", of: "mapWrites")["packet"]))
    }
}

/// A packet of a serve and the row the moderation asks of (OCTNgcHistoryServePacket), in values of Swift. The serve's
/// packets are objects of the app's copy of objcTox (GroupTestBed.appClass), not of the class this bundle names, and
/// an array of them taken by its index traps on its element's type: each is read once, as the serve's array is mapped.
private struct ServedPacket {
    let packet: Data
    let author: String?
    let what: String?
    let anchor: Data?
    let timeMs: Int64
}

/// A public group of a profile of the test's own, its members A, B and C at their peers, and the groups submanager
/// over them: the rows it stores, as the live path stores them, and the serves of the history it makes of them.
private final class ServeWorld {
    static let peers: [String: UInt32] = ["A": 6, "B": 7, "C": 5]

    let bed: GroupTestBed
    let tox: ServeTox
    let groups: OCTSubmanagerGroupsImpl
    let reference: ServeReference

    init(bed: GroupTestBed, tox: ServeTox, groups: OCTSubmanagerGroupsImpl, reference: ServeReference) {
        self.bed = bed
        self.tox = tox
        self.groups = groups
        self.reference = reference
    }

    func key(_ label: String) throws -> String {
        return try XCTUnwrap(reference.keys[label], "no member \(label)")
    }

    func peer(_ label: String) -> UInt32 {
        return Self.peers[label] ?? 0
    }

    /// A text of `label` (nil: ours) dated `date`, as the live path stores one; with its author's signature kept
    /// (02 51) when `signed`, the time it carries its date; one of ours that waits for its id when `pending`.
    @discardableResult
    func store(_ words: String, id: UInt32, by label: String?, at date: TimeInterval, signed: Bool = false,
               pending: Bool = false) throws -> OCTMessageAbstract {
        let text = try GroupTestBed.appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.messageId = OCTToxMessageId(bitPattern: id)
        let message = try GroupTestBed.appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.chatUniqueIdentifier = bed.chat.uniqueIdentifier
        message.dateInterval = date
        message.sortTimestamp = date
        if let label = label {
            message.groupSenderPeerId = Int32(peer(label))
            message.groupPrivatePeerPubkey = try key(label).lowercased()
            text.groupPeerName = label
            if signed {
                text.authorSig = Data(repeating: 0x5A, count: 64)
                text.authorSigTs = Int64(date)
            }
        } else {
            text.isDelivered = !pending
            message.groupPendingSend = pending
        }
        message.messageText = text
        bed.realmManager.add(message)
        return message
    }

    /// The parts of a whole of `label`, each stored at its date, bound as one whole with `map` as the profile binds
    /// one (7.4).
    @discardableResult
    func whole(_ parts: [String], ids: [UInt32], by label: String, map: Data, at dates: [TimeInterval],
               signed: Bool = false) throws -> [OCTMessageAbstract] {
        XCTAssertEqual(parts.count, ids.count)
        XCTAssertEqual(parts.count, dates.count)
        var rows: [OCTMessageAbstract] = []
        for (index, words) in parts.enumerated() {
            rows.append(try store(words, id: ids[index], by: label, at: dates[index], signed: signed))
        }
        XCTAssertTrue(bed.realmManager.bindGroupWhole(rows: rows.map { $0.uniqueIdentifier ?? "" }, in: bed.chat,
                                                      author: try key(label), words: parts.joined(), map: map),
                      "the parts are not bound as one whole")
        return rows
    }

    /// Changes in one write of the main thread.
    func write(_ change: () -> Void) throws {
        let realm: RLMRealm = bed.realmManager.realm
        realm.beginWriteTransaction()
        change()
        try realm.commitWriteTransaction()
    }

    /// This device first saw `label` online in the group at `time`, as the list of peers had it.
    func firstSee(_ label: String, at time: TimeInterval) throws {
        let role = NSNumber(value: OCTToxGroupRole.user.rawValue)
        bed.realmManager.rememberGroupMembers([["publicKeyHex": try key(label), "name": label, "role": role,
                                                "online": true]], for: bed.chat, at: time)
        XCTAssertEqual(bed.realmManager.groupMemberFirstSeen(chat: bed.chat, key: try key(label)), time)
    }

    /// The serve of the 130 minutes the sync makes for `label`, packet by packet.
    func recent(to label: String) throws -> [Data] {
        groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(try XCTUnwrap(groups.histSync).historySyncPacketsForGroupBlock)
        return serve(bed.group, peer(label)).map { $0.packet }
    }

    /// The serve with a long part the sync makes for `label` (docs/NETWORK.md C6 rule 36), the 130 minutes first
    /// when `recent`.
    func longPart(recent: Bool, to label: String, since: UInt64, now: TimeInterval) throws -> [Data] {
        groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(try XCTUnwrap(groups.histSync).historyLongPartPacketsForGroupBlock)
        return serve(bed.group, recent, try key(label), since, now).map { $0.packet }
    }

    /// The private part of the long catch-up of a private group the sync makes for `label` (docs/NETWORK.md rule 74),
    /// each packet with the row the moderation asks of, read as the array of the serve is mapped (ServedPacket).
    func privatePart(to label: String, since: UInt64, now: TimeInterval) throws -> [ServedPacket] {
        groups.setupHistSyncIfNeeded()
        let serve = try XCTUnwrap(try XCTUnwrap(groups.histSync).historyPrivatePartPacketsForGroupBlock)
        return serve(bed.group, try key(label), since, now).map {
            ServedPacket(packet: $0.packet, author: $0.author, what: $0.what, anchor: $0.anchor, timeMs: $0.timeMs)
        }
    }

    /// Waits until `count` packets went to `label`, then a moment more for any that should not.
    func waitFor(_ count: Int, to label: String) {
        let deadline = Date().addingTimeInterval(20)
        while tox.packets(to: peer(label)).count < count, Date() < deadline {
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        RunLoop.current.run(until: Date().addingTimeInterval(0.5))
    }

    /// The session of the history of a new member `label` asks for, of its `most` newest rows of the last hour, in a
    /// group whose history is Visible on a phone that charges; toxcore refuses every map when `refusingMaps`. What it
    /// sent once its end went.
    func session(to label: String, most: Int, refusingMaps: Bool = false) throws -> SessionSent {
        groups.setupHistSyncIfNeeded()
        groups.setupNewMemberHistoryIfNeeded()
        let server = try XCTUnwrap(groups.memberHistoryServer, "no server of the history of new members")
        let realmManager = bed.realmManager
        let store = OCTNewMemberHistoryStore(get: { realmManager.ngcValue(forKey: $0) },
                                             set: { realmManager.setNgcValue($1, forKey: $0) },
                                             remove: { realmManager.removeNgcValue(forKey: $0) },
                                             prefix: { realmManager.ngcValues(withKeyPrefix: $0) })
        store.choose(visible: true, chatId: try bed.tox.groupChatIdHex(forGroupNumber: bed.group))
        let sent = SessionSent()
        let charged = OCTNewMemberHistoryBattery()
        charged.charging = true
        server.batteryBlock = { charged }
        server.presentBlock = { _, _ in true }
        server.retryDelay = 0.01
        server.sendBlock = { _, key, packet in
            return sent.take(packet, to: key, refusingMaps: refusingMaps)
        }
        let now = UInt64(Date().timeIntervalSince1970)
        server.handleRequest(OCTNewMemberHistory.requestPacket(session: 0x0750_0002, since: now - 3_600, until: 0,
                                                               most: most, flags: 0),
                             groupNumber: bed.group, peerId: peer(label))
        let deadline = Date().addingTimeInterval(20)
        while Date() < deadline {
            if let last = sent.packets.last, OCTNewMemberHistory.readEnd(last) != nil {
                // The flag of the serve goes right after its end.
                RunLoop.current.run(until: Date().addingTimeInterval(0.2))
                return sent
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        XCTFail("the session did not end in 20 s")
        return sent
    }
}

/// What a session sent, to whom, and the maps toxcore refused: written on the queue of the serve, read on the main
/// thread; locked.
private final class SessionSent {
    private let lock = NSLock()
    private var sent: [(peer: String, packet: Data)] = []
    private var refusals = 0

    var packets: [Data] {
        lock.lock()
        defer { lock.unlock() }
        return sent.map { $0.packet }
    }

    var peers: [String] {
        lock.lock()
        defer { lock.unlock() }
        return sent.map { $0.peer }
    }

    var refused: Int {
        lock.lock()
        defer { lock.unlock() }
        return refusals
    }

    /// Whether toxcore took `packet` to `peer`: not a map when `refusingMaps`.
    func take(_ packet: Data, to peer: String, refusingMaps: Bool) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if refusingMaps && GroupWholeServeTests.isMap(packet) {
            refusals += 1
            return false
        }
        sent.append((peer: peer, packet: packet))
        return true
    }
}

/// Stands in for OCTTox: the members of the group as MembersTox lists them, the group connected, and the private
/// packets that go to a member, in their order; the maps of the history (02 6E) refused while the test says so.
/// Read from the tox queue and the sync's: locked.
private final class ServeTox: NSObject {
    let members: MembersTox
    private let lock = NSLock()
    private var toMembers: [(peer: UInt32, packet: Data)] = []
    private var refusing = false
    private var refusals = 0

    init(members: MembersTox) {
        self.members = members
        super.init()
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        return members
    }

    override func responds(to aSelector: Selector!) -> Bool {
        return super.responds(to: aSelector) || members.responds(to: aSelector)
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }

    var refusesMaps: Bool {
        get { return locked { refusing } }
        set { locked { refusing = newValue } }
    }

    /// The maps refused so far.
    var refused: Int {
        return locked { refusals }
    }

    /// The packets that went to the member with that peer number, in their order.
    func packets(to peer: UInt32) -> [Data] {
        return locked { toMembers.filter { $0.peer == peer }.map { $0.packet } }
    }

    @objc(groupSendCustomPrivatePacket:groupNumber:peerId:lossless:error:)
    func groupSendCustomPrivatePacket(_ data: Data, groupNumber: OCTToxGroupNumber, peerId: UInt32, lossless: Bool,
                                      error: NSErrorPointer) -> Bool {
        return locked {
            if refusing && GroupWholeServeTests.isMap(data) {
                refusals += 1
                return false
            }
            toMembers.append((peer: peerId, packet: data))
            return true
        }
    }

    @objc(groupConnectionStatusForGroupNumber:error:)
    func groupConnectionStatus(groupNumber: OCTToxGroupNumber, error: NSErrorPointer) -> Int32 {
        return 1
    }
}

/// What the groups submanager asks its manager for (OCTSubmanagerDataSource): the stand-in for Tox, a profile, our own
/// node online, and a folder of the test's own for the files of the history (OCTFileStorageProtocol).
private final class ServeSource: NSObject {
    private let tox: ServeTox
    private let realmManager: OCTRealmManager
    private let folder: String
    private let notificationCenter = NotificationCenter()

    init(tox: ServeTox, realmManager: OCTRealmManager, folder: String) {
        self.tox = tox
        self.realmManager = realmManager
        self.folder = folder
        super.init()
    }

    @objc func managerGetTox() -> NSObject {
        return tox
    }

    @objc func managerIsToxConnected() -> Bool {
        return true
    }

    @objc func managerSaveTox() {
    }

    @objc func managerGetRealmManager() -> OCTRealmManager {
        return realmManager
    }

    @objc func managerGetNotificationCenter() -> NotificationCenter {
        return notificationCenter
    }

    @objc func managerUseFauxOfflineMessaging() -> Bool {
        return false
    }

    @objc func managerGetChats() -> NSObject? {
        return nil
    }

    @objc func managerGetFriends() -> NSObject? {
        return nil
    }

    @objc func managerGetFiles() -> NSObject? {
        return nil
    }

    @objc func managerGetFileStorage() -> NSObject {
        return self
    }

    @objc var pathForDownloadedFilesDirectory: String {
        return folder
    }

    @objc var pathForUploadedFilesDirectory: String {
        return folder
    }

    @objc var pathForTemporaryFilesDirectory: String {
        return folder
    }
}
