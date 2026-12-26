// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (links, task 11): the router, the pending link and the card (docs/LINKS.md §7, §8, §9.2, §14.2–4).

 A link that comes before the profile is open, on the sign-in pages or under the PIN lock waits on disk and opens its
 card exactly once, when nothing covers the profile; one that comes with the profile open shows its card at once.
 Nothing is sent, joined, accepted or unblocked without a tap, and two fast taps on Add send one request.
 */
final class KhandaqLinkRouterTests: XCTestCase {
    private static let isa = "112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A"
    private static let ownKey = "D2515B47468A8476C53B8D22682A2DFA5CD0CFAB37F7FC6972D88D421C3C12B2"
    private static let groupKey = "C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604"
    private static let personLink = "https://khandaq.org/u#1." + isa + ".AE7226"
    private static let groupLink = "https://khandaq.org/g#1." + groupKey + ".6ABFC3"
    /// Every form a person's link and a group link come in (LINKS §2), and the canonical form each keeps.
    private static let entries: [(link: String, canonical: String)] = [
        (personLink, personLink),
        ("khandaq://u/1." + isa + ".AE7226", personLink),
        ("tox:" + isa, personLink),
        ("tox://" + isa.lowercased(), personLink),
        ("khandaq://add?id=" + isa, personLink),
        (groupLink, groupLink),
        ("khandaq://g/1." + groupKey + ".6ABFC3", groupLink),
        ("khandaq:group:" + groupKey, groupLink),
        ("khandaq://group/" + groupKey, groupLink),
        ("tox:" + groupKey, groupLink),
    ]

    private var suiteName = ""
    private var defaults: UserDefaults!
    private var router: KhandaqLinkRouter!
    private var session: FakeLinkSession!
    private var app = KhandaqLinkRoute.AppState.noProfile
    private var clock = Date(timeIntervalSince1970: 1_764_547_200)
    private var window: UIWindow?

    override func setUp() {
        super.setUp()
        suiteName = "KhandaqLinkRouterTests." + UUID().uuidString
        defaults = UserDefaults(suiteName: suiteName)
        session = FakeLinkSession(ownKey: KhandaqLinkRouterTests.ownKey)
        router = makeRouter()
    }

    override func tearDown() {
        defaults.removePersistentDomain(forName: suiteName)
        window?.isHidden = true
        window = nil
        super.tearDown()
    }

    // MARK: - Cold and warm start (§14.2)

    func testALinkBeforeTheProfileExistsOpensItsCardOnceTheProfileIsOpen() {
        for entry in KhandaqLinkRouterTests.entries {
            resetWorld()
            app = .noProfile
            router.receive(entry.link)
            XCTAssertEqual(router.store.pending?.link, entry.canonical, entry.link)
            XCTAssertTrue(session.shown.isEmpty, entry.link)

            app = .ready
            router.deliverPending()
            XCTAssertEqual(session.shown.map { $0.target.canonical }, [entry.canonical], entry.link)
            XCTAssertNil(router.store.pending, "delivery empties the slot: \(entry.link)")
            router.deliverPending()
            XCTAssertEqual(session.shown.count, 1, "opened once: \(entry.link)")
        }
    }

    /// The sign-in pages: the app may be closed and opened again before the person is in.
    func testALinkOnTheSignInPagesOutlivesARestart() {
        app = .locked
        router.receive(KhandaqLinkRouterTests.groupLink)
        XCTAssertTrue(session.shown.isEmpty)

        let restarted = makeRouter()
        app = .ready
        restarted.deliverPending()
        XCTAssertEqual(session.shown.map { $0.card.kind }, ["group"])
        XCTAssertEqual(session.shown.first?.target.ident, KhandaqLinkRouterTests.groupKey)
        XCTAssertNil(restarted.store.pending)
    }

    /// Under the PIN lock nothing opens, group links included; the card comes once it goes.
    func testUnderThePinLockALinkWaitsForTheUnlock() {
        for entry in KhandaqLinkRouterTests.entries {
            resetWorld()
            app = .locked
            router.receive(entry.link)
            router.deliverPending()
            XCTAssertTrue(session.shown.isEmpty, "opened under the lock: \(entry.link)")
            XCTAssertEqual(router.store.pending?.link, entry.canonical, entry.link)

            app = .ready
            router.deliverPending()
            router.deliverPending()
            XCTAssertEqual(session.shown.map { $0.target.canonical }, [entry.canonical], entry.link)
        }
    }

    /// A profile that is open but not up yet (no session to show the card in) counts as locked.
    func testAnOpenProfileWithoutItsScreensKeepsTheLink() {
        app = .ready
        let none: () -> KhandaqLinkSession? = { nil }
        router.session = none
        router.receive(KhandaqLinkRouterTests.personLink)
        XCTAssertEqual(router.store.pending?.link, KhandaqLinkRouterTests.personLink)
    }

    func testALinkToTheOpenAppShowsItsCardAtOnce() {
        app = .ready
        for entry in KhandaqLinkRouterTests.entries {
            session.shown.removeAll()
            router.receive(entry.link)
            XCTAssertEqual(session.shown.map { $0.target.canonical }, [entry.canonical], entry.link)
            XCTAssertNil(router.store.pending, entry.link)
        }
    }

    // MARK: - The pending link (§8, §14.4)

    func testTheLastLinkWins() {
        app = .noProfile
        router.receive(KhandaqLinkRouterTests.personLink)
        router.receive(KhandaqLinkRouterTests.groupLink)
        app = .ready
        router.deliverPending()
        XCTAssertEqual(session.shown.map { $0.target.canonical }, [KhandaqLinkRouterTests.groupLink])
    }

    func testAPendingLinkLivesSevenDays() {
        let week = TimeInterval(KhandaqLink.pendingTTLSeconds)
        for (age, delivered) in [(0.0, true), (week - 1, true), (week, false), (week + 3600, false), (-1.0, false)] {
            resetWorld()
            let stored = clock
            app = .locked
            router.receive(KhandaqLinkRouterTests.personLink)
            XCTAssertEqual(router.store.pending?.storedAt, Int64(stored.timeIntervalSince1970))
            clock = stored.addingTimeInterval(age)
            app = .ready
            router.deliverPending()
            XCTAssertEqual(session.shown.count, delivered ? 1 : 0, "age \(age)")
            XCTAssertNil(router.store.pending, "the slot is emptied either way: age \(age)")
            clock = stored
        }
    }

