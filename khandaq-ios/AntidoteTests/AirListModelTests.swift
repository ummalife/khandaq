// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 The Air screen's rules as plain values: which section a row stands in and in what order, what each
 filter and the command line keep, every count and empty state, the batch update between two lists,
 and the small helpers the rows use (reach, network, tone, initials, the request key, fonts, strings).
 */
class AirListModelTests: XCTestCase {
    private var savedLanguage: Any?
    private var savedAppleLanguages: Any?

    override func setUp() {
        super.setUp()
        savedLanguage = UserDefaults.standard.object(forKey: AppLanguage.storageKey)
        savedAppleLanguages = UserDefaults.standard.object(forKey: "AppleLanguages")
    }

    override func tearDown() {
        // Put back the test host's own language, stored and applied.
        UserDefaults.standard.set(savedLanguage, forKey: AppLanguage.storageKey)
        UserDefaults.standard.set(savedAppleLanguages, forKey: "AppleLanguages")
        AppLanguage.applyAtLaunch()
        super.tearDown()
    }

    // MARK: - Sections and order

    /// KHANDAQ (PRS-03, O5, 22.12.2026; docs/DESIGN-online-badge.md section 4): All stands by the last activity alone,
    /// with no section by presence: who is online shows by the dot and the filter Online.
    func testSectionsStandInTheirOrderAndRowsSortByActivity() {
        let entries = [
            entry("away-old", reach: .away(secondsAgo: 7200), activity: 10),
            entry("live-new", reach: .direct, activity: 300),
            entry("relay", reach: .relay, activity: 200),
            entry("group-live", kind: .group, reach: .group(online: 2), activity: 100),
            entry("group-empty", kind: .group, reach: .group(online: 0), activity: 50),
            entry("linking", reach: .connecting, activity: 20),
            entry("pending", reach: .pending),
            saved(),
        ]
        let requests = [request("older", date: 1), request("newer", date: 2)]

        let snapshot = AirListBuilder.build(entries: entries, requests: requests, filter: .all, query: "")

        // KHANDAQ (wave 1, 30.11.2026): Saved Messages is pinned at the top, above the requests.
        XCTAssertEqual(kinds(snapshot), [.pinned, .requests, .chats])
        XCTAssertEqual(ids(snapshot, .pinned), ["saved"])
        XCTAssertEqual(ids(snapshot, .requests), ["newer", "older"])
        XCTAssertEqual(ids(snapshot, .chats),
                       ["live-new", "relay", "group-live", "group-empty", "linking", "away-old", "pending"])
        XCTAssertNil(snapshot.emptyState)
        XCTAssertEqual(snapshot.itemCount, 10)
    }

    // MARK: - Our own node (UX-1, NET-01)

    /// While our own node is not online (no network, connecting, a restricted network) nothing of presence is known: a
    /// person and a group read as not online whatever toxcore still counts, a row says nothing of presence, and a message
    /// of ours waits in transit. Saved Messages and a request not answered yet are not presence and stay; with our node
    /// online every reach is as it was.
    func testOurOwnNodeNotOnlineTakesThePresenceOfEveryRow() {
        XCTAssertEqual([AirNetworkState.direct, .relay, .connecting, .restricted, .offline].map { $0.isOnline },
                       [true, true, false, false, false])
        let presence: [AirReach] = [.direct, .relay, .connecting, .away(secondsAgo: 60), .group(online: 3), .group(online: 0)]
        for own in [AirNetworkState.offline, .connecting, .restricted] {
            for reach in presence {
                let known = reach.known(ownNode: own)
                XCTAssertEqual(known, .ownNode(own), "\(reach) with our node \(own)")
                XCTAssertFalse(known.isLive, "\(reach) with our node \(own)")
                XCTAssertEqual(AirRowCell.reachText(known), "", "a row says something of presence: \(reach), \(own)")
                XCTAssertEqual(known.messagesInTransit(undelivered: 2), 2)
                XCTAssertEqual(AirDelivery.ofOutgoingText(isDelivered: false, messageId: 7, personOnline: known.isLive), .transit,
                               "a text toxcore took shows as sent with our node \(own)")
            }
            XCTAssertEqual(AirReach.local.known(ownNode: own), .local)
            XCTAssertEqual(AirReach.pending.known(ownNode: own), .pending)
        }
        for own in [AirNetworkState.direct, .relay] {
            for reach in presence + [.local, .pending] {
                XCTAssertEqual(reach.known(ownNode: own), reach, "\(reach) with our node \(own)")
            }
        }
        XCTAssertEqual(AirRowCell.reachText(AirReach.group(online: 3).known(ownNode: .direct)), "3 online")
    }

    /// The list whatever our own node: every conversation not pinned stands in one section, Chats, in the usual order
    /// (the newest first); the pinned, the requests and Saved Messages unpinned keep their places. KHANDAQ (PRS-03, O5,
    /// 22.12.2026): our node coming online changes no section, where Online now and Offline came then.
    func testTheListHasTheSameSectionsWhateverOurOwnNode() {
        var pinnedPerson = entry("pinned", reach: .direct, activity: 400)
        pinnedPerson.pinOrder = 1
        let entries = [
            entry("away-old", reach: .away(secondsAgo: 7200), activity: 10),
            entry("live-new", reach: .direct, activity: 300),
            entry("relay", reach: .relay, activity: 200),
            entry("group-live", kind: .group, reach: .group(online: 2), activity: 100),
            entry("group-empty", kind: .group, reach: .group(online: 0), activity: 50),
            entry("linking", reach: .connecting, activity: 20),
            entry("pending", reach: .pending),
            pinnedPerson,
            saved(pinned: false),
        ]
        let requests = [request("older", date: 1), request("newer", date: 2)]

        for own in [AirNetworkState.offline, .connecting, .restricted] {
            let snapshot = AirListBuilder.build(entries: entries.map { entry in
                var known = self.entry(entry.id, title: entry.title, kind: entry.kind, reach: entry.reach.known(ownNode: own),
                                       activity: entry.activity)
                known.pinOrder = entry.pinOrder
                return known
            }, requests: requests, filter: .all, query: "", ownNode: own)
            XCTAssertEqual(kinds(snapshot), [.pinned, .requests, .chats, .saved], "\(own)")
            XCTAssertEqual(ids(snapshot, .pinned), ["pinned"])
            XCTAssertEqual(ids(snapshot, .requests), ["newer", "older"])
            XCTAssertEqual(ids(snapshot, .chats), ["live-new", "relay", "group-live", "group-empty", "linking", "away-old", "pending"],
                           "\(own)")
            XCTAssertEqual(ids(snapshot, .saved), ["saved"])
        }

        // Rows whose reach still reads live go there too: the list asks our node, not the rows.
        let stale = AirListBuilder.build(entries: entries, requests: [], filter: .all, query: "", ownNode: .offline)
        XCTAssertEqual(kinds(stale), [.pinned, .chats, .saved])

        for own in [AirNetworkState.direct, .relay] {
            let back = AirListBuilder.build(entries: entries, requests: requests, filter: .all, query: "", ownNode: own)
            XCTAssertEqual(kinds(back), [.pinned, .requests, .chats, .saved], "\(own)")
            XCTAssertEqual(ids(back, .chats),
                           ["live-new", "relay", "group-live", "group-empty", "linking", "away-old", "pending"], "\(own)")
        }

        XCTAssertTrue(AirSectionKind.chats.hasHeading)
        XCTAssertEqual(AirSectionHeaderView.name(of: .chats), "chats")
        XCTAssertEqual(AirSectionKind.order, [.pinned, .requests, .live, .chats, .saved, .messages])
    }

    func testContactsWithoutAConversationComeLastByName() {
        let entries = [
            entry("k2", title: "zed", kind: .contact),
            entry("k1", title: "Anna", kind: .contact),
            entry("chat", title: "Bob", activity: 5),
            entry("k3", title: "anna", kind: .contact),
        ]

        let snapshot = AirListBuilder.build(entries: entries, requests: [], filter: .all, query: "")

        XCTAssertEqual(ids(snapshot, .chats), ["chat", "k1", "k3", "k2"])
    }

    func testSnapshotLookupsOutsideTheListReturnNothing() {
        let snapshot = AirListBuilder.build(entries: [entry("a")], requests: [], filter: .all, query: "")

        XCTAssertEqual(snapshot.entry(at: IndexPath(row: 0, section: 0))?.id, "a")
        XCTAssertNil(snapshot.item(at: IndexPath(row: 1, section: 0)))
        XCTAssertNil(snapshot.item(at: IndexPath(row: 0, section: 1)))
        XCTAssertNil(snapshot.item(at: IndexPath(row: -1, section: 0)))
    }

    // MARK: - Filters

    func testRequestsFilterKeepsCardsAndUnansweredContacts() {
        let entries = [entry("pending", reach: .pending), entry("friend", reach: .direct), saved()]

        let snapshot = AirListBuilder.build(entries: entries, requests: [request("r", date: 1)], filter: .requests, query: "")

        XCTAssertEqual(kinds(snapshot), [.requests, .chats])
        XCTAssertEqual(ids(snapshot, .chats), ["pending"])
        XCTAssertNil(snapshot.emptyState)
    }

    func testTransitFilterKeepsRowsWithWaitingMessages() {
        let entries = [entry("waiting", transit: 2), entry("clear"), saved()]

        let snapshot = AirListBuilder.build(entries: entries, requests: [request("r", date: 1)], filter: .transit, query: "")

        XCTAssertEqual(kinds(snapshot), [.chats])
        XCTAssertEqual(ids(snapshot, .chats), ["waiting"])
        XCTAssertNil(snapshot.emptyState)
    }

    func testUndeliveredMessagesWaitInTransitOnlyWhileThePersonIsAway() {
        XCTAssertEqual(AirReach.away(secondsAgo: 60).messagesInTransit(undelivered: 3), 3)
        XCTAssertEqual(AirReach.connecting.messagesInTransit(undelivered: 2), 2)
        XCTAssertEqual(AirReach.pending.messagesInTransit(undelivered: 1), 1)
        XCTAssertEqual(AirReach.direct.messagesInTransit(undelivered: 3), 0)
        XCTAssertEqual(AirReach.relay.messagesInTransit(undelivered: 3), 0)
    }

    func testRowMarkOfALastTextFollowsTheConversation() {
        XCTAssertEqual(AirDelivery.ofOutgoingText(isDelivered: false, messageId: 7, personOnline: false), .transit)
        XCTAssertEqual(AirDelivery.ofOutgoingText(isDelivered: false, messageId: -1, personOnline: true), .transit)
        XCTAssertEqual(AirDelivery.ofOutgoingText(isDelivered: false, messageId: 7, personOnline: true), .sent)
        XCTAssertEqual(AirDelivery.ofOutgoingText(isDelivered: true, messageId: 7, personOnline: false), .delivered)
        XCTAssertEqual(AirDelivery.ofOutgoingText(isDelivered: true, messageId: 7, personOnline: true), .delivered)
    }

    func testRowMarkOfALastTextTurnsSeenAsInTheConversation() {
        XCTAssertEqual(AirDelivery.ofOutgoingText(isDelivered: true, messageId: 7, personOnline: true, seen: true), .seen)
        XCTAssertEqual(AirDelivery.ofOutgoingText(isDelivered: false, messageId: 7, personOnline: true, seen: true), .seen)
        // What waits for the person or is leaving is never seen.
        XCTAssertEqual(AirDelivery.ofOutgoingText(isDelivered: false, messageId: 7, personOnline: false, seen: true), .transit)
        XCTAssertEqual(AirDelivery.ofOutgoingText(isDelivered: false, messageId: -1, personOnline: true, seen: true), .transit)
        XCTAssertEqual(AirDelivery.ofOutgoingText(isDelivered: true, messageId: 7, personOnline: true, seen: false), .delivered)
    }

    func testARowSaysSeenAndShowsItInTeal() {
        use("en")
        let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
        cell.configure(with: person(lastDelivery: .seen), photo: nil)
        XCTAssertTrue(cell.accessibilityLabel?.contains("seen") == true, cell.accessibilityLabel ?? "")
        XCTAssertTrue(imageViews(in: cell.contentView).contains { !$0.isHidden && $0.tintColor === KQColor.markSeen })

        // Delivered, not seen: the muted ink of the time beside it.
        cell.configure(with: person(lastDelivery: .delivered), photo: nil)
        XCTAssertTrue(cell.accessibilityLabel?.contains("delivered") == true, cell.accessibilityLabel ?? "")
        XCTAssertFalse(imageViews(in: cell.contentView).contains { $0.tintColor === KQColor.markSeen })
        XCTAssertTrue(imageViews(in: cell.contentView).contains { !$0.isHidden && $0.tintColor === KQColor.ink3 })

        use("ru")
        cell.configure(with: person(lastDelivery: .seen), photo: nil)
        XCTAssertTrue(cell.accessibilityLabel?.contains("прочитано") == true, cell.accessibilityLabel ?? "")
    }

