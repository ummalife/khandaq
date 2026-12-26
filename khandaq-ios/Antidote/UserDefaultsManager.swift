// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

enum ChatListFilterTab: Int {
    case direct = 0
    case groups = 1
    case favorites = 2

    /// Stable name for the accessibility identifier of the filter bar buttons, so assistive
    /// technology and UI tests can address a tab without depending on its translated title.
    var accessibilityName: String {
        switch self {
            case .direct: return "direct"
            case .groups: return "groups"
            case .favorites: return "favorites"
        }
    }
}

struct ChatListFilterUnreadCounts {
    var direct: Int = 0
    var groups: Int = 0
    var favorites: Int = 0
}

extension Notification.Name {
    /// KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): a chat was pinned or unpinned, or added to favorites or removed from
    /// them (ChatPinsStore, ChatFavoritesStore), from whichever menu: the Contacts page's too, so the chat list shows it.
    static let chatPinsDidChange = Notification.Name("KhandaqChatPinsDidChange")
}

struct ChatFavoritesStore {
    private static let userDefaults = UserDefaultsManager()

    static func favoriteKey(for chat: OCTChat) -> String {
        // KHANDAQ (audit #16): key on the STABLE uniqueIdentifier. The old scheme keyed groups on
        // groupChatIdHex, which is empty right after create/join and only fills to 64 chars once the
        // NGC id syncs, so a group favorited early was stored under "chat:<uid>" but later looked up
        // under "group:<hex>", silently dropping the star and orphaning the entry.
        return (chat.isGroup ? "group:" : "chat:") + chat.uniqueIdentifier
    }

    /// KHANDAQ (wave 1, 30.11.2026): the keys `favoriteKey` gives a chat with this unique identifier, a group or not,
    /// for a chat that is gone and can no longer say which it was.
    static func possibleKeys(forChatIdentifier identifier: String) -> [String] {
        return ["chat:" + identifier, "group:" + identifier]
    }

    static func isFavorite(chat: OCTChat) -> Bool {
        return userDefaults.favoriteChatKeys.contains(favoriteKey(for: chat))
    }

    @discardableResult
    static func toggle(chat: OCTChat) -> Bool {
        var keys = userDefaults.favoriteChatKeys
        let key = favoriteKey(for: chat)
        let nowFavorite: Bool
        if keys.contains(key) {
            keys.remove(key)
            nowFavorite = false
        }
        else {
            keys.insert(key)
            nowFavorite = true
        }
        userDefaults.favoriteChatKeys = keys
        NotificationCenter.default.post(name: .chatPinsDidChange, object: nil)
        return nowFavorite
    }
}

/// KHANDAQ (wave 1, 30.11.2026): the chats pinned at the top of the list, as in Telegram (owner: "Saved Messages can be
/// pinned at the very top too, rather than at the end"). Saved Messages is pinned unless the person unpinned it
/// (`savedUnpinned`); every other chat the person pins stands under it, the one pinned last first (`pinnedChatKeys`, the
/// keys of the stars, ChatFavoritesStore), up to `limit` of them; Khandaq Community, pinned by the app, stands last of
/// them and is neither pinned nor unpinned here. Kept on this device, as the stars are.
struct ChatPinsStore {
    /// How many chats the person may pin, Saved Messages and Khandaq Community not counted.
    static let limit = 5

    /// What the toast says when a chat over the limit is not pinned.
    static var limitText: String {
        return String(localized: "air_pin_limit", limit)
    }

    /// The pins as stored at one moment, read once for a whole list.
    struct Pins: Equatable {
        /// The keys of the chats the person pinned, the one pinned last first.
        var keys: [String]
        var savedUnpinned: Bool