    /// Ours but refused: kept, and said once the profile is open; anything else is not kept.
    func testARefusedLinkIsSaidAfterTheSignIn() {
        app = .locked
        router.receive(" https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127 ")
        XCTAssertEqual(router.store.pending?.link, "https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127")
        app = .ready
        router.deliverPending()
        XCTAssertEqual(session.errors.map { $0.message }, [.damaged])
        XCTAssertTrue(session.shown.isEmpty)

        session.errors.removeAll()
        app = .locked
        for foreign in ["https://evil.example/u#1." + KhandaqLinkRouterTests.isa + ".AE7226", "javascript:alert(1)", "  "] {
            router.receive(foreign)
            XCTAssertNil(router.store.pending, foreign)
        }
        app = .ready
        router.deliverPending()
        XCTAssertTrue(session.errors.isEmpty)
    }

    func testTheStoreKeepsOneSlot() {
        let store = KhandaqPendingLinkStore(defaults: defaults)
        XCTAssertNil(store.pending)
        store.save("a", at: Date(timeIntervalSince1970: 10))
        store.save("b", at: Date(timeIntervalSince1970: 20))
        XCTAssertEqual(store.pending, KhandaqPendingLinkStore.Pending(link: "b", storedAt: 20))
        XCTAssertEqual(store.take(), KhandaqPendingLinkStore.Pending(link: "b", storedAt: 20))
        XCTAssertNil(store.take())
    }

    // MARK: - The six states of the card (§7)

    func testTheSixStatesOfAPersonsCard() {
        app = .ready
        let link = "https://khandaq.org/u#1." + KhandaqLinkRouterTests.isa + ".0JjRgdCwINCU0LDQs9C10YHRgtCw0L3QuA.22A07A"
        let rows: [(KhandaqLinkRoute.Relation, String, KhandaqLinkRoute.CardState, [KhandaqLinkRoute.Action], String?, String?)] = [
            (.none, KhandaqLinkRouterTests.ownKey, .notContact, [.addContact], nil, "link_card_add"),
            (.friend, KhandaqLinkRouterTests.ownKey, .contact, [.openChat], nil, "link_card_send_message"),
            (.requestSent, KhandaqLinkRouterTests.ownKey, .requestSent, [.openChat], "link_card_status_request_sent", "link_card_open_chat"),
            (.requestReceived, KhandaqLinkRouterTests.ownKey, .requestReceived, [.acceptRequest], "link_card_status_request_received", "link_card_accept"),
            (.blocked, KhandaqLinkRouterTests.ownKey, .blocked, [.unblock], "link_card_status_blocked", "link_card_unblock"),
            // Your own key, whatever else is known and whatever the antispam.
            (.friend, String(KhandaqLinkRouterTests.isa.prefix(64)).lowercased(), .selfLink, [], "link_card_status_self", nil),
        ]
        for (relation, ownKey, state, actions, status, button) in rows {
            session.shown.removeAll()
            session.ownKey = ownKey
            session.relation = relation
            router.receive(link)
            guard let shown = session.shown.first else {
                XCTFail("no card: \(relation.rawValue)")
                continue
            }
            XCTAssertEqual(shown.card.state, state, relation.rawValue)
            XCTAssertEqual(shown.card.actions, actions, relation.rawValue)
            let model = AirLinkCardModel.make(target: shown.target, card: shown.card, ownName: "", localName: "Brother")
            XCTAssertEqual(model.status, status.map { String(localized: $0) }, relation.rawValue)
            XCTAssertEqual(model.actionTitle, button.map { String(localized: $0) }, relation.rawValue)
            switch state {
                case .contact, .requestSent:
                    XCTAssertEqual(model.name, "Brother", "the name this device gives them")
                case .selfLink:
                    XCTAssertEqual(model.name, String(localized: "air_you"))
                default:
                    // The hint, through the names contract, with "Name given in the link" under it.
                    XCTAssertEqual(model.name, "Иса Дагестани")
                    XCTAssertTrue(model.nameIsFromLink)
            }
        }
    }

    /// The name of a link is shown cleaned (docs/NAMES.md §5) and said to be the link's; a link without one, or
    /// with one that cleans to nothing, shows the label of the key, as every screen names a nameless contact.
    func testTheNameOfALinkIsShownCleanedOrAsTheLabelOfTheKey() throws {
        func card(_ link: String) throws -> (AirLinkCardController, AirLinkCardModel) {
            let target = try XCTUnwrap(KhandaqLink.parse(link).target, link)
            let model = AirLinkCardModel.make(target: target, card: KhandaqLinkRoute.card(for: target, selfPublicKey: "", relation: .none),
                                              ownName: "", localName: "")
            let controller = AirLinkCardController(model: model)
            controller.loadViewIfNeeded()
            return (controller, model)
        }
        let label = NameDisplay.contact(nickname: nil, name: nil, publicKey: String(KhandaqLinkRouterTests.isa.prefix(64)))
        XCTAssertTrue(label.hasSuffix(" #529308"), label)

        let (unnamed, unnamedModel) = try card(KhandaqLinkRouterTests.personLink)
        XCTAssertEqual(unnamedModel.name, label)
        XCTAssertFalse(unnamedModel.nameIsFromLink)
        XCTAssertEqual((unnamed.view.firstLinkSubview("link.card.name") as? UILabel)?.text, label)
        XCTAssertEqual(unnamed.view.firstLinkSubview("link.card.fromLink")?.isHidden, true)

        // "Isa\u{202E}evil<b>" with a line break: what reaches the screen is what the names contract leaves.
        let hostile = "Isa\u{202E}evil<b>\nx"
        let raw = Data(hostile.utf8).base64EncodedString().replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
        let head = "1." + KhandaqLinkRouterTests.isa + "." + raw
        let named = "https://khandaq.org/u#" + head + "." + KhandaqLink.linkCheck(kind: "u", head: head)
        let (shown, shownModel) = try card(named)
        let cleaned = KhandaqNames.sanitizeIncomingName(hostile)
        XCTAssertNotEqual(cleaned, hostile)
        XCTAssertEqual(shownModel.name, cleaned.isEmpty ? label : cleaned)
        XCTAssertEqual(shownModel.nameIsFromLink, !cleaned.isEmpty)
        XCTAssertEqual((shown.view.firstLinkSubview("link.card.name") as? UILabel)?.text, shownModel.name)
        let note = try XCTUnwrap(shown.view.firstLinkSubview("link.card.fromLink") as? UILabel)
        XCTAssertFalse(note.isHidden)
        XCTAssertEqual(note.text, String(localized: "link_card_name_from_link"))
    }