    func testAGroupRowAndTheSavedRowKeepTheInkOfDelivered() {
        // SPEC: groups are unchanged, and the Saved chat has no seen either: their delivered checks keep the
        // ink of 0.2.56. A 1:1 row mutes them, as its conversation does.
        XCTAssertTrue(AirRowCell.deliveredTint(for: .group) === KQColor.ink)
        XCTAssertTrue(AirRowCell.deliveredTint(for: .saved) === KQColor.ink)
        XCTAssertTrue(AirRowCell.deliveredTint(for: .direct) === KQColor.ink3)

        // The row as drawn: the checks are the one icon that comes with the mark, in the tint of the kind.
        let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
        for (kind, tint) in [(AirEntry.Kind.group, KQColor.ink), (.saved, KQColor.ink), (.direct, KQColor.ink3)] {
            cell.configure(with: person(lastDelivery: nil, kind: kind), photo: nil)
            let without = imageViews(in: cell.contentView).filter { !$0.isHidden && $0.tintColor === tint }.count
            cell.configure(with: person(lastDelivery: .delivered, kind: kind), photo: nil)
            let with = imageViews(in: cell.contentView).filter { !$0.isHidden && $0.tintColor === tint }.count
            XCTAssertEqual(with, without + 1, "\(kind)")
        }
    }

    func testFavoritesFilterKeepsStarredRowsAndSavedMessages() {
        let entries = [entry("star", reach: .direct, favorite: true), entry("plain", reach: .direct), saved()]

        let snapshot = AirListBuilder.build(entries: entries, requests: [], filter: .favorites, query: "")

        XCTAssertEqual(kinds(snapshot), [.pinned, .chats])
        XCTAssertEqual(ids(snapshot, .pinned), ["saved"])
        XCTAssertEqual(ids(snapshot, .chats), ["star"])
        XCTAssertNil(snapshot.emptyState)
    }

    // MARK: - Khandaq Community

    /// KHANDAQ (0.2.57, owner 2026-11-16): Khandaq Community stands above every other conversation, online or
    /// not and whatever its activity, in each filter that keeps it and in a search that finds it. KHANDAQ (wave 1,
    /// 30.11.2026): last of the pinned, under Saved Messages, all above the requests. The pinned have no heading of
    /// their own; once left, its row is gone.
    func testKhandaqCommunityStandsAboveTheOtherConversations() {
        let community = entry("community", title: "Khandaq Community", kind: .group, reach: .group(online: 0), activity: 1, pinned: true)
        let others = [entry("live-new", reach: .direct, activity: 300), entry("group", kind: .group, reach: .group(online: 3), activity: 200),
                      entry("away", activity: 50), saved()]

        let all = AirListBuilder.build(entries: others + [community], requests: [request("r", date: 1)], filter: .all, query: "")
        XCTAssertEqual(kinds(all), [.pinned, .requests, .chats])
        XCTAssertEqual(ids(all, .pinned), ["saved", "community"])
        XCTAssertEqual(ids(all, .chats), ["live-new", "group", "away"])
        XCTAssertFalse(AirSectionKind.pinned.hasHeading)
        let online = entry("community", title: "Khandaq Community", kind: .group, reach: .group(online: 40), activity: 1, pinned: true)
        XCTAssertEqual(kinds(AirListBuilder.build(entries: others + [online], requests: [], filter: .all, query: "")), [.pinned, .chats])

        // The favorites keep it when it is starred, as any conversation, and then it is first after Saved Messages.
        let unstarred = AirListBuilder.build(entries: others + [community], requests: [], filter: .favorites, query: "")
        XCTAssertEqual(kinds(unstarred), [.pinned])
        XCTAssertEqual(ids(unstarred, .pinned), ["saved"])
        let starred = entry("community", title: "Khandaq Community", kind: .group, reach: .group(online: 0), activity: 1, favorite: true, pinned: true)
        let favorites = AirListBuilder.build(entries: others + [entry("star", reach: .direct, activity: 9, favorite: true), starred],
                                             requests: [], filter: .favorites, query: "")
        XCTAssertEqual(kinds(favorites), [.pinned, .chats])
        XCTAssertEqual(ids(favorites, .pinned), ["saved", "community"])
        XCTAssertEqual(ids(favorites, .chats), ["star"])

        // A search finds it by the name it shows, and it is first among what was found.
        let found = AirListBuilder.build(entries: others + [community, entry("kh", title: "Khalid", reach: .direct, activity: 400)],
                                         requests: [], filter: .all, query: "kh")
        XCTAssertEqual(kinds(found), [.pinned, .chats])
        XCTAssertEqual(ids(found, .pinned), ["community"])
        XCTAssertEqual(AirListBuilder.build(entries: others + [community], requests: [], filter: .all, query: "official").emptyState, .noMatch)

        // Left: its chat is gone, and the list is as it was without it.
        let left = AirListBuilder.build(entries: others, requests: [request("r", date: 1)], filter: .all, query: "")
        XCTAssertEqual(kinds(left), [.pinned, .requests, .chats])
        XCTAssertEqual(ids(left, .pinned), ["saved"])
    }

    /// Joining it, or leaving it, while the list is on screen is an update the table can animate.
    func testKhandaqCommunityComingAndGoingIsAnUpdateTheTableTakes() {
        let others = [entry("a", reach: .direct, activity: 3), entry("b", activity: 2), saved()]
        let community = entry("community", title: "Khandaq Community", kind: .group, reach: .group(online: 2), activity: 1, pinned: true)
        let without = AirListBuilder.build(entries: others, requests: [], filter: .all, query: "")
        let with = AirListBuilder.build(entries: others + [community], requests: [], filter: .all, query: "")

        for (old, new) in [(without, with), (with, without)] {
            let changes = AirListDiff.changes(from: old, to: new)
            XCTAssertNotNil(changes)
            if let changes = changes {
                XCTAssertEqual(replay(changes, from: old, to: new), new.sections.map { $0.items.map { $0.id } })
            }
        }
    }

    // MARK: - Pinned chats

    /// KHANDAQ (wave 1, 30.11.2026): the pinned stand first, above the requests: Saved Messages, then the chats the
    /// person pinned, the one pinned last first, whatever their activity and reach, then Khandaq Community.
    func testThePinnedStandFirstSavedThenTheOnesPinnedLastFirstThenCommunity() {
        let community = entry("community", title: "Khandaq Community", kind: .group, reach: .group(online: 5), activity: 900, pinned: true)
        var pinnedFirst = entry("pinned-first", reach: .direct, activity: 800)
        pinnedFirst.pinOrder = 2
        var pinnedLast = entry("pinned-last", kind: .group, reach: .group(online: 0), activity: 2)
        pinnedLast.pinOrder = 1
        let entries = [entry("live", reach: .direct, activity: 500), entry("away", activity: 400), pinnedFirst, community,
                       pinnedLast, saved()]

        let snapshot = AirListBuilder.build(entries: entries, requests: [request("r", date: 1)], filter: .all, query: "")

        XCTAssertEqual(kinds(snapshot), [.pinned, .requests, .chats])
        XCTAssertEqual(ids(snapshot, .pinned), ["saved", "pinned-last", "pinned-first", "community"])
        XCTAssertEqual(ids(snapshot, .chats), ["live", "away"])
        XCTAssertEqual(Array(AirSectionKind.order.prefix(2)), [.pinned, .requests])
        XCTAssertFalse(AirSectionKind.pinned.hasHeading)
    }

    /// Saved Messages unpinned goes back to the bottom, under its heading; pinned again, it is first. Either way the
    /// table animates the change.
    func testSavedMessagesUnpinnedGoesBackToTheBottom() throws {
        var pinnedChat = entry("pinned", reach: .direct, activity: 1)
        pinnedChat.pinOrder = 1
        let others = [entry("live", reach: .direct, activity: 3), entry("away", activity: 2), pinnedChat]

        let unpinned = AirListBuilder.build(entries: others + [saved(pinned: false)], requests: [], filter: .all, query: "")
        XCTAssertEqual(kinds(unpinned), [.pinned, .chats, .saved])
        XCTAssertEqual(ids(unpinned, .pinned), ["pinned"])
        XCTAssertEqual(ids(unpinned, .saved), ["saved"])
        XCTAssertTrue(AirSectionKind.saved.hasHeading)

        let pinned = AirListBuilder.build(entries: others + [saved()], requests: [], filter: .all, query: "")
        XCTAssertEqual(kinds(pinned), [.pinned, .chats])
        XCTAssertEqual(ids(pinned, .pinned), ["saved", "pinned"])

        for (old, new) in [(unpinned, pinned), (pinned, unpinned)] {
            let changes = try XCTUnwrap(AirListDiff.changes(from: old, to: new))
            XCTAssertEqual(replay(changes, from: old, to: new), new.sections.map { $0.items.map { $0.id } })
        }
    }

    /// A chat pinned or unpinned is the one row that moves.
    func testPinningAChatIsTheOneRowThatMoves() throws {
        var pinned = entry("b", activity: 20)
        pinned.pinOrder = 1
        let before = [entry("a", activity: 30), entry("b", activity: 20), entry("c", activity: 10), saved()]
        let after = [entry("a", activity: 30), pinned, entry("c", activity: 10), saved()]
        let old = AirListBuilder.build(entries: before, requests: [], filter: .all, query: "")
        let new = AirListBuilder.build(entries: after, requests: [], filter: .all, query: "")

        let changes = try XCTUnwrap(AirListDiff.changes(from: old, to: new))

        XCTAssertEqual(changes.movedRows, [AirRowMove(from: IndexPath(row: 1, section: 1), to: IndexPath(row: 1, section: 0))])
        XCTAssertEqual(changes.insertedRows, [])
        XCTAssertEqual(changes.deletedRows, [])
        XCTAssertEqual(ids(new, .pinned), ["saved", "b"])
    }

    // MARK: - Searching

    func testQueryMatchesTitlesIgnoringCaseAndMarksAndHidesRequests() {
        let entries = [entry("a", title: "Zo\u{00EB} Adams", reach: .direct), entry("b", title: "Bob"), saved()]
        let hit = AirMessageHit(id: "m1", chatId: "b", title: "Bob", snippet: "zoe said hi", timeText: "")

        let snapshot = AirListBuilder.build(entries: entries,
                                            requests: [request("r", date: 1)],
                                            messageHits: [hit],
                                            filter: .all,
                                            query: "  zoe ")

        XCTAssertEqual(kinds(snapshot), [.chats, .messages])
        XCTAssertEqual(ids(snapshot, .chats), ["a"])
        XCTAssertEqual(ids(snapshot, .messages), ["m1"])
        XCTAssertNil(snapshot.emptyState)
    }

    func testMessageHitsAreIgnoredWithoutAQuery() {
        let hit = AirMessageHit(id: "m1", chatId: "b", title: "Bob", snippet: "", timeText: "")

        let snapshot = AirListBuilder.build(entries: [entry("b", title: "Bob")], requests: [], messageHits: [hit], filter: .all, query: " ")

        XCTAssertEqual(kinds(snapshot), [.chats])
    }

    // MARK: - Counts and empty states

    func testCountsIgnoreTheFilterAndTheQuery() {
        let entries = [entry("a", transit: 2), entry("b", transit: 1), saved()]
        let requests = [request("r1", date: 1), request("r2", date: 2)]

        for filter in AirFilter.swipeOrder {
            for query in ["", "nothing like it"] {
                let snapshot = AirListBuilder.build(entries: entries, requests: requests, filter: filter, query: query)
                XCTAssertEqual(snapshot.counts, AirCounts(requests: 2, transit: 3), "\(filter) \(query)")
            }
        }
    }

    func testOnlySavedMessagesMeansNothingYet() {
        let snapshot = AirListBuilder.build(entries: [saved()], requests: [], filter: .all, query: "")

        XCTAssertEqual(snapshot.emptyState, .nothingYet)
        XCTAssertEqual(kinds(snapshot), [.pinned])
    }

    func testARequestAloneIsNotNothing() {
        let snapshot = AirListBuilder.build(entries: [saved()], requests: [request("r", date: 1)], filter: .all, query: "")

        XCTAssertNil(snapshot.emptyState)
    }