        /// The place of `chat` among the pinned, from the top: 0 for Saved Messages, then the chats the person
        /// pinned; nil for a chat that is not pinned, and for Khandaq Community, which the app pins below them.
        func order(of chat: OCTChat) -> Int? {
            if chat.isSavedMessages {
                return savedUnpinned ? nil : 0
            }
            guard !KhandaqCommunity.isCommunity(chat) else {
                return nil
            }
            return keys.firstIndex(of: ChatFavoritesStore.favoriteKey(for: chat)).map { $0 + 1 }
        }
    }

    enum Change: Equatable {
        case pinned
        case unpinned
        /// Not pinned: `limit` chats are pinned already.
        case limitReached
    }

    private static let userDefaults = UserDefaultsManager()

    static var current: Pins {
        return Pins(keys: userDefaults.pinnedChatKeys, savedUnpinned: userDefaults.savedUnpinned)
    }

    static func isPinned(chat: OCTChat) -> Bool {
        return current.order(of: chat) != nil
    }

    /// Khandaq Community is pinned by the app: its row offers neither Pin nor Unpin.
    static func canToggle(chat: OCTChat) -> Bool {
        return !KhandaqCommunity.isCommunity(chat)
    }

    /// Pins `chat` above the chats pinned before it, or unpins it. Only the pinned chats among `liveChatKeys` (the
    /// keys of the chats of this profile; those of another profile stay stored) count against the limit.
    @discardableResult
    static func toggle(chat: OCTChat, liveChatKeys: Set<String>) -> Change {
        if chat.isSavedMessages {
            let pinning = userDefaults.savedUnpinned
            userDefaults.savedUnpinned = !pinning
            NotificationCenter.default.post(name: .chatPinsDidChange, object: nil)
            return pinning ? .pinned : .unpinned
        }
        guard canToggle(chat: chat) else {
            return .unpinned
        }
        let key = ChatFavoritesStore.favoriteKey(for: chat)
        var keys = userDefaults.pinnedChatKeys
        if let index = keys.firstIndex(of: key) {
            keys.remove(at: index)
            userDefaults.pinnedChatKeys = keys
            NotificationCenter.default.post(name: .chatPinsDidChange, object: nil)
            return .unpinned
        }
        guard keys.filter({ liveChatKeys.contains($0) }).count < limit else {
            return .limitReached
        }
        keys.insert(key, at: 0)
        userDefaults.pinnedChatKeys = keys
        NotificationCenter.default.post(name: .chatPinsDidChange, object: nil)
        return .pinned
    }

    /// Forgets the pins of the chats with these unique identifiers: they were deleted.
    static func forgetChats(withIdentifiers identifiers: Set<String>) {
        guard !identifiers.isEmpty else {
            return
        }
        let gone = Set(identifiers.flatMap { ChatFavoritesStore.possibleKeys(forChatIdentifier: $0) })
        let keys = userDefaults.pinnedChatKeys
        let kept = keys.filter { !gone.contains($0) }
        if kept.count != keys.count {
            userDefaults.pinnedChatKeys = kept
        }
    }
}

class UserDefaultsManager {
    var lastActiveProfile: String? {
        get {
            // KHANDAQ (task 18, I9; DESIGN-spaces.md 3.1): the main space's profile, which the second space never names
            // (as a group name, a file name, on My profile) and never changes.
            guard !SpaceDefaults.inSecondSpace else {
                return nil
            }
            return stringForKey(Keys.LastActiveProfile)
        }
        set {
            guard !SpaceDefaults.inSecondSpace else {
                return
            }
            setObject(newValue as AnyObject?, forKey: Keys.LastActiveProfile)
        }
    }

    var UDPEnabled: Bool {
        get {
            // KHANDAQ (#5 slow-connect fix): default UDP ON to match Android and get fast DHT connect.
            // With UDP off, tox_bootstrap (UDP DHT) is a no-op and first connect is slow. The Advanced
            // toggle still lets privacy-conscious users turn it back off (setBool persists their choice).
            return boolForKey(Keys.UDPEnabled, defaultValue: NetworkSwitches.newProfile.udp)
        }
        set {
            setBool(newValue, forKey: Keys.UDPEnabled)
        }
    }