    func testAGroupsCardIsJoinOrOpen() {
        app = .ready
        session.relation = .none
        router.receive(KhandaqLinkRouterTests.groupLink)
        session.relation = .member
        router.receive("khandaq:group:" + KhandaqLinkRouterTests.groupKey.lowercased())
        XCTAssertEqual(session.shown.map { $0.card.state }, [.notMember, .member])
        XCTAssertEqual(session.shown.map { $0.card.actions }, [[.joinGroup], [.openGroup]])
    }

    // MARK: - Nothing without a tap (§7, §14.3)

    /// Every link of the route vectors, opened with the app ready in every relation: cards and errors only.
    func testNoLinkDoesAnythingByItself() throws {
        let url = try XCTUnwrap(Bundle(for: KhandaqLinkRouterTests.self).url(forResource: "link_vectors", withExtension: "json"))
        let vectors = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(contentsOf: url), options: []) as? [String: Any])
        let links = try XCTUnwrap(vectors["route_cases"] as? [[String: Any]]).compactMap { $0["link"] as? String }
        XCTAssertEqual(links.count, 25)
        app = .ready
        let friends = CountingFriends()
        for relation in [KhandaqLinkRoute.Relation.none, .friend, .requestSent, .requestReceived, .blocked, .member] {
            session.relation = relation
            for link in links {
                router.receive(link)
                app = .locked
                router.receive(link)
                app = .ready
                router.deliverPending()
            }
        }
        XCTAssertFalse(session.shown.isEmpty)
        for shown in session.shown where shown.card.kind == "contact" {
            // The card, on screen, waiting.
            let card = AirLinkCardController(model: AirLinkCardModel.make(target: shown.target, card: shown.card, ownName: "", localName: ""))
            let delegate = TapRecorder(friends: friends)
            card.delegate = delegate
            card.loadViewIfNeeded()
            card.viewWillAppear(false)
            card.viewDidAppear(false)
            XCTAssertTrue(delegate.performed.isEmpty, "a card acted without a tap")
        }
        XCTAssertEqual(friends.sent, 0, "a request went without a tap")
    }

    /// toxcore answers at once, so the second tap of a double tap comes after the first is done: it must neither send
    /// again (the list of friends may not show the request yet) nor take the new action under the finger.
    func testTwoFastTapsOnAddSendOneRequest() throws {
        let friends = CountingFriends()
        let delegate = TapRecorder(friends: friends)
        let card = makeCard(relation: .none, delegate: delegate)
        var time: TimeInterval = 1000
        card.clock = { time }
        let add = try XCTUnwrap(card.view.firstLinkSubview("link.card.action") as? UIControl)
        XCTAssertEqual(card.model.card.state, .notContact)

        add.sendActions(for: .touchUpInside)
        time += 0.2
        add.sendActions(for: .touchUpInside)
        XCTAssertEqual(friends.sent, 1)
        XCTAssertEqual(delegate.performed, [.addContact], "the second half of the double tap opened the chat")
        XCTAssertEqual(card.model.card.state, .requestSent, "the card says the request went")
        XCTAssertEqual(card.model.card.actions, [.openChat])

        // A tap of its own later opens the chat; it never sends again.
        time += AirLinkCardController.settleSeconds
        add.sendActions(for: .touchUpInside)
        XCTAssertEqual(friends.sent, 1)
        XCTAssertEqual(delegate.performed, [.addContact, .openChat])
    }

    /// While the answer is awaited the button takes no tap; a refusal is said and the button comes back.
    func testTheButtonWaitsForTheAnswer() throws {
        let friends = CountingFriends()
        let delegate = TapRecorder(friends: friends)
        delegate.holds = true
        let card = makeCard(relation: .none, delegate: delegate)
        let add = try XCTUnwrap(card.view.firstLinkSubview("link.card.action") as? UIControl)

        add.sendActions(for: .touchUpInside)
        XCTAssertFalse(add.isEnabled)
        add.sendActions(for: .touchUpInside)
        add.sendActions(for: .touchUpInside)
        XCTAssertEqual(delegate.performed, [.addContact])

        delegate.answer("Too many requests")
        XCTAssertTrue(add.isEnabled)
        XCTAssertEqual(card.model.card.state, .notContact, "a refused request is not 'sent'")
        let why = try XCTUnwrap(card.view.firstLinkSubview("air.field.note") as? UILabel)
        XCTAssertEqual(why.text, "Too many requests")
    }

    /// Unblock does not add: the card turns into Add to contacts.
    func testUnblockDoesNotAdd() throws {
        let friends = CountingFriends()
        let delegate = TapRecorder(friends: friends)
        let card = makeCard(relation: .blocked, delegate: delegate)
        let button = try XCTUnwrap(card.view.firstLinkSubview("link.card.action") as? UIControl)
        button.sendActions(for: .touchUpInside)
        XCTAssertEqual(delegate.performed, [.unblock])
        XCTAssertEqual(card.model.card.state, .notContact)
        XCTAssertEqual(friends.sent, 0)
    }

    /// A second link while a card is up reuses it: one card at a time.
    func testASecondLinkReusesTheCardOnScreen() throws {
        let host = UIViewController()
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = host
        window.isHidden = false
        self.window = window
        let first = model(relation: .none)
        let card = AirLinkSheets.showCard(first, over: host, delegate: nil, animated: false)
        XCTAssertTrue((host.presentedViewController as? UINavigationController)?.viewControllers.first === card)

        // The same person with an antispam since changed (a vector of route-self-old-nospam).
        let other = try XCTUnwrap(KhandaqLink.parse("https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A303529308C0FFEE016434.82E5C5").target)
        XCTAssertNotEqual(other, first.target)
        let second = AirLinkCardModel.make(target: other, card: KhandaqLinkRoute.card(for: other, selfPublicKey: "", relation: .friend),
                                           ownName: "", localName: "Amina")
        let again = AirLinkSheets.showCard(second, over: host, delegate: nil, animated: false)
        XCTAssertTrue(again === card, "a second card was stacked")
        XCTAssertEqual(card.model, second)
        XCTAssertNil(card.presentedViewController)
        XCTAssertTrue(AirLinkSheets.sheet(over: host)?.viewControllers.first === card)
    }

    // MARK: - What VoiceOver hears of the card (APP-13 i13)

    /// KHANDAQ (APP-13 i13, docs/SPOKEN.md section 5; Android's LinkCardActivity.onAction, APP-13 a2): Add to contacts
    /// with VoiceOver's focus on it. The button takes the name Open chat under the focus, which VoiceOver does not
    /// read: it is said again where the focus stands, by a layout change that names the button, then "Request sent,
    /// waiting for a reply.", once, after what VoiceOver says of it. Both changed in silence.
    func testAddSaysOpenChatWhereTheFocusStoodThenThatTheRequestWent() throws {
        let reader = listenToTheCard()
        let delegate = TapRecorder(friends: CountingFriends())
        let card = makeCard(relation: .none, delegate: delegate)
        let add = try XCTUnwrap(card.view.firstLinkSubview("link.card.action") as? UIControl)
        reader.focused = add
        add.sendActions(for: .touchUpInside)
        XCTAssertEqual(card.model.card.state, .requestSent)
        XCTAssertEqual(add.accessibilityLabel, String(localized: "link_card_open_chat"))
        XCTAssertEqual(reader.log, ["focus link.card.action",
                                    "said queued: " + String(localized: "link_card_status_request_sent")])
    }

    /// The same with VoiceOver's focus elsewhere: it stays where it stood, and the line of the relation still says
    /// that the request went, after what VoiceOver says.
    func testWithTheFocusElsewhereTheCardStillSaysTheRequestWent() throws {
        let reader = listenToTheCard()
        let delegate = TapRecorder(friends: CountingFriends())
        let card = makeCard(relation: .none, delegate: delegate)
        let add = try XCTUnwrap(card.view.firstLinkSubview("link.card.action") as? UIControl)
        reader.focused = try XCTUnwrap(card.view.firstLinkSubview("link.card.name"))
        add.sendActions(for: .touchUpInside)
        XCTAssertEqual(add.accessibilityLabel, String(localized: "link_card_open_chat"))
        XCTAssertEqual(reader.log, ["said queued: " + String(localized: "link_card_status_request_sent")])
    }

    /// Unblock with VoiceOver's focus on it: the button, which takes the name Add to contacts, is said again there; the
    /// line of the relation goes, and nothing more is said.
    func testUnblockSaysAddToContactsWhereTheFocusStood() throws {
        let reader = listenToTheCard()
        let delegate = TapRecorder(friends: CountingFriends())
        let card = makeCard(relation: .blocked, delegate: delegate)
        let button = try XCTUnwrap(card.view.firstLinkSubview("link.card.action") as? UIControl)
        reader.focused = button
        button.sendActions(for: .touchUpInside)
        XCTAssertEqual(button.accessibilityLabel, String(localized: "link_card_add"))
        XCTAssertEqual(reader.log, ["focus link.card.action"])
    }

    /// A request refused: nothing of the card changes but the note under the button, which says its own words
    /// (AirFieldNote); the card moves no focus and says nothing.
    func testARefusedRequestTellsNothingOfTheCard() throws {
        let reader = listenToTheCard()
        let delegate = TapRecorder(friends: CountingFriends())
        delegate.holds = true
        let card = makeCard(relation: .none, delegate: delegate)
        let add = try XCTUnwrap(card.view.firstLinkSubview("link.card.action") as? UIControl)
        reader.focused = add
        add.sendActions(for: .touchUpInside)
        delegate.answer("Too many requests")
        XCTAssertEqual(add.accessibilityLabel, String(localized: "link_card_add"))
        XCTAssertEqual(reader.log, [])
    }

    /// KHANDAQ (APP-13 i16, docs/SPOKEN.md section 4; Android's LinkCardActivity.renderCard, APP-13 a2): Show the whole
    /// ID with VoiceOver's focus on it. The ID shows under the button, which takes the name Hide the ID under the
    /// focus, which VoiceOver does not read: it is said again where the focus stands, by a layout change that names
    /// the button, as Android's card drawn anew gives TalkBack's focus to Hide the ID. Hide the ID does the same back,
    /// and nothing else is said: the ID is read where it shows. Both changed in silence.
    func testShowTheIdSaysHideTheIdWhereTheFocusStoodAndBack() throws {
        let reader = listenToTheCard()
        let card = makeCard(relation: .friend, delegate: TapRecorder(friends: CountingFriends()))
        let toggle = try XCTUnwrap(card.view.firstLinkSubview("link.card.showId") as? UIControl)
        let id = try XCTUnwrap(card.view.firstLinkSubview("link.card.id"))
        XCTAssertTrue(id.isHidden)
        XCTAssertEqual(toggle.accessibilityLabel, String(localized: "link_card_show_id"))
        reader.focused = toggle
        toggle.sendActions(for: .touchUpInside)
        XCTAssertFalse(id.isHidden, "the ID did not show")
        XCTAssertEqual(toggle.accessibilityLabel, String(localized: "link_card_hide_id"))
        XCTAssertEqual(reader.log, ["focus link.card.showId"])
        toggle.sendActions(for: .touchUpInside)
        XCTAssertTrue(id.isHidden, "the ID did not hide")
        XCTAssertEqual(toggle.accessibilityLabel, String(localized: "link_card_show_id"))
        XCTAssertEqual(reader.log, ["focus link.card.showId", "focus link.card.showId"])
    }

    /// The same with VoiceOver's focus elsewhere, or nowhere, as a finger, Switch Control or a keyboard presses the
    /// button: the focus stays where it stood and nothing is said; the ID still shows and hides, the name with it.
    func testShowTheIdWithTheFocusElsewhereMovesNoFocus() throws {
        let reader = listenToTheCard()
        let card = makeCard(relation: .friend, delegate: TapRecorder(friends: CountingFriends()))
        let toggle = try XCTUnwrap(card.view.firstLinkSubview("link.card.showId") as? UIControl)
        let id = try XCTUnwrap(card.view.firstLinkSubview("link.card.id"))
        let name = try XCTUnwrap(card.view.firstLinkSubview("link.card.name"))
        reader.focused = name
        toggle.sendActions(for: .touchUpInside)
        XCTAssertFalse(id.isHidden, "the ID did not show")
        XCTAssertEqual(toggle.accessibilityLabel, String(localized: "link_card_hide_id"))
        reader.focused = nil
        toggle.sendActions(for: .touchUpInside)
        XCTAssertTrue(id.isHidden, "the ID did not hide")
        XCTAssertEqual(toggle.accessibilityLabel, String(localized: "link_card_show_id"))
        XCTAssertEqual(reader.log, [])
    }

    // MARK: - The entry points (§7, §13)

    func testTheRouterTakesOurSchemesAndHttpsOnly() throws {
        for link in ["https://khandaq.org/u#1.x", "https://evil.example/", "tox:abc", "khandaq://u/1.x", "khandaq:group:ab",
                     "khandaq://group/ab", "khandaq://add?id=ab"] {
            XCTAssertTrue(KhandaqLinkRouter.claims(try XCTUnwrap(URL(string: link))), link)
        }
        for link in ["khandaq://share", "khandaq://SHARE?x=1", "khandaq://qa/net_notice", "file:///tmp/a.tox", "http://khandaq.org/u"] {
            XCTAssertFalse(KhandaqLinkRouter.claims(try XCTUnwrap(URL(string: link))), link)
        }
    }

    /// A Universal Link comes as a browsing activity: on a cold start among the scene's activities, on a warm one by
    /// itself (scene(_:continue:)).
    func testAUniversalLinkIsReadFromItsActivity() throws {
        let web = NSUserActivity(activityType: NSUserActivityTypeBrowsingWeb)
        web.webpageURL = URL(string: KhandaqLinkRouterTests.personLink)
        let other = NSUserActivity(activityType: "org.khandaq.messenger.handoff")
        other.webpageURL = URL(string: "https://example.com/")
        XCTAssertEqual(KhandaqLinkRouter.webpageURL(in: [other, web]), web.webpageURL)
        XCTAssertNil(KhandaqLinkRouter.webpageURL(in: [other]))
        XCTAssertNil(KhandaqLinkRouter.webpageURL(in: Set<NSUserActivity>()))
        // What reaches the router is the link as it came, the fragment with it.
        XCTAssertEqual(KhandaqLink.parse(try XCTUnwrap(web.webpageURL).absoluteString).target?.canonical, KhandaqLinkRouterTests.personLink)
    }

    /// iOS hands Khandaq a tox: or khandaq: link only when the app says it takes them; khandaq.org is an associated
    /// domain of the app, and of nothing else.
    func testTheAppTakesItsSchemesAndItsDomain() throws {
        let types = Bundle.main.object(forInfoDictionaryKey: "CFBundleURLTypes") as? [[String: Any]] ?? []
        let schemes = types.flatMap { $0["CFBundleURLSchemes"] as? [String] ?? [] }
        XCTAssertTrue(schemes.contains("tox"), "\(schemes)")
        XCTAssertTrue(schemes.contains("khandaq"), "\(schemes)")

        let project = URL(fileURLWithPath: #file).deletingLastPathComponent().deletingLastPathComponent()
        let app = project.appendingPathComponent("Antidote/Antidote.entitlements")
        guard FileManager.default.fileExists(atPath: app.path) else {
            throw XCTSkip("the sources are not reachable from here")
        }
        let entitlements = try XCTUnwrap(NSDictionary(contentsOf: app) as? [String: Any])
        XCTAssertEqual(entitlements["com.apple.developer.associated-domains"] as? [String], ["applinks:khandaq.org"])
        for extensionFile in ["pushextension/pushextension.entitlements", "shareextension/shareextension.entitlements"] {
            let other = try XCTUnwrap(NSDictionary(contentsOf: project.appendingPathComponent(extensionFile)) as? [String: Any])
            XCTAssertNil(other["com.apple.developer.associated-domains"], extensionFile)
        }
    }

    func testGroupKeysComeFromEveryFormOfAGroupLink() {
        let key = KhandaqLinkRouterTests.groupKey
        for text in [KhandaqLinkRouterTests.groupLink, "khandaq:group:" + key.lowercased(), "khandaq://group/" + key + "/",
                     "tox:" + key, "Join us: " + KhandaqLinkRouterTests.groupLink + ".", key.lowercased(), "C28C E59C\n" + key.dropFirst(8)] {
            XCTAssertEqual(GroupJoinHelper.normalizedGroupChatIdHex(from: text), key, text)
        }
        // A person's link is no group, and a damaged group link gives no key.
        XCTAssertNil(GroupJoinHelper.normalizedGroupChatIdHex(from: KhandaqLinkRouterTests.personLink))
        XCTAssertNil(GroupJoinHelper.normalizedGroupChatIdHex(from: "https://khandaq.org/g#1." + key))
        XCTAssertNil(GroupJoinHelper.normalizedGroupChatIdHex(from: "hello"))
    }

    // MARK: - Paste on the last page of first launch (§9.2)

    /// iOS 15: the button reads the clipboard in its action, and only then. An empty clipboard is nothing to paste, not
    /// a text without a link (CNT-01, 26.12.2026).
    func testTheClipboardIsReadOnlyOnATap() {
        var reads = 0
        var clipboard: String? = "Add me: " + KhandaqLinkRouterTests.personLink
        let paste = AirInvitePasteView(usesPasteControl: false, readPasteboard: {
            reads += 1
            return clipboard
        })
        var found: [String] = []
        paste.onLink = { found.append($0) }
        let host = hostInWindow(paste)
        host.view.layoutIfNeeded()
        XCTAssertEqual(reads, 0, "the clipboard was read without a tap")

        let button = paste.control as? UIControl
        button?.sendActions(for: .touchUpInside)
        XCTAssertEqual(reads, 1)
        XCTAssertEqual(found, [KhandaqLinkRouterTests.personLink])

        clipboard = "https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127"
        paste.pasteButtonTapped()
        XCTAssertEqual(reads, 2)
        XCTAssertEqual(found.count, 1)
        XCTAssertEqual(noteText(paste), String(localized: "link_error_damaged"))

        clipboard = nil
        paste.pasteButtonTapped()
        XCTAssertEqual(noteText(paste), String(localized: "air_first_invite_note"), "an empty clipboard refused")
        clipboard = "https://khandaq.org/u#2." + KhandaqLinkRouterTests.isa + ".999FAA"
        paste.pasteButtonTapped()
        XCTAssertEqual(noteText(paste), String(localized: "link_error_update"))
    }

    /// iOS 16 and later: the system's Paste control; the app itself never reads the clipboard.
    func testThePasteControlHandsOverTheTextAfterItsTap() throws {
        guard #available(iOS 16.0, *) else {
            throw XCTSkip("UIPasteControl is iOS 16 and later")
        }
        var reads = 0
        let paste = AirInvitePasteView(usesPasteControl: true, readPasteboard: {
            reads += 1
            return nil
        })
        let control = try XCTUnwrap(paste.control as? UIPasteControl)
        XCTAssertTrue(control.target === paste)
        XCTAssertNotNil(paste.pasteConfiguration)
        _ = hostInWindow(paste)

        let found = expectation(description: "the link pasted")
        paste.onLink = { link in
            XCTAssertEqual(link, KhandaqLinkRouterTests.groupLink)
            found.fulfill()
        }
        paste.paste(itemProviders: [NSItemProvider(object: ("«" + KhandaqLinkRouterTests.groupLink + "»") as NSString)])
        wait(for: [found], timeout: 5)
        XCTAssertEqual(reads, 0)
    }

    /// KHANDAQ (CNT-01, 26.12.2026; Android AirFirstLaunchActivity.pasteInvitation): Paste with nothing to paste, no
    /// text or spaces only, says again what to paste, in the ordinary colour and aloud each time, with no error and
    /// nothing kept; after a text with no link, the error gives way to it.
    func testNothingToPasteSaysWhatToPasteWithNoError() {
        let heard = listenToTheNote()
        var clipboard: String?
        let paste = AirInvitePasteView(usesPasteControl: false, readPasteboard: { clipboard })
        var found: [String] = []
        paste.onLink = { found.append($0) }
        _ = hostInWindow(paste)
        let hint = String(localized: "air_first_invite_note")
        let notKhandaq = String(localized: "link_error_not_khandaq")
        for nothing in [nil, "", " \n\t "] as [String?] {
            clipboard = nothing
            paste.pasteButtonTapped()
            XCTAssertEqual(noteText(paste), hint, String(describing: nothing))
            XCTAssertEqual(noteColor(paste), KQColor.ink2, String(describing: nothing))
        }
        XCTAssertEqual(heard(), [hint, hint, hint], "nothing to paste was not said each time")
        clipboard = "Hello"
        paste.pasteButtonTapped()
        XCTAssertEqual(noteText(paste), notKhandaq)
        clipboard = nil
        paste.pasteButtonTapped()
        XCTAssertEqual(noteText(paste), hint, "the error stayed")
        XCTAssertEqual(noteColor(paste), KQColor.ink2)
        XCTAssertEqual(heard(), [hint, hint, hint, notKhandaq, hint])
        XCTAssertEqual(found, [], "nothing to paste was kept")
    }

    /// KHANDAQ (CNT-01, 26.12.2026; Android AirFirstLaunchActivity.pasteInvitation): a link found goes on, and the line
    /// says again what to paste, in the ordinary colour and aloud, at each paste, as Android says it.
    func testALinkFoundSaysWhatToPaste() {
        let heard = listenToTheNote()
        let paste = AirInvitePasteView(usesPasteControl: false, readPasteboard: { "Add me: " + KhandaqLinkRouterTests.personLink })
        var found: [String] = []
        paste.onLink = { found.append($0) }
        _ = hostInWindow(paste)
        let hint = String(localized: "air_first_invite_note")
        paste.pasteButtonTapped()
        XCTAssertEqual(found, [KhandaqLinkRouterTests.personLink])
        XCTAssertEqual(noteText(paste), hint)
        XCTAssertEqual(noteColor(paste), KQColor.ink2)
        XCTAssertEqual(heard(), [hint], "the link found was not said")
        paste.pasteButtonTapped()
        XCTAssertEqual(found, [KhandaqLinkRouterTests.personLink, KhandaqLinkRouterTests.personLink])
        XCTAssertEqual(heard(), [hint, hint], "the same link again was not said again")
    }

    /// The link's tap brings Paste and the line of what to paste in the hint's colour, without a word: VoiceOver goes
    /// on to Paste (CNT-01).
    func testTheLinksTapBringsTheLineWithoutAWord() {
        let heard = listenToTheNote()
        let paste = AirInvitePasteView(usesPasteControl: false, collapsed: true, readPasteboard: { nil })
        _ = hostInWindow(paste)
        paste.openTapped()
        XCTAssertEqual(noteText(paste), String(localized: "air_first_invite_note"))
        XCTAssertEqual(noteColor(paste), KQColor.ink3)
        XCTAssertEqual(heard(), [], "the link's tap said the line")
    }

    /// The pasted link waits in the router while there is no profile, and opens once there is.
    func testAPastedInvitationOpensAfterTheProfileIsUp() {
        app = .noProfile
        let paste = AirInvitePasteView(usesPasteControl: false, readPasteboard: { KhandaqLinkRouterTests.personLink })
        paste.onLink = { [weak self] in self?.router.receive($0) }
        paste.pasteButtonTapped()
        XCTAssertTrue(session.shown.isEmpty)
        app = .ready
        router.deliverPending()
        XCTAssertEqual(session.shown.map { $0.target.canonical }, [KhandaqLinkRouterTests.personLink])
    }

    /// KHANDAQ (redesign v2, C01; main 17.12): the ID page shows the profile's link and no invitation any more; the
    /// invitation is the first page's link under Move a profile: its tap brings the paste, and the link pasted goes on.
    func testTheIdStepShowsTheLinkAndTheFirstPageTheInvitation() throws {
        let link = KhandaqLink.ownLink(address: KhandaqLinkRouterTests.isa, name: "Isa")
        XCTAssertEqual(link, KhandaqLink.parse(link).target?.canonical)
        let controller = AirIdReadyController(address: KhandaqLinkRouterTests.isa, link: link)
        controller.loadViewIfNeeded()
        let qr = try XCTUnwrap(controller.view.firstLinkSubview("air.you.qr") as? AirQRView)
        XCTAssertEqual(qr.text, link)
        XCTAssertNil(controller.view.firstLinkSubview("air.first.invite"), "the ID page still asks for an invitation")

        let first = AirFirstNameController()
        var invitations: [String] = []
        first.onInvitation = { invitations.append($0) }
        first.loadViewIfNeeded()
        XCTAssertNotNil(first.view.firstLinkSubview("air.first.invite"))
        let open = try XCTUnwrap(first.invitePaste.openLink)
        XCTAssertEqual(open.accessibilityLabel, String(localized: "air_first_invite_title"))
        let move = try XCTUnwrap(first.view.firstLinkSubview("air.first.move"))
        first.view.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        first.view.layoutIfNeeded()
        XCTAssertGreaterThan(open.convert(open.bounds, to: first.view).minY, move.convert(move.bounds, to: first.view).maxY,
                             "the invitation is not under Move a profile")
        XCTAssertTrue(first.invitePaste.control.superview?.isHidden ?? false, "the paste shows before the link's tap")
        first.invitePaste.openTapped()
        XCTAssertFalse(first.invitePaste.control.superview?.isHidden ?? true)
        first.invitePaste.handle(KhandaqLinkRouterTests.groupLink)
        XCTAssertEqual(invitations, [KhandaqLinkRouterTests.groupLink])
    }

    // MARK: - Strings

    func testEveryStringOfLinksIsInTheFourLanguages() throws {
        let keys = ["air_you_share", "air_you_copy_link", "air_you_link_copied", "air_you_reset_link", "air_you_reset_link_title",
                    "air_you_reset_link_message", "air_you_reset_link_action", "air_you_reset_link_done", "link_share_text_format",
                    "link_error_damaged", "link_error_update", "link_error_not_khandaq", "link_error_enter_id",
                    "link_error_update_action", "link_card_title", "link_card_name_from_link",
                    "link_card_status_self", "link_card_status_blocked", "link_card_status_request_sent",
                    "link_card_status_request_received", "link_card_unblock", "link_card_send_message", "link_card_open_chat",
                    "link_card_accept", "link_card_add", "link_card_show_id", "link_card_hide_id", "air_first_invite_title",
                    "air_first_invite_paste", "air_first_invite_note"]
        for language in AppLanguage.supportedCodes {
            let path = try XCTUnwrap(Bundle.main.path(forResource: "Localizable", ofType: "strings", inDirectory: nil, forLocalization: language))
            let table = try XCTUnwrap(NSDictionary(contentsOfFile: path) as? [String: String])
            for key in keys {
                XCTAssertFalse((table[key] ?? "").isEmpty, "\(language): \(key)")
            }
            XCTAssertEqual(table["link_share_text_format"]?.components(separatedBy: "%@").count, 2, language)
            // The invitation page names this screen word for word ("paste the link on the screen «Have an invitation
            // link?»"), and so does docs/LINKS.md §9.2.
            let pageWords = ["en": "Have an invitation link?", "ru": "Есть ссылка-приглашение?"]
            if let words = pageWords[language] {
                XCTAssertEqual(table["air_first_invite_title"], words, language)
            }
        }
    }

    // MARK: - Helpers

    private func makeRouter() -> KhandaqLinkRouter {
        let router = KhandaqLinkRouter(store: KhandaqPendingLinkStore(defaults: defaults))
        router.appState = { [unowned self] in self.app }
        router.session = { [unowned self] in self.session }
        router.now = { [unowned self] in self.clock }
        return router
    }

    private func resetWorld() {
        router.store.clear()
        session.shown.removeAll()
        session.errors.removeAll()
    }

    private func model(relation: KhandaqLinkRoute.Relation) -> AirLinkCardModel {
        let target = KhandaqLink.parse(KhandaqLinkRouterTests.personLink).target!
        let card = KhandaqLinkRoute.card(for: target, selfPublicKey: KhandaqLinkRouterTests.ownKey, relation: relation)
        return AirLinkCardModel.make(target: target, card: card, ownName: "", localName: "")
    }

    /// A screen reader the card tells where its focus goes and what it says, its focus nowhere yet; the card's and the
    /// lock gate's own ways to VoiceOver come back after the test.
    private func listenToTheCard() -> CardReader {
        let reader = CardReader()
        let post = AirLinkCardController.post
        let isFocused = AirLinkCardController.isFocused
        let gatePost = SpokenGate.post
        AirLinkCardController.post = { reader.hear($0, $1) }
        AirLinkCardController.isFocused = { $0 === reader.focused }
        SpokenGate.post = { reader.hear($0, $1) }
        addTeardownBlock {
            AirLinkCardController.post = post
            AirLinkCardController.isFocused = isFocused
            SpokenGate.post = gatePost
        }
        return reader
    }

    private func makeCard(relation: KhandaqLinkRoute.Relation, delegate: TapRecorder) -> AirLinkCardController {
        let card = AirLinkCardController(model: model(relation: relation))
        card.delegate = delegate
        _ = hostInWindow(controller: card)
        return card
    }

    @discardableResult
    private func hostInWindow(_ view: UIView) -> UIViewController {
        let controller = UIViewController()
        controller.view.addSubview(view)
        view.frame = CGRect(x: 16, y: 80, width: 358, height: 200)
        return hostInWindow(controller: controller)
    }

    @discardableResult
    private func hostInWindow(controller: UIViewController) -> UIViewController {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        self.window = window
        return controller
    }

    private func noteText(_ paste: AirInvitePasteView) -> String? {
        return (paste.note.firstLinkSubview("air.field.note") as? UILabel)?.text
    }

    private func noteColor(_ paste: AirInvitePasteView) -> UIColor? {
        return (paste.note.firstLinkSubview("air.field.note") as? UILabel)?.textColor
    }

    /// What the notes tell VoiceOver from now to the end of the test, in order, each said as it comes (Reduce Motion:
    /// no fade to wait for); AirFieldNote's hooks are put back after the test.
    private func listenToTheNote() -> () -> [String] {
        var heard: [String] = []
        let postBefore = AirFieldNote.post
        let reduceBefore = AirFieldNote.reduceMotion
        AirFieldNote.post = { notification, argument in
            guard notification == UIAccessibilityAnnouncementNotification else {
                return
            }
            heard.append((argument as? NSAttributedString)?.string ?? (argument as? String) ?? String(describing: argument))
        }
        AirFieldNote.reduceMotion = { true }
        addTeardownBlock {
            AirFieldNote.post = postBefore
            AirFieldNote.reduceMotion = reduceBefore
        }
        return { heard }
    }
}

