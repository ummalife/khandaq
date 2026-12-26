// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import Foundation

/// KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md 12.15, rules 42 to 52): what the screens of a group with topics
/// read and keep, as Android's ForumTopicScreens: whether a group opens on its list, Show as messages, the topics held
/// as the screens show them, the titles, glyphs and service lines, and what this device keeps of a group's places,
/// which goes with the group. Main thread.
enum ForumTopicScreens {
    /// What stands between a topic's title and the author of its last message in the row of the group (§5).
    static let topicAndAuthor = " \u{203A} "
    /// The glyph of General's tile, in the group's tone.
    static let generalGlyph = "#"
    /// Where Show as messages is kept for a group on this device (decision 2), by the chat's id.
    static let feedKeyPrefix = "khandaq_topic_feed_"
    /// The topics of a group whose screens kept something here (where they were left, their pins), by the chat's id:
    /// what goes with the group (rule 50), as the store of the profile cannot list its keys.
    static let placesKeyPrefix = "khandaq_topic_places_"
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 47, §5): where the draft of a topic is kept, by the key of its
    /// place, "<chat>#<topic>"; General's is the chat's own (OCTChat.enteredText).
    static let draftKeyPrefix = "khandaq_topic_draft_"

    // MARK: - Where a group opens (rule 42)

    /// The groups left in this run, by the chat's id, with when they were seen left: joined again, each is one with
    /// topics again once a topic comes, a row of one or a topic held, or as the profile opens next (rule 42).
    private static var leftAt: [String: TimeInterval] = [:]

    /// Whether the group of `chat` is one with topics here (rule 42): a row of a topic or a topic held labelled it
    /// (OCTForumTopicPlaces), it is not left, and it was not left in this run unless a topic came since.
    static func hasTopics(_ chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        guard !chat.isInvalidated, chat.isGroup, OCTForumTopicPlaces.knowsTopics(ofChat: chat.uniqueIdentifier) else {
            return false
        }
        let chatId: String = chat.uniqueIdentifier
        if groups?.isGroupLeft(for: chat) ?? false {
            if leftAt[chatId] == nil {
                leftAt[chatId] = Date().timeIntervalSince1970
            }
            return false
        }
        guard let since = leftAt[chatId] else {
            return true
        }
        guard topicCame(in: chat, since: since, groups: groups) else {
            return false
        }
        leftAt[chatId] = nil
        return true
    }

    /// Whether a topic came to the group of `chat` after `since`: a topic held (the profile forgets them all as the
    /// group is left, rule 21), or a row of a topic stored after it.
    private static func topicCame(in chat: OCTChat, since: TimeInterval, groups: OCTSubmanagerGroups?) -> Bool {
        if !held(of: chat, groups: groups).isEmpty {
            return true
        }
        guard let realm = chat.realm else {
            return false
        }
        let predicate = NSPredicate(format: "chatUniqueIdentifier == %@ AND forumTopic != nil AND dateInterval > %@",
                                    chat.uniqueIdentifier, NSNumber(value: since))
        return OCTMessageAbstract.objects(in: realm, with: predicate).count > 0
    }

    /// For tests: forgets the groups seen left in this run.
    static func forgetLeftGroups() {
        leftAt.removeAll()
    }

    /// The place the group of `chat` opens on (rule 42): the list of its topics (nil), its feed with Show as messages
    /// on, General with a text shared to it (decision 6); a group without topics opens as before (.group).
    static func openingPlace(of chat: OCTChat, groups: OCTSubmanagerGroups?, sharesText: Bool = false,
                             in defaults: ProfileKeyValues = SpaceDefaults.current) -> ForumTopicPlace? {
        guard hasTopics(chat, groups: groups) else {
            return .group
        }
        if sharesText {
            return .general
        }
        return showsAsMessages(chat.uniqueIdentifier, in: defaults) ? .feed : nil
    }

    /// The place a message of the group of `chat` opens on, found in the list of chats or in the gallery (rules 42 and
    /// 51): the feed with Show as messages on, else the place it stands in; .group for a group without topics.
    static func placeOfMessage(_ message: OCTMessageAbstract, in chat: OCTChat, groups: OCTSubmanagerGroups?,
                               in defaults: ProfileKeyValues = SpaceDefaults.current) -> ForumTopicPlace {
        guard hasTopics(chat, groups: groups) else {
            return .group
        }
        if showsAsMessages(chat.uniqueIdentifier, in: defaults) {
            return .feed
        }
        return ForumTopicPlace.of(topic: message.isInvalidated ? nil : topicOfRow(message))
    }

    /// The topic a row stands in, as the row keeps it (OCTMessageAbstract.forumTopic): nil for General and for an id
    /// that is none.
    static func topicOfRow(_ message: OCTMessageAbstract) -> String? {
        guard let topic = message.forumTopic, OCTForumTopicRules.isTopicId(topic) else {
            return nil
        }
        return topic
    }

    // MARK: - Show as messages (decision 2: for the group, on this device)

    static func showsAsMessages(_ chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) -> Bool {
        return (defaults.object(forKey: feedKeyPrefix + chatId) as? NSNumber)?.boolValue ?? false
    }

    static func setShowsAsMessages(_ on: Bool, chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) {
        guard !chatId.isEmpty else {
            return
        }
        if on {
            defaults.set(NSNumber(value: true), forKey: feedKeyPrefix + chatId)
        }
        else {
            defaults.removeObject(forKey: feedKeyPrefix + chatId)
        }
    }

    // MARK: - What the places of a group keep here, and its going (rules 47 and 50)

    /// The topics whose screens kept something here for the chat.
    static func keptTopics(ofChat chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) -> [String] {
        return (defaults.stringArray(forKey: placesKeyPrefix + chatId) ?? []).filter { OCTForumTopicRules.isTopicId($0) }
    }

    /// A screen of `place` keeps something for itself here from now on: its topic goes with the group (groupGone).
    static func keeps(_ place: ForumTopicPlace, ofChat chatId: String,
                      in defaults: ProfileKeyValues = SpaceDefaults.current) {
        guard let topic = place.topicId, !chatId.isEmpty else {
            return
        }
        var kept = keptTopics(ofChat: chatId, in: defaults)
        guard !kept.contains(topic) else {
            return
        }
        kept.append(topic)
        defaults.set(kept, forKey: placesKeyPrefix + chatId)
    }

    /// The group was left (rule 21): it is no group with topics any more, and Show as messages goes with that. What its
    /// places keep stays with the history kept: where each was left, their pins, their marks of reading, which still
    /// count its unread.
    static func groupLeft(_ chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) {
        guard !chatId.isEmpty else {
            return
        }
        setShowsAsMessages(false, chatId: chatId, in: defaults)
    }

    /// The group went from this device (deleted, rule 50): what this device kept for its places goes with it: where
    /// each was left, their pins, their marks of reading, and Show as messages; a topic's draft and reply begun too.
    /// General's are the chat's own, which go with it.
    static func groupGone(_ chatId: String, in defaults: ProfileKeyValues = SpaceDefaults.current) {
        guard !chatId.isEmpty else {
            return
        }
        for topic in keptTopics(ofChat: chatId, in: defaults) {
            let key = ForumTopicPlace.topic(topic).viewKey(chatId)
            ResumePlaceStore.chatGone(key, in: defaults)
            ChatPinStore.clearPins(forChat: key, in: defaults)
            defaults.removeObject(forKey: draftKeyPrefix + ForumTopicPlace.topic(topic).chatKey(chatId))
            ChatReplyController.forgetPending(forChatId: ForumTopicPlace.topic(topic).chatKey(chatId), in: defaults)
        }
        ResumePlaceStore.chatGone(ForumTopicPlace.feed.viewKey(chatId), in: defaults)
        defaults.removeObject(forKey: placesKeyPrefix + chatId)
        ForumTopicReadStore.save([:], forChat: chatId, in: defaults)
        setShowsAsMessages(false, chatId: chatId, in: defaults)
    }

    // MARK: - The draft of a place (rule 47, decision 5)

    /// The draft of `place` of the group of `chat`, nil for none: a topic's own, kept by the key of its place; General's,
    /// which the feed and a group without topics share, the chat's (OCTChat.enteredText), as before topics.
    static func draft(of place: ForumTopicPlace, in chat: OCTChat,
                      defaults: ProfileKeyValues = SpaceDefaults.current) -> String? {
        guard !chat.isInvalidated else {
            return nil
        }
        guard let topic = place.topicId else {
            return chat.enteredText
        }
        return defaults.string(forKey: draftKeyPrefix + ForumTopicPlace.topic(topic).chatKey(chat.uniqueIdentifier))
    }

    /// Keeps `text` as the draft of `place` of the group of `chat`, none for nil or no words: a topic's by the key of
    /// its place, whose topic then goes with the group (groupGone); General's through `objects`, as before topics.
    static func keepDraft(_ text: String?, of place: ForumTopicPlace, in chat: OCTChat, objects: OCTSubmanagerObjects,
                          defaults: ProfileKeyValues = SpaceDefaults.current) {
        guard !chat.isInvalidated else {
            return
        }
        let draft = (text?.isEmpty ?? true) ? nil : text
        guard let topic = place.topicId else {
            objects.change(chat, enteredText: draft)
            return
        }
        let chatId: String = chat.uniqueIdentifier
        let key = draftKeyPrefix + ForumTopicPlace.topic(topic).chatKey(chatId)
        guard let words = draft else {
            defaults.removeObject(forKey: key)
            return
        }
        defaults.set(words, forKey: key)
        keeps(place, ofChat: chatId, in: defaults)
    }

    // MARK: - A topic closed to us (rules 53 and 60)

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, rules 53 and 60): whether the topic `topic` of the group of
    /// `chat` takes nothing of ours: it is held closed, and the role toxcore gives us now manages none (12.1); a founder
    /// and a moderator still write in it. General, a topic not held or held open, and a group toxcore does not run (no
    /// role to tell) take what we write, as a group does. The role is asked only of a topic closed. Android's
    /// ForumTopicScreens.closedToUs.
    static func closedToUs(_ topic: String?, in chat: OCTChat, groups: OCTSubmanagerGroups?) -> Bool {
        guard let topic = topic, OCTForumTopicRules.isTopicId(topic), let groups = groups, !chat.isInvalidated,
              chat.groupNumber >= 0, let held = held(of: chat, groups: groups)[topic], held.closed else {
            return false
        }
        return closed(held, toRole: groups.selfRole(in: chat))
    }

    /// closedToUs of the topic held as `held` to our role `role`: a closed one to a member and an observer. Pure.
    static func closed(_ held: OCTForumTopicHeld?, toRole role: OCTToxGroupRole) -> Bool {
        guard let held = held, held.closed else {
            return false
        }
        return role == .user || role == .observer
    }

    // MARK: - The topics held, as the screens show them

    /// The topics held for each group, by its chat id in upper case, as read last; a group's goes as what it holds
    /// changes (kOCTGroupForumTopicsChangedNotification).
    private static var heldByGroup: [String: [String: OCTForumTopicHeld]] = [:]

    /// Forgets what was read of the topics of the group as they change; installed as the first read is made.
    private static let heldWatch: NSObjectProtocol = NotificationCenter.default.addObserver(
            forName: .octGroupForumTopicsChanged, object: nil, queue: nil) { note in
        heldChanged(groupId: note.userInfo?[kOCTGroupForumTopicsChangedGroupIdKey] as? String)
    }

    /// The topics held for the group of `chat`, by their ids; read once and kept until they change.
    static func held(of chat: OCTChat, groups: OCTSubmanagerGroups?) -> [String: OCTForumTopicHeld] {
        _ = heldWatch
        guard !chat.isInvalidated, let groupId = chat.groupChatIdHex?.uppercased(), OCTGroupPhoto.isChatId(groupId),
              let groups = groups else {
            return [:]
        }
        if let kept = heldByGroup[groupId] {
            return kept
        }
        let read = groups.forumTopicsHeld(in: chat)
        heldByGroup[groupId] = read
        return read
    }

    /// What the group of `groupId` holds changed: read again next time; every group's for none.
    static func heldChanged(groupId: String?) {
        guard let groupId = groupId?.uppercased(), !groupId.isEmpty else {
            heldByGroup.removeAll()
            return
        }
        heldByGroup[groupId] = nil
    }

    /// A topic's title as the screens show it (rule 34): display-safe as a group's name (docs/NAMES.md §8); Unnamed
    /// topic for a topic not held, one held with no name and a name that comes out empty.
    static func title(of held: OCTForumTopicHeld?) -> String {
        return NameDisplay.text(held?.titleText) ?? String(localized: "air_forum_topic_unnamed")
    }

    /// The title of a place as its screen shows it: General's word, a topic's title; nil for the group and its feed.
    static func title(of place: ForumTopicPlace, in chat: OCTChat, groups: OCTSubmanagerGroups?) -> String? {
        switch place {
            case .general:
                return String(localized: "air_forum_topic_general")
            case .topic(let id):
                return title(of: held(of: chat, groups: groups)[id])
            case .group, .feed:
                return nil
        }
    }

    /// The glyph of a topic's tile (§5): its icon, an emoji, unless this device hides that emoji (EmojiShown); else the
    /// first letter of the title it shows.
    static func glyph(of held: OCTForumTopicHeld?, shownTitle: String) -> String {
        let icon = held?.iconText ?? ""
        if !icon.isEmpty && EmojiShown.offered(icon) {
            return icon
        }
        return firstLetter(shownTitle)
    }

    /// The first character of `text` as a reader sees one, in capitals; "" for none.
    static func firstLetter(_ text: String) -> String {
        guard let first = text.trimmingCharacters(in: .whitespacesAndNewlines).first else {
            return ""
        }
        return String(first).uppercased()
    }

    /// The tone of the tile of a place: General's is the group's, a topic's that of its id.
    static func tone(of place: ForumTopicPlace, chatId: String) -> Int {
        return AirTone.index(for: place.topicId ?? chatId)
    }

    // MARK: - The row of the group in the list of chats (rule 48)

    /// The author part of the row of a group in the list of chats (§5, decision 4): the topic its last message stands
    /// in, then its author ("Topic › Author"); the topic alone for a message with no author shown, the author alone in
    /// General. The author alone too in a group this device knows no topics of, a group left here among them.
    static func previewAuthor(of message: OCTMessageAbstract?, author: String, in chat: OCTChat,
                              groups: OCTSubmanagerGroups?) -> String {
        guard let message = message, !message.isInvalidated, let topic = topicOfRow(message),
              hasTopics(chat, groups: groups) else {
            return author
        }
        let shown = NameDisplay.isolate(title(of: held(of: chat, groups: groups)[topic]))
        return author.isEmpty ? shown : shown + topicAndAuthor + NameDisplay.isolate(author)
    }

    // MARK: - An event taken (rules 10 and 49)

    /// Whether the row is an event taken (rule 9), which the screens draw as a service line.
    static func isEventLine(_ message: OCTMessageAbstract) -> Bool {
        return !message.isInvalidated && message.forumTopicTaken && message.messageText != nil
            && !message.groupSystemMessage
    }

    /// Whether the log draws the row as a service line: a system line of the group, or an event taken. No menu, no
    /// Select, no reply, no day mark and no count of new messages below, as a system line.
    static func isServiceLine(_ message: OCTMessageAbstract) -> Bool {
        return message.groupSystemMessage || isEventLine(message)
    }

    /// The service line of an event taken, in the words of this device's language (§7): the line of its op with the
    /// title it sets, or for a close and an open the title held now, as rule 34 shows it. nil for a row that is no
    /// event taken.
    static func eventLine(of message: OCTMessageAbstract, in chat: OCTChat?, groups: OCTSubmanagerGroups?) -> String? {
        guard isEventLine(message), let event = OCTForumTopicRules.readEvent(message.messageText?.text).event else {
            return nil
        }
        let shown: String
        if let named = event.title {
            shown = NameDisplay.text(named) ?? String(localized: "air_forum_topic_unnamed")
        }
        else {
            let heldNow: OCTForumTopicHeld? = chat.flatMap { held(of: $0, groups: groups)[event.topic] }
            shown = title(of: heldNow)
        }
        return String(localized: eventWords(event.op), NameDisplay.isolate(shown))
    }

    /// The key of the line of an op (rule 6): New topic for any op but the three others.
    static func eventWords(_ op: String) -> String {
        switch op {
            case kOCTForumTopicOpEdit:
                return "air_forum_topic_event_edit_format"
            case kOCTForumTopicOpClose:
                return "air_forum_topic_event_close_format"
            case kOCTForumTopicOpOpen:
                return "air_forum_topic_event_open_format"
            default:
                return "air_forum_topic_event_new_format"
        }
    }
}