    /// KHANDAQ (NET-04, docs/PARITY-settings.md "Network"): Use IPv6, on by default as on the desktop and Android: an
    /// IPv6 socket, which takes IPv4 too; off, an IPv4 socket alone. Read as the core starts (NetworkSwitches).
    var IPv6Enabled: Bool {
        get {
            return boolForKey(Keys.IPv6Enabled, defaultValue: NetworkSwitches.newProfile.ipv6)
        }
        set {
            setBool(newValue, forKey: Keys.IPv6Enabled)
        }
    }

    /// KHANDAQ (NET-04): Find contacts on the local network (toxcore's LAN discovery), on by default as on the desktop
    /// and Android, off by default in a run of the tests (NetworkSwitches.isTestRun); it works only with UDP
    /// (NetworkSwitches). Read as the core starts.
    var localDiscoveryEnabled: Bool {
        get {
            return boolForKey(Keys.LocalDiscoveryEnabled, defaultValue: NetworkSwitches.newProfile.localNetwork)
        }
        set {
            setBool(newValue, forKey: Keys.LocalDiscoveryEnabled)
        }
    }

    var EchobotAdded: Bool {
        get {
            return boolForKey(Keys.EchobotAdded, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.EchobotAdded)
        }
    }

    /// KHANDAQ (docs/PARITY-settings.md, Differences that stay; 26.12.2026): whether the rows of Settings that only a
    /// debug build shows are read: Debug Mode and Always show date on Messages of Debugging, and Longer Background Mode
    /// of Network. The build gives its value; the tests change it, through @testable, and nothing else does. A debug
    /// build reads what is kept; a release takes each row at its default, whatever value a debug build, a restored
    /// backup or a release before 17.06.2026 kept, as nothing in it can set the row back. The kept values stay, for the
    /// debug builds.
    #if DEBUG
    static var readsDeveloperRows = true
    #else
    static var readsDeveloperRows = false
    #endif

    var DebugMode: Bool {
        get {
            // KHANDAQ (call-screen report, 17 Aug): Android shipped its call-screen debug telemetry to
            // a real user because nothing gated it. iOS gates the equivalent on this flag, but only the
            // TOGGLE is compiled out of release (SettingsMainController); the stored value survives in
            // UserDefaults, so a device that had it on in a debug build (a tester's phone, a restored
            // backup) keeps showing "rx:... sendV:... feed:..." over a call on release with no way to turn it
            // off. Force it off wherever it cannot be turned back off: readsDeveloperRows does, as for the other rows
            // only a debug build shows.
            return developerRow(Keys.DebugMode, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.DebugMode)
        }
    }

    /// KHANDAQ (26.12.2026): Always show date on Messages, a row of Debugging, which only a debug build shows; a
    /// release takes it on (readsDeveloperRows).
    var DateonmessageMode: Bool {
        get {
            return developerRow(Keys.DateonmessageMode, defaultValue: true)
        }
        set {
            setBool(newValue, forKey: Keys.DateonmessageMode)
        }
    }

    /// KHANDAQ (26.12.2026): Longer Background Mode, a row of Network that only a debug build shows; a release takes it
    /// off (readsDeveloperRows), so it no longer pushes our own device.
    var LongerbgMode: Bool {
        get {
            return developerRow(Keys.LongerbgMode, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.LongerbgMode)
        }
    }

    /// "Show message preview" of the builds before the levels: what a profile without a level starts from.
    var showNotificationPreview: Bool {
        get {
            return boolForKey(Keys.ShowNotificationsPreview, defaultValue: true)
        }
        set {
            setBool(newValue, forKey: Keys.ShowNotificationsPreview)
            // KHANDAQ (task 18, I8): the extension's items are the main space's.
            guard !SpaceDefaults.inSecondSpace else {
                return
            }
            // KHANDAQ (0.2.64): the push extension words previews by it too, and reads it from the Keychain.
            PushPreviewStore.mirror(showContent: newValue, language: AppLanguage.current)
        }
    }

