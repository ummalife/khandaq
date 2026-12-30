// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 KHANDAQ (task 10, power P5): the pace of tox_iterate. In front it is toxcore's own (tox_iteration_interval). In the
 background with no call and no file transfer it is the idle one, 200 ms, but toxcore's own for 30 s after any event
 the core reports (PWR-01, 16.12.2026; until the next wake before).
 */
final class IdleIterationTests: XCTestCase {
    func testInFrontTheCorePaceStands() {
        XCTAssertEqual(OCTToxIterationIntervalMs(50, false, false), 50)
        XCTAssertEqual(OCTToxIterationIntervalMs(1, false, false), 1, "a file transfer asks toxcore for 1 ms")
        XCTAssertEqual(OCTToxIterationIntervalMs(50, false, true), 50)
    }

    func testIdleInTheBackgroundTheCoreRunsEvery200Ms() {
        XCTAssertEqual(kOCTToxIdleIterationIntervalMs, 200)
        XCTAssertEqual(OCTToxIterationIntervalMs(50, true, false), 200)
        XCTAssertEqual(OCTToxIterationIntervalMs(0, true, false), 200)
    }

    /// The idle gap and the leeway the timer gives it stay below 250 ms (PWR-01, 16.12.2026): the receipt of a text
    /// read at the idle pace goes at once only then, and the onion paths through us stay short.
    func testTheIdleGapWithTheLeewayOfTheTimerStaysBelow250Ms() {
        let idleNs = UInt64(kOCTToxIdleIterationIntervalMs) * NSEC_PER_MSEC
        let gapNs = idleNs + OCTToxTimerLeewayNs(idleNs)
        XCTAssertLessThan(gapNs, 250 * NSEC_PER_MSEC,
                          "The idle gap with the timer's leeway must stay below 250 ms. toxcore acknowledges a "
                          + "packet at once only when it counts more than CRYPTO_PACKET_MIN_RATE (4 packets a second) "
                          + "over the time between two runs of tox_iterate, and one packet in 250 ms is 4.0, so the "
                          + "sender's receipt would wait up to a second; and each Khandaq node on an onion path adds "
                          + "its gap to a trip toxcore gives 4 s (ONION_PATH_FIRST_TIMEOUT). It is "
                          + "\(gapNs / NSEC_PER_MSEC) ms.")
    }

    func testTheTimerGivesTheSystemAFifthOfTheGap() {
        XCTAssertEqual(OCTToxTimerLeewayNs(200 * NSEC_PER_MSEC), 40 * NSEC_PER_MSEC)
        XCTAssertEqual(OCTToxTimerLeewayNs(50 * NSEC_PER_MSEC), 10 * NSEC_PER_MSEC)
    }

    func testAnEventOfTheCoreBringsToxcoresPaceBackAtOnce() {
        XCTAssertEqual(OCTToxIterationIntervalMs(50, true, true), 50)
        XCTAssertEqual(OCTToxIterationIntervalMs(1, true, true), 1)
    }

    /// An event of the core holds toxcore's pace 30 s, as on Android (PWR-01, 16.12.2026); 0 is no event yet.
    func testAnEventOfTheCoreHoldsToxcoresPaceThirtySeconds() {
        XCTAssertEqual(kOCTToxEventHoldMs, 30_000)
        let at: UInt64 = 1_000 * NSEC_PER_SEC
        XCTAssertFalse(OCTToxEventHolds(0, at), "no event yet")
        XCTAssertTrue(OCTToxEventHolds(at, at))
        XCTAssertTrue(OCTToxEventHolds(at, at + 30 * NSEC_PER_SEC - 1))
        XCTAssertFalse(OCTToxEventHolds(at, at + 30 * NSEC_PER_SEC))
        XCTAssertTrue(OCTToxEventHolds(at, at - 1), "a clock that went back holds")
    }

    func testALongerIntervalOfToxcoreStands() {
        XCTAssertEqual(OCTToxIterationIntervalMs(250, true, false), 250)
    }

    func testOnlyTheBackgroundWithNoCallAndNoFileTransferIsIdle() {
        XCTAssertTrue(IdleIterationPolicy.allowed(inBackground: true, callActive: false, fileTransferActive: false))
        XCTAssertFalse(IdleIterationPolicy.allowed(inBackground: false, callActive: false, fileTransferActive: false),
                       "in front")
        XCTAssertFalse(IdleIterationPolicy.allowed(inBackground: true, callActive: true, fileTransferActive: false),
                       "a call, ringing included")
        XCTAssertFalse(IdleIterationPolicy.allowed(inBackground: true, callActive: false, fileTransferActive: true),
                       "a file transfer, either way")
    }