/// The open profile as the router sees it: what it was asked to show, and what it did by itself (nothing).
private final class FakeLinkSession: KhandaqLinkSession {
    var ownKey: String
    var relation = KhandaqLinkRoute.Relation.none
    var shown: [(card: KhandaqLinkRoute.Card, target: KhandaqLink.Target)] = []
    var errors: [(message: KhandaqLink.Message, refusal: KhandaqLink.Refusal)] = []

    init(ownKey: String) {
        self.ownKey = ownKey
    }

    var linkOwnPublicKey: String {
        return ownKey
    }

    func linkRelation(of target: KhandaqLink.Target) -> KhandaqLinkRoute.Relation {
        return relation
    }

    func showLinkCard(_ card: KhandaqLinkRoute.Card, target: KhandaqLink.Target) {
        shown.append((card, target))
    }

    func showLinkError(_ message: KhandaqLink.Message, refusal: KhandaqLink.Refusal) {
        errors.append((message, refusal))
    }
}

/// toxcore's friends, counting the requests that go. The protocol has no resend: a card cannot reach it.
private final class CountingFriends: OCTSubmanagerFriendsMock {
    var sent = 0

    override func sendFriendRequest(toAddress address: String!, message: String!) throws {
        sent += 1
    }
}

/// The session's side of a card: does what was tapped through the same path as the app, and records it. Its list of
/// friends lags, as Realm's does behind toxcore: a request just sent is not in it yet, and only an unblock shows.
private final class TapRecorder: AirLinkCardDelegate {
    let friends: CountingFriends
    var performed: [KhandaqLinkRoute.Action] = []
    var relation = KhandaqLinkRoute.Relation.none
    /// Keeps the answer back, as a slow toxcore would.
    var holds = false
    private var pending: ((String?) -> Void)?