    /**
     KHANDAQ (task 18, I6; docs/DESIGN-spaces.md 9.2, F9): what a notification shows, the four levels, in place of "show
     message preview". Without one kept, the level that setting maps to: on, Normal; off, No text, which shows the name
     as the setting did. The push extension reads it from the Keychain, and keeps the names of contacts and groups only
     at No text and Normal (9.6).
     */
    var notificationLevel: NotifyLevel {
        get {
            guard SpaceDefaults.object(forKey: Keys.NotificationLevel) != nil else {
                // KHANDAQ (task 18, I8; DESIGN-spaces.md 9.2, F9): the second space starts at Off.
                return SpaceDefaults.inSecondSpace ? .off : NotifyLevel.ofShowText(showNotificationPreview)
            }
            return NotifyLevel.of(intForKey(Keys.NotificationLevel, defaultValue: NotifyLevel.normal.rawValue))
        }
        set {
            setInt(newValue.rawValue, forKey: Keys.NotificationLevel)
            // KHANDAQ (task 18, I8): the extension's items are the main space's; the second space's level stays in it.
            guard !SpaceDefaults.inSecondSpace else {
                // KHANDAQ (SEC-05, R2 I4): Off revokes its route id, and leaving Off registers it again.
                KhandaqPushRoutes.shared.secondLevelChanged(newValue)
                return
            }
            PushPreviewStore.mirror(level: newValue)
            PushNameMirror.levelChanged(newValue)
            // KHANDAQ (SEC-05): Off registers no push, and leaving it registers again.
            KhandaqPushManager.shared.levelChanged(newValue)
        }
    }

    /// KHANDAQ (task 19C, SET-03): Settings > Chats > Hide emoji of living beings, off at first, as on Android and the
    /// desktop. KHANDAQ (task 27, docs/DESIGN-emoji.md): what it hides is the rules' (EmojiShown): in the emoji panel,
    /// the quick reactions, the reactions and every text the app draws; the push extension reads it from the Keychain.
    var hideLivingEmoji: Bool {
        get {
            return boolForKey(Keys.HideLivingEmoji, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.HideLivingEmoji)
            // KHANDAQ (task 18, I8): the extension's items are the main space's.
            guard !SpaceDefaults.inSecondSpace else {
                return
            }
            PushPreviewStore.mirror(hidesLivingBeings: newValue)
        }
    }

    var groupShowSystemMessages: Bool {
        get {
            return boolForKey(Keys.GroupShowSystemMessages, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.GroupShowSystemMessages)
        }
    }

    /// KHANDAQ (task 43, SET-16; docs/VIDEO-MESSAGES.md section 2 "Mirror video messages"): Settings > Chats > Mirror
    /// video messages, off at first, as on Android. On, a circle of the front camera is written as its live circle shows
    /// it, mirrored (VideoMessageRecorder reads it as a recording starts). A setting of this device: each space keeps its
    /// own, and no backup carries it.
    var mirrorVideoMessages: Bool {
        get {
            return boolForKey(Keys.MirrorVideoMessages, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.MirrorVideoMessages)
        }
    }

    /// KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md 4.4): Settings > Chats > Double-tap reaction, as it is kept: an
    /// emoji, or "off"; nil until the person chooses, a thumbs up (QuickReaction.value). A setting of this device: each
    /// space keeps its own, and no backup carries it.
    var doubleTapReaction: String? {
        get {
            return stringForKey(Keys.DoubleTapReaction)
        }
        set {
            if let newValue = newValue {
                setObject(newValue as NSString, forKey: Keys.DoubleTapReaction)
            }
            else {
                removeObjectForKey(Keys.DoubleTapReaction)
            }
        }
    }