    func testEmptyStateForEachFilterAndForTheQuery() {
        let entries = [entry("a"), saved()]

        XCTAssertEqual(AirListBuilder.build(entries: entries, requests: [], filter: .requests, query: "").emptyState, .noRequests)
        XCTAssertEqual(AirListBuilder.build(entries: entries, requests: [], filter: .transit, query: "").emptyState, .noTransit)
        XCTAssertEqual(AirListBuilder.build(entries: entries, requests: [], filter: .favorites, query: "").emptyState, .noFavorites)
        XCTAssertEqual(AirListBuilder.build(entries: entries, requests: [], filter: .all, query: "qqq").emptyState, .noMatch)
        XCTAssertNil(AirListBuilder.build(entries: entries, requests: [], filter: .all, query: "").emptyState)
    }

    // MARK: - Batch updates

    /// KHANDAQ (PRS-03, O5, the owner's task 36): a person coming online moves no row; until 22.12.2026 the row slid into
    /// Online now. The rows stand where they stood, so the list takes the new dot in place (AirListDiff.sameRows).
    func testAPersonComingOnlineMovesNoRow() {
        let before = [entry("a", reach: .direct, activity: 30), entry("b", activity: 20), entry("c", activity: 10)]
        let after = [entry("a", reach: .direct, activity: 30), entry("b", activity: 20), entry("c", reach: .direct, activity: 10)]
        let old = AirListBuilder.build(entries: before, requests: [], filter: .all, query: "")
        let new = AirListBuilder.build(entries: after, requests: [], filter: .all, query: "")

        XCTAssertEqual(AirListDiff.changes(from: old, to: new)?.isEmpty, true)
        XCTAssertTrue(AirListDiff.sameRows(old, new))
        XCTAssertNotEqual(old, new, "the row of c says she is online")
    }

    /// KHANDAQ (PRS-03, O5, the owner's task 36): whatever anybody's presence and our own node, All and Favorites have the
    /// same sections and the same rows in the same order. The filter Online shows rows by presence, and In transit the
    /// rows with messages that wait, for a person away.
    func testPresenceMovesNoRowInAllOrFavoritesWhateverOurOwnNode() {
        var generator = SeededGenerator(seed: 20261222)
        let presence: [AirReach] = [.direct, .relay, .connecting, .away(secondsAgo: 60), .away(secondsAgo: 86400 * 3)]
        let nodes: [AirNetworkState] = [.direct, .relay, .connecting, .restricted, .offline]
        for _ in 0..<200 {
            let count = Int.random(in: 1..<12, using: &generator)
            let people = (0..<count).map { index -> AirEntry in
                var one = entry("p\(index)", kind: index % 4 == 3 ? .group : .direct, activity: randomActivity(&generator),
                                favorite: Bool.random(using: &generator))
                one.pinOrder = Int.random(in: 0..<5, using: &generator) == 0 ? index : nil
                return one
            }
            func seen(_ list: [AirEntry], _ own: AirNetworkState) -> [AirEntry] {
                return list.map { one -> AirEntry in
                    let reach: AirReach = one.kind == .group
                        ? .group(online: Int.random(in: 0..<3, using: &generator))
                        : presence[Int.random(in: 0..<presence.count, using: &generator)]
                    var seen = entry(one.id, kind: one.kind, reach: reach.known(ownNode: own), activity: one.activity,
                                     favorite: one.isFavorite)
                    seen.pinOrder = one.pinOrder
                    return seen
                }
            }
            let first = nodes[Int.random(in: 0..<nodes.count, using: &generator)]
            let then = nodes[Int.random(in: 0..<nodes.count, using: &generator)]
            for filter in [AirFilter.all, .favorites] {
                let old = AirListBuilder.build(entries: seen(people, first) + [saved()], requests: [], filter: filter, query: "",
                                               ownNode: first)
                let new = AirListBuilder.build(entries: seen(people, then) + [saved()], requests: [], filter: filter, query: "",
                                               ownNode: then)
                XCTAssertTrue(AirListDiff.sameRows(old, new), "\(filter) from \(first) to \(then)")
                XCTAssertEqual(AirListDiff.changes(from: old, to: new)?.isEmpty, true, "\(filter) from \(first) to \(then)")
            }
        }
    }

    /// Two lists stand alike when every section and every row stands where it stood, by kind and id, whatever the rows say.
    func testSameRowsAsksForTheSameSectionsAndRowsInTheirOrder() {
        let rows = [entry("a", activity: 3), entry("b", activity: 2), saved()]
        let list = AirListBuilder.build(entries: rows, requests: [request("r", date: 1)], filter: .all, query: "")
        XCTAssertTrue(AirListDiff.sameRows(list, list))
        let busier = AirListBuilder.build(entries: [entry("a", activity: 3, unread: 4), entry("b", activity: 2), saved()],
                                          requests: [request("r", date: 1)], filter: .all, query: "")
        XCTAssertTrue(AirListDiff.sameRows(list, busier))

        let newer = AirListBuilder.build(entries: [entry("a", activity: 3), entry("b", activity: 4), saved()],
                                         requests: [request("r", date: 1)], filter: .all, query: "")
        XCTAssertFalse(AirListDiff.sameRows(list, newer), "b wrote last")
        let more = AirListBuilder.build(entries: rows + [entry("c", activity: 1)], requests: [request("r", date: 1)],
                                        filter: .all, query: "")
        XCTAssertFalse(AirListDiff.sameRows(list, more), "a row came")
        let answered = AirListBuilder.build(entries: rows, requests: [], filter: .all, query: "")
        XCTAssertFalse(AirListDiff.sameRows(list, answered), "the requests went")
    }

    /// KHANDAQ (PRS-03, the owner's task 36): our own node came online at 100 after connecting. The list shows it as it
    /// was until the reports of the contacts settle: 1.5 s without one, 6 s after it came online at the most. Our node
    /// going off again shows at once.
    func testTheDotsOfTheFirstSecondsOnlineComeTogether() {
        var settling = AirPresenceSettling(shown: .connecting, at: 100)
        XCTAssertTrue(settling.holds(at: 100))
        XCTAssertTrue(settling.holds(at: 101.4))
        XCTAssertFalse(settling.holds(at: 101.5))
        XCTAssertEqual(settling.ownNode(.direct, at: 101), .connecting)
        XCTAssertEqual(settling.ownNode(.relay, at: 101), .connecting)
        XCTAssertEqual(settling.ownNode(.offline, at: 101), .offline, "our node went off: the list says so at once")
        XCTAssertEqual(settling.ownNode(.direct, at: 101.5), .direct)

        // A report every second keeps it, never past 6 s after our node came online.
        for second in stride(from: 101.0, through: 110.0, by: 1.0) {
            settling.presenceChanged(at: second)
        }
        XCTAssertEqual(settling.ends, 106)
        XCTAssertTrue(settling.holds(at: 105.9))
        XCTAssertFalse(settling.holds(at: 106))
        XCTAssertEqual(settling.ownNode(.direct, at: 106), .direct)

        // A report late in the quiet time moves its end, one early does not shorten it.
        var quiet = AirPresenceSettling(shown: .offline, at: 0)
        quiet.presenceChanged(at: 1)
        XCTAssertEqual(quiet.ends, 2.5)
        quiet.presenceChanged(at: 0.5)
        XCTAssertEqual(quiet.ends, 2.5)
        XCTAssertEqual(quiet.shown, .offline)
        XCTAssertEqual(quiet.began, 0)
    }

    func testUnchangedListsNeedNoUpdate() {
        let entries = [entry("a", reach: .direct, activity: 3), entry("b", activity: 2), saved()]
        let snapshot = AirListBuilder.build(entries: entries, requests: [request("r", date: 1)], filter: .all, query: "")

        XCTAssertEqual(AirListDiff.changes(from: snapshot, to: snapshot)?.isEmpty, true)
    }

    func testARowCannotMoveIntoASectionThatAppears() {
        let before = [entry("a", activity: 2), entry("b", activity: 1)]
        // Pinned, with nothing pinned before it: the pinned come as a section of their own (PRS-03: presence makes none).
        var pinned = entry("a", activity: 2)
        pinned.pinOrder = 1
        let after = [pinned, entry("b", activity: 1)]
        let old = AirListBuilder.build(entries: before, requests: [], filter: .all, query: "")
        let new = AirListBuilder.build(entries: after, requests: [], filter: .all, query: "")

        let changes = AirListDiff.changes(from: old, to: new)

        XCTAssertEqual(changes?.insertedSections, IndexSet(integer: 0))
        XCTAssertEqual(changes?.deletedRows, [IndexPath(row: 0, section: 0)])
        XCTAssertEqual(changes?.insertedRows, [])
        XCTAssertEqual(changes?.movedRows, [])
    }

    func testTooManyChangesFallBackToAReload() {
        let before = (0..<50).map { entry("p\($0)", activity: TimeInterval($0)) }
        let after = (50..<100).map { entry("p\($0)", activity: TimeInterval($0)) }
        let old = AirListBuilder.build(entries: before, requests: [], filter: .all, query: "")
        let new = AirListBuilder.build(entries: after, requests: [], filter: .all, query: "")

        XCTAssertNil(AirListDiff.changes(from: old, to: new))
    }

    func testLongestIncreasingRun() {
        XCTAssertEqual(AirListDiff.longestIncreasingRun([]), [])
        XCTAssertEqual(AirListDiff.longestIncreasingRun([0, 1, 2]), [0, 1, 2])
        XCTAssertEqual(AirListDiff.longestIncreasingRun([2, 1, 0]).count, 1)
        XCTAssertEqual(AirListDiff.longestIncreasingRun([0, 3, 1, 2, 4]), [0, 2, 3, 4])
    }

    /// Random lists and random changes between them. Every update that comes back is replayed the way
    /// UITableView applies one (rows it does not mention keep their order and fill the free places),
    /// and the replay has to give exactly the new list.
    func testRandomUpdatesReplayIntoTheNewList() {
        var generator = SeededGenerator(seed: 20261111)
        var animated = 0
        let rounds = 300

        for _ in 0..<rounds {
            let before = (0..<Int.random(in: 0..<14, using: &generator)).map { index -> AirEntry in
                var one = entry("p\(index)", reach: randomReach(&generator), activity: randomActivity(&generator))
                one.pinOrder = randomPin(&generator)
                return one
            }
            var after: [AirEntry] = []
            for old in before {
                switch Int.random(in: 0..<6, using: &generator) {
                    case 0:
                        continue
                    case 1:
                        // KHANDAQ (PRS-03): presence moves no row; a pin moves it between sections.
                        var one = entry(old.id, reach: randomReach(&generator), activity: old.activity)
                        one.pinOrder = randomPin(&generator)
                        after.append(one)
                    case 2:
                        after.append(entry(old.id, reach: old.reach, activity: randomActivity(&generator)))
                    default:
                        after.append(old)
                }
            }
            for index in 0..<Int.random(in: 0..<3, using: &generator) {
                after.append(entry("n\(index)", reach: randomReach(&generator), activity: randomActivity(&generator)))
            }
            let oldRequests = (0..<Int.random(in: 0..<3, using: &generator)).map { request("r\($0)", date: TimeInterval($0)) }
            let newRequests = Bool.random(using: &generator) ? oldRequests : Array(oldRequests.dropFirst())
            let extra = Bool.random(using: &generator) ? [saved()] : []

            let old = AirListBuilder.build(entries: before + extra, requests: oldRequests, filter: .all, query: "")
            let new = AirListBuilder.build(entries: after + extra, requests: newRequests, filter: .all, query: "")

            guard let changes = AirListDiff.changes(from: old, to: new) else {
                continue
            }
            animated += 1
            XCTAssertEqual(replay(changes, from: old, to: new), new.sections.map { $0.items.map { $0.id } })
        }

        // Lists this small stay far below the animation limit, so almost every round must animate.
        XCTAssertGreaterThan(animated, rounds * 9 / 10)
    }

    // MARK: - Command line

