// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import SnapKit
import UIKit
import UserNotifications

extension Notification.Name {
    /// KHANDAQ (mute for a time, 30.11.2026): a chat was muted or unmuted, or a mute ran out (ChatNotifications.Clock),
    /// or the app came back to the front: what shows whether a chat is muted reads it again.
    static let chatNotificationsDidChange = Notification.Name("KhandaqChatNotificationsDidChange")
    /// KHANDAQ (push sounds, 30.11.2026): Settings > Notifications > Sound set changed.
    static let soundSetDidChange = Notification.Name("KhandaqSoundSetDidChange")
}

/**
 KHANDAQ (mute for a time, 30.11.2026): a chat's notifications on this device (docs/SOUNDS.md, rule 11). Muting is the
 chat's muted_until (ChatMute), kept in AirLocalStore under the chat's key, as the push preview keys its chats: a
 contact's public key, a group's chat id, in upper case. The old switches are still written as muted for good: a
 contact's `muted` in AirLocalStore, a group's OCTChat.groupNotificationsSilent in Realm, which the wake sets of group
 pushes leave out (objcTox), so the relay never learns a mute for a time.
 */
enum ChatNotifications {
    /// The key a chat's marks are kept under; nil for the Saved chat, and for a group whose chat id is not known yet.
    static func key(of chat: OCTChat) -> String? {
        guard !chat.isInvalidated, !chat.isSavedMessages else {
            return nil
        }
        if chat.isGroup {
            guard let id = chat.groupChatIdHex, id.count == 64 else {
                return nil
            }
            return id.uppercased()
        }
        guard let friend = chat.friends.lastObject() as? OCTFriend, !friend.isInvalidated else {
            return nil
        }
        return friend.publicKey.uppercased()
    }

    /// The chat's muted_until: as stored, else what its old switch says (FOREVER or 0).
    static func mutedUntil(of chat: OCTChat, store: AirLocalStore = .shared) -> Int64 {
        guard !chat.isInvalidated else {
            return 0
        }
        let oldSwitch = chat.isGroup && chat.groupNotificationsSilent ? ChatMute.forever : 0
        guard let key = key(of: chat) else {
            return oldSwitch
        }
        if chat.isGroup {
            return store.storedMutedUntil(chatKey: key) ?? oldSwitch
        }
        return store.mutedUntil(contactKey: key)
    }

    static func isMuted(_ chat: OCTChat, now: Date = Date(), store: AirLocalStore = .shared) -> Bool {
        return ChatMute.isMuted(mutedUntil(of: chat, store: store), at: now)
    }

    /// Mutes `chat` until `value` (0 unmutes, FOREVER mutes for good), and writes its old switch as muted for good. A
    /// group's switch goes through objcTox, which sends the new wake sets.
    static func setMutedUntil(_ value: Int64, for chat: OCTChat, groups: OCTSubmanagerGroups?, store: AirLocalStore = .shared) {
        guard let key = key(of: chat) else {
            return
        }
        if chat.isGroup {
            store.setMutedUntil(value, chatKey: key, isContact: false)
            let forever = ChatMute.isForever(value)
            if chat.groupNotificationsSilent != forever {
                groups?.setGroupNotificationsSilent(forever, for: chat)
            }
        }
        else {
            store.setMutedUntil(value, chatKey: key, isContact: true)
        }
        NotificationCenter.default.post(name: .chatNotificationsDidChange, object: nil)
    }