    /// PWR-01 (inbox #87, 16.12.2026): the chat list alone on the screen: shown, nothing over it, no chat beside it,
    /// in front.
    func testTheChatListAloneOnTheScreenIsIdle() {
        XCTAssertTrue(IdleIterationPolicy.onlyTheList(inBackground: false, listShown: true, chatsShown: 0,
                                                      presented: false))
        XCTAssertFalse(IdleIterationPolicy.onlyTheList(inBackground: false, listShown: false, chatsShown: 0,
                                                       presented: false), "a chat over it, another screen or tab")
        XCTAssertFalse(IdleIterationPolicy.onlyTheList(inBackground: false, listShown: true, chatsShown: 1,
                                                       presented: false), "a chat's screen shown")
        XCTAssertFalse(IdleIterationPolicy.onlyTheList(inBackground: false, listShown: true, chatsShown: 0,
                                                       presented: true), "a sheet, an alert or a call over it")
        XCTAssertFalse(IdleIterationPolicy.onlyTheList(inBackground: true, listShown: true, chatsShown: 0,
                                                       presented: false), "the list in the background")
    }

    /// The list alone takes the idle pace with no call and no file, the list's first 30 s held; any other screen is
    /// toxcore's pace; the background is as before.
    func testTheListAloneTakesTheIdlePaceAfterAHoldAndOtherScreensNever() {
        typealias P = IdleIterationPolicy.Pace
        let none = { false }
        let some = { true }
        func pace(inBackground: Bool = false, listShown: Bool = true, chatsShown: Int = 0, presented: Bool = false,
                  was: Bool = false, call: @escaping () -> Bool = { false },
                  file: @escaping () -> Bool = { false }) -> P {
            return IdleIterationPolicy.pace(inBackground: inBackground, listShown: listShown, chatsShown: chatsShown,
                                            presented: presented, wasOnlyTheList: was, callActive: call,
                                            fileTransferActive: file)
        }
        XCTAssertEqual(pace(), P(allowed: true, holdFirst: true, onlyTheList: true), "back on the list: held first")
        XCTAssertEqual(pace(was: true), P(allowed: true, holdFirst: false, onlyTheList: true), "it stays: no new hold")
        XCTAssertEqual(pace(listShown: false, was: true), P(allowed: false, holdFirst: false, onlyTheList: false),
                       "a chat or another screen")
        XCTAssertEqual(pace(presented: true, was: true), P(allowed: false, holdFirst: false, onlyTheList: false),
                       "a sheet over the list")
        XCTAssertEqual(pace(chatsShown: 1), P(allowed: false, holdFirst: false, onlyTheList: false), "a chat beside it")
        XCTAssertEqual(pace(was: true, call: some), P(allowed: false, holdFirst: false, onlyTheList: true), "a call")
        XCTAssertEqual(pace(was: true, file: some), P(allowed: false, holdFirst: false, onlyTheList: true), "a file")
        XCTAssertEqual(pace(inBackground: true, was: true), P(allowed: true, holdFirst: false, onlyTheList: false),
                       "the background")
        XCTAssertEqual(pace(inBackground: true, call: some), P(allowed: false, holdFirst: false, onlyTheList: false))
        XCTAssertEqual(pace(listShown: false, call: none, file: none).allowed, false, "in front away from the list")
        XCTAssertTrue(IdleIterationPolicy.allowed(inBackground: false, onlyTheList: true, callActive: false,
                                                  fileTransferActive: false))
        XCTAssertEqual(IdleIterationPolicy.reapplySeconds, 30)
    }

    /// The screens tell the pace what they show: the list as it appears and goes, with its check once a second, and
    /// each chat's screen with its notifications; apply holds before it lets the pace go idle.
    func testTheScreensTellThePaceWhatTheyShow() throws {
        let list = try Self.source("Antidote/ChatListController.swift")
        let appeared = try XCTUnwrap(Self.body(of: "override func viewDidAppear(_ animated: Bool) {", in: list))
        XCTAssertTrue(appeared.contains("IdleIterationPolicy.listShown(self, true)"))
        XCTAssertTrue(appeared.contains("paceCheck = ForegroundTimer(interval: 1) {\n"
                                        + "            IdleIterationPolicy.screensChanged()\n        }"))
        let goes = try XCTUnwrap(Self.body(of: "override func viewWillDisappear(_ animated: Bool) {", in: list))
        XCTAssertTrue(goes.contains("paceCheck = nil\n        IdleIterationPolicy.listShown(self, false)"))

        // Every chat that holds its notifications back tells the pace on the next line, and as it goes.
        let session = try Self.source("Antidote/ActiveSessionCoordinator.swift").components(separatedBy: "\n")
        for (shown, said) in [("banNotificationsForChat", "true"), ("unbanNotificationsForChat", "false")] {
            var told = 0
            for (index, line) in session.enumerated() where line.contains("notificationCoordinator.\(shown)(") {
                XCTAssertTrue(session[index + 1].contains("IdleIterationPolicy.chatShown(")
                              && session[index + 1].hasSuffix(", \(said))"), "after line \(index + 1): \(line)")
                told += 1
            }
            XCTAssertEqual(told, 3, "the chats of the list, of a group's and of a person's screen")
        }
        let whole = session.joined(separator: "\n")
        for hook in ["func callCoordinatorDidStartCall(_ coordinator: CallCoordinator) {",
                     "func callCoordinatorDidFinishCall(_ coordinator: CallCoordinator) {"] {
            let body = try XCTUnwrap(Self.body(of: hook, in: whole), hook)
            XCTAssertTrue(body.contains("IdleIterationPolicy.screensChanged(force: true)"),
                          "a call sets the pace: \(hook)")
        }

        let power = try Self.source("Antidote/BackgroundPower.swift")
        let apply = try XCTUnwrap(Self.body(of: "static func apply(to manager: OCTManager, inBackground: Bool) {",
                                            in: power))
        let hold = try XCTUnwrap(apply.range(of: "if pace.holdFirst {\n            manager.holdToxcorePace()\n"))
        XCTAssertTrue(apply.contains("wasOnlyTheList: wasOnlyTheList && sameManager"),
                      "another manager (a new profile, a restart of the core) holds first again")
        let idle = try XCTUnwrap(apply.range(of: "manager.setIdleIteration(allowed: pace.allowed)"))
        XCTAssertLessThan(hold.lowerBound, idle.lowerBound, "the hold comes before the idle pace is allowed")

        XCTAssertFalse(ChatPrivateController.isSubclass(of: ChatListController.self))
        XCTAssertFalse(ChatGroupController.isSubclass(of: ChatListController.self))
    }

