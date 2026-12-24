// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import XCTest
@testable import Antidote

/**
 Muting a chat for a time (docs/SOUNDS.md, rule 11, and "Tests"): muted_until read with the clock of the moment, the
 fixed times and the picked one, the decision of ChatSoundPolicy for a muted chat, the conversion of the old switches
 once per profile, Community's restoreSound over the new field, the menu and the dossier's row Notifications.
 */
final class ChatMuteTests: XCTestCase {
    private var directories: [URL] = []
    private var sharedKeys: [String] = []
    private var window: UIWindow?
    private let now = Date(timeIntervalSince1970: 1_796_000_000)

    override func tearDown() {
        window?.rootViewController?.presentedViewController?.dismiss(animated: false, completion: nil)
        window?.isHidden = true
        window = nil
        sharedKeys.forEach { AirLocalStore.shared.forgetChat(chatKey: $0) }
        sharedKeys = []
        directories.forEach { try? FileManager.default.removeItem(at: $0) }
        directories = []
        super.tearDown()
    }

    // MARK: muted_until and the clock

    func testZeroIsNotMuted() {
        XCTAssertFalse(ChatMute.isMuted(0, at: now))
        XCTAssertFalse(ChatMute.isMuted(0, at: Date(timeIntervalSince1970: 0)))
    }

    func testAChatIsMutedWhileNowIsBeforeMutedUntilAndHeardAgainFromThatSecond() {
        let until = Int64(now.timeIntervalSince1970) + 60
        XCTAssertTrue(ChatMute.isMuted(until, at: now))
        XCTAssertTrue(ChatMute.isMuted(until, at: Date(timeIntervalSince1970: TimeInterval(until) - 0.001)))
        XCTAssertFalse(ChatMute.isMuted(until, at: Date(timeIntervalSince1970: TimeInterval(until))), "now == muted_until")
        XCTAssertFalse(ChatMute.isMuted(until, at: Date(timeIntervalSince1970: TimeInterval(until) + 1)))
    }

    func testForeverAndAboveMuteAtAnyNow() {
        XCTAssertEqual(ChatMute.forever, 2_147_483_647)
        for value in [ChatMute.forever, ChatMute.forever + 1, Int64.max] {
            XCTAssertTrue(ChatMute.isForever(value))
            XCTAssertTrue(ChatMute.isMuted(value, at: now))
            // After 2038 too, when the clock has passed the largest 32-bit value.
            XCTAssertTrue(ChatMute.isMuted(value, at: Date(timeIntervalSince1970: 4_000_000_000)))
        }
        XCTAssertFalse(ChatMute.isForever(ChatMute.forever - 1))
    }

    func testEachFixedTimeGivesNowPlusItsSeconds() {
        let seconds: [ChatMute.Duration: Int64] = [.hour: 3_600, .eightHours: 28_800, .twelveHours: 43_200,
                                                   .day: 86_400, .threeDays: 259_200]
        XCTAssertEqual(ChatMute.Duration.allCases, [.hour, .eightHours, .twelveHours, .day, .threeDays])
        for duration in ChatMute.Duration.allCases {
            XCTAssertEqual(duration.seconds, seconds[duration])
            XCTAssertEqual(ChatMute.until(duration, now: now), 1_796_000_000 + duration.seconds)
        }
        // A fraction of a second does not shorten the time.
        XCTAssertEqual(ChatMute.until(.hour, now: now.addingTimeInterval(0.7)), 1_796_000_000 + 3_600)
    }

    func testAPickedTimeNotLaterThanNowIsRefused() {
        XCTAssertNil(ChatMute.until(picked: now, now: now))
        XCTAssertNil(ChatMute.until(picked: now.addingTimeInterval(-60), now: now))
        XCTAssertEqual(ChatMute.until(picked: now.addingTimeInterval(90), now: now), 1_796_000_090)
    }

    func testAPickedTimeMoreThanAYearAheadIsForever() {
        let year = TimeInterval(365 * 86_400)
        XCTAssertEqual(ChatMute.until(picked: now.addingTimeInterval(year), now: now), 1_796_000_000 + Int64(year))
        XCTAssertEqual(ChatMute.until(picked: now.addingTimeInterval(year + 1), now: now), ChatMute.forever)
        XCTAssertEqual(ChatMute.until(picked: Date(timeIntervalSince1970: 5_000_000_000), now: now), ChatMute.forever)
    }

    // MARK: The decision

    private func facts(_ event: ChatSoundEvent = .message, until: Int64, at moment: Date? = nil,
                       _ change: (inout ChatSoundFacts) -> Void = { _ in }) -> ChatSoundFacts {
        var facts = ChatSoundFacts(event: event)
        facts.mutedUntil = until
        facts.now = moment ?? now
        facts.appIsActive = false
        change(&facts)
        return facts
    }