    // MARK: The mute of a topic

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 66): the muted_until of `topic` of the group of `chat` on this
    /// device; 0 for General (nil), whose mute is the group's, and for anything that is no topic of a group.
    static func topicMutedUntil(_ topic: String?, of chat: OCTChat, store: AirLocalStore = .shared) -> Int64 {
        guard let topic = topic, OCTForumTopicRules.isTopicId(topic), !chat.isInvalidated, chat.isGroup,
              let key = key(of: chat) else {
            return 0
        }
        return store.topicMutedUntil(groupKey: key, topic: topic)
    }

    /// Mutes `topic` of the group of `chat` until `value` (0 unmutes, FOREVER mutes for good), on this device alone:
    /// the wake sets of the group stay as they are, and the relay never learns the mute of a topic.
    static func setTopicMutedUntil(_ value: Int64, topic: String, of chat: OCTChat, store: AirLocalStore = .shared) {
        guard OCTForumTopicRules.isTopicId(topic), !chat.isInvalidated, chat.isGroup, let key = key(of: chat) else {
            return
        }
        store.setTopicMutedUntil(value, groupKey: key, topic: topic)
        NotificationCenter.default.post(name: .chatNotificationsDidChange, object: nil)
    }

    /// KHANDAQ (GRP-16, rule 67): whether `place` of the group of `chat` is muted at `now`, as its row in the list of
    /// topics shows it: a topic while its own mute or the group's holds, General and the feed while the group's holds.
    static func isMuted(_ place: ForumTopicPlace, of chat: OCTChat, now: Date = Date(),
                        store: AirLocalStore = .shared) -> Bool {
        return isMuted(chat, now: now, store: store)
            || ChatMute.isMuted(topicMutedUntil(place.topicId, of: chat, store: store), at: now)
    }

    /// The first start of version 2 turns the old switches into muted_until, once per profile (AirLocalStore
    /// convertOldMutes): the contacts' from the store, the groups' from Realm. Run after KhandaqCommunity.restoreSound
    /// on the same start; both are idempotent. True when it ran.
    @discardableResult
    static func convertOldMutes(objects: OCTSubmanagerObjects, store: AirLocalStore = .shared) -> Bool {
        guard !store.oldMutesConverted else {
            return false
        }
        let silent = objects.chats(predicate: NSPredicate(format: "isGroup == YES AND groupNotificationsSilent == YES"))
        var keys: [String] = []
        for index in 0..<silent.count {
            if let key = key(of: silent[index]) {
                keys.append(key)
            }
        }
        let converted = store.convertOldMutes(silentGroups: keys)
        if converted {
            log("Mute: the old switches are muted_until now (\(keys.count) groups)")
        }
        return converted
    }

    /// KHANDAQ (a chat's own sound, 30.11.2026): the chat's sound (docs/SOUNDS.md, rule 10).
    static func sound(of chat: OCTChat, store: AirLocalStore = .shared) -> ChatSound {
        guard let key = key(of: chat) else {
            return .standard
        }
        return ChatSound(stored: store.chatSound(chatKey: key))
    }

    static func setSound(_ sound: ChatSound, for chat: OCTChat, store: AirLocalStore = .shared) {
        guard let key = key(of: chat) else {
            return
        }
        store.setChatSound(sound.stored, chatKey: key)
        NotificationCenter.default.post(name: .chatNotificationsDidChange, object: nil)
    }

    /// A contact's chat is deleted and the contact stays: the chat's own sound goes with it (docs/SOUNDS.md, rule 10).
    /// Its mute stays with the contact, as the switch "Mute" did. A group's marks go when it is left (forget).
    static func chatWillBeDeleted(_ chat: OCTChat, store: AirLocalStore = .shared) {
        // KHANDAQ (inbox #123): the place it was left at goes with it, a group's too (DESIGN-resume-position.md 5).
        if !chat.isInvalidated {
            ResumePlaceStore.chatGone(chat.uniqueIdentifier)
            // KHANDAQ (GRP-16 stage 3, rule 21): and what this device kept of a group's topics for their screens.
            if chat.isGroup {
                ForumTopicScreens.groupGone(chat.uniqueIdentifier)
            }
        }
        guard !chat.isInvalidated, !chat.isGroup, let key = key(of: chat) else {
            return
        }
        store.setChatSound("", chatKey: key)
    }

    /// Forgets what a group had of its own here when the person leaves it (docs/SOUNDS.md, rule 10), the mutes of its
    /// topics among it (GRP-16, docs/DESIGN-group-topics.md rule 66). A contact's go with the contact
    /// (AirLocalStore.forget).
    static func forget(_ chat: OCTChat, store: AirLocalStore = .shared) {
        // KHANDAQ (inbox #123): and the place it was left at.
        if !chat.isInvalidated {
            ResumePlaceStore.chatGone(chat.uniqueIdentifier)
            // KHANDAQ (GRP-16 stage 3, rule 21): a group left is no group with topics any more: Show as messages goes.
            // What its places keep stays with the history kept, and goes with the chat (chatWillBeDeleted).
            if chat.isGroup {
                ForumTopicScreens.groupLeft(chat.uniqueIdentifier)
            }
        }
        guard chat.isGroup, let key = key(of: chat) else {
            return
        }
        store.forgetChat(chatKey: key)
    }

    // MARK: How things stand

    /// What the dossier's row Notifications says (docs/SOUNDS.md, rule 11).
    enum State: Equatable {
        case on
        /// Not muted, with No sound (rule 10).
        case soundOff
        case mutedUntil(Date)
        case muted
    }

    static func state(mutedUntil: Int64, sound: ChatSound = .standard, now: Date) -> State {
        if ChatMute.isForever(mutedUntil) {
            return .muted
        }
        if ChatMute.isMuted(mutedUntil, at: now) {
            return .mutedUntil(Date(timeIntervalSince1970: TimeInterval(mutedUntil)))
        }
        return sound == .noSound ? .soundOff : .on
    }

    static func state(of chat: OCTChat, now: Date = Date(), store: AirLocalStore = .shared) -> State {
        return state(mutedUntil: mutedUntil(of: chat, store: store), sound: sound(of: chat, store: store), now: now)
    }

    static func valueText(_ state: State, now: Date, locale: Locale = AppLanguage.locale, calendar: Calendar = .current) -> String {
        switch state {
            case .on:
                return String(localized: "chat_notify_value_on")
            case .soundOff:
                return String(localized: "chat_notify_value_sound_off")
            case .muted:
                return String(localized: "chat_notify_value_muted")
            case .mutedUntil(let date):
                return String(localized: "chat_notify_value_muted_until_format", timeText(date, now: now, locale: locale, calendar: calendar))
        }
    }

    /// The clock time for today, and a date with the time otherwise, in the person's locale (docs/SOUNDS.md, rule 16).
    static func timeText(_ date: Date, now: Date, locale: Locale, calendar: Calendar) -> String {
        let formatter = DateFormatter()
        formatter.locale = locale
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
        if calendar.isDate(date, inSameDayAs: now) {
            formatter.setLocalizedDateFormatFromTemplate("jmm")
        }
        else if calendar.isDate(date, equalTo: now, toGranularity: .year) {
            formatter.setLocalizedDateFormatFromTemplate("dMMMjmm")
        }
        else {
            formatter.setLocalizedDateFormatFromTemplate("dMMMyjmm")
        }
        return formatter.string(from: date)
    }

    /// The earliest of `values` still ahead of `now` that is not muted for good: when a screen must read the mutes
    /// again.
    static func nextEnd(of values: [Int64], after now: Date) -> Date? {
        return values
            .filter { !ChatMute.isForever($0) && TimeInterval($0) > now.timeIntervalSince1970 }
            .min()
            .map { Date(timeIntervalSince1970: TimeInterval($0)) }
    }

    /// Posts chatNotificationsDidChange when a mute runs out and when the app comes back to the front, so that the
    /// dossier's row and the badges follow the clock while they are on screen (the menus read it when they open).
    /// Nothing else runs when a time runs out: every decision reads muted_until with the clock of its moment.
    final class Clock {
        static let shared = Clock()

        private var timer: Timer?
        private var observers: [NSObjectProtocol] = []
        private var store: AirLocalStore = .shared

        func start(store: AirLocalStore = .shared) {
            stop()
            self.store = store
            let center = NotificationCenter.default
            observers.append(center.addObserver(forName: .airLocalStoreDidChange, object: store, queue: .main) { [weak self] _ in
                self?.schedule()
            })
            observers.append(center.addObserver(forName: .UIApplicationDidBecomeActive, object: nil, queue: .main) { [weak self] _ in
                NotificationCenter.default.post(name: .chatNotificationsDidChange, object: nil)
                self?.schedule()
            })
            schedule()
        }

        func stop() {
            observers.forEach { NotificationCenter.default.removeObserver($0) }
            observers = []
            timer?.invalidate()
            timer = nil
        }

        private func schedule() {
            timer?.invalidate()
            timer = nil
            guard let end = ChatNotifications.nextEnd(of: store.storedMutedUntils, after: Date()) else {
                return
            }
            // A moment past the end, so that the reading at that moment finds the chat heard again.
            let timer = Timer(fire: end.addingTimeInterval(0.5), interval: 0, repeats: false) { [weak self] _ in
                NotificationCenter.default.post(name: .chatNotificationsDidChange, object: nil)
                self?.schedule()
            }
            RunLoop.main.add(timer, forMode: .commonModes)
            self.timer = timer
        }
    }
}