    /// An iPad (step 3b): its list tells the pace as the phone's does, and the chats on the screen count a chat open
    /// beside it in the split view, wherever the pace is set.
    func testTheIpadListTellsThePaceAndCountsTheChatBesideIt() throws {
        let list = try Self.source("Antidote/PrimaryIpadController.swift")
        let appeared = try XCTUnwrap(Self.body(of: "override func viewDidAppear(_ animated: Bool) {", in: list))
        XCTAssertTrue(appeared.contains("IdleIterationPolicy.listShown(self, true)"))
        XCTAssertTrue(appeared.contains("paceCheck = ForegroundTimer(interval: 1) {\n"
                                        + "            IdleIterationPolicy.screensChanged()\n        }"))
        let goes = try XCTUnwrap(Self.body(of: "override func viewWillDisappear(_ animated: Bool) {", in: list))
        XCTAssertTrue(goes.contains("paceCheck = nil\n        IdleIterationPolicy.listShown(self, false)"))

        let power = try Self.source("Antidote/BackgroundPower.swift")
        XCTAssertFalse(power.contains("chatsShown: chatsShown.count"), "the pace counts the chat beside the list too")
        XCTAssertEqual(power.components(separatedBy: "chatsShown: chatsOnScreen()").count, 3,
                       "screensChanged and apply")
        XCTAssertTrue(IdleIterationPolicy.chatScreens.contains { $0 == ChatPrivateController.self })
        XCTAssertTrue(IdleIterationPolicy.chatScreens.contains { $0 == ChatGroupController.self })
    }

    /// A chat open beside an iPad's list keeps toxcore's pace, also under a screen pushed over it; Friends, Settings or
    /// the profile beside the list leave it calm (step 3b).
    func testAChatBesideTheIpadListIsOnTheScreen() {
        final class Chat: UIViewController {}
        let isChat: (UIViewController) -> Bool = { $0 is Chat }
        let split = UISplitViewController()
        let list = UINavigationController(rootViewController: UIViewController())
        split.viewControllers = [list, UINavigationController(rootViewController: UIViewController())]
        XCTAssertFalse(IdleIterationPolicy.chatBeside(split, isChat: isChat), "Friends beside the list")
        split.viewControllers = [list, UINavigationController(rootViewController: Chat())]
        XCTAssertTrue(IdleIterationPolicy.chatBeside(split, isChat: isChat), "a chat beside the list")
        let deeper = UINavigationController(rootViewController: Chat())
        deeper.pushViewController(UIViewController(), animated: false)
        split.viewControllers = [list, deeper]
        XCTAssertTrue(IdleIterationPolicy.chatBeside(split, isChat: isChat), "a dossier pushed over the chat")
        split.viewControllers = [UINavigationController(rootViewController: Chat())]
        XCTAssertFalse(IdleIterationPolicy.chatBeside(split, isChat: isChat), "the first column is the list's own")
        XCTAssertFalse(IdleIterationPolicy.chatBeside(nil, isChat: isChat), "a phone")
    }

    func testAnInactiveAppIsOnScreen() {
        XCTAssertFalse(IdleIterationPolicy.inBackground(.active))
        XCTAssertFalse(IdleIterationPolicy.inBackground(.inactive), "the notification list over the app")
        XCTAssertTrue(IdleIterationPolicy.inBackground(.background))
    }

    /// The signalling of a call (MSI) is no event of OCTTox, so the call itself takes toxcore's pace.
    func testACallThatBeginsInTheBackgroundTakesToxcoresPace() throws {
        let callsClass = try XCTUnwrap(NSClassFromString("OCTSubmanagerCallsImpl") as? NSObject.Type)
        let dataSource = IdlePaceDataSource()
        let calls = callsClass.init()
        calls.setValue(dataSource, forKey: "dataSource")
        XCTAssertTrue(dataSource.tox.idleIterationAllowed)

        calls.perform(NSSelectorFromString("startToxAVIterationIfNeeded"))

        XCTAssertFalse(dataSource.tox.idleIterationAllowed, "the call stayed at the idle pace")
    }