    /// KHANDAQ (GRP-08): Settings > Notifications > Groups > Only when someone mentions you, off until the person turns
    /// it on, as on the desktop. On, a group's message that does not mention us counts on the group's row without a
    /// sound, a band or a notification (GroupMentionsOnly). The push extension reads it from the Keychain.
    var groupMentionsOnly: Bool {
        get {
            return boolForKey(Keys.GroupMentionsOnly, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.GroupMentionsOnly)
            // The groups it holds back count on the app icon's badge no more, or again.
            NotificationCenter.default.post(name: .chatNotificationsDidChange, object: nil)
            // The extension's items are the main space's.
            guard !SpaceDefaults.inSecondSpace else {
                return
            }
            PushPreviewStore.mirror(groupMentionsOnly: newValue)
        }
    }

    /// KHANDAQ (ideas 1): Settings > Privacy > Send read receipts, on until the person turns it off. Off,
    /// no read receipt leaves this device (AirSeenGate, and objcTox drops one that waited); the receipts
    /// of other people still show.
    var sendReadReceipts: Bool {
        get {
            return boolForKey(Keys.SendReadReceipts, defaultValue: true)
        }
        set {
            setBool(newValue, forKey: Keys.SendReadReceipts)
        }
    }

    /// KHANDAQ (ideas 1): Settings > Privacy > Show that I'm typing, on until the person turns it off.
    /// Off, the field never tells the other side that something is being typed (AirTypingGate).
    var sendTypingIndicator: Bool {
        get {
            return boolForKey(Keys.SendTypingIndicator, defaultValue: true)
        }
        set {
            setBool(newValue, forKey: Keys.SendTypingIndicator)
        }
    }

    /// KHANDAQ (sounds, 29.11.2026): Settings > Notifications > Sounds in chat, on until the person turns it
    /// off: message_in and message_out (docs/SOUNDS.md, rule 7). The notification sound stays with the system.
    var chatSoundsEnabled: Bool {
        get {
            return boolForKey(Keys.ChatSounds, defaultValue: true)
        }
        set {
            setBool(newValue, forKey: Keys.ChatSounds)
        }
    }

    /// KHANDAQ (task 19C, NOT-09): Settings > Notifications > Sound while Busy, off until the person turns it on, as on
    /// the desktop: while our status is Busy messages come without a sound (AirOwnStatus).
    var busySound: Bool {
        get {
            return boolForKey(Keys.BusySound, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.BusySound)
        }
    }

    /// KHANDAQ (sound sets, 30.11.2026): Settings > Notifications > Sound set (docs/SOUNDS.md, rule 9), Drops until the
    /// person picks another. Stored as the set's id, so an id a newer version wrote reads as Drops here.
    var soundSet: SoundSet {
        get {
            return SoundSet(id: stringForKey(Keys.SoundSet))
        }
        set {
            setObject(newValue.rawValue as AnyObject, forKey: Keys.SoundSet)
            // KHANDAQ (push sounds, 30.11.2026): and into the push extension's record (ChatNotifications.PushMirror).
            NotificationCenter.default.post(name: .soundSetDidChange, object: nil)
        }
    }

    /// KHANDAQ (ideas 1): how fast voice notes play, 1, 1.25, 1.5 or 2 times (VoicePlaybackSpeed); one choice for
    /// the whole app, changed with a tap on the speed of the note that plays.
    var voicePlaybackSpeed: Float {
        get {
            return (SpaceDefaults.object(forKey: Keys.VoicePlaybackSpeed) as? NSNumber)?.floatValue ?? 1
        }
        set {
            setObject(NSNumber(value: newValue), forKey: Keys.VoicePlaybackSpeed)
        }
    }