// MARK: - The push extension

extension ChatNotifications {
    /// KHANDAQ (push sounds, 30.11.2026): the record the push extension reads (docs/SOUNDS.md, rule 14): the global set
    /// and the chats of `store` whose sound or muted_until is not the default.
    static func pushRecord(store: AirLocalStore, soundSet: SoundSet) -> PushNotifyRecord {
        return PushNotifyRecord(soundSet: soundSet.rawValue, chats: store.pushNotifyChats)
    }

    /// The pushes of muted chats the extension delivered passive go when the app runs (rule 14).
    static func removeMutedPushes(center: UNUserNotificationCenter = .current()) {
        center.getDeliveredNotifications { notifications in
            let ids = PushSound.mutedIdentifiers(notifications.map { (identifier: $0.request.identifier, userInfo: $0.request.content.userInfo) })
            if !ids.isEmpty {
                center.removeDeliveredNotifications(withIdentifiers: ids)
            }
        }
    }

    /// Keeps the push extension's record in step with the profile's chats and the global set, from the session's start
    /// to its end.
    final class PushMirror {
        static let shared = PushMirror()

        private var observers: [NSObjectProtocol] = []

        func start(store: AirLocalStore = .shared, userDefaults: UserDefaultsManager = UserDefaultsManager()) {
            stop()
            // KHANDAQ (task 18, I8): the extension's record is the main space's; the second space writes none.
            guard !SpaceDefaults.inSecondSpace else {
                return
            }
            let write = {
                PushPreviewStore.mirror(notify: ChatNotifications.pushRecord(store: store, soundSet: userDefaults.soundSet))
            }
            let center = NotificationCenter.default
            observers.append(center.addObserver(forName: .airLocalStoreDidChange, object: store, queue: .main) { _ in
                write()
            })
            observers.append(center.addObserver(forName: .soundSetDidChange, object: nil, queue: .main) { _ in
                write()
            })
            write()
        }