    func testCommandLineTellsASearchFromAnID() {
        let address = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5"
        let publicKey = String(address.prefix(64))
        let expected = normalizeAddressString(address)
        XCTAssertNotNil(expected)

        XCTAssertEqual(AirCommand.parse(""), .empty)
        XCTAssertEqual(AirCommand.parse("  \n "), .empty)
        XCTAssertEqual(AirCommand.parse("  Alice  "), .query("Alice"))
        // Hex letters in ordinary words are still a search.
        XCTAssertEqual(AirCommand.parse("cafe bead"), .query("cafe bead"))
        // A bare key is not a whole ID: the row "New contact with this ID" says what is missing.
        XCTAssertEqual(AirCommand.parse(publicKey), .partialAddress(publicKey))
        // A group's key says it is one only with its prefix; bare, the line offers both rows.
        XCTAssertEqual(AirCommand.parse("khandaq://group/" + publicKey.lowercased()), .groupKey(publicKey))
        XCTAssertEqual(AirCommand.parse(" KHANDAQ:GROUP:" + publicKey + " "), .groupKey(publicKey))
        XCTAssertNotEqual(AirCommand.parse("KHANDAQ:GROUP:" + String(publicKey.prefix(60))), .groupKey(String(publicKey.prefix(60))))
        // KHANDAQ (task 46): a group's link of today says it is a group's too, alone or in the sentence it was shared in;
        // a damaged one does not (build-g-name of tools/links).
        let group = "C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604"
        let web = "https://khandaq.org/g#1." + group + ".0KHQtdC80YzRjw.D9A2F0"
        XCTAssertEqual(AirCommand.parse(web), .groupKey(group))
        XCTAssertEqual(AirCommand.parse("khandaq://g/1." + group + ".0KHQtdC80YzRjw.D9A2F0"), .groupKey(group))
        XCTAssertEqual(AirCommand.parse("Join «Семья» on Khandaq: " + web), .groupKey(group))
        XCTAssertNotEqual(AirCommand.parse("https://khandaq.org/g#1." + group + ".6ABFC4"), .groupKey(group))
        XCTAssertEqual(AirCommand.parse(String(address.prefix(11))), .query(String(address.prefix(11))))
        // Twelve hex letters without a digit are still a name.
        XCTAssertEqual(AirCommand.parse("Abba Deedcafe"), .query("Abba Deedcafe"))
        XCTAssertEqual(AirCommand.parse(address + "0"), .query(address + "0"))
        // A typo in a whole ID is not repaired here: New contact shows that the check does not match.
        let typo = String(address.prefix(75)) + (address.hasSuffix("5") ? "6" : "5")
        XCTAssertEqual(AirCommand.parse(typo), .contactAddress(typo))

        let pasted = String(address.prefix(30)).lowercased() + " \n" + String(address.dropFirst(30))
        XCTAssertEqual(AirCommand.parse(pasted), expected.map { AirCommand.contactAddress($0) })
        XCTAssertEqual(AirCommand.parse("tox://" + address), expected.map { AirCommand.contactAddress($0) })

        if case .contactAddress(let parsed) = AirCommand.parse(address) {
            XCTAssertEqual(parsed.prefix(72), address.prefix(72))
            XCTAssertEqual(parsed.count, 76)
        }
        else {
            XCTFail("a whole ID must open New contact")
        }
    }

    /// KHANDAQ (GRP-30): the command line reads a group's legacy link by the reader of the key field of Join a group
    /// (AirGroupKey.clean), so the key written in circled digits and letters is that key, as full width was already.
    func testACommandOfAGroupsLegacyLinkReadsItsKeyInCircledFormsAsTheKeyFieldDoes() {
        let key = "C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604"
        // U+24EA for 0, U+2460 to U+2468 for 1 to 9, U+24B6 to U+24BB for A to F.
        let circled = key.unicodeScalars.map { scalar -> String in
            let value = scalar.value
            let form: UInt32 = value == 0x30 ? 0x24EA : (value <= 0x39 ? 0x2460 + value - 0x31 : 0x24B6 + value - 0x41)
            return String(Character(Unicode.Scalar(form)!))
        }.joined()
        XCTAssertEqual(AirCommand.parse("KHANDAQ:GROUP:" + circled), .groupKey(key))
    }

    // MARK: - Reach and network