    func testAChatNotMutedShowsAndRings() {
        let decision = ChatSoundPolicy.decision(for: facts(until: 0))
        XCTAssertEqual(decision.presentation, .shown)
        XCTAssertEqual(decision.sound, .notification)
    }

    func testAMutedChatHoldsBackTheNotificationTheSoundAndMessageIn() {
        let until = Int64(now.timeIntervalSince1970) + 3_600
        let away = ChatSoundPolicy.decision(for: facts(until: until))
        XCTAssertEqual(away.presentation, .hidden)
        XCTAssertNil(away.sound)
        XCTAssertNil(away.fileName)

        let open = ChatSoundPolicy.decision(for: facts(until: until) {
            $0.appIsActive = true
            $0.chatIsOpen = true
        })
        XCTAssertEqual(open.presentation, .hidden)
        XCTAssertNil(open.sound, "no message_in in the open chat")

        XCTAssertEqual(ChatSoundPolicy.decision(for: facts(.request, until: until)).presentation, .hidden)
        XCTAssertEqual(ChatSoundPolicy.decision(for: facts(.reaction, until: until)).presentation, .hidden)
    }

    func testAtMutedUntilAndAfterTheChatShowsAgainWithNoOtherChange() {
        let until = Int64(now.timeIntervalSince1970) + 3_600
        for moment in [Date(timeIntervalSince1970: TimeInterval(until)), Date(timeIntervalSince1970: TimeInterval(until) + 3_600)] {
            XCTAssertEqual(ChatSoundPolicy.decision(for: facts(until: until, at: moment)),
                           ChatSoundPolicy.decision(for: facts(until: 0, at: moment)))
            XCTAssertEqual(ChatSoundPolicy.decision(for: facts(until: until, at: moment)).sound, .notification)
        }
    }

    func testForeverMutesAtAnyNow() {
        for moment in [now, Date(timeIntervalSince1970: 4_000_000_000)] {
            XCTAssertEqual(ChatSoundPolicy.decision(for: facts(until: ChatMute.forever, at: moment)).presentation, .hidden)
            XCTAssertEqual(ChatSoundPolicy.decision(for: facts(until: Int64.max, at: moment)).presentation, .hidden)
        }
    }

    func testAMentionBreaksAMuteForATimeAndForGoodButNotInCommunity() {
        let until = Int64(now.timeIntervalSince1970) + 3_600
        for value in [until, ChatMute.forever] {
            let mentioned = ChatSoundPolicy.decision(for: facts(until: value) { $0.mentionsMe = true })
            XCTAssertEqual(mentioned.presentation, .shown)
            XCTAssertEqual(mentioned.sound, .notification)
            let community = ChatSoundPolicy.decision(for: facts(until: value) {
                $0.mentionsMe = true
                $0.isCommunity = true
            })
            XCTAssertEqual(community.presentation, .hidden)
            XCTAssertNil(community.sound)
        }
    }

    /// KHANDAQ (GRP-08, docs/DESIGN-group-mentions-hidden.md, case a14): a mention breaks the mute of a member as it
    /// breaks the group's, as on Android and the desktop; not in Khandaq Community, and nothing else does.
    func testAMentionBreaksTheMuteOfAMemberButNotInCommunity() {
        let mentioned = ChatSoundPolicy.decision(for: facts(until: 0) {
            $0.chatIsMuted = true
            $0.mentionsMe = true
        })
        XCTAssertEqual(mentioned.presentation, .shown)
        XCTAssertEqual(mentioned.sound, .notification)
        let plain = ChatSoundPolicy.decision(for: facts(until: 0) { $0.chatIsMuted = true })
        XCTAssertEqual(plain.presentation, .hidden)
        XCTAssertNil(plain.sound)
        let community = ChatSoundPolicy.decision(for: facts(until: 0) {
            $0.chatIsMuted = true
            $0.mentionsMe = true
            $0.isCommunity = true
        })
        XCTAssertEqual(community.presentation, .hidden)
        XCTAssertNil(community.sound)
    }

    func testAMutedChatDoesNotMoveTheBurstClock() {
        let until = Int64(now.timeIntervalSince1970) + 3_600
        XCTAssertFalse(ChatSoundPolicy.decision(for: facts(until: until)).movesBurstClock)
        XCTAssertTrue(ChatSoundPolicy.decision(for: facts(until: 0)).movesBurstClock)
        XCTAssertFalse(ChatSoundPolicy.decision(for: facts(.sent, until: 0)).movesBurstClock, "message_out never does")

        let player = AlertAudioPlayer.shared
        let before = player.lastChatSoundAt
        player.play(ChatSoundPolicy.decision(for: facts(until: until)))
        XCTAssertEqual(player.lastChatSoundAt, before)

        // A message right after a muted one still rings: the muted one did not count.
        let next = ChatSoundPolicy.decision(for: facts(until: 0) { $0.lastChatSoundAt = nil })
        XCTAssertEqual(next.sound, .notification)
    }