        func stop() {
            observers.forEach { NotificationCenter.default.removeObserver($0) }
            observers = []
        }
    }
}

// MARK: - The menu

/// KHANDAQ (mute for a time, 30.11.2026): "Mute notifications" of a chat's menu (docs/SOUNDS.md, rule 11): the list's
/// context menu holds it as a submenu, the dossier's row Notifications opens its items. A muted chat shows "Unmute"
/// first, then the same items: "Choose sound", "Turn off sound" (or "Turn on sound"), the times.
enum ChatMuteMenu {
    enum Entry: Equatable {
        case unmute
        case chooseSound
        case soundOff
        case soundOn
        case duration(ChatMute.Duration)
        case untilDate
        case forever
    }

    static func entries(mutedUntil: Int64, sound: ChatSound = .standard, now: Date) -> [Entry] {
        var list: [Entry] = []
        if ChatMute.isMuted(mutedUntil, at: now) {
            list.append(.unmute)
        }
        list.append(.chooseSound)
        list.append(sound == .noSound ? .soundOn : .soundOff)
        list += ChatMute.Duration.allCases.map { Entry.duration($0) }
        list += [.untilDate, .forever]
        return list
    }

    static func title(of entry: Entry) -> String {
        switch entry {
            case .unmute:
                return String(localized: "chat_notify_unmute")
            case .chooseSound:
                return String(localized: "chat_notify_choose_sound")
            case .soundOff:
                return String(localized: "chat_notify_sound_off")
            case .soundOn:
                return String(localized: "chat_notify_sound_on")
            case .duration(.hour):
                return String(localized: "chat_notify_for_hour")
            case .duration(.eightHours):
                return String(localized: "chat_notify_for_8_hours")
            case .duration(.twelveHours):
                return String(localized: "chat_notify_for_12_hours")
            case .duration(.day):
                return String(localized: "chat_notify_for_day")
            case .duration(.threeDays):
                return String(localized: "chat_notify_for_3_days")
            case .untilDate:
                return String(localized: "chat_notify_until_date")
            case .forever:
                return String(localized: "chat_notify_forever")
        }
    }