    func testFriendReach() {
        let now: TimeInterval = 1_000_000

        XCTAssertEqual(AirReach.friend(connection: .UDP, lastSeenOnlineInterval: 0, now: now), .direct)
        XCTAssertEqual(AirReach.friend(connection: .TCP, lastSeenOnlineInterval: 0, now: now), .relay)
        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: 0, now: now), .pending)
        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: now - 90, now: now), .away(secondsAgo: 90))
        // A clock that runs behind never gives a negative age.
        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: now + 30, now: now), .away(secondsAgo: 0))
    }

    func testFriendSeenTodayIsStillLinkingRightAfterWeComeOnline() {
        let now: TimeInterval = 1_000_000

        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: now - 90, now: now, selfLinkSettling: true), .connecting)
        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: now - 86400, now: now, selfLinkSettling: true),
                       .away(secondsAgo: 86400))
        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: 0, now: now, selfLinkSettling: true), .pending)
        XCTAssertEqual(AirReach.friend(connection: .UDP, lastSeenOnlineInterval: now - 90, now: now, selfLinkSettling: true), .direct)
    }

    /// KHANDAQ (QA 2026-11-14, F2): toxcore has no last-online time for a contact made by accepting
    /// their request until they first connect. They were online when the request came, and that time
    /// stands for it: the row is not "waiting for reply", the tile is not dashed and the contact is not
    /// among the requests. Our own request, unanswered, still is.
    func testAContactWhoseRequestWeAcceptedIsNotWaitingForAReply() {
        let now: TimeInterval = 1_000_000
        let day: TimeInterval = 86400
        let asked = { (secondsAgo: TimeInterval) in Date(timeIntervalSince1970: now - secondsAgo) }

        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: 0, now: now, askedAt: asked(30)), .away(secondsAgo: 30))
        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: 0, now: now, askedAt: asked(3 * day)),
                       .away(secondsAgo: 3 * day))
        // Right after our own node comes online they are linking, as anyone seen within the day.
        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: 0, now: now, selfLinkSettling: true, askedAt: asked(90)),
                       .connecting)
        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: 0, now: now, selfLinkSettling: true, askedAt: asked(day)),
                       .away(secondsAgo: day))
        // Once toxcore has a time of its own, that time counts.
        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: now - 60, now: now, askedAt: asked(7200)),
                       .away(secondsAgo: 60))
        XCTAssertEqual(AirReach.friend(connection: .UDP, lastSeenOnlineInterval: 0, now: now, askedAt: asked(30)), .direct)
        XCTAssertEqual(AirReach.friend(connection: .TCP, lastSeenOnlineInterval: 0, now: now, askedAt: asked(30)), .relay)
        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: 0, now: now, askedAt: nil), .pending)
        XCTAssertEqual(AirReach.friend(connection: .none, lastSeenOnlineInterval: 0, now: now, selfLinkSettling: true), .pending)

        let accepted = entry("accepted", kind: .contact,
                             reach: AirReach.friend(connection: .none, lastSeenOnlineInterval: 0, now: now, askedAt: asked(30)))
        let ours = entry("ours", kind: .contact, reach: AirReach.friend(connection: .none, lastSeenOnlineInterval: 0, now: now))
        XCTAssertFalse(AirListBuilder.matches(accepted, filter: .requests))
        XCTAssertTrue(AirListBuilder.matches(ours, filter: .requests))
        XCTAssertEqual(AirListBuilder.build(entries: [accepted, saved()], requests: [], filter: .requests, query: "").emptyState,
                       .noRequests)
        XCTAssertEqual(ids(AirListBuilder.build(entries: [accepted, ours, saved()], requests: [], filter: .requests, query: ""), .chats),
                       ["ours"])

        // The words of the QA run, where the row read "waiting for reply" in Russian right after Accept.
        use("ru")
        XCTAssertEqual(AirRowCell.reachText(accepted.reach), "только что")
        XCTAssertEqual(AirRowCell.reachText(ours.reach), "ждёт ответа")
    }

    func testOnlyAWorkingLinkCountsAsLive() {
        XCTAssertTrue(AirReach.direct.isLive)
        XCTAssertTrue(AirReach.relay.isLive)
        XCTAssertTrue(AirReach.group(online: 1).isLive)
        XCTAssertFalse(AirReach.group(online: 0).isLive)
        XCTAssertFalse(AirReach.away(secondsAgo: 1).isLive)
        XCTAssertFalse(AirReach.pending.isLive)
        XCTAssertFalse(AirReach.connecting.isLive)
        XCTAssertFalse(AirReach.local.isLive)
    }

    func testNetworkStateFromTheToxLinkAndTheDevice() {
        XCTAssertEqual(AirNetworkState(connection: .UDP, networkReachable: false), .direct)
        XCTAssertEqual(AirNetworkState(connection: .TCP, networkReachable: true), .relay)
        XCTAssertEqual(AirNetworkState(connection: .none, networkReachable: true), .connecting)
        XCTAssertEqual(AirNetworkState(connection: .none, networkReachable: false), .offline)
    }

    func testReachWordsInRussian() {
        use("ru")

        XCTAssertEqual(AirRowCell.reachText(.direct), "в сети")
        XCTAssertEqual(AirRowCell.reachText(.relay), "в сети, ретранслятор")
        XCTAssertEqual(AirRowCell.reachText(.pending), "ждёт ответа")
        XCTAssertEqual(AirRowCell.reachText(.connecting), "подключаемся")
        XCTAssertEqual(AirRowCell.reachText(.group(online: 3)), "3 в сети")
        XCTAssertEqual(AirRowCell.reachText(.group(online: 0)), "никого")
        XCTAssertEqual(AirRowCell.reachText(.local), "")
        XCTAssertEqual(AirRowCell.reachText(.away(secondsAgo: 59)), "только что")
        XCTAssertEqual(AirRowCell.reachText(.away(secondsAgo: 60)), "1 мин назад")
        XCTAssertEqual(AirRowCell.reachText(.away(secondsAgo: 3599)), "59 мин назад")
        XCTAssertEqual(AirRowCell.reachText(.away(secondsAgo: 3600)), "1 ч назад")
        XCTAssertEqual(AirRowCell.reachText(.away(secondsAgo: 86399)), "23 ч назад")
        XCTAssertEqual(AirRowCell.reachText(.away(secondsAgo: 86400)), "1 дн назад")
        XCTAssertEqual(AirRowCell.reachText(.away(secondsAgo: 86400 * 7)), "давно")
    }

    // MARK: - Tiles and cards

    func testToneIsTheSameOnEveryLaunchAndEveryClient() throws {
        // FNV-1a over the upper-cased UTF-8 bytes, then mod 6: the "tone_index" vectors every client reads
        // (tools/appearance/theme_vectors.json, from derive.py), names whose upper case is longer among them.
        let vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        let cases = try XCTUnwrap(vectors["tone_index"] as? [[String: Any]])
        XCTAssertGreaterThanOrEqual(cases.count, 27)
        for item in cases {
            let key = try XCTUnwrap(item["key"] as? String)
            XCTAssertEqual(key.uppercased(), item["upper"] as? String, key)
            XCTAssertEqual(AirTone.index(for: key), item["index"] as? Int, key)
        }
    }

    func testATileWithoutAPhotoHasTheColoursOfTheVectors() throws {
        // The "tile" vectors: the initials in their tone on sunken inside a line, yours on-ink on ink (AirTileView).
        let vectors = try AppearanceCascadeTests.json("tools/appearance/theme_vectors.json")
        let sides = try XCTUnwrap(vectors["tile"] as? [[String: Any]])
        XCTAssertEqual(sides.count, 2)
        for side in sides {
            let scheme = try XCTUnwrap(side["scheme"] as? String)
            let style: UIUserInterfaceStyle = scheme == "dark" ? .dark : .light
            XCTAssertEqual(tileHex(KQColor.sunken, style), side["ground"] as? String, scheme)
            XCTAssertEqual(tileHex(KQColor.line, style), side["outline"] as? String, scheme)
            let tones = try XCTUnwrap(side["tones"] as? [[String: Any]])
            XCTAssertEqual(tones.count, AirTone.colors.count)
            for (index, tone) in tones.enumerated() {
                XCTAssertEqual(tileHex(AirTone.color(at: index), style), tone["ink"] as? String, "\(scheme) \(index + 1)")
            }
            let own = try XCTUnwrap(side["own"] as? [String: Any])
            XCTAssertEqual(tileHex(KQColor.ink, style), own["ground"] as? String, scheme)
            XCTAssertEqual(tileHex(KQColor.onInk, style), own["ink"] as? String, scheme)
        }
    }

    /// A colour as the vectors write it, #rrggbb, on one side of the palette.
    private func tileHex(_ color: UIColor, _ style: UIUserInterfaceStyle) -> String {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        color.resolvedColor(with: UITraitCollection(userInterfaceStyle: style)).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
        return "#" + [red, green, blue].map { String(format: "%02x", Int(($0 * 255).rounded())) }.joined()
    }

    func testTonesSpreadOverAllSix() {
        var seen = Set<Int>()
        for index in 0..<120 {
            seen.insert(AirTone.index(for: "key-\(index)"))
        }

        XCTAssertEqual(AirTone.colors.count, 6)
        XCTAssertEqual(seen, Set(0..<6))
        XCTAssertTrue(AirTone.color(at: -1) === AirTone.colors[5])
        XCTAssertTrue(AirTone.color(at: 6) === AirTone.colors[0])
    }

    func testInitialsTakeTheFirstLettersOfTwoWords() {
        XCTAssertEqual(AirInitials.from("anna maria lopez"), "A\u{200C}M")
        XCTAssertEqual(AirInitials.from("  Bob "), "B")
        XCTAssertEqual(AirInitials.from(""), "")
        // docs/NAMES.md §5.2, §5.5: the end of a key is not of the name.
        XCTAssertEqual(AirInitials.from("Isa #A1B2C3"), "I")
        XCTAssertEqual(AirInitials.from("Isa Musa #A1B2C3"), "I\u{200C}M")
        XCTAssertEqual(AirInitials.from("Contact #A1B2C3"), "C")
        XCTAssertEqual(AirInitials.from("Group #1"), "G\u{200C}#")
    }

    func testRequestKeyShowsTheFirstTwelveDigitsInFours() {
        XCTAssertEqual(AirRequestCell.groupedKey("56a1ade4b65b86bcd51cc73e"), "56A1 ADE4 B65B")
        XCTAssertEqual(AirRequestCell.groupedKey("56A1AD"), "56A1 AD")
        XCTAssertEqual(AirRequestCell.groupedKey(""), "")
    }

    /// A long name gives way to the time at the end of its line, which stays inside the row: the audit walk of 11.11
    /// found the Russian relay words running off the right edge of a 402 pt phone, where they stood before the words
    /// of the reach left the row (redesign v2, C02).
    func testLongNameGivesWayToTheTime() {
        use("ru")
        var long = entry("long",
                         title: "app_store_screenshot_friend_female_1",
                         reach: .relay,
                         activity: 1,
                         transit: 2,
                         unread: 3)
        long = AirEntry(id: long.id, kind: long.kind, title: long.title, reach: long.reach, preview: "Hello there",
                        previewStyle: .message, lastDelivery: .seen, timeText: "12:41", activity: 1, transitCount: 2,
                        unreadCount: 3, isFavorite: false, avatarData: nil, tone: long.tone)

        for width: CGFloat in [320, 402] {
            let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
            cell.configure(with: long, photo: nil)
            cell.frame = CGRect(x: 0, y: 0, width: width, height: KQSize.rowPhone)
            cell.layoutIfNeeded()

            let limit = width - KQSpace.x16 + 0.5
            for view in descendants(of: cell.contentView) where !view.isHidden && view.bounds.width > 0 {
                guard !(view is AirOnlineDot) else {
                    // The dot stands on the tile's corner, at the start of the row.
                    continue
                }
                let frame = view.convert(view.bounds, to: cell)
                XCTAssertLessThanOrEqual(frame.maxX, limit,
                                         "\(type(of: view)) ends at \(frame.maxX) in a \(width) pt row")
            }
            let time = descendants(of: cell.contentView).compactMap { $0 as? UILabel }.first { $0.text == "12:41" }
            XCTAssertNotNil(time)
            XCTAssertGreaterThan(time?.bounds.width ?? 0, 0, "the time was squeezed out at \(width) pt")
        }
    }

    /// KHANDAQ (redesign v2, C02; docs/DESIGN-online-badge.md, decision O1): a person online, directly or through a
    /// relay, has the dot on the tile and no words of the reach in the row; VoiceOver still hears them. Nobody else has
    /// the dot: a person away, a request waiting, a group, Saved Messages.
    func testTheDotOnTheTileSaysAPersonIsOnlineAndTheWordsStayForVoiceOver() {
        use("en")
        let cases: [(AirEntry, Bool)] = [
            (entry("live", reach: .direct), true),
            (entry("relay", reach: .relay), true),
            (entry("contact", kind: .contact, reach: .direct), true),
            (entry("away", reach: .away(secondsAgo: 300)), false),
            (entry("pending", reach: .pending), false),
            (entry("ownNode", reach: AirReach.direct.known(ownNode: .offline)), false),
            (entry("group", kind: .group, reach: .group(online: 3)), false),
            (entry("saved", kind: .saved, reach: .local), false),
        ]
        for (shown, online) in cases {
            XCTAssertEqual(AirRowCell.showsOnlineDot(shown), online, shown.id)
            let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
            cell.configure(with: shown, photo: nil)
            let dot = descendants(of: cell.contentView).compactMap { $0 as? AirOnlineDot }.first
            XCTAssertEqual(dot.map { !$0.isHidden }, online, "the dot of \(shown.id)")
            XCTAssertTrue(descendants(of: cell.contentView).compactMap { $0 as? AirReachView }.isEmpty,
                          "the words of the reach are in the row of \(shown.id)")
            let words = AirRowCell.reachText(shown.reach)
            for label in descendants(of: cell.contentView).compactMap({ $0 as? UILabel }) where !words.isEmpty {
                XCTAssertNotEqual(label.text, words, "the row of \(shown.id) shows its reach")
            }
            if !words.isEmpty {
                XCTAssertTrue(cell.accessibilityLabel?.contains(words) ?? false, "VoiceOver lost the reach of \(shown.id)")
            }
        }
    }

    /// KHANDAQ (redesign v2, C02): the kit's fresh row: while a chat has unread messages its time is in the action
    /// colour and its last message in ink; else the time and the message are in the second ink, a hint in the third.
    func testAFreshRowShowsItsTimeInTheActionColourAndItsMessageInInk() {
        use("en")
        func row(unread: Int, style: AirEntry.PreviewStyle = .message) -> AirEntry {
            return AirEntry(id: "p", kind: .direct, title: "Amina", reach: .direct, preview: "Bring water",
                            previewStyle: style, lastDelivery: nil, timeText: "12:31", activity: 1, transitCount: 0,
                            unreadCount: unread, isFavorite: false, avatarData: nil, tone: 1)
        }
        for (shown, time, message) in [(row(unread: 2), KQColor.accent, KQColor.ink),
                                       (row(unread: 0), KQColor.ink2, KQColor.ink2),
                                       (row(unread: 0, style: .hint), KQColor.ink2, KQColor.ink3)] {
            let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
            cell.configure(with: shown, photo: nil)
            let labels = descendants(of: cell.contentView).compactMap { $0 as? UILabel }
            XCTAssertTrue(labels.first { $0.text == "12:31" }?.textColor === time, "the time of \(shown.unreadCount) unread")
            XCTAssertTrue(AirRowCell.previewColor(for: shown) === message, "the message of \(shown.unreadCount) unread")
        }
    }

    /// KHANDAQ (redesign v2, C02; on Android AirRowPreview): a group's row names the member who wrote its last message,
    /// strong and in ink, then a middle dot and the message; a row without an author shows the message alone.
    func testAGroupRowNamesTheMemberBeforeItsMessage() {
        use("en")
        var group = entry("g", kind: .group, reach: .group(online: 2))
        group = AirEntry(id: "g", kind: .group, title: "Elbrus", reach: group.reach, preview: "Take me with you!",
                         previewStyle: .message, lastDelivery: nil, timeText: "12:22", activity: 1, transitCount: 0,
                         unreadCount: 5, isFavorite: false, avatarData: nil, tone: 1, previewAuthor: "Zayd")
        let font = KQFont.font(.label, weight: 400)
        let text = AirRowCell.previewText(for: group, font: font, color: KQColor.ink)
        XCTAssertEqual(text.string, NameDisplay.isolate("Zayd") + ForwardHeaders.dot + "Take me with you!")
        let strong = text.attribute(.font, at: 1, effectiveRange: nil) as? UIFont
        XCTAssertEqual(strong?.fontDescriptor.object(forKey: .face) as? String,
                       KQFont.font(.label, weight: 600).fontDescriptor.object(forKey: .face) as? String)
        XCTAssertTrue((text.attribute(.foregroundColor, at: 1, effectiveRange: nil) as? UIColor) === KQColor.ink)
        let cell = AirRowCell(style: .default, reuseIdentifier: AirRowCell.reuseIdentifier)
        cell.configure(with: group, photo: nil)
        XCTAssertTrue(cell.accessibilityLabel?.contains(NameDisplay.spokenName("Zayd") + ", Take me with you!") ?? false,
                      cell.accessibilityLabel ?? "")

        var plain = group
        plain.previewAuthor = ""
        XCTAssertEqual(AirRowCell.previewText(for: plain, font: font, color: KQColor.ink2).string, "Take me with you!")
    }

    /// KHANDAQ (redesign v2, C02): the member named before a group's preview: the author of a member's message shown
    /// as the message; nobody for ours, for a system line, or while a draft or typing stands there.
    func testTheAuthorOfAGroupsPreviewIsAMemberWhoseMessageIsShown() throws {
        func message(peer: String?, outgoing: Bool, system: Bool = false) throws -> OCTMessageAbstract {
            let text = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
            text.text = "Take me with you!"
            text.groupPeerName = peer
            let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
            message.messageText = text
            message.senderUniqueIdentifier = outgoing ? nil : "peer"
            message.groupSystemMessage = system
            return message
        }
        // `confirmed`: whether the chat names the author over the row (OCTSubmanagerGroups isGroupMessageAttributable).
        func author(_ message: OCTMessageAbstract?, shown: Bool = true, confirmed: Bool = true) -> String {
            return ChatListContent.previewAuthor(of: message, shownAsMessage: shown, confirmed: { _ in confirmed })
        }
        XCTAssertEqual(author(try message(peer: "Zayd", outgoing: false)), "Zayd")
        XCTAssertEqual(author(try message(peer: "Zayd", outgoing: false), shown: false), "")
        XCTAssertEqual(author(try message(peer: "Me", outgoing: true)), "")
        XCTAssertEqual(author(try message(peer: "Zayd", outgoing: false, system: true)), "")
        XCTAssertEqual(author(try message(peer: nil, outgoing: false)), "")
        XCTAssertEqual(author(nil), "")
        // KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): a row its chat names nobody over is
        // not named here either, whatever name it came with.
        XCTAssertEqual(author(try message(peer: "Zayd", outgoing: false), confirmed: false),
                       String(localized: "air_group_author_unconfirmed"))
        XCTAssertEqual(author(try message(peer: "Zayd", outgoing: false), shown: false, confirmed: false), "")
    }

    // MARK: - Fonts and strings

    func testEveryBundledFaceLoads() {
        for file in KQFont.bundledFiles {
            XCTAssertNotNil(Bundle.main.url(forResource: file, withExtension: nil), file)
        }
        for family in ["text", "mono", "arabic", "naskh"] {
            for weight in [400, 500, 600] {
                guard let name = KQFont.postScriptName(family: family, weight: weight) else {
                    continue
                }
                XCTAssertNotNil(UIFont(name: name, size: 12), name)
            }
        }
        XCTAssertNil(KQFont.postScriptName(family: "mono", weight: 600))
    }

    func testTextRolesUsePlexAndArabicUsesPlexArabic() {
        use("en")
        for role in KQFontRole.allCases {
            XCTAssertTrue(KQFont.font(role).fontName.hasPrefix("IBMPlex"), "\(role)")
        }
        XCTAssertEqual(KQFont.font(.body, weight: 600).fontName, "IBMPlexSans-SmBld")
        XCTAssertEqual(KQFont.font(.mono).fontName, "IBMPlexMono-Medm")

        use("ar")
        XCTAssertEqual(KQFont.font(.body).fontName, "IBMPlexSansArabic")
        XCTAssertEqual(KQFont.font(.mono).fontName, "IBMPlexMono-Medm")
    }

    func testEveryAirStringExistsInEveryLanguageWithTheSameArguments() {
        let english = airStrings("en")
        XCTAssertGreaterThan(english.count, 40)

        for language in AppLanguage.supportedCodes where language != "en" {
            let other = airStrings(language)
            XCTAssertEqual(Set(other.keys), Set(english.keys), language)
            for (key, format) in english {
                let translated = other[key] ?? ""
                XCTAssertFalse(translated.isEmpty, "\(language) \(key)")
                XCTAssertEqual(formatArguments(translated), formatArguments(format), "\(language) \(key)")
            }
        }
    }
}

// MARK: - Fixtures

private extension AirListModelTests {
    func entry(_ id: String,
               title: String? = nil,
               kind: AirEntry.Kind = .direct,
               reach: AirReach = .away(secondsAgo: 3600),
               activity: TimeInterval = 0,
               transit: Int = 0,
               unread: Int = 0,
               favorite: Bool = false,
               pinned: Bool = false) -> AirEntry {
        return AirEntry(id: id,
                        kind: kind,
                        title: title ?? id,
                        reach: reach,
                        preview: "",
                        previewStyle: .message,
                        lastDelivery: nil,
                        timeText: "",
                        activity: activity,
                        transitCount: transit,
                        unreadCount: unread,
                        isFavorite: favorite,
                        avatarData: nil,
                        tone: AirTone.index(for: id),
                        isPinned: pinned)
    }