    func testOurOwnSendStillSoundsInAMutedChat() {
        let until = Int64(now.timeIntervalSince1970) + 3_600
        XCTAssertEqual(ChatSoundPolicy.decision(for: facts(.sent, until: until)).sound, .messageOut)
    }

    // MARK: The store

    func testAMuteIsKeptWithTheChatAndTheContactsOldSwitchIsWrittenAsForever() {
        let directory = makeDirectory()
        let store = makeStore(directory)
        let until = Int64(now.timeIntervalSince1970) + 3_600

        store.setMutedUntil(until, chatKey: aminaKey, isContact: true)
        XCTAssertEqual(store.mutedUntil(contactKey: aminaKey), until)
        XCTAssertFalse(store.isMuted(publicKey: aminaKey), "a mute for a time leaves the old switch off")

        store.setMutedUntil(ChatMute.forever, chatKey: aminaKey, isContact: true)
        XCTAssertTrue(store.isMuted(publicKey: aminaKey), "muted for good writes the old switch")
        store.setMutedUntil(until, chatKey: groupKey, isContact: false)
        store.flush()

        let again = makeStore(directory)
        XCTAssertEqual(again.mutedUntil(contactKey: aminaKey), ChatMute.forever)
        XCTAssertTrue(again.isMuted(publicKey: aminaKey))
        XCTAssertEqual(again.storedMutedUntil(chatKey: groupKey), until)
        XCTAssertEqual(again.storedMutedUntil(chatKey: groupKey.lowercased()), until, "keys do not depend on case")

        again.setMutedUntil(0, chatKey: aminaKey, isContact: true)
        XCTAssertEqual(again.mutedUntil(contactKey: aminaKey), 0)
        XCTAssertFalse(again.isMuted(publicKey: aminaKey))
        XCTAssertNil(again.storedMutedUntil(chatKey: aminaKey), "the defaults keep no record")
    }

    func testTheOldSwitchSaysWhereNothingWasWrittenYet() {
        let store = makeStore(makeDirectory())
        XCTAssertEqual(store.mutedUntil(contactKey: aminaKey), 0)
        store.setMuted(true, publicKey: aminaKey)
        XCTAssertEqual(store.mutedUntil(contactKey: aminaKey), ChatMute.forever)
        store.setMuted(false, publicKey: aminaKey)
        XCTAssertEqual(store.mutedUntil(contactKey: aminaKey), 0)
    }

    func testTheOldSwitchesTurnIntoForeverOnceAndAreStillWritten() throws {
        let directory = makeDirectory()
        // What version 1 left: Amina muted by the switch, Yusuf not, a group set quiet in Realm. The store opens the
        // file when it attaches, so it attaches after the file is there.
        try writeVersionOneFile(directory, mutedKeys: [aminaKey], heardKeys: [yusufKey])
        let store = makeStore(directory)
        XCTAssertFalse(store.oldMutesConverted)
        XCTAssertNil(store.storedMutedUntil(chatKey: aminaKey))

        XCTAssertTrue(store.convertOldMutes(silentGroups: [groupKey]))
        XCTAssertEqual(store.storedMutedUntil(chatKey: aminaKey), ChatMute.forever)
        XCTAssertNil(store.storedMutedUntil(chatKey: yusufKey))
        XCTAssertEqual(store.storedMutedUntil(chatKey: groupKey), ChatMute.forever)
        XCTAssertTrue(store.isMuted(publicKey: aminaKey), "the old field stays")
        store.flush()

        // Once: what the person changes afterwards is never turned back.
        let again = makeStore(directory)
        XCTAssertTrue(again.oldMutesConverted)
        again.setMutedUntil(0, chatKey: aminaKey, isContact: true)
        XCTAssertFalse(again.convertOldMutes(silentGroups: [groupKey, otherGroupKey]))
        XCTAssertEqual(again.mutedUntil(contactKey: aminaKey), 0)
        XCTAssertNil(again.storedMutedUntil(chatKey: otherGroupKey))
        XCTAssertFalse(again.isMuted(publicKey: aminaKey), "unmuting writes the old field off")
    }