    static func identifier(of entry: Entry) -> String {
        switch entry {
            case .unmute:
                return "chat.notify.unmute"
            case .chooseSound:
                return "chat.notify.sound"
            case .soundOff:
                return "chat.notify.sound.off"
            case .soundOn:
                return "chat.notify.sound.on"
            case .duration(let duration):
                return "chat.notify.for.\(duration.seconds)"
            case .untilDate:
                return "chat.notify.until"
            case .forever:
                return "chat.notify.forever"
        }
    }

    private static func image(of entry: Entry) -> UIImage? {
        switch entry {
            case .unmute:
                return UIImage(systemName: "bell")
            case .chooseSound:
                return UIImage(systemName: "music.note")
            case .soundOff:
                return UIImage(systemName: "speaker.slash")
            case .soundOn:
                return UIImage(systemName: "speaker.wave.2")
            case .duration:
                return AirIcon.image("clock")
            case .untilDate:
                return UIImage(systemName: "calendar")
            case .forever:
                return AirIcon.image("bell-off")
        }
    }

    /// Does what `entry` says for `chat` at `now`; "Choose sound" and "Until a date and time" open their screens
    /// through `present`. `player` plays the previews of "Choose sound".
    static func perform(_ entry: Entry, chat: OCTChat, groups: OCTSubmanagerGroups?, now: Date = Date(),
                        store: AirLocalStore = .shared, player: SoundPreviewing = AlertAudioPlayer.shared,
                        present: (UIViewController) -> Void) {
        guard !chat.isInvalidated else {
            return
        }
        switch entry {
            case .chooseSound:
                let list = AirSoundChoiceController.chatSoundList(chosen: ChatNotifications.sound(of: chat, store: store),
                                                                  globalSet: UserDefaultsManager().soundSet,
                                                                  player: player) { [weak chat] sound in
                    guard let chat = chat, !chat.isInvalidated else {
                        return
                    }
                    ChatNotifications.setSound(sound, for: chat, store: store)
                }
                // Our word, not the system's "Done", which UIKit says in English in the languages it has no words for.
                list.navigationItem.rightBarButtonItem = UIBarButtonItem(title: String(localized: "nav_edit_done"),
                                                                         style: .done, target: list,
                                                                         action: #selector(AirSoundChoiceController.closeTapped))
                present(PortraitNavigationController(rootViewController: list))
            case .soundOff:
                ChatNotifications.setSound(.noSound, for: chat, store: store)
            case .soundOn:
                ChatNotifications.setSound(.standard, for: chat, store: store)
            case .unmute:
                ChatNotifications.setMutedUntil(0, for: chat, groups: groups, store: store)
            case .duration(let duration):
                ChatNotifications.setMutedUntil(ChatMute.until(duration, now: now), for: chat, groups: groups, store: store)
            case .forever:
                ChatNotifications.setMutedUntil(ChatMute.forever, for: chat, groups: groups, store: store)
            case .untilDate:
                let picker = ChatMuteUntilController { [weak chat, weak groups] value in
                    guard let chat = chat, !chat.isInvalidated else {
                        return
                    }
                    ChatNotifications.setMutedUntil(value, for: chat, groups: groups, store: store)
                }
                present(PortraitNavigationController(rootViewController: picker))
        }
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 66): the items of the mute of a topic: a chat's, without those
    /// of the sound, which a topic has not of its own: every place of a group sounds as the group.
    static func topicEntries(mutedUntil: Int64, now: Date) -> [Entry] {
        return entries(mutedUntil: mutedUntil, now: now).filter { entry in
            entry != .chooseSound && entry != .soundOff && entry != .soundOn
        }
    }

    /// Does what `entry` says for `topic` of the group of `chat` at `now`; "Until a date and time" opens its screen
    /// through `present`. The items of the sound are no items of a topic, and do nothing here.
    static func perform(_ entry: Entry, topic: String, of chat: OCTChat, now: Date = Date(),
                        store: AirLocalStore = .shared, present: (UIViewController) -> Void) {
        guard !chat.isInvalidated else {
            return
        }
        switch entry {
            case .unmute:
                ChatNotifications.setTopicMutedUntil(0, topic: topic, of: chat, store: store)
            case .duration(let duration):
                ChatNotifications.setTopicMutedUntil(ChatMute.until(duration, now: now), topic: topic, of: chat,
                                                     store: store)
            case .forever:
                ChatNotifications.setTopicMutedUntil(ChatMute.forever, topic: topic, of: chat, store: store)
            case .untilDate:
                let picker = ChatMuteUntilController { [weak chat] value in
                    guard let chat = chat, !chat.isInvalidated else {
                        return
                    }
                    ChatNotifications.setTopicMutedUntil(value, topic: topic, of: chat, store: store)
                }
                present(PortraitNavigationController(rootViewController: picker))
            case .chooseSound, .soundOff, .soundOn:
                break
        }
    }

    /// KHANDAQ (GRP-16, rule 66): "Mute notifications" of `topic`, for the menu of its screen and of its row in the
    /// list, read when the menu opens; it shows how the topic's own mute stands. Nil for General (nil), whose mute is
    /// the group's, and in a group not known here to have topics, a group left among them.
    static func topicSubmenu(_ topic: String?, of chat: OCTChat, groups: OCTSubmanagerGroups?,
                             present: @escaping (UIViewController) -> Void) -> UIMenu? {
        guard let topic = topic, OCTForumTopicRules.isTopicId(topic), ForumTopicScreens.hasTopics(chat, groups: groups),
              ChatNotifications.key(of: chat) != nil else {
            return nil
        }
        let now = Date()
        let mutedUntil = ChatNotifications.topicMutedUntil(topic, of: chat)
        let children: [UIMenuElement] = topicEntries(mutedUntil: mutedUntil, now: now).map { entry in
            let action = UIAction(title: title(of: entry), image: image(of: entry)) { [weak chat] _ in
                guard let chat = chat else {
                    return
                }
                perform(entry, topic: topic, of: chat, present: present)
            }
            action.accessibilityIdentifier = identifier(of: entry)
            return action
        }
        let muted = ChatMute.isMuted(mutedUntil, at: now)
        let menu = UIMenu(title: String(localized: "chat_notify_mute"),
                          image: muted ? AirIcon.image("bell-off") : UIImage(systemName: "bell"),
                          identifier: UIMenu.Identifier("topic.notify"),
                          children: children)
        if muted {
            menu.subtitle = ChatNotifications.valueText(ChatNotifications.state(mutedUntil: mutedUntil, now: now),
                                                        now: now)
        }
        return menu
    }

    /// The items for `chat`, read when the menu opens.
    static func actions(for chat: OCTChat, groups: OCTSubmanagerGroups?,
                        present: @escaping (UIViewController) -> Void) -> [UIMenuElement] {
        guard ChatNotifications.key(of: chat) != nil else {
            return []
        }
        let now = Date()
        return entries(mutedUntil: ChatNotifications.mutedUntil(of: chat), sound: ChatNotifications.sound(of: chat),
                       now: now).map { entry in
            let action = UIAction(title: title(of: entry), image: image(of: entry)) { [weak chat, weak groups] _ in
                guard let chat = chat else {
                    return
                }
                perform(entry, chat: chat, groups: groups, present: present)
            }
            action.accessibilityIdentifier = identifier(of: entry)
            return action
        }
    }

    /// The items for the dossier's row Notifications; nil for a chat that cannot be muted.
    static func menu(for chat: OCTChat, groups: OCTSubmanagerGroups?,
                     present: @escaping (UIViewController) -> Void) -> UIMenu? {
        let children = actions(for: chat, groups: groups, present: present)
        return children.isEmpty ? nil : UIMenu(title: "", children: children)
    }

    /// The submenu "Mute notifications" for a chat's context menu; nil for a chat that cannot be muted (the Saved
    /// chat, a group whose chat id is not known yet).
    static func submenu(for chat: OCTChat, groups: OCTSubmanagerGroups?,
                        present: @escaping (UIViewController) -> Void) -> UIMenu? {
        let children = actions(for: chat, groups: groups, present: present)
        guard !children.isEmpty else {
            return nil
        }
        let muted = ChatNotifications.isMuted(chat)
        let menu = UIMenu(title: String(localized: "chat_notify_mute"),
                          image: muted ? AirIcon.image("bell-off") : UIImage(systemName: "bell"),
                          identifier: UIMenu.Identifier("chat.notify"),
                          children: children)
        if muted {
            menu.subtitle = ChatNotifications.valueText(ChatNotifications.state(of: chat), now: Date())
        }
        return menu
    }

    /// Presents from the front controller of `view`'s window, for a list that has no controller of its own to
    /// present from (the iPad's).
    static func presenter(from view: UIView) -> (UIViewController) -> Void {
        return { [weak view] controller in
            var front = view?.window?.rootViewController
            while let presented = front?.presentedViewController {
                front = presented
            }
            front?.present(controller, animated: true, completion: nil)
        }
    }
}

// MARK: - The dossier's row

/// KHANDAQ (mute for a time, 30.11.2026): the dossier's row Notifications, in place of the switch "Mute"
/// (docs/SOUNDS.md, rule 11): its value says how things stand, and a tap opens the items of "Mute notifications",
/// read when the menu opens. `inset` is the row's side margin: the contact dossier's rows run flush with its column,
/// the group dossier's keep the margin of its setting rows.
final class AirNotifyRow: UIControl {
    let titleLabel = AirKit.label(.body, color: KQColor.ink, lines: 0)
    let valueLabel = AirKit.label(.label, weight: 400, color: KQColor.ink2, lines: 2)
    /// The items; nil opens nothing.
    var menuProvider: (() -> UIMenu?)?