    /// Saved Messages, pinned at the top unless the person unpinned it (wave 1, 30.11.2026).
    func saved(pinned: Bool = true) -> AirEntry {
        var saved = entry("saved", title: "Saved", kind: .saved, reach: .local, activity: 1)
        saved.pinOrder = pinned ? 0 : nil
        return saved
    }

    func descendants(of view: UIView) -> [UIView] {
        return view.subviews + view.subviews.flatMap { descendants(of: $0) }
    }

    func request(_ id: String, date: TimeInterval) -> AirRequest {
        return AirRequest(id: id, publicKey: String(repeating: "A", count: 64), message: "", timeText: "", date: date)
    }

    func kinds(_ snapshot: AirSnapshot) -> [AirSectionKind] {
        return snapshot.sections.map { $0.kind }
    }

    func ids(_ snapshot: AirSnapshot, _ kind: AirSectionKind) -> [String] {
        guard let section = snapshot.sections.first(where: { $0.kind == kind }) else {
            return []
        }
        return section.items.map { item in
            switch item {
                case .request(let request):
                    return request.id
                case .entry(let entry):
                    return entry.id
                case .message(let hit):
                    return hit.id
            }
        }
    }

    func randomReach(_ generator: inout SeededGenerator) -> AirReach {
        switch Int.random(in: 0..<5, using: &generator) {
            case 0:
                return .direct
            case 1:
                return .relay
            case 2:
                return .pending
            case 3:
                return .connecting
            default:
                return .away(secondsAgo: TimeInterval(Int.random(in: 0..<100_000, using: &generator)))
        }
    }

    /// Pinned one time in four, in one of three places (equal places come up too).
    func randomPin(_ generator: inout SeededGenerator) -> Int? {
        return Int.random(in: 0..<4, using: &generator) == 0 ? Int.random(in: 1...3, using: &generator) : nil
    }

    func randomActivity(_ generator: inout SeededGenerator) -> TimeInterval {
        // Few distinct values, so equal activity (and the tie-break by name) comes up often.
        return TimeInterval(Int.random(in: 0..<6, using: &generator))
    }

    /// The new list as UITableView builds it from the old one and the update: removed sections and
    /// rows go, rows moved or inserted take their new places, and every row the update does not
    /// mention keeps its order and fills the places left, section by section.
    func replay(_ changes: AirListChanges, from old: AirSnapshot, to new: AirSnapshot) -> [[String]]? {
        var survivors: [AirSectionKind: [String]] = [:]
        for (index, section) in old.sections.enumerated() where !changes.deletedSections.contains(index) {
            let gone = Set(changes.deletedRows.filter { $0.section == index }.map { $0.row }
                + changes.movedRows.filter { $0.from.section == index }.map { $0.from.row })
            survivors[section.kind] = section.items.enumerated().filter { !gone.contains($0.offset) }.map { $0.element.id }
        }

        var result: [[String]] = []
        for (index, section) in new.sections.enumerated() {
            if changes.insertedSections.contains(index) {
                result.append(section.items.map { $0.id })
                continue
            }
            var slots = [String?](repeating: nil, count: section.items.count)
            for path in changes.insertedRows where path.section == index {
                slots[path.row] = section.items[path.row].id
            }
            for move in changes.movedRows where move.to.section == index {
                slots[move.to.row] = old.sections[move.from.section].items[move.from.row].id
            }
            guard var rest = survivors[section.kind] else {
                return nil
            }
            for slot in slots.indices where slots[slot] == nil {
                guard !rest.isEmpty else {
                    return nil
                }
                slots[slot] = rest.removeFirst()
            }
            guard rest.isEmpty else {
                return nil
            }
            result.append(slots.compactMap { $0 })
        }
        return result
    }

    func use(_ language: String) {
        AppLanguage.set(language)
        XCTAssertEqual(AppLanguage.current, language)
    }

    /// A class of the app, looked up by name: objcTox is linked into this bundle as well, and the two copies do not mix
    /// (OwnCaptionOrderTests).
    func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    /// A person (or a group, or the Saved chat) whose last message is ours, with this mark.
    func person(lastDelivery: AirDelivery?, kind: AirEntry.Kind = .direct) -> AirEntry {
        let reach: AirReach
        switch kind {
            case .group:
                reach = .group(online: 2)
            case .saved:
                reach = .local
            case .direct, .contact:
                reach = .direct
        }
        return AirEntry(id: "p1", kind: kind, title: "Bilal", reach: reach, preview: "Salam", previewStyle: .message,
                        lastDelivery: lastDelivery, timeText: "10:57", activity: 1, transitCount: 0, unreadCount: 0,
                        isFavorite: false, avatarData: nil, tone: 0)
    }

    func imageViews(in root: UIView) -> [UIImageView] {
        var found: [UIImageView] = []
        if let imageView = root as? UIImageView {
            found.append(imageView)
        }
        for subview in root.subviews {
            found += imageViews(in: subview)
        }
        return found
    }

    func airStrings(_ language: String) -> [String: String] {
        guard let path = Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil, forLocalization: language),
              let table = NSDictionary(contentsOfFile: path) as? [String: String] else {
            XCTFail("no Localizable.strings for \(language)")
            return [:]
        }
        return table.filter { $0.key.hasPrefix("air_") }
    }

    func formatArguments(_ format: String) -> [String] {
        guard let pattern = try? NSRegularExpression(pattern: "%(?:[0-9]+\\$)?[@dDuUxXoOfeEgGcCsSpaAF]") else {
            XCTFail("format pattern")
            return []
        }
        let text = format as NSString
        return pattern.matches(in: format, range: NSRange(location: 0, length: text.length))
            .map { text.substring(with: $0.range) }
            .sorted()
    }
}

/// SplitMix64: the same random lists on every run.
private struct SeededGenerator: RandomNumberGenerator {
    private var state: UInt64

    init(seed: UInt64) {
        state = seed
    }

    mutating func next() -> UInt64 {
        state &+= 0x9E3779B97F4A7C15
        var value = state
        value = (value ^ (value >> 30)) &* 0xBF58476D1CE4E5B9
        value = (value ^ (value >> 27)) &* 0x94D049BB133111EB
        return value ^ (value >> 31)
    }
}

/**
 KHANDAQ (inbox #61): a conversation of the list shows the time of its last message and stands in the list by that
 time. A removed last message, deleted for everyone or for this device, here or by the other side, left the chat its
 time: the row showed the time of a message that was gone and stayed where that message had put it. objcTox gives the
 chat the time of the message that is last after the removal, as a message that comes gives the chat its own, and no
 time once none is left. KHANDAQ (30.12.2026, docs/CHATLIST-LINE.md rule 8): in a chat with a person the last after a
 removal is the one the adds left (OCTRealmManager), whatever row was written last.
 */
final class ChatTimeAfterDeletionTests: XCTestCase {
    private var directory: URL?

    override func tearDown() {
        if let directory = directory {
            try? FileManager.default.removeItem(at: directory)
        }
        directory = nil
        super.tearDown()
    }

    func testAChatTakesTheTimeAndThePlaceOfTheMessageLeftLast() throws {
        let realmManager = try makeRealmManager()
        let (chat, friend) = try makeChat(publicKey: String(repeating: "A", count: 64), realmManager)
        let (other, _) = try makeChat(publicKey: String(repeating: "B", count: 64), realmManager)

        let first = try send("Salam", in: chat, from: nil, realmManager)
        let theirs = try send("Lunch at one?", in: chat, from: friend, realmManager)
        let elsewhere = try send("See you there", in: other, from: nil, realmManager)
        let last = try send("Sure", in: chat, from: nil, realmManager)
        let lastTime = last.dateInterval
        XCTAssertEqual(chat.lastActivityDateInterval, lastTime)
        XCTAssertGreaterThan(chat.lastActivityDateInterval, other.lastActivityDateInterval)

        // Our last message, deleted for everyone or for this device: the friend's message before it is the last one,
        // and the chat that moved since stands above.
        realmManager.removeMessages([last])
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, theirs.uniqueIdentifier)
        XCTAssertEqual(chat.lastActivityDateInterval, theirs.dateInterval, "the chat kept the time of the message that is gone")
        XCTAssertNotEqual(chat.lastActivityDateInterval, lastTime)
        XCTAssertLessThan(chat.lastActivityDateInterval, other.lastActivityDateInterval,
                          "the chat kept the place of the message that is gone")
        XCTAssertEqual(other.lastActivityDateInterval, elsewhere.dateInterval, "another chat moved")

        // A message before the last one leaves the chat as it is.
        realmManager.removeMessages([first])
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, theirs.uniqueIdentifier)
        XCTAssertEqual(chat.lastActivityDateInterval, theirs.dateInterval)

        // The friend deletes their message for everyone: none is left, and the chat has no time.
        realmManager.removeMessages([theirs])
        XCTAssertNil(chat.lastMessage)
        XCTAssertEqual(chat.lastActivityDateInterval, 0, "a chat with no message left kept a time")
        XCTAssertNil(chat.lastActivityDate())
    }

    /// A text of the person that came late is written last and stands before the texts of ours: the adds make it the
    /// chat's last, by which the list tells it is unread. A message of ours from before them is deleted: it stays the
    /// chat's last, and the chat its place.
    func testALateTextOfThePersonWrittenLastStaysTheChatsLastAfterADelete() throws {
        let realmManager = try makeRealmManager()
        let (chat, friend) = try makeChat(publicKey: String(repeating: "A", count: 64), realmManager)
        let now = Date().timeIntervalSince1970
        let first = try send("Salam", sentAt: now - 120, in: chat, realmManager)
        let ours = try send("See you at six", sentAt: now - 60, in: chat, realmManager)
        let late = try XCTUnwrap(realmManager.addMessage(withText: "Lunch at one?", type: .normal, chat: chat,
                                                         sender: friend, messageId: 0, msgv3HashHex: nil,
                                                         sentPush: false, tssent: UInt32(now - 600), tsrcvd: 0))
        XCTAssertLessThan(late.sortTimestamp, first.sortTimestamp, "the text of the person stands where it came")
        XCTAssertLessThan(first.sortTimestamp, ours.sortTimestamp)
        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, late.uniqueIdentifier)
        let activity = chat.lastActivityDateInterval

        realmManager.removeMessages([first])

        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, late.uniqueIdentifier,
                       "the delete took the text of the person that came last for a text of ours that stands after it")
        XCTAssertEqual(chat.lastActivityDateInterval, activity, "the chat moved in the list")
    }

    /// A text of ours dated before a text of the person that came live and written after it, as a text sent while
    /// theirs comes is: the adds make it the chat's last, as they make any text of ours written after one of theirs. A
    /// message of ours from before them is deleted: the chat keeps the last the adds left it.
    func testADeleteLeavesTheChatTheLastTheAddsLeftIt() throws {
        let realmManager = try makeRealmManager()
        let (chat, friend) = try makeChat(publicKey: String(repeating: "A", count: 64), realmManager)
        let first = try send("Salam", sentAt: Date().timeIntervalSince1970 - 60, in: chat, realmManager)
        let theirs = try send("Lunch at one?", in: chat, from: friend, realmManager)
        let ours = try send("Sure", sentAt: theirs.sortTimestamp - 0.5, in: chat, realmManager)
        XCTAssertLessThan(ours.sortTimestamp, theirs.sortTimestamp)
        XCTAssertGreaterThan(ours.dateInterval, theirs.dateInterval, "the text of ours was written before theirs")
        let left = chat.lastMessage?.uniqueIdentifier
        XCTAssertEqual(left, ours.uniqueIdentifier, "the adds did not leave the chat the text of ours written last")

        realmManager.removeMessages([first])

        XCTAssertEqual(chat.lastMessage?.uniqueIdentifier, left, "the delete left the chat another last than the adds")
    }

    // MARK: - A profile of its own

    private func makeRealmManager() throws -> OCTRealmManager {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("chat-time-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        self.directory = directory
        let realmManagerClass = try GroupTestBed.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        return try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                    encryptionKey: nil))
    }

    private func makeChat(publicKey: String, _ realmManager: OCTRealmManager) throws -> (OCTChat, OCTFriend) {
        let friend = try GroupTestBed.appClass("OCTFriend", as: OCTFriend.Type.self).init()
        friend.nickname = "QA " + String(publicKey.prefix(1))
        friend.publicKey = publicKey
        friend.capabilities2 = ""
        realmManager.add(friend)
        return (try XCTUnwrap(realmManager.getOrCreateChat(with: friend)), friend)
    }

    /// A text as objcTox stores one: ours without a sender, the friend's with them.
    @discardableResult
    private func send(_ text: String, in chat: OCTChat, from sender: OCTFriend?, _ realmManager: OCTRealmManager) throws
        -> OCTMessageAbstract {
        return try XCTUnwrap(realmManager.addMessage(withText: text, type: .normal, chat: chat, sender: sender, messageId: 0,
                                                     msgv3HashHex: nil, sentPush: false, tssent: 0, tsrcvd: 0))
    }

    /// A text of ours as OCTSubmanagerChatsImpl stores one it sent at `moment`.
    private func send(_ text: String, sentAt moment: TimeInterval, in chat: OCTChat,
                      _ realmManager: OCTRealmManager) throws -> OCTMessageAbstract {
        return try XCTUnwrap(realmManager.addMessage(withText: text, type: .normal, chat: chat, sender: nil,
                                                     messageId: 1, msgv3HashHex: nil, sentPush: false,
                                                     tssent: UInt32(moment.rounded(.down)), tsrcvd: 0,
                                                     sentDateInterval: moment))
    }
}