    /// A real OCTTox: idle once allowed, at toxcore's pace for 30 s after an event of the core whatever the app sets
    /// meanwhile, idle again once the event is older, and at toxcore's pace in front (PWR-01, 16.12.2026).
    func testOCTToxHoldsToxcoresPaceThirtySecondsAfterAnEventOfTheCore() throws {
        let tox = try Self.offlineTox()
        XCTAssertTrue(tox.responds(to: NSSelectorFromString("noteCoreEventAtNs:")))

        let core = tox.iterationIntervalMs()
        XCTAssertLessThan(core, kOCTToxIdleIterationIntervalMs)
        XCTAssertFalse(tox.idleIterationAllowed, "toxcore's pace until the app says otherwise")

        tox.idleIterationAllowed = true
        XCTAssertEqual(tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs)

        tox.perform(NSSelectorFromString("noteCoreEvent"))
        XCTAssertEqual(tox.iterationIntervalMs(), core, "an event of the core")

        tox.idleIterationAllowed = true
        XCTAssertEqual(tox.iterationIntervalMs(), core, "the next wake keeps the hold of an event just now")

        let now = clock_gettime_nsec_np(CLOCK_MONOTONIC)
        let hold = UInt64(kOCTToxEventHoldMs) * NSEC_PER_MSEC
        (tox as AnyObject).noteCoreEventAtNs?(now - hold + 2 * NSEC_PER_SEC)
        XCTAssertEqual(tox.iterationIntervalMs(), core, "an event 28 s old")
        (tox as AnyObject).noteCoreEventAtNs?(now - hold - NSEC_PER_MSEC)
        XCTAssertEqual(tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs, "an event over 30 s old")

        tox.idleIterationAllowed = false
        XCTAssertEqual(tox.iterationIntervalMs(), core, "in front")
    }

    /// Leaving the idle pace sets the timer again at once: the next run comes after toxcore's gap, not after what is
    /// left of the idle one (PWR-01, 16.12.2026).
    func testLeavingTheIdlePaceSetsTheTimerAgainAtOnce() throws {
        let tox = try Self.offlineTox()
        let core = UInt64(tox.iterationIntervalMs()) * NSEC_PER_MSEC
        let idle = UInt64(kOCTToxIdleIterationIntervalMs) * NSEC_PER_MSEC
        let timerGap = { (tox.value(forKey: "previousIterate") as? NSNumber)?.uint64Value }
        tox.idleIterationAllowed = true
        tox.start()
        defer { tox.stop() }
        XCTAssertTrue(Self.waits(seconds: 2) { timerGap() == idle }, "the idle gap")

        tox.idleIterationAllowed = false
        // A run on the tox queue: what the change queued there before it has run.
        tox.iterateOnce()

        XCTAssertEqual(timerGap(), core, "the timer still waited out the idle gap")
    }

    /// The list that becomes calm holds toxcore's pace 30 s, as an event of the core does, and sets the timer again
    /// at once (OCTTox holdToxcorePace, passed on by the manager; PWR-01, inbox #87, 16.12.2026).
    func testOCTToxHoldsToxcoresPaceWhenTheListBecomesCalm() throws {
        let tox = try Self.offlineTox()
        let core = tox.iterationIntervalMs()
        tox.idleIterationAllowed = true
        XCTAssertEqual(tox.iterationIntervalMs(), kOCTToxIdleIterationIntervalMs)
        tox.holdToxcorePace()
        XCTAssertEqual(tox.iterationIntervalMs(), core, "held")
        tox.idleIterationAllowed = true
        XCTAssertEqual(tox.iterationIntervalMs(), core, "setting the pace keeps the hold")

        let running = try Self.offlineTox()
        let idle = UInt64(kOCTToxIdleIterationIntervalMs) * NSEC_PER_MSEC
        let timerGap = { (running.value(forKey: "previousIterate") as? NSNumber)?.uint64Value }
        running.idleIterationAllowed = true
        running.start()
        defer { running.stop() }
        XCTAssertTrue(Self.waits(seconds: 2) { timerGap() == idle }, "the idle gap")
        running.holdToxcorePace()
        // A run on the tox queue: what the hold queued there before it has run.
        running.iterateOnce()
        XCTAssertEqual(timerGap(), UInt64(core) * NSEC_PER_MSEC, "the timer still waited out the idle gap")

        let manager = try Self.source("local_pod_repo/objcTox/Classes/Private/Manager/OCTManagerImpl.m")
        let passes = try XCTUnwrap(Self.body(of: "- (void)holdToxcorePace\n{", in: manager))
        XCTAssertEqual(passes.trimmingCharacters(in: .whitespacesAndNewlines), "[self.tox holdToxcorePace];")
    }