    let chevron = UIImageView(image: AirIcon.image("chevron-down"))
    /// The leading glyph of a row made with `icon`; nil for any other.
    private(set) var iconView: UIImageView?
    private let texts = UIStackView()

    /// `compact`: KHANDAQ (task 19C, CNT-11) the touch of a row, targetIos high, and space-8 above and below the words,
    /// for the one row of My profile, which keeps the page within its first screen (docs/DESIGN-my-profile.md).
    /// `icon` and `forward`: KHANDAQ (redesign v2, C10 `profile`; on Android AirYouScreen's ownStatusRow) that row as
    /// the kit's: the glyph in the action colour at its start and the chevron to its end, as a row of settings.
    init(inset: CGFloat, compact: Bool = false, icon: String? = nil, forward: Bool = false) {
        super.init(frame: .zero)
        titleLabel.text = String(localized: "chat_notify_row")
        titleLabel.setContentHuggingPriority(UILayoutPriority(rawValue: UILayoutPriority.defaultLow.rawValue - 1), for: .horizontal)
        valueLabel.setContentHuggingPriority(.defaultHigh, for: .horizontal)
        valueLabel.setContentCompressionResistancePriority(.defaultHigh, for: .horizontal)
        if forward {
            // The settings rows' chevron: directional, it points to the end of the row in either direction.
            chevron.image = AirIcon.image("chevron-right")
        }
        chevron.tintColor = forward ? KQColor.ink2 : KQColor.ink3
        chevron.contentMode = .scaleAspectFit
        texts.addArrangedSubview(titleLabel)
        texts.addArrangedSubview(valueLabel)
        texts.spacing = KQSpace.x8
        var arranged: [UIView] = [texts, chevron]
        if let icon = icon {
            let glyph = UIImageView(image: AirIcon.image(icon))
            glyph.tintColor = KQColor.accent
            glyph.contentMode = .scaleAspectFit
            glyph.isAccessibilityElement = false
            glyph.setContentHuggingPriority(.required, for: .horizontal)
            glyph.setContentCompressionResistancePriority(.required, for: .horizontal)
            glyph.snp.makeConstraints {
                $0.size.equalTo(KQSize.icon)
            }
            arranged.insert(glyph, at: 0)
            iconView = glyph
        }
        let stack = UIStackView(arrangedSubviews: arranged)
        stack.axis = .horizontal
        stack.alignment = .center
        stack.spacing = KQSpace.x8
        stack.isUserInteractionEnabled = false
        addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.bottom.equalToSuperview().inset(compact ? KQSpace.x8 : KQSpacing.rowBlock)
            $0.leading.trailing.equalToSuperview().inset(inset)
        }
        chevron.snp.makeConstraints {
            $0.size.equalTo(KQSize.iconSmall)
        }
        snp.makeConstraints {
            $0.height.greaterThanOrEqualTo(compact ? KQSize.targetIos : AirSettingRow.minHeight)
        }
        isAccessibilityElement = true
        accessibilityTraits = UIAccessibilityTraitButton
        accessibilityLabel = titleLabel.text
        isContextMenuInteractionEnabled = true
        showsMenuAsPrimaryAction = true
        arrange()
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    func setValue(_ value: String) {
        valueLabel.text = value
        accessibilityValue = value
    }