    func testTheConversionKeepsAMuteThisVersionWroteAlready() {
        let store = makeStore(makeDirectory())
        let until = Int64(now.timeIntervalSince1970) + 3_600
        store.setMutedUntil(until, chatKey: groupKey, isContact: false)
        XCTAssertTrue(store.convertOldMutes(silentGroups: [groupKey]))
        XCTAssertEqual(store.storedMutedUntil(chatKey: groupKey), until)
    }

    func testForgettingAContactOrLeavingAGroupDropsItsMute() {
        let store = makeStore(makeDirectory())
        store.setMutedUntil(ChatMute.forever, chatKey: aminaKey, isContact: true)
        store.setMutedUntil(ChatMute.forever, chatKey: groupKey, isContact: false)
        store.forget(publicKey: aminaKey)
        XCTAssertEqual(store.mutedUntil(contactKey: aminaKey), 0)
        store.forgetChat(chatKey: groupKey)
        XCTAssertNil(store.storedMutedUntil(chatKey: groupKey))
        XCTAssertTrue(store.storedMutedUntils.isEmpty)
    }

    // MARK: A chat's mute

    func testAChatIsKeyedAsThePushPreviewKeysIt() throws {
        let group = try groupChat(id: groupKey.lowercased())
        XCTAssertEqual(ChatNotifications.key(of: group), groupKey)
        XCTAssertNil(ChatNotifications.key(of: try groupChat(id: "0102")), "a chat id not known yet")
        let saved = try appClass("OCTChat", as: OCTChat.Type.self).init()
        saved.isSavedMessages = true
        XCTAssertNil(ChatNotifications.key(of: saved))
    }

    func testAGroupsMuteIsStoredElseItsOldSwitchSays() throws {
        let store = makeStore(makeDirectory())
        let group = try groupChat(id: groupKey)
        XCTAssertEqual(ChatNotifications.mutedUntil(of: group, store: store), 0)
        group.groupNotificationsSilent = true
        XCTAssertEqual(ChatNotifications.mutedUntil(of: group, store: store), ChatMute.forever)
        let until = Int64(now.timeIntervalSince1970) + 3_600
        store.setMutedUntil(until, chatKey: groupKey, isContact: false)
        XCTAssertEqual(ChatNotifications.mutedUntil(of: group, store: store), until)
    }

    func testMutingAGroupWritesItsOldSwitchOnlyForGood() throws {
        let store = makeStore(makeDirectory())
        let groups = RecordingGroups()
        let group = try groupChat(id: groupKey)
        ChatNotifications.setMutedUntil(ChatMute.until(.day, now: now), for: group, groups: groups, store: store)
        XCTAssertEqual(groups.silent, [], "a mute for a time stays off the wake sets")
        ChatNotifications.setMutedUntil(ChatMute.forever, for: group, groups: groups, store: store)
        XCTAssertEqual(groups.silent, [true])
        group.groupNotificationsSilent = true
        ChatNotifications.setMutedUntil(0, for: group, groups: groups, store: store)
        XCTAssertEqual(groups.silent, [true, false])
        XCTAssertEqual(store.storedMutedUntil(chatKey: groupKey), nil)
    }

    func testTheBadgesLeaveOutAChatMutedNowAndCountItAgainWhenItRunsOut() throws {
        let store = makeStore(makeDirectory())
        let group = try groupChat(id: groupKey)
        XCTAssertTrue(NotificationCoordinator.countsOnBadges(group, now: now, store: store))
        let until = ChatMute.until(.hour, now: now)
        store.setMutedUntil(until, chatKey: groupKey, isContact: false)
        XCTAssertFalse(NotificationCoordinator.countsOnBadges(group, now: now, store: store))
        XCTAssertTrue(NotificationCoordinator.countsOnBadges(group, now: Date(timeIntervalSince1970: TimeInterval(until)), store: store))
    }

    func testTheScreensReadTheMutesAgainAtTheEarliestEndAhead() {
        let soon = Int64(now.timeIntervalSince1970) + 60
        let later = soon + 3_600
        let past = soon - 3_600
        XCTAssertEqual(ChatNotifications.nextEnd(of: [later, ChatMute.forever, soon, past, 0], after: now),
                       Date(timeIntervalSince1970: TimeInterval(soon)))
        XCTAssertNil(ChatNotifications.nextEnd(of: [ChatMute.forever, past, 0], after: now))
    }

    // MARK: Khandaq Community

    func testRestoreSoundLiftsAMuteForGood() throws {
        let store = makeStore(makeDirectory())
        let community = try groupChat(id: KhandaqCommunity.chatIdHex)
        let groups = RecordingGroups()
        store.setCommunityAutoJoinDone()
        store.setMutedUntil(ChatMute.forever, chatKey: KhandaqCommunity.chatIdHex, isContact: false)
        XCTAssertTrue(KhandaqCommunity.restoreSound(marks: store, chat: { community }, store: store, groups: groups))
        XCTAssertEqual(ChatNotifications.mutedUntil(of: community, store: store), 0)
        XCTAssertTrue(store.communitySoundRestored)
    }