    /// Step 4 (PWR-01, inbox #87): a member's text holds toxcore's pace by Android's rule (IteratePacer
    /// groupMessageHolds), case for case.
    func testAGroupMessageHoldsToxcoresPaceOnlyInAPrivateGroupAddressedToUsOrReplyingToUs() {
        XCTAssertFalse(GroupMessagePace.holds(privateGroup: false, addressedToUs: false, repliesToUs: false),
                       "any other message of a public group")
        XCTAssertTrue(GroupMessagePace.holds(privateGroup: true, addressedToUs: false, repliesToUs: false),
                      "a private group")
        XCTAssertTrue(GroupMessagePace.holds(privateGroup: false, addressedToUs: true, repliesToUs: false),
                      "a mention or a private message to us")
        XCTAssertTrue(GroupMessagePace.holds(privateGroup: false, addressedToUs: false, repliesToUs: true),
                      "a reply to our message")
        XCTAssertTrue(GroupMessagePace.holds(privateGroup: true, addressedToUs: true, repliesToUs: true))
    }

    /// What a member's text tells that rule: a mention of us (docs/DESIGN-group-mentions-hidden.md section 1), or one of
    /// our name in its block while toxcore cannot say our key; a private text to us in the group; a reply whose head has
    /// the tail of our key. A blank text holds nothing.
    func testAMembersTextTellsTheRuleWhetherItIsForUs() {
        let ours = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"
        let other = "FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210"
        func holds(_ text: String, _ key: String?, privateGroup: Bool = false, privateMessage: Bool = false) -> Bool {
            return GroupMessagePace.textHolds(text, selfKey: key, selfName: "Isa", privateGroup: privateGroup,
                                              privateMessage: privateMessage)
        }
        XCTAssertFalse(holds("Salam to all", ours), "a text of a public group")
        XCTAssertTrue(holds("Salam to all", ours, privateGroup: true), "a private group")
        XCTAssertTrue(holds("Salam", ours, privateMessage: true), "a private text to us")
        XCTAssertTrue(holds("[KQ|m|\(ours):Isa][KQ/m]\n@Isa salam", ours), "a mention of us")
        XCTAssertTrue(holds("[KQ|m|\(ours.lowercased()):Isa][KQ/m]\n@Isa salam", ours), "in lower case")
        XCTAssertFalse(holds("[KQ|m|\(other):Isa][KQ/m]\n@Isa salam", ours), "another of our name, our key known")
        XCTAssertTrue(holds("[KQ|m|\(other):Isa][KQ/m]\n@Isa salam", nil), "our name, our key not known")
        XCTAssertTrue(holds("[KQ|7|89ABCDEF|1731370000000|Isa]\nHello\n[KQ/end]\nAnswer", ours), "a reply to ours")
        XCTAssertFalse(holds("[KQ|7|76543210|1731370000000|Bilal]\nHello\n[KQ/end]\nAnswer", ours),
                       "a reply to another")
        XCTAssertFalse(holds(" \n", ours, privateGroup: true, privateMessage: true), "a blank text")
    }

    /// KHANDAQ (GRP-08 on iOS, docs/DESIGN-group-mentions-hidden.md section 1): a text to a key we had in the group
    /// before a rejoin is for us by that key alone, as Android's isSelfMentioned takes it; a key never ours is not,
    /// and with no key now no key we had is ours.
    func testATextToAKeyWeHadInTheGroupHoldsThePace() {
        let ours = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"
        let earlier = "89ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF01234567"
        let other = "FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210"
        func holds(_ text: String, _ key: String?) -> Bool {
            return GroupMessagePace.textHolds(text, selfKey: key, earlierKeys: [earlier], selfName: "Isa",
                                              privateGroup: false, privateMessage: false)
        }
        XCTAssertTrue(holds("[KQ|m|\(earlier):Amina][KQ/m]\n@Amina salam", ours), "a key we had")
        XCTAssertTrue(holds("[KQ|m|\(earlier.lowercased()):Amina][KQ/m]\n@Amina salam", ours), "in lower case")
        XCTAssertFalse(holds("[KQ|m|\(other):Amina][KQ/m]\n@Amina salam", ours), "a key never ours")
        XCTAssertFalse(holds("[KQ|m|\(earlier):Amina][KQ/m]\n@Amina salam", nil), "a key we had, no key now")
    }

    /// KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 1): a text whose block did not come is for us by a
    /// whole "@" token of its own words that is a handle of ours, the handle of our name alone or with "_" and the first
    /// 4 or 8 hex of our key, as a notification reads it; not by our name without an "@", a longer token, the quote of
    /// a reply, the words of a forward, or a token the block gives to another key.
    func testATextWhoseBlockDidNotComeHoldsThePaceByOurHandleInItsWords() {
        let ours = "AB12CD34" + String(repeating: "56", count: 28)
        let other = String(repeating: "6B", count: 32)
        func holds(_ text: String) -> Bool {
            return GroupMessagePace.textHolds(text, selfKey: ours, selfName: "Karim", privateGroup: false,
                                              privateMessage: false)
        }
        XCTAssertTrue(holds("@Karim salam"), "our handle")
        XCTAssertTrue(holds("Salam, @karim_ab12"), "our handle with the suffix of our key, in another case")
        XCTAssertFalse(holds("Karim salam"), "our name without an @")
        XCTAssertFalse(holds("@Karimov salam"), "a longer token")
        XCTAssertFalse(holds("[KQ|5|6B6B6B6B|1798106400000|Lina]\n@Karim salam\n[KQ/end]\nYes"), "the quote of a reply")
        XCTAssertFalse(holds("\u{21AA} Forwarded from Lina\n@Karim salam"), "the words of a forward")
        XCTAssertFalse(holds("[KQ|m|\(other):Karim][KQ/m]\n@Karim salam"), "a token the block gives to another key")
    }