    /// KHANDAQ (task 7): how fast audio files play, as voice notes do (VoicePlaybackSpeed); one choice for every audio
    /// file of the app, apart from that of the voice notes.
    var audioFilePlaybackSpeed: Float {
        get {
            return (SpaceDefaults.object(forKey: Keys.AudioFilePlaybackSpeed) as? NSNumber)?.floatValue ?? 1
        }
        set {
            setObject(NSNumber(value: newValue), forKey: Keys.AudioFilePlaybackSpeed)
        }
    }

    var darkModeEnabled: Bool {
        get {
            return boolForKey(Keys.DarkModeEnabled, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.DarkModeEnabled)
        }
    }

    /// The theme this phone showed before the appearance moved into each profile (task 16): a profile
    /// that opens without an appearance of its own takes it, and nothing writes it any more. Until a
    /// choice was made, the app followed the system. The old dark switch is carried over: on stays
    /// dark, everything else follows the system (an "off" switch cannot be told apart from a switch
    /// nobody ever touched).
    var themePreference: ThemePreference {
        get {
            if let raw = stringForKey(Keys.ThemePreference), let value = ThemePreference(rawValue: raw) {
                return value
            }
            return boolForKey(Keys.DarkModeEnabled, defaultValue: false) ? .dark : .system
        }
        set {
            setObject(newValue.rawValue as AnyObject, forKey: Keys.ThemePreference)
        }
    }

    /// A theme named at launch (`-user-info/theme-preference dark`, the store screenshots): it holds
    /// for that run over the profile's own, which it does not change.
    var launchThemePreference: ThemePreference? {
        let arguments = UserDefaults.standard.volatileDomain(forName: UserDefaults.argumentDomain)
        return (arguments[Keys.ThemePreference] as? String).flatMap(ThemePreference.init(rawValue:))
    }

    var chatListFilterTab: ChatListFilterTab {
        get {
            let raw = intForKey(Keys.ChatListFilterTab, defaultValue: ChatListFilterTab.direct.rawValue)
            return ChatListFilterTab(rawValue: raw) ?? .direct
        }
        set {
            setInt(newValue.rawValue, forKey: Keys.ChatListFilterTab)
        }
    }

    var favoriteChatKeys: Set<String> {
        get {
            guard let array = stringArrayForKey(Keys.FavoriteChatKeys) else {
                return []
            }
            return Set(array)
        }
        set {
            setObject(Array(newValue) as AnyObject?, forKey: Keys.FavoriteChatKeys)
        }
    }

    /// KHANDAQ (wave 1, 30.11.2026): the keys of the chats the person pinned, the one pinned last first (ChatPinsStore).
    var pinnedChatKeys: [String] {
        get {
            return stringArrayForKey(Keys.PinnedChatKeys) ?? []
        }
        set {
            setObject(newValue as AnyObject?, forKey: Keys.PinnedChatKeys)
        }
    }

    /// KHANDAQ (wave 1, 30.11.2026): the person unpinned Saved Messages, which stands at the bottom of the list then
    /// (ChatPinsStore); pinned while it was never set.
    var savedUnpinned: Bool {
        get {
            return boolForKey(Keys.SavedUnpinned, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.SavedUnpinned)
        }
    }

    enum AutodownloadImages: String {
        case Never
        case UsingWiFi
        case Always

        /// KHANDAQ (SET-10, docs/LARGE-FILES.md section 2, vectors downloadChoice): a phone's choices from least to
        /// most, and its default.
        static let inOrder: [AutodownloadImages] = [.Never, .UsingWiFi, .Always]
        static let byDefault = AutodownloadImages.Always
    }