    init(friends: CountingFriends) {
        self.friends = friends
    }

    func linkCardModel(for target: KhandaqLink.Target, relation: KhandaqLinkRoute.Relation?) -> AirLinkCardModel {
        let card = KhandaqLinkRoute.card(for: target, selfPublicKey: "", relation: relation ?? self.relation)
        return AirLinkCardModel.make(target: target, card: card, ownName: "", localName: "")
    }

    func linkCard(_ card: AirLinkCardController, perform action: KhandaqLinkRoute.Action, done: @escaping (String?) -> Void) {
        performed.append(action)
        if holds {
            pending = done
            return
        }
        if action == .addContact {
            done(AirContactRequest.send(toAddress: card.model.target.ident, message: AirContactRequest.message(typed: ""), friends: friends))
            return
        }
        done(nil)
    }

    func linkCardClose(_ card: AirLinkCardController) {
    }

    func answer(_ refusal: String?) {
        let done = pending
        pending = nil
        done?(refusal)
    }
}

/// KHANDAQ (APP-13 i13): what a card tells a screen reader, in order: each layout change, by the identifier of the
/// element it names, and each announcement, with whether its words wait for what is said before them.
private final class CardReader {
    /// The view a screen reader's focus stands on; nil for nowhere.
    var focused: UIView?
    private(set) var log: [String] = []

    func hear(_ notification: UIAccessibilityNotifications, _ argument: Any?) {
        if notification == UIAccessibilityLayoutChangedNotification {
            let element = argument as? UIView
            log.append("focus " + (element?.accessibilityIdentifier ?? String(describing: argument)))
            focused = element
        }
        else if notification == UIAccessibilityAnnouncementNotification {
            if let words = argument as? String {
                log.append("said at once: " + words)
            }
            else if let words = argument as? NSAttributedString {
                let queued = words.isEqual(to: TheirVideosAskedFor.queued(words.string))
                log.append((queued ? "said queued: " : "said with other attributes: ") + words.string)
            }
            else {
                log.append("said: \(String(describing: argument))")
            }
        }
        else {
            log.append("\(notification): \(String(describing: argument))")
        }
    }
}

private extension UIView {
    func firstLinkSubview(_ identifier: String) -> UIView? {
        if accessibilityIdentifier == identifier {
            return self
        }
        for view in subviews {
            if let found = view.firstLinkSubview(identifier) {
                return found
            }
        }
        return nil
    }
}