    /// A reply to our message is told by the tail of our key, case for case with Android's MessageReplyHelperTest.
    func testAReplyToOurMessageIsToldByTheTailOfOurKey() {
        let ours = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF12"
        let reply = "[KQ|7|ABCDEF12|1731370000000|Khandaq Demo]\nHello\n[KQ/end]\nAnswer"
        XCTAssertTrue(MessageReplyHelper.repliesTo(reply, pubkey: ours))
        XCTAssertTrue(MessageReplyHelper.repliesTo(reply, pubkey: ours.lowercased()))
        XCTAssertTrue(MessageReplyHelper.repliesTo(reply, pubkey: " " + ours + " "))
        XCTAssertFalse(MessageReplyHelper.repliesTo(reply, pubkey: String(ours.dropLast()) + "3"))
        XCTAssertFalse(MessageReplyHelper.repliesTo("Answer", pubkey: ours))
        XCTAssertFalse(MessageReplyHelper.repliesTo("[KQ|7||1731370000000|Somebody]\nHello\n[KQ/end]\nAnswer",
                                                    pubkey: ours))
        XCTAssertFalse(MessageReplyHelper.repliesTo("[KQ|7|ABCDEF12|1731370000000|Unknown]\nHello\n[KQ/end]\nAnswer",
                                                    pubkey: ours), "a word of an older version in place of a name")
        XCTAssertTrue(MessageReplyHelper.repliesTo("[KQ|7|ABCDEF12|1731370000000|]\nHello\n[KQ/end]\nAnswer",
                                                   pubkey: ours))
        XCTAssertFalse(MessageReplyHelper.repliesTo(reply, pubkey: nil))
        XCTAssertFalse(MessageReplyHelper.repliesTo(reply, pubkey: "  "))
        XCTAssertFalse(MessageReplyHelper.repliesTo(nil, pubkey: ours))
    }

    /// No callback of a group notes an event of the core, and every other callback but the log does. The groups'
    /// manager asks the app's rule for each member's text after its drops, for a private text too, and holds the pace
    /// when it says so; the app gives it the rule.
    func testOnlyAMembersTextForUsHoldsToxcoresPace() throws {
        let tox = try Self.source("local_pod_repo/objcTox/Classes/Private/Wrapper/OCTTox.m")
        var groups = 0
        var others = 0
        // A callback's head is on one line or ends at its "(" (its arguments below).
        for line in tox.components(separatedBy: "\n") where line.hasPrefix("void ") && line.contains("(") {
            let name = String(line.dropFirst("void ".count).prefix { $0 != "(" })
            guard name.hasSuffix("Callback"), name != "logCallback" else {
                continue
            }
            let body = try XCTUnwrap(Self.body(of: line, in: tox), name)
            if name.hasPrefix("group") {
                XCTAssertFalse(body.contains("OCTToxNoteCoreEvent("), name)
                groups += 1
            }
            else {
                XCTAssertTrue(body.contains("OCTToxNoteCoreEvent(tox);"), name)
                others += 1
            }
        }
        XCTAssertEqual(groups, 17)
        XCTAssertEqual(others, 14)

        let groupsImpl = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"
        let impl = try Self.source(groupsImpl)
        let ask = try XCTUnwrap(Self.body(of: "- (void)holdPaceForGroupText:(NSString *)text\n", in: impl))
        // KHANDAQ (task 48, 24.12.2026): decided in a block of the tox queue, which the main thread does not wait for.
        XCTAssertTrue(ask.contains("    NSString *words = text ?: @\"\";\n"))
        XCTAssertTrue(ask.contains("\n    [tox performBlockOnToxQueue:^{\n"))
        // KHANDAQ (GRP-08): with the keys we had in the group before our key now.
        XCTAssertTrue(ask.contains("if (holds(words, selfKeyHex, earlierKeys, selfName,\n"
                                   + "                  privacyError != nil "
                                   + "|| privacy != OCTToxGroupPrivacyStatePublic, privateMessage)) {\n"
                                   + "            [strongTox holdToxcorePace];\n        }\n    }];"))
        XCTAssertFalse(ask.contains("performSyncBlockOnToxQueue"))
        let text = try XCTUnwrap(Self.body(of: "  messageId:(uint32_t)messageId\n       held:(BOOL)held\n", in: impl))
        let asked = try XCTUnwrap(text.range(of: "[self holdPaceForGroupText:message groupNumber:groupNumber "
                                             + "selfKeyHex:selfPubkeyHex privateMessage:NO tox:tox];"))
        XCTAssertEqual(text.components(separatedBy: "holdPaceForGroupText:").count, 2)
        for drop in ["isGroupNumberBeingLeft:groupNumber", "isEqualToString:senderPubkeyHex",
                     "isBlockedIncomingPeerId:peerId", "said == OCTLargeFileNoticeFateHold"] {
            let at = try XCTUnwrap(text.range(of: drop), drop)
            XCTAssertLessThan(at.lowerBound, asked.lowerBound, "after the drop: \(drop)")
        }
        let alone = try XCTUnwrap(Self.body(of: "- (void)tox:(OCTTox *)tox groupPrivateMessage:(NSString *)message\n",
                                            in: impl))
        let askedAlone = try XCTUnwrap(alone.range(of: "[self holdPaceForGroupText:message groupNumber:groupNumber "
                                                   + "selfKeyHex:nil privateMessage:YES tox:tox];"))
        let blocked = try XCTUnwrap(alone.range(of: "isBlockedIncomingPeerId:peerId"))
        XCTAssertLessThan(blocked.lowerBound, askedAlone.lowerBound)
        XCTAssertEqual(impl.components(separatedBy: "[self holdPaceForGroupText:").count, 3)

        let app = try Self.source("Antidote/AutomationCoordinator.swift")
        XCTAssertTrue(app.contains("\n        submanagerGroups?.groupMessageHoldsPace = GroupMessagePace.textHolds\n"))
    }