/**
 KHANDAQ (14.12.2026, inbox #163, design/DESIGN.md "In transit"): the count of the In transit pill and of a row of the
 list is of messages as the conversation shows them, not of rows: a photo or a video with the caption under it is one,
 an album with its items and its caption is one. A tester saw "In transit 2" for one photo with its caption (143034).
 */
final class TransitEntriesTests: XCTestCase {
    private let start: TimeInterval = 1_795_000_000

    func testAPictureWithItsCaptionIsOneMessage() throws {
        XCTAssertEqual(entries([try file("photo.jpg", at: 0), try text("The sea this morning", at: 1)]), 1)
        XCTAssertEqual(entries([try file("clip.mp4", at: 0), try text("Five seconds later", at: 5)]), 1)
        XCTAssertEqual(entries([try text("The sea this morning", at: 0.4), try file("photo.jpg", at: 0)]), 1,
                       "the order the rows come in")
        let marked = try text("Marked as its caption as it went", at: 9)
        marked.isCaption = true
        XCTAssertEqual(entries([try file("photo.jpg", at: 0), marked]), 1)
        XCTAssertEqual(entries([try text("Salam", at: 0)]), 1)
        XCTAssertEqual(entries([try file("photo.jpg", at: 0)]), 1)
        XCTAssertEqual(entries([try file("photo.jpg", at: 0), try text("Later", at: 6)]), 2,
                       "words 6 s after the picture are a message of their own")
        XCTAssertEqual(entries([try file("report.pdf", at: 0), try text("The report", at: 0.3)]), 2,
                       "a file of words draws no caption")
        XCTAssertEqual(entries([try file("photo.jpg", at: 0),
                                try text(LocationMessage.payload(latitude: 41.0082, longitude: 28.9784), at: 0.3)]), 2,
                       "a place is never a caption")
        XCTAssertEqual(entries([try file("a.jpg", at: 0), try text("First", at: 0.3),
                                try file("b.jpg", at: 60), try text("Second", at: 60.3)]), 2)
    }

    /// KHANDAQ (inbox #153, docs/DESIGN-forward-multi.md section 5): a text forwarded right after a picture stands under
    /// its own line "Forwarded from", never as the picture's caption: the count says two, as the conversation shows them.
    func testATextForwardedAfterAPictureIsAMessageOfItsOwn() throws {
        let forwarded = "\u{21AA} Forwarded from Amina\nSalam"
        XCTAssertEqual(entries([try file("photo.jpg", at: 0), try text(forwarded, at: 0.3)]), 2)
        XCTAssertEqual(entries([try file("photo.jpg", at: 0), try text("Salam", at: 0.3)]), 1)
        XCTAssertEqual(AirListDataSource.transitEntries([try file("photo.jpg", at: 0), try text(forwarded, at: 0.3)],
                                                        isGroup: true), 2)
    }

    /// KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a forwarded file waiting with its line is one
    /// message, the line tied to it by its tag however late it goes, and in a group as the group draws it.
    func testAForwardedFileWaitingWithItsLineIsOneMessage() throws {
        let forward: [UInt8] = [1, 2, 3, 4, 5, 6, 7, 8]
        let fileTag = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex))
        let lineTag = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.lineIndex))
        XCTAssertEqual(entries([try file("photo.jpg", at: 0, fileId: fileTag),
                                try text("\u{21AA} Forwarded from Amina\nThe sea", at: 30, msgv3: lineTag)]), 1)
        XCTAssertEqual(entries([try file("photo.jpg", at: 0, fileId: fileTag),
                                try text("\u{21AA} Forwarded from Amina", at: 0.3)]), 2,
                       "a line of another forward is a message of its own")
        XCTAssertEqual(AirListDataSource.transitEntries([try file("voice_1.file.m4a", at: 0, groupId: fileTag),
                                                         try text("\u{21AA} Forwarded from Amina", at: 0.4)], isGroup: true), 1)
        XCTAssertEqual(AirListDataSource.transitEntries([try file("voice_1.file.m4a", at: 0, groupId: fileTag),
                                                         try text("\u{21AA} Forwarded from Amina", at: 5.001)], isGroup: true), 2)
    }

    func testAnAlbumIsOneMessageWithItsCaption() throws {
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        var rows: [OCTMessageAbstract] = []
        for (index, id) in plan.itemIds.enumerated() {
            rows.append(try file("photo_\(index).jpg", at: TimeInterval(index), fileId: id))
        }
        rows.append(try text("The garden", at: 4, msgv3: plan.captionId))
        XCTAssertEqual(entries(rows), 1)
        XCTAssertEqual(entries(Array(rows.prefix(3))), 1, "the album without its caption")
        let other = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 0, hasCaption: false))
        rows.append(try file("other_0.jpg", at: 90, fileId: other.itemIds[0]))
        rows.append(try file("other_1.jpg", at: 91, fileId: other.itemIds[1]))
        rows.append(try text("And a text", at: 120))
        XCTAssertEqual(entries(rows), 3)

        // In a group the items carry their tags in the group's file id; the caption is a text after the last.
        let inGroup = try XCTUnwrap(MediaAlbum.plan(count: 2, videos: 1, hasCaption: true))
        let groupRows = [try file("a.jpg", at: 0, groupId: inGroup.itemIds[0]),
                         try file("b.mp4", at: 1, groupId: inGroup.itemIds[1]),
                         try text("The album's caption", at: 2)]
        XCTAssertEqual(AirListDataSource.transitEntries(groupRows, isGroup: true), 1)
        XCTAssertEqual(AirListDataSource.transitEntries([try file("photo.jpg", at: 0), try text("Later", at: 7)],
                                                        isGroup: true), 2)
    }

    /// KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): the tray of the conversation has one entry a message,
    /// as the row and the pill count them, with every row the message is kept in: the log leaves them all out, Cancel
    /// takes them all.
    func testTheTrayHasOneEntryAMessageWithEveryRowOfIt() throws {
        let photo = try file("photo.jpg", at: 0)
        let caption = try text("Dunes at noon", at: 9)
        caption.isCaption = true
        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        var album: [OCTMessageAbstract] = []
        for (index, id) in plan.itemIds.enumerated() {
            album.append(try file("photo_\(index).jpg", at: 60 + TimeInterval(index), fileId: id))
        }
        let albumCaption = try text("Three from the walk", at: 64, msgv3: plan.captionId)
        let words = try text("Salam", at: 120)
        let messages = AirListDataSource.transitMessages([words, albumCaption] + album.reversed() + [caption, photo],
                                                         isGroup: false)
        XCTAssertEqual(messages.count, 3)
        let pill = AirListDataSource.transitEntries([words, photo, caption] + album + [albumCaption], isGroup: false)
        XCTAssertEqual(messages.count, pill, "the count of the pill")
        XCTAssertEqual(ids(messages[0].rows), ids([photo, caption]))
        XCTAssertEqual(messages[0].head?.uniqueIdentifier, photo.uniqueIdentifier)
        XCTAssertNil(messages[0].album)
        XCTAssertEqual(ids(messages[1].rows), ids(album + [albumCaption]))
        XCTAssertEqual(messages[1].head?.uniqueIdentifier, album[0].uniqueIdentifier)
        XCTAssertEqual(messages[1].album?.count, 3)
        XCTAssertEqual(ids(messages[2].rows), ids([words]))
        XCTAssertEqual(messages[2].head?.uniqueIdentifier, words.uniqueIdentifier)

        let alone = AirListDataSource.transitMessages([caption], isGroup: false)
        XCTAssertEqual(alone.map { ids($0.rows) }, [ids([caption])], "a caption whose picture has left")
        let later = try text("Later", at: 6)
        XCTAssertEqual(AirListDataSource.transitMessages([photo, later], isGroup: false).map { ids($0.rows) },
                       [ids([photo]), ids([later])], "words 6 s after the picture are a message of their own")

        let forward: [UInt8] = [1, 2, 3, 4, 5, 6, 7, 8]
        let fileTag = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.fileIndex))
        let lineTag = try XCTUnwrap(ForwardLine.tagHex(forwardId: forward, index: ForwardLine.lineIndex))
        let forwarded = try file("photo.jpg", at: 0, fileId: fileTag)
        let line = try text("\u{21AA} Forwarded from Amina\nThe sea", at: 30, msgv3: lineTag)
        let withLine = AirListDataSource.transitMessages([line, forwarded], isGroup: false)
        XCTAssertEqual(withLine.count, 1)
        XCTAssertEqual(withLine.first?.head?.uniqueIdentifier, forwarded.uniqueIdentifier)
        XCTAssertEqual(Set(withLine.first.map { ids($0.rows) } ?? []), Set(ids([forwarded, line])),
                       "a forwarded file with its line")
    }

    /// The entry says what the message is: a picture with its caption, or its name and size without one; an album as
    /// what it holds with its caption on a second line; a file by its name and size; a text by its words.
    func testAnEntryOfTheTraySaysWhatTheMessageIs() throws {
        let photo = try file("photo.jpg", at: 0)
        let entry = try XCTUnwrap(trayItems([photo, try text("Dunes at noon", at: 0.4)]).first)
        XCTAssertEqual(trayItems([photo, try text("Dunes at noon", at: 0.4)]).count, 1)
        XCTAssertEqual(entry.id, photo.uniqueIdentifier)
        XCTAssertEqual(entry.text, "Dunes at noon")
        XCTAssertEqual(entry.spoken, String(localized: "media_label_photo") + ", Dunes at noon")
        let path = try XCTUnwrap(photo.messageFile?.filePath())
        XCTAssertEqual(entry.picture, AirTrayPicture(path: path, isVideo: false))
        XCTAssertEqual(entry.time, "09:53")
        XCTAssertEqual(entry.status, .transit)

        let clip = try XCTUnwrap(trayItems([try file("clip.mp4", at: 0)]).first)
        XCTAssertEqual(clip.picture?.isVideo, true)
        XCTAssertTrue(clip.text.contains("clip.mp4"), "a picture without a caption, by its name and size")
        XCTAssertEqual(clip.spoken, String(localized: "media_label_video") + ", " + clip.text)

        let plan = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 0, hasCaption: true))
        var album: [OCTMessageAbstract] = []
        for (index, id) in plan.itemIds.enumerated() {
            album.append(try file("photo_\(index).jpg", at: TimeInterval(index), fileId: id))
        }
        let title = MediaAlbum.title(count: 3, videos: 0)
        let albumCaption = try text("Three from the walk", at: 4, msgv3: plan.captionId)
        let withCaption = try XCTUnwrap(trayItems(album + [albumCaption]).first)
        XCTAssertEqual(withCaption.id, album[0].uniqueIdentifier)
        XCTAssertEqual(withCaption.text, title + "\n" + "Three from the walk")
        XCTAssertEqual(withCaption.spoken, title + ", Three from the walk")
        XCTAssertNil(withCaption.picture)
        XCTAssertEqual(trayItems(album).map { $0.text }, [title], "an album without its caption")
        let mixed = try XCTUnwrap(MediaAlbum.plan(count: 3, videos: 1, hasCaption: false))
        let mixedRows = [try file("a.jpg", at: 0, fileId: mixed.itemIds[0]),
                         try file("b.jpg", at: 1, fileId: mixed.itemIds[1]),
                         try file("c.mp4", at: 2, fileId: mixed.itemIds[2])]
        XCTAssertEqual(trayItems(mixedRows).map { $0.text }, [MediaAlbum.title(count: 3, videos: 1)])

        let report = try XCTUnwrap(trayItems([try file("report.pdf", at: 0), try text("The report", at: 0.3)]).first)
        XCTAssertNil(report.picture, "a file of words draws no picture")
        XCTAssertTrue(report.text.contains("report.pdf"))
        XCTAssertNil(report.spoken)
        let words = try XCTUnwrap(trayItems([try text("Salam", at: 0)]).first)
        XCTAssertEqual(words.text, "Salam")
        XCTAssertNil(words.picture)
        XCTAssertNil(words.spoken)
        XCTAssertTrue(trayItems([try text("", at: 0)]).isEmpty, "no words, nothing to show")
        let shown = AirListDataSource.transitMessages([photo, try text("Dunes at noon", at: 0.4)], isGroup: false)
            .first?.trayItem(time: "09:53", words: { $0.uppercased() })
        XCTAssertEqual(shown?.text, "DUNES AT NOON", "a caption as the tray shows a text")
    }

    // MARK: - Rows, as objcTox keeps ours (made from the app's classes: OwnCaptionOrderTests)

    private func entries(_ rows: [OCTMessageAbstract]) -> Int {
        return AirListDataSource.transitEntries(rows, isGroup: false)
    }

    private func trayItems(_ rows: [OCTMessageAbstract]) -> [AirQueueItem] {
        return AirListDataSource.transitMessages(rows, isGroup: false)
            .compactMap { $0.trayItem(time: "09:53", words: { $0 }) }
    }

    private func ids(_ rows: [OCTMessageAbstract]) -> [String] {
        return rows.compactMap { $0.uniqueIdentifier }
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    private func message(at seconds: TimeInterval) throws -> OCTMessageAbstract {
        let message = try appClass("OCTMessageAbstract", as: OCTMessageAbstract.Type.self).init()
        message.dateInterval = start + seconds
        message.sortTimestamp = message.dateInterval
        message.uniqueIdentifier = UUID().uuidString
        return message
    }

    private func text(_ words: String, at seconds: TimeInterval, msgv3: String? = nil) throws -> OCTMessageAbstract {
        let text = try appClass("OCTMessageText", as: OCTMessageText.Type.self).init()
        text.text = words
        text.msgv3HashHex = msgv3
        text.messageId = -1
        let message = try message(at: seconds)
        message.messageText = text
        return message
    }

    private func file(_ name: String, at seconds: TimeInterval, fileId: String? = nil,
                      groupId: String? = nil) throws -> OCTMessageAbstract {
        let file = try appClass("OCTMessageFile", as: OCTMessageFile.Type.self).init()
        file.fileName = name
        file.fileIdHex = fileId
        file.groupMsgIdHashHex = groupId
        file.fileType = .waitingConfirmation
        file.fileSize = 2_300_000
        file.internalFilePath = "Documents/transit/" + name
        let message = try message(at: seconds)
        message.messageFile = file
        return message
    }
}