    var autodownloadImages: AutodownloadImages {
        get {
            // KHANDAQ (0.2.57): files download by themselves unless the person says otherwise, the owner's
            // decision of 2026-11-16 ("all files"). The rule reaches only 1:1 files, and those come only from
            // contacts the person accepted: Tox carries a file between friends alone, and AutomationCoordinator
            // looks at nothing else (group files have no sender there). The public Community group gets its
            // own rule in a separate task. Up to 200 MB (AutomationCoordinator); a bigger file waits for a tap.
            let defaultValue = AutodownloadImages.byDefault

            guard let string = stringForKey(Keys.AutodownloadImages) else {
                return defaultValue
            }
            return AutodownloadImages(rawValue: string) ?? defaultValue
        }
        set {
            setObject(newValue.rawValue as AnyObject?, forKey: Keys.AutodownloadImages)
        }
    }

    /// Set by Log out on "You", cleared by the next login with the password (see SessionAutoLogin).
    var loggedOutByUser: Bool {
        get {
            return boolForKey(Keys.LoggedOutByUser, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.LoggedOutByUser)
        }
    }

    /// KHANDAQ (NET-03, NET-04, NET-06): Use UDP, Use IPv6 and Find contacts on the local network as a new profile has
    /// them.
    func resetNetworkSwitches() {
        removeObjectForKey(Keys.UDPEnabled)
        removeObjectForKey(Keys.IPv6Enabled)
        removeObjectForKey(Keys.LocalDiscoveryEnabled)
    }

    /// KHANDAQ (task 19C, NET-02): the person's own SOCKS5 proxy, as on Android and the desktop. Off by default; the
    /// address and the port are kept as typed, and OwnProxy reads them.
    var ownProxyEnabled: Bool {
        get {
            return boolForKey(Keys.OwnProxyEnabled, defaultValue: false)
        }
        set {
            setBool(newValue, forKey: Keys.OwnProxyEnabled)
        }
    }

    var ownProxyHost: String {
        get {
            return stringForKey(Keys.OwnProxyHost) ?? ""
        }
        set {
            setObject(newValue as AnyObject?, forKey: Keys.OwnProxyHost)
        }
    }

    var ownProxyPort: String {
        get {
            return stringForKey(Keys.OwnProxyPort) ?? OwnProxy.defaultPort
        }
        set {
            setObject(newValue as AnyObject?, forKey: Keys.OwnProxyPort)
        }
    }

    /// KHANDAQ (X-2, docs/PARITY-settings.md "Network"): Proxy type, SOCKS5 or HTTP; SOCKS5 until one is chosen, as every
    /// proxy kept before was.
    var ownProxyKind: OwnProxy.Kind {
        get {
            return OwnProxy.Kind(rawValue: stringForKey(Keys.OwnProxyType) ?? "") ?? .socks5
        }
        set {
            setObject(newValue.rawValue as AnyObject?, forKey: Keys.OwnProxyType)
        }
    }

    /// The proxy of a new profile: off, no address, the usual port, SOCKS5.
    func resetOwnProxy() {
        removeObjectForKey(Keys.OwnProxyEnabled)
        removeObjectForKey(Keys.OwnProxyHost)
        removeObjectForKey(Keys.OwnProxyPort)
        removeObjectForKey(Keys.OwnProxyType)
    }

    /// KHANDAQ (0.2.57): the first start of 0.2.57 turns automatic downloads on for everyone, once, whatever
    /// was stored before (the owner's decision of 2026-11-16); from then on the person's own choice in the
    /// settings stays as they leave it. Call it at launch, before a session reads the setting. Returns whether
    /// it changed anything.
    @discardableResult
    func applyAutoDownloadDefaultOnce() -> Bool {
        guard !boolForKey(Keys.AutoDownloadDefaultApplied, defaultValue: false) else {
            return false
        }
        autodownloadImages = .Always
        setBool(true, forKey: Keys.AutoDownloadDefaultApplied)
        return true
    }
}