    func testRestoreSoundLiftsTheOldSwitchBeforeTheConversion() throws {
        let store = makeStore(makeDirectory())
        let community = try groupChat(id: KhandaqCommunity.chatIdHex)
        community.groupNotificationsSilent = true
        let groups = RecordingGroups()
        store.setCommunityAutoJoinDone()
        XCTAssertTrue(KhandaqCommunity.restoreSound(marks: store, chat: { community }, store: store, groups: groups))
        XCTAssertEqual(groups.silent, [false])
        XCTAssertEqual(store.storedMutedUntil(chatKey: KhandaqCommunity.chatIdHex), nil)
    }

    func testRestoreSoundNeverLiftsAMuteForATime() throws {
        let store = makeStore(makeDirectory())
        let community = try groupChat(id: KhandaqCommunity.chatIdHex)
        let groups = RecordingGroups()
        store.setCommunityAutoJoinDone()
        let until = ChatMute.until(.eightHours, now: Date())
        store.setMutedUntil(until, chatKey: KhandaqCommunity.chatIdHex, isContact: false)
        XCTAssertFalse(KhandaqCommunity.restoreSound(marks: store, chat: { community }, store: store, groups: groups))
        XCTAssertEqual(ChatNotifications.mutedUntil(of: community, store: store), until)
        XCTAssertEqual(groups.silent, [])
        XCTAssertTrue(store.communitySoundRestored, "it ran, and does not run again")
    }

    // MARK: The menu

    func testTheMenuOffersTheTimesAndUnmuteFirstWhileMuted() {
        // The chat's sound comes first (rule 10, ChatSoundTests).
        let times: [ChatMuteMenu.Entry] = [.chooseSound, .soundOff, .duration(.hour), .duration(.eightHours),
                                           .duration(.twelveHours), .duration(.day), .duration(.threeDays), .untilDate, .forever]
        XCTAssertEqual(ChatMuteMenu.entries(mutedUntil: 0, now: now), times)
        XCTAssertEqual(ChatMuteMenu.entries(mutedUntil: ChatMute.until(.hour, now: now), now: now), [.unmute] + times)
        XCTAssertEqual(ChatMuteMenu.entries(mutedUntil: ChatMute.forever, now: now), [.unmute] + times)
        XCTAssertEqual(ChatMuteMenu.entries(mutedUntil: Int64(now.timeIntervalSince1970), now: now), times, "run out")
    }

    func testEachItemSetsItsMutedUntil() throws {
        let store = makeStore(makeDirectory())
        let group = try groupChat(id: groupKey)
        let groups = RecordingGroups()
        var presented: [UIViewController] = []
        for duration in ChatMute.Duration.allCases {
            ChatMuteMenu.perform(.duration(duration), chat: group, groups: groups, now: now, store: store) { presented.append($0) }
            XCTAssertEqual(store.storedMutedUntil(chatKey: groupKey), 1_796_000_000 + duration.seconds)
        }
        ChatMuteMenu.perform(.forever, chat: group, groups: groups, now: now, store: store) { presented.append($0) }
        XCTAssertEqual(store.storedMutedUntil(chatKey: groupKey), ChatMute.forever)
        ChatMuteMenu.perform(.unmute, chat: group, groups: groups, now: now, store: store) { presented.append($0) }
        XCTAssertNil(store.storedMutedUntil(chatKey: groupKey))
        XCTAssertTrue(presented.isEmpty)

        ChatMuteMenu.perform(.untilDate, chat: group, groups: groups, now: now, store: store) { presented.append($0) }
        let navigation = try XCTUnwrap(presented.first as? UINavigationController)
        XCTAssertTrue(navigation.viewControllers.first is ChatMuteUntilController)
    }