/**
 KHANDAQ (16.12.2026, docs/DESIGN-chatlist-online-filter.md section 7): every case of
 tools/chatlist-filter/filter_vectors.json against the filters of the list: the order of the pills, a tap, a step of the
 swipe and a kept name (`order`); whether a row shows under Online and in which section (`online`); the empty state under
 Online (`empty`). A row's reach goes through `known(ownNode:)` as AirListDataSource gives it to the builder.
 */
final class ChatListFilterVectorsTests: XCTestCase {
    private var vectors: [String: Any] = [:]

    override func setUpWithError() throws {
        try super.setUpWithError()
        vectors = try AppearanceCascadeTests.json("tools/chatlist-filter/filter_vectors.json")
    }

    func testThePillsAreTheVectorsPills() throws {
        let pills = try XCTUnwrap(vectors["pills"] as? [String])
        XCTAssertEqual(AirFilter.pills.map { $0.accessibilityName }, pills)
        XCTAssertEqual(AirFilter.swipeOrder, AirFilter.pills)
        XCTAssertEqual(try XCTUnwrap(vectors["resting"] as? String), AirFilter.all.accessibilityName)
        // Section 1: Online is appended, so the numbers of the filters that were stay.
        XCTAssertEqual([AirFilter.all, .requests, .transit, .favorites, .online].map { $0.rawValue }, [0, 1, 2, 3, 4])
    }

    /// The pills say the words of the kit and of Android's filters, Online its own (air_filter_online: the kit's word
    /// in Russian, where a person's status has other words), in every language the app offers.
    func testThePillsSayTheirOwnWords() {
        XCTAssertEqual(AirHeaderView.title(for: .online), String(localized: "air_filter_online"))
        XCTAssertEqual(AirHeaderView.title(for: .all), String(localized: "air_filter_all"))
        assertTranslated(["air_filter_online"])
    }

    func testEveryOrderCase() throws {
        let cases = try self.cases("order")
        XCTAssertGreaterThanOrEqual(cases.count, 17)
        for one in cases {
            let name = one["name"] as? String ?? "?"
            if let pills = one["pills"] as? [String] {
                XCTAssertEqual(AirFilter.pills.map { $0.accessibilityName }, pills, name)
            }
            else if let tap = one["tap"] as? [String: String] {
                let shown = AirFilter(name: tap["shown"] ?? "")
                let after = shown.afterTap(on: AirFilter(name: tap["tapped"] ?? ""))
                XCTAssertEqual(after.accessibilityName, one["shows"] as? String, name)
            }
            else if let swipe = one["swipe"] as? [String: Any] {
                let shown = AirFilter(name: swipe["shown"] as? String ?? "")
                let forward = (swipe["step"] as? Int) == 1
                let expected = one["shows"] as? String
                let ltr = ChatListSwipeNavigation.nextFilter(from: shown, swipingLeft: forward, isRightToLeft: false)
                XCTAssertEqual(ltr?.accessibilityName, expected, name)
                // A right-to-left layout mirrors the pills: the same step is a swipe the other way.
                let rtl = ChatListSwipeNavigation.nextFilter(from: shown, swipingLeft: !forward, isRightToLeft: true)
                XCTAssertEqual(rtl?.accessibilityName, expected, name + " (right to left)")
            }
            else if let kept = one["kept"] as? String {
                XCTAssertEqual(AirFilter(name: kept).accessibilityName, one["shows"] as? String, name)
            }
            else {
                XCTFail("a case of no kind: \(name)")
            }
        }
    }

    func testEveryOnlineCase() throws {
        let cases = try self.cases("online")
        XCTAssertGreaterThanOrEqual(cases.count, 24)
        for one in cases {
            let name = one["name"] as? String ?? "?"
            let ownNode = try node(one["ownNode"] as? String)
            let row = try XCTUnwrap(one["row"] as? [String: Any], name)
            let (entries, requests) = try rows([row], ownNode: ownNode)
            let snapshot = AirListBuilder.build(entries: entries, requests: requests, filter: .online, query: "",
                                                ownNode: ownNode)
            let found = snapshot.sections.first { section in section.items.contains { $0.id == "entry:row0" } }
            XCTAssertEqual(found != nil, one["shows"] as? Bool, name)
            XCTAssertFalse(snapshot.sections.contains { $0.kind == .requests }, name + ": a request card")
            switch one["section"] as? String {
                case "pinned"?:
                    XCTAssertEqual(found?.kind, .pinned, name)
                case "live"?:
                    XCTAssertEqual(found?.kind, .live, name)
                case nil:
                    XCTAssertNil(found, name)
                case let other?:
                    XCTFail("\(name): no section \(other)")
            }
        }
    }

    func testEveryEmptyCase() throws {
        let cases = try self.cases("empty")
        XCTAssertGreaterThanOrEqual(cases.count, 13)
        for one in cases {
            let name = one["name"] as? String ?? "?"
            let ownNode = try node(one["ownNode"] as? String)
            let (entries, requests) = try rows(one["rows"] as? [[String: Any]] ?? [], ownNode: ownNode)
            let searching = one["searching"] as? Bool ?? false
            let hits = (0..<(one["messageHits"] as? Int ?? 0)).map {
                AirMessageHit(id: "hit\($0)", chatId: "row0", title: "Amina", snippet: "Salam", timeText: "")
            }
            let snapshot = AirListBuilder.build(entries: entries, requests: requests, messageHits: hits,
                                                filter: .online, query: searching ? "Amina" : "", ownNode: ownNode)
            XCTAssertEqual(stateName(snapshot.emptyState), one["state"] as? String, name)
            if case .presenceUnknown(let state)? = snapshot.emptyState {
                XCTAssertEqual(state, ownNode, name)
            }
        }
    }

    /// Section 4: the title of the empty state while our node is not online is the app's word for that state.
    func testPresenceUnknownSaysTheStateOfOurNode() {
        XCTAssertEqual(AirNetworkReport(state: .connecting).title, String(localized: "air_network_title_connecting"))
        XCTAssertEqual(AirNetworkReport(state: .restricted).title, String(localized: "air_network_title_restricted"))
        XCTAssertEqual(AirNetworkReport(state: .offline).title, String(localized: "air_network_title_offline"))
    }

    // MARK: - Helpers

    private func cases(_ group: String) throws -> [[String: Any]] {
        let all = try XCTUnwrap(vectors["cases"] as? [String: Any], "the vectors have no cases")
        return try XCTUnwrap(all[group] as? [[String: Any]], "the vectors have no \(group) cases")
    }

    private func node(_ name: String?) throws -> AirNetworkState {
        switch name {
            case "direct"?:
                return .direct
            case "relay"?:
                return .relay
            case "connecting"?:
                return .connecting
            case "restricted"?:
                return .restricted
            case "offline"?:
                return .offline
            default:
                throw NSError(domain: "ChatListFilterVectorsTests", code: 1,
                              userInfo: [NSLocalizedDescriptionKey: "no node state \(name ?? "nil")"])
        }
    }

    private func reach(_ row: [String: Any]) throws -> AirReach {
        switch row["reach"] as? String {
            case "direct"?:
                return .direct
            case "relay"?:
                return .relay
            case "connecting"?:
                return .connecting
            case "away"?:
                return .away(secondsAgo: 3600)
            case "pending"?:
                return .pending
            case "group"?:
                return .group(online: row["groupOnline"] as? Int ?? 0)
            case "local"?:
                return .local
            case let other:
                throw NSError(domain: "ChatListFilterVectorsTests", code: 2,
                              userInfo: [NSLocalizedDescriptionKey: "no reach \(other ?? "nil")"])
        }
    }

    /// The rows of a case as the list's entries and request cards; a row whose name does not match the search is
    /// called Bilal, every other one Amina.
    private func rows(_ rows: [[String: Any]], ownNode: AirNetworkState) throws -> ([AirEntry], [AirRequest]) {
        var entries: [AirEntry] = []
        var requests: [AirRequest] = []
        for (index, row) in rows.enumerated() {
            let id = "row\(index)"
            let title = (row["nameMatches"] as? Bool ?? true) ? "Amina \(index)" : "Bilal \(index)"
            let pinned = row["pinned"] as? Bool ?? false
            let kindName = row["kind"] as? String ?? ""
            if kindName == "request" {
                requests.append(AirRequest(id: id, publicKey: String(repeating: "A", count: 64), message: "",
                                           timeText: "", date: TimeInterval(index)))
                continue
            }
            let kind: AirEntry.Kind
            switch kindName {
                case "person":
                    kind = .direct
                case "contact":
                    kind = .contact
                case "group", "community":
                    kind = .group
                case "saved":
                    kind = .saved
                default:
                    throw NSError(domain: "ChatListFilterVectorsTests", code: 3,
                                  userInfo: [NSLocalizedDescriptionKey: "no row kind \(kindName)"])
            }
            var entry = AirEntry(id: id,
                                 kind: kind,
                                 title: title,
                                 reach: try reach(row).known(ownNode: ownNode),
                                 preview: "",
                                 previewStyle: .message,
                                 lastDelivery: nil,
                                 timeText: "",
                                 activity: TimeInterval(index + 1),
                                 transitCount: row["transit"] as? Int ?? 0,
                                 unreadCount: 0,
                                 isFavorite: row["favorite"] as? Bool ?? false,
                                 avatarData: nil,
                                 tone: AirTone.index(for: id),
                                 isPinned: kindName == "community")
            if pinned && kindName != "community" {
                entry.pinOrder = kind == .saved ? 0 : index + 1
            }
            entries.append(entry)
        }
        return (entries, requests)
    }

    private func stateName(_ state: AirEmptyState?) -> String? {
        switch state {
            case .noOnline?:
                return "noOnline"
            case .presenceUnknown?:
                return "presenceUnknown"
            case .noMatch?:
                return "noMatch"
            case nil:
                return nil
            case let other?:
                return "\(other)"
        }
    }
}