private extension UserDefaultsManager {
    struct Keys {
        static let LastActiveProfile = "user-info/last-active-profile"
        static let EchobotAdded = "user-info/echobot-added"
        static let DebugMode = "user-info/debug-mode"
        static let DateonmessageMode = "user-info/dateonmessage-mode"
        static let UDPEnabled = "user-info/udp-enabled"
        static let IPv6Enabled = "user-info/ipv6-enabled"
        static let LocalDiscoveryEnabled = "user-info/local-discovery-enabled"
        static let OwnProxyEnabled = "user-info/own-proxy-enabled"
        static let OwnProxyHost = "user-info/own-proxy-host"
        static let OwnProxyPort = "user-info/own-proxy-port"
        static let OwnProxyType = "user-info/own-proxy-type"
        static let ShowNotificationsPreview = "user-info/snow-notification-preview"
        static let NotificationLevel = "user-info/notification-level"
        static let LongerbgMode = "user-info/longerbg-mode"
        static let AutodownloadImages = "user-info/autodownload-images"
        static let AutoDownloadDefaultApplied = "user-info/auto_download_default_v0257_applied"
        static let GroupShowSystemMessages = "user-info/group-show-system-messages"
        static let GroupMentionsOnly = "user-info/group-mentions-only"
        static let SendReadReceipts = "user-info/send-read-receipts"
        static let SendTypingIndicator = "user-info/send-typing-indicator"
        static let ChatSounds = "user-info/chat-sounds"
        static let BusySound = "user-info/busy-sound"
        static let HideLivingEmoji = "user-info/hide-living-emoji"
        static let MirrorVideoMessages = "user-info/mirror-video-messages"
        static let DoubleTapReaction = QuickReaction.key
        static let SoundSet = "user-info/sound-set"
        static let VoicePlaybackSpeed = "user-info/voice-playback-speed"
        static let AudioFilePlaybackSpeed = "user-info/audio-file-playback-speed"
        static let DarkModeEnabled = "user-info/dark-mode-enabled"
        static let ThemePreference = "user-info/theme-preference"
        static let ChatListFilterTab = "user-info/chat-list-filter-tab"
        static let FavoriteChatKeys = "user-info/favorite-chat-keys"
        static let PinnedChatKeys = "user-info/pinned-chat-keys"
        static let SavedUnpinned = "user-info/saved-unpinned"
        static let LoggedOutByUser = "user-info/logged-out-by-user"
    }

    // KHANDAQ (task 18, I8; docs/DESIGN-spaces.md 3.1): every key through SpaceDefaults, which keeps those of the open
    // second space in its own store and the rest in UserDefaults, as before.
    func setObject(_ object: AnyObject?, forKey key: String) {
        SpaceDefaults.set(object, forKey: key)
    }

    func stringForKey(_ key: String) -> String? {
        return SpaceDefaults.string(forKey: key)
    }

    func setBool(_ value: Bool, forKey key: String) {
        SpaceDefaults.set(value, forKey: key)
    }

    func boolForKey(_ key: String, defaultValue: Bool) -> Bool {
        if let result = SpaceDefaults.object(forKey: key) {
            return (result as AnyObject).boolValue
        }
        else {
            return defaultValue
        }
    }

    /// A row that only a debug build shows: what is kept where the build reads those rows (readsDeveloperRows), else
    /// its default, with nothing read.
    func developerRow(_ key: String, defaultValue: Bool) -> Bool {
        guard UserDefaultsManager.readsDeveloperRows else {
            return defaultValue
        }
        return boolForKey(key, defaultValue: defaultValue)
    }

    func removeObjectForKey(_ key: String) {
        SpaceDefaults.removeObject(forKey: key)
    }

    func intForKey(_ key: String, defaultValue: Int) -> Int {
        if let value = SpaceDefaults.object(forKey: key) {
            return (value as AnyObject).integerValue ?? defaultValue
        }
        return defaultValue
    }

    func setInt(_ value: Int, forKey key: String) {
        SpaceDefaults.set(value, forKey: key)
    }

    func stringArrayForKey(_ key: String) -> [String]? {
        return SpaceDefaults.stringArray(forKey: key)
    }
}