    /// Step 4b: the data of a group's file holds toxcore's pace either way, as on Android, now that no callback of a
    /// group does: a packet the transfer handles, after the rule of the downloads took its file, and a packet of ours
    /// that went.
    func testTheDataOfAGroupsFileHoldsToxcoresPace() throws {
        let transferPath = "local_pod_repo/objcTox/Classes/Private/Manager/Groups/OCTNgcGroupFileTransfer.m"
        let transfer = try Self.source(transferPath)
        let handle = try XCTUnwrap(Self.body(of: "- (void)handleIncomingPacketWithGroupNumber:(uint32_t)groupNumber\n",
                                             in: transfer))
        let came = try XCTUnwrap(handle.range(of: "void (^came)(uint32_t) = self.fileDataCameBlock;\n"
                                              + "    if (came) {\n        came(groupNumber);\n    }"))
        let single = try XCTUnwrap(handle.range(of: "takesSingleData:data"))
        let hop = try XCTUnwrap(handle.range(of: "dispatch_async(self.sendQueue, ^{"))
        XCTAssertLessThan(single.lowerBound, came.lowerBound, "after the rule of the downloads")
        XCTAssertLessThan(came.lowerBound, hop.lowerBound, "before the handler")

        let groupsImpl = "local_pod_repo/objcTox/Classes/Private/Manager/Submanagers/OCTSubmanagerGroupsImpl.m"
        let impl = try Self.source(groupsImpl)
        XCTAssertTrue(impl.contains("    self.fileTransfer.fileDataCameBlock = ^(uint32_t groupNumber) {\n"
                                    + "        [[weakSelf.dataSource managerGetTox] holdToxcorePace];\n    };\n"))
        for send in ["sent = [tox groupSendCustomPacket:packet groupNumber:groupNumber lossless:YES error:&toxError];",
                     "sent = [tox groupSendCustomPrivatePacket:packet groupNumber:groupNumber peerId:peerId "
                     + "lossless:YES error:&toxError];"] {
            let lines = impl.components(separatedBy: "\n")
            let at = try XCTUnwrap(lines.firstIndex { $0.hasSuffix(send) }, send)
            let said = "// KHANDAQ (PWR-01 step 4b, inbox #87): the data of a file of ours holds toxcore's pace."
            XCTAssertEqual(lines[at + 2].trimmingCharacters(in: .whitespaces), said, send)
            XCTAssertEqual(lines[at + 3].trimmingCharacters(in: .whitespaces), "if (sent) {", send)
            XCTAssertEqual(lines[at + 4].trimmingCharacters(in: .whitespaces), "[tox holdToxcorePace];", send)
        }
    }

    /// A file of the app's sources (khandaq-ios/...).
    private static func source(_ path: String) throws -> String {
        let url = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()      // AntidoteTests
            .deletingLastPathComponent()      // khandaq-ios
            .appendingPathComponent(path)
        return try String(contentsOf: url, encoding: .utf8)
    }

    /// The body of the function whose line is `head`, up to its closing brace at the same indent.
    private static func body(of head: String, in text: String) -> String? {
        guard let start = text.range(of: head) else {
            return nil
        }
        let lineStart = text[..<start.lowerBound].lastIndex(of: "\n").map { text.index(after: $0) } ?? text.startIndex
        let indent = String(text[lineStart..<start.lowerBound])
        guard let end = text.range(of: "\n" + indent + "}\n", range: start.upperBound..<text.endIndex) else {
            return nil
        }
        return String(text[start.upperBound..<end.lowerBound])
    }

    /// An OCTTox with no network.
    private static func offlineTox() throws -> OCTTox {
        let options = OCTToxOptions()
        options.udpEnabled = false
        options.ipv6Enabled = false
        options.localDiscoveryEnabled = false
        return try OCTTox(options: options, savedData: nil)
    }