    override var isHighlighted: Bool {
        didSet {
            backgroundColor = isHighlighted ? KQColor.selected : .clear
        }
    }

    override func traitCollectionDidChange(_ previousTraitCollection: UITraitCollection?) {
        super.traitCollectionDidChange(previousTraitCollection)
        arrange()
    }

    /// At the accessibility text sizes the value goes under the title, as in the system Settings.
    private func arrange() {
        let under = traitCollection.preferredContentSizeCategory.isAccessibilityCategory
        texts.axis = under ? .vertical : .horizontal
        texts.alignment = under ? .leading : .center
        valueLabel.numberOfLines = under ? 0 : 2
        let rightToLeft = effectiveUserInterfaceLayoutDirection == .rightToLeft
        valueLabel.textAlignment = under ? .natural : (rightToLeft ? .left : .right)
    }

    override func contextMenuInteraction(_ interaction: UIContextMenuInteraction,
                                         configurationForMenuAtLocation location: CGPoint) -> UIContextMenuConfiguration? {
        guard let menu = menuProvider?() else {
            return nil
        }
        return UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { _ in
            return menu
        }
    }
}

// MARK: - Until a date and time

/// "Until a date and time": the system's date and time picker. A time not later than now is refused with "Pick a time
/// later than now"; one more than a year ahead counts as Forever (ChatMute.until(picked:now:)).
final class ChatMuteUntilController: UIViewController {
    /// KHANDAQ (APP-13 i12, docs/SPOKEN.md section 5): what the picker tells a screen reader goes through here; the
    /// tests listen.
    static var post: (UIAccessibilityNotifications, Any?) -> Void = { notification, argument in
        UIAccessibilityPostNotification(notification, argument)
    }