    func testTheSubmenuOfTheListNamesItsItems() throws {
        let group = try groupChat(id: groupKey)
        sharedKeys.append(groupKey)
        let menu = try XCTUnwrap(ChatMuteMenu.submenu(for: group, groups: nil, present: { _ in }))
        XCTAssertEqual(menu.title, String(localized: "chat_notify_mute"))
        let ids = menu.children.compactMap { ($0 as? UIAction)?.accessibilityIdentifier }
        XCTAssertEqual(ids, ["chat.notify.sound", "chat.notify.sound.off", "chat.notify.for.3600", "chat.notify.for.28800", "chat.notify.for.43200", "chat.notify.for.86400",
                             "chat.notify.for.259200", "chat.notify.until", "chat.notify.forever"])
        XCTAssertEqual(menu.children.map { $0.title }, ChatMuteMenu.entries(mutedUntil: 0, now: now).map { ChatMuteMenu.title(of: $0) })

        AirLocalStore.shared.setMutedUntil(ChatMute.forever, chatKey: groupKey, isContact: false)
        let muted = try XCTUnwrap(ChatMuteMenu.submenu(for: group, groups: nil, present: { _ in }))
        XCTAssertEqual((muted.children.first as? UIAction)?.accessibilityIdentifier, "chat.notify.unmute")
        XCTAssertEqual(muted.subtitle, String(localized: "chat_notify_value_muted"))

        let saved = try appClass("OCTChat", as: OCTChat.Type.self).init()
        saved.isSavedMessages = true
        XCTAssertNil(ChatMuteMenu.submenu(for: saved, groups: nil, present: { _ in }), "the Saved chat has no notifications")
    }

    // MARK: Until a date and time

    func testThePickerRefusesATimeNotLaterThanNow() {
        var muted: [Int64] = []
        let picker = ChatMuteUntilController { muted.append($0) }
        host(picker)
        picker.picker.minimumDate = nil
        picker.picker.date = Date().addingTimeInterval(-120)
        picker.muteTapped()
        XCTAssertEqual(muted, [])
        XCTAssertFalse(picker.errorLabel.isHidden)
        XCTAssertEqual(picker.errorLabel.text, String(localized: "chat_notify_picker_error"))
    }

    /// KHANDAQ (APP-13 i12, docs/SPOKEN.md section 5): the time refused is said after what VoiceOver says of the tap on
    /// Mute, where it was said over it, once a tap, and nothing is said of a time it takes.
    func testThePickerSaysATimeRefusedAfterWhatVoiceOverSays() {
        var told: [(UIAccessibilityNotifications, Any?)] = []
        let before = ChatMuteUntilController.post
        ChatMuteUntilController.post = { told.append(($0, $1)) }
        defer {
            ChatMuteUntilController.post = before
        }
        var muted: [Int64] = []
        let picker = ChatMuteUntilController { muted.append($0) }
        host(picker)
        picker.picker.minimumDate = nil
        picker.picker.date = Date().addingTimeInterval(-120)
        picker.muteTapped()
        picker.muteTapped()
        let words = TheirVideosAskedFor.queued(String(localized: "chat_notify_picker_error"))
        XCTAssertEqual(told.map { $0.0 }, Array(repeating: UIAccessibilityAnnouncementNotification, count: 2))
        XCTAssertTrue(told.allSatisfy { ($0.1 as? NSAttributedString)?.isEqual(to: words) ?? false },
                      "the time refused was said over what VoiceOver was saying")
        told = []
        picker.picker.date = Date().addingTimeInterval(7_200)
        picker.muteTapped()
        XCTAssertEqual(muted.count, 1)
        XCTAssertTrue(told.isEmpty, "a time taken was said")
    }

    func testThePickerMutesUntilThePickedTimeOrForever() {
        var muted: [Int64] = []
        let picker = ChatMuteUntilController { muted.append($0) }
        host(picker)
        let picked = Date().addingTimeInterval(7_200)
        picker.picker.date = picked
        picker.muteTapped()
        XCTAssertEqual(muted.count, 1)
        XCTAssertEqual(Double(muted[0]), picked.timeIntervalSince1970, accuracy: 60, "the picker keeps to the minute")
        picker.picker.maximumDate = nil
        picker.picker.date = Date().addingTimeInterval(400 * 86_400)
        picker.muteTapped()
        XCTAssertEqual(muted.last, ChatMute.forever)
    }

    // MARK: What the dossier says

    func testTheRowSaysHowThingsStand() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        let russian = Locale(identifier: "ru_RU")
        XCTAssertEqual(ChatNotifications.state(mutedUntil: 0, now: now), .on)
        XCTAssertEqual(ChatNotifications.state(mutedUntil: ChatMute.forever, now: now), .muted)
        let today = Int64(now.timeIntervalSince1970) + 600
        XCTAssertEqual(ChatNotifications.state(mutedUntil: today, now: now), .mutedUntil(Date(timeIntervalSince1970: TimeInterval(today))))
        XCTAssertEqual(ChatNotifications.state(mutedUntil: Int64(now.timeIntervalSince1970), now: now), .on, "run out")