    /// KHANDAQ (task 10, power P4): toxav_iterate runs from the first call to the end of the last, and again with the
    /// next call. The timer of toxav kept the interval it last set, so a timer made again for the next call with the
    /// same interval was never set and never fired: the second call of a session had no sound and no picture.
    func testToxAVIteratesAgainWithTheNextCall() throws {
        let options = OCTToxOptions()
        options.udpEnabled = false
        options.ipv6Enabled = false
        options.localDiscoveryEnabled = false
        let tox = try OCTTox(options: options, savedData: nil)
        // toxav goes before the core it is made on: tox_kill aborts while a toxav is still on it, and Swift lets go of
        // two locals in no order it promises.
        try withExtendedLifetime(tox) {
            var toxAV: OCTToxAV? = try OCTToxAV(tox: tox)
            try Self.iteratesAgainWithTheNextCall(try XCTUnwrap(toxAV))
            toxAV = nil
        }
    }

    private static func iteratesAgainWithTheNextCall(_ toxAV: OCTToxAV) throws {
        let stats = OCTCallMediaStats.shared()
        // A report empties the counters; one dated far ahead holds the next back until the test is over.
        _ = stats.takeReport(at: Date.distantFuture.timeIntervalSinceReferenceDate, droppedFrames: nil)
        let iterations = { stats.valueOf(.toxAVIterations) }

        toxAV.start()
        let atFirstCall = iterations()
        XCTAssertTrue(Self.waits(seconds: 3) { iterations() > atFirstCall }, "the first call")

        toxAV.stop()
        let afterFirstCall = iterations()
        RunLoop.current.run(until: Date().addingTimeInterval(0.6))
        XCTAssertLessThanOrEqual(iterations(), afterFirstCall + 1, "no call, no toxav_iterate")

        toxAV.start()
        let atNextCall = iterations()
        XCTAssertTrue(Self.waits(seconds: 3) { iterations() > atNextCall }, "the next call")
        toxAV.stop()
    }

    /// KHANDAQ (task 10, power P4): toxav_iterate starts with the first call, an incoming one that rings included, goes
    /// on while any call is left, and stops once the last one is gone.
    func testToxAVIteratesFromTheFirstCallToTheEndOfTheLast() throws {
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("toxav-calls-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true, attributes: nil)
        defer { try? FileManager.default.removeItem(at: directory) }
        let realmManagerClass = try Self.appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(
            databaseFileURL: directory.appendingPathComponent("profile.realm"), encryptionKey: nil))
        let friendClass = try Self.appClass("OCTFriend", as: OCTFriend.Type.self)
        let amina = friendClass.init()
        amina.friendNumber = 3
        amina.nickname = "Amina"
        amina.publicKey = String(repeating: "A", count: 64)
        amina.capabilities2 = ""
        realmManager.add(amina)
        let bilal = friendClass.init()
        bilal.friendNumber = 4
        bilal.nickname = "Bilal"
        bilal.publicKey = String(repeating: "B", count: 64)
        bilal.capabilities2 = ""
        realmManager.add(bilal)

        let callsClass = try XCTUnwrap(NSClassFromString("OCTSubmanagerCallsImpl") as? NSObject.Type)
        let dataSource = IdlePaceDataSource(realmManager: realmManager)
        let calls = callsClass.init()
        calls.setValue(dataSource, forKey: "dataSource")
        let iterating = { calls.value(forKey: "toxAVIterating") as? Bool }
        XCTAssertEqual(iterating(), false, "no call yet")

        let ringing = try XCTUnwrap(calls.createCall(with: amina, status: .ringing))
        XCTAssertEqual(iterating(), true, "an incoming call that rings")
        let dialing = try XCTUnwrap(calls.createCall(with: bilal, status: .dialing))

        realmManager.delete(ringing)
        calls.stopToxAVIterationIfNoCalls()
        XCTAssertEqual(iterating(), true, "a call is left")

        realmManager.delete(dialing)
        calls.stopToxAVIterationIfNoCalls()
        XCTAssertEqual(iterating(), false, "the last call is gone")
    }

    /// A class of objcTox in the app, as the type the tests declare for it (a cast fails across the two images).
    private static func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    /// Whether `condition` holds within `seconds`, the main run loop turning meanwhile.
    private static func waits(seconds: TimeInterval, until condition: () -> Bool) -> Bool {
        let deadline = Date().addingTimeInterval(seconds)
        while Date() < deadline {
            if condition() {
                return true
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.05))
        }
        return condition()
    }
}

/// The hook of OCTTox that dates an event of the core (OCTTox.m, private), for the hold's end.
@objc private protocol OCTToxEventHook {
    func noteCoreEventAtNs(_ atNs: UInt64)
}

/// Stands in for OCTTox: the pace alone.
private final class IdlePaceTox: NSObject {
    @objc var idleIterationAllowed = true
}

/// Stands in for OCTManager: the pace, and the database of the calls if any (none: no call to end).
private final class IdlePaceDataSource: NSObject {
    let tox = IdlePaceTox()
    private let realmManager: AnyObject?

    init(realmManager: AnyObject? = nil) {
        self.realmManager = realmManager
    }

    @objc func managerGetTox() -> AnyObject {
        return tox
    }

    @objc func managerGetRealmManager() -> AnyObject? {
        return realmManager
    }
}