    let picker = UIDatePicker()
    let errorLabel = AirKit.label(.caption, color: KQColor.danger, lines: 0)
    private let onMute: (Int64) -> Void

    init(onMute: @escaping (Int64) -> Void) {
        self.onMute = onMute
        super.init(nibName: nil, bundle: nil)
        title = String(localized: "chat_notify_picker_title")
    }

    required init?(coder aDecoder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = KQColor.bg
        view.accessibilityIdentifier = "chat.notify.picker"
        navigationItem.leftBarButtonItem = UIBarButtonItem(title: String(localized: "alert_cancel"), style: .plain,
                                                           target: self, action: #selector(cancelTapped))
        let mute = UIBarButtonItem(title: String(localized: "chat_notify_picker_mute"), style: .done,
                                   target: self, action: #selector(muteTapped))
        mute.accessibilityIdentifier = "chat.notify.picker.mute"
        navigationItem.rightBarButtonItem = mute

        let now = Date()
        picker.datePickerMode = .dateAndTime
        picker.preferredDatePickerStyle = .inline
        picker.locale = AppLanguage.locale
        picker.minimumDate = now
        picker.date = now.addingTimeInterval(TimeInterval(ChatMute.Duration.hour.seconds))
        picker.accessibilityIdentifier = "chat.notify.picker.date"
        picker.addTarget(self, action: #selector(dateChanged), for: .valueChanged)
        errorLabel.isHidden = true
        errorLabel.accessibilityIdentifier = "chat.notify.picker.error"

        let stack = UIStackView(arrangedSubviews: [picker, errorLabel])
        stack.axis = .vertical
        stack.spacing = KQSpace.x8
        view.addSubview(stack)
        stack.snp.makeConstraints {
            $0.top.equalTo(view.safeAreaLayoutGuide).offset(KQSpace.x16)
            $0.leading.trailing.equalTo(view.safeAreaLayoutGuide).inset(KQSpace.x16)
        }
    }

    /// Mutes until the picked time and closes, or says why it does not: after what VoiceOver says of the tap
    /// (APP-13 i12), where it was said at once.
    @objc func muteTapped() {
        guard let value = ChatMute.until(picked: picker.date, now: Date()) else {
            let words = String(localized: "chat_notify_picker_error")
            errorLabel.text = words
            errorLabel.isHidden = false
            Self.post(UIAccessibilityAnnouncementNotification, TheirVideosAskedFor.queued(words))
            return
        }
        onMute(value)
        dismiss(animated: true, completion: nil)
    }

    @objc private func cancelTapped() {
        dismiss(animated: true, completion: nil)
    }

    @objc private func dateChanged() {
        errorLabel.isHidden = true
    }
}