        // Now is 2026-11-30 00:53:20 UTC: an end at 08:30 today is the clock time, one tomorrow has its date.
        XCTAssertEqual(ChatNotifications.timeText(Date(timeIntervalSince1970: 1_796_027_400), now: now, locale: russian, calendar: calendar), "08:30")
        let tomorrow = ChatNotifications.timeText(Date(timeIntervalSince1970: 1_796_113_800), now: now, locale: russian, calendar: calendar)
        XCTAssertTrue(tomorrow.contains("1") && tomorrow.contains("08:30"), tomorrow)
        XCTAssertNotEqual(tomorrow, "08:30")

        XCTAssertEqual(ChatNotifications.valueText(.on, now: now), String(localized: "chat_notify_value_on"))
        XCTAssertEqual(ChatNotifications.valueText(.muted, now: now), String(localized: "chat_notify_value_muted"))
        let until = ChatNotifications.valueText(.mutedUntil(Date(timeIntervalSince1970: 1_796_027_400)), now: now, locale: russian, calendar: calendar)
        XCTAssertEqual(until, String(localized: "chat_notify_value_muted_until_format", "08:30"))
    }

    func testTheContactDossierShowsTheRowInPlaceOfTheSwitch() {
        let dossier = AirDossierView()
        dossier.configure(ChatMuteTests.dossierContent(notifyValue: String(localized: "chat_notify_value_muted")))
        XCTAssertEqual(dossier.notifyRow.valueLabel.text, String(localized: "chat_notify_value_muted"))
        XCTAssertEqual(dossier.notifyRow.accessibilityValue, String(localized: "chat_notify_value_muted"))
        XCTAssertEqual(dossier.notifyRow.accessibilityLabel, String(localized: "chat_notify_row"))
        XCTAssertEqual(dossier.notifyRow.accessibilityIdentifier, "air.chat.dossier.notify")
        XCTAssertTrue(dossier.notifyRow.showsMenuAsPrimaryAction)
        XCTAssertFalse(descendants(of: dossier).contains { $0 is UISwitch }, "the switch Mute is gone")
        XCTAssertTrue(dossier.notifyRow.isDescendant(of: dossier))
    }

    func testTheGroupDossierRowFollowsTheMute() throws {
        let key = randomKey()
        sharedKeys.append(key)
        let (dossier, chat) = try makeGroupDossier(chatIdHex: key)
        host(UINavigationController(rootViewController: dossier))
        XCTAssertEqual(dossier.notifyRow.valueLabel.text, String(localized: "chat_notify_value_on"))
        XCTAssertEqual(dossier.notifyRow.accessibilityIdentifier, "air.group.dossier.notify")

        let menu = try XCTUnwrap(dossier.notifyRow.menuProvider?())
        XCTAssertEqual(menu.children.count, 9)

        ChatNotifications.setMutedUntil(ChatMute.forever, for: chat, groups: nil)
        spin(0.1)
        XCTAssertEqual(dossier.notifyRow.valueLabel.text, String(localized: "chat_notify_value_muted"))
        XCTAssertEqual((dossier.notifyRow.menuProvider?()?.children.first as? UIAction)?.accessibilityIdentifier, "chat.notify.unmute")

        let until = ChatMute.until(.hour, now: Date())
        ChatNotifications.setMutedUntil(until, for: chat, groups: nil)
        spin(0.1)
        let expected = ChatNotifications.valueText(.mutedUntil(Date(timeIntervalSince1970: TimeInterval(until))), now: Date())
        XCTAssertEqual(dossier.notifyRow.valueLabel.text, expected)

        ChatNotifications.setMutedUntil(0, for: chat, groups: nil)
        spin(0.1)
        XCTAssertEqual(dossier.notifyRow.valueLabel.text, String(localized: "chat_notify_value_on"))
    }

    func testTheWordsAreTranslated() {
        assertTranslated(["chat_notify_mute", "chat_notify_unmute", "chat_notify_for_hour", "chat_notify_for_8_hours",
                          "chat_notify_for_12_hours", "chat_notify_for_day", "chat_notify_for_3_days", "chat_notify_until_date",
                          "chat_notify_forever", "chat_notify_picker_title", "chat_notify_picker_mute", "chat_notify_picker_error",
                          "chat_notify_row", "chat_notify_value_on", "chat_notify_value_muted_until_format", "chat_notify_value_muted"])
    }

    // MARK: Helpers

    private let aminaKey = "7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71"
    private let yusufKey = "0B1C2D3E4F5061728394A5B6C7D8E9F00112233445566778899AABBCCDDEEFF0"
    private let groupKey = "C0FFEE00112233445566778899AABBCCDDEEFF00112233445566778899AABBCC"
    private let otherGroupKey = "D0FFEE00112233445566778899AABBCCDDEEFF00112233445566778899AABBCC"

    /// Every view under `view`, depth first.
    private func descendants(of view: UIView) -> [UIView] {
        return view.subviews.flatMap { [$0] + descendants(of: $0) }
    }

    private func makeDirectory() -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("chat-mute-" + UUID().uuidString, isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        directories.append(url)
        return url
    }

    private func makeStore(_ directory: URL) -> AirLocalStore {
        let store = AirLocalStore(sealing: PlainSealing())
        store.attach(directory: directory)
        return store
    }

    /// air-local.json as version 1 wrote it: the contacts' switch "Mute", no muted_until.
    private func writeVersionOneFile(_ directory: URL, mutedKeys: [String], heardKeys: [String]) throws {
        var contacts: [String: Any] = [:]
        for key in mutedKeys {
            contacts[AirLocalStore.hashedKey(key)] = ["hours": [], "muted": true]
        }
        for key in heardKeys {
            contacts[AirLocalStore.hashedKey(key)] = ["hours": [], "muted": false]
        }
        let data = try JSONSerialization.data(withJSONObject: ["version": 2, "contacts": contacts])
        try data.write(to: directory.appendingPathComponent(AirLocalStore.fileName))
    }

    private func groupChat(id: String) throws -> OCTChat {
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.uniqueIdentifier = UUID().uuidString
        chat.isGroup = true
        chat.groupChatIdHex = id
        return chat
    }

    private func randomKey() -> String {
        return (0..<32).map { _ in String(format: "%02X", UInt8.random(in: 0...255)) }.joined()
    }

    private func appClass<T>(_ name: String, as type: T.Type) throws -> T {
        let cls: AnyClass = try XCTUnwrap(NSClassFromString(name), "no class \(name)")
        return unsafeBitCast(cls, to: type)
    }

    /// A group in a profile of the test's own and its dossier, as AirGroupDossierSnapshotTest makes them.
    private func makeGroupDossier(chatIdHex: String) throws -> (AirGroupDossierController, OCTChat) {
        let directory = makeDirectory()
        let realmManagerClass = try appClass("OCTRealmManager", as: OCTRealmManager.Type.self)
        let realmManager = try XCTUnwrap(realmManagerClass.init(databaseFileURL: directory.appendingPathComponent("profile.realm"),
                                                                encryptionKey: nil))
        let chat = try appClass("OCTChat", as: OCTChat.Type.self).init()
        chat.isGroup = true
        chat.groupNumber = 41
        chat.groupName = "Book club"
        chat.groupPeerCount = 1
        chat.groupChatIdHex = chatIdHex
        chat.groupPrivacyState = Int32(OCTToxGroupPrivacyState.public.rawValue)
        realmManager.add(chat)
        let realm: RLMRealm = realmManager.realm
        let groups = OCTSubmanagerGroupsMock()
        groups.realm = realm
        groups.selfRoles[41] = .user
        let path = try XCTUnwrap(Bundle.main.path(forResource: "default-theme", ofType: "yaml"))
        let theme = try Theme(yamlString: String(contentsOfFile: path, encoding: .utf8))
        let dossier = AirGroupDossierController(theme: theme,
                                                chat: chat,
                                                submanagerGroups: groups,
                                                submanagerObjects: OCTSubmanagerObjectsMock(realm: realm),
                                                submanagerChats: OCTSubmanagerChatsMock(realm: realm),
                                                submanagerFiles: OCTSubmanagerFilesMock(),
                                                submanagerFriends: OCTSubmanagerFriendsMock())
        return (dossier, chat)
    }

    private static func dossierContent(notifyValue: String) -> AirDossierContent {
        return AirDossierContent(name: "Amina", statusMessage: "", tile: .person(initials: "A", tone: 1), photo: nil,
                                 initials: "A", link: AirLinkState.none, linkText: "",
                                 notifications: "", notifyValue: notifyValue, verification: "", isVerified: false,
                                 key: String(repeating: "A", count: 64))
    }

    private func host(_ controller: UIViewController) {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 800))
        window.rootViewController = controller
        window.isHidden = false
        controller.view.layoutIfNeeded()
        self.window = window
    }

    private func spin(_ seconds: TimeInterval) {
        RunLoop.main.run(until: Date().addingTimeInterval(seconds))
    }
}

/// Takes notes of the old switch of the groups it is asked to set.
private final class RecordingGroups: OCTSubmanagerGroupsMock {
    private(set) var silent: [Bool] = []

    override func setGroupNotificationsSilent(_ silent: Bool, for chat: OCTChat!) {
        self.silent.append(silent)
    }
}

/// Keeps the sealed part as it is, so that a test needs no keychain.
private struct PlainSealing: AirSealing {
    func seal(_ data: Data, keyId: String) -> Data? {
        return data
    }

    func open(_ data: Data, keyId: String) -> AirUnsealed {
        return .opened(data)
    }
}
