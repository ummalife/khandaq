// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

import UIKit

/// What a conversation row says and counts, shared by the iPad chat list (ChatListTableManager) and
/// the phone's Air list (AirListDataSource), so both read a chat the same way and no two counters
/// disagree.
enum ChatListContent {
    struct Preview: Equatable {
        enum Kind: Equatable {
            case message
            case draft
            case typing
            /// KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 7): no message to show, "no messages yet".
            case hint
        }

        let text: String
        let kind: Kind
        /// KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 9): the glyph the line opens with, of a photo, a video, a
        /// voice message or an album (ChatListMedia); nil for any other line.
        var glyph: ChatListMedia.Glyph? = nil
        /// KHANDAQ (inbox #256, rule 12): what the message is ("Photo", "Album: 5 photos") when the line shows the words
        /// of its caption: a screen reader hears it before them, as a label; nil otherwise.
        var spokenKind: String? = nil
    }

    /// The line under a conversation's name: "typing" while the friend types, then an unsent draft,
    /// then the last message as the person sees it (reply and mention markup removed).
    static func preview(in chat: OCTChat, friend: OCTFriend?, groups: OCTSubmanagerGroups? = nil) -> Preview {
        if let friend = friend, friend.isTyping {
            return Preview(text: String(localized: "chat_is_typing_text"), kind: .typing)
        }

        if let draft = draftPreview(of: chat.enteredText) {
            return draft
        }

        return preview(of: shownLastMessage(in: chat), in: chat, groups: groups)
    }

    /// The line of an unsent draft, nil for none.
    static func draftPreview(of enteredText: String?) -> Preview? {
        // KHANDAQ (task 27): as drawn, without the emoji the rules hide. KHANDAQ (task 54, docs/CHATLIST-LINE.md rule
        // 6): a draft with no words is none, as an empty one: the line shows the last message.
        guard let draft = enteredText?.trimmingCharacters(in: .whitespacesAndNewlines),
              draft != "(null)",
              var body = lineWords(of: EmojiShown.drawn(draft)) else {
            return nil
        }
        if body.count > 120 {
            let endIndex = body.index(body.startIndex, offsetBy: 117)
            body = String(body[..<endIndex]) + "..."
        }
        return Preview(text: String(localized: "chat_draft_prefix", body), kind: .draft)
    }

    /// KHANDAQ (GRP-16 stage 3): the line of `message` of `chat` as the row of the chat shows its last message; a row
    /// of the list of topics shows the last message of its place so (docs/DESIGN-group-topics.md rule 43).
    static func preview(of message: OCTMessageAbstract?, in chat: OCTChat, groups: OCTSubmanagerGroups? = nil) -> Preview {
        guard let message = message, !message.isInvalidated else {
            // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 7): nothing to show says so, as the row of a contact nobody
            // has written to does: none came, the last went, or every one is past its end.
            return Preview(text: String(localized: "air_hint_no_messages"), kind: .hint)
        }

        // KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 10): an event taken as its service line, in the
        // words of this device; the topics held name a topic closed or reopened.
        if let event = ForumTopicScreens.eventLine(of: message, in: chat, groups: groups) {
            return Preview(text: event, kind: .message)
        }

        // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rules 9 to 12): a photo, a video, a voice message or an album by
        // the glyph of its kind, and a picture or an album with its caption by the words of the caption, whichever of
        // its messages is the last. A caption read in the list as the caption alone, as a text would.
        if let media = ChatListMedia.of(message, in: chat, groups: groups) {
            return Preview(text: media.text, kind: .message, glyph: media.glyph, spokenKind: media.spokenKind)
        }

        return Preview(text: line(of: message, in: chat), kind: .message)
    }

    /// The words of `message` under the name of `chat`, as its last message. KHANDAQ (APP-13 i14): what VoiceOver is
    /// told of a message that comes into the conversation in front, too (AirChatSpeech).
    static func line(of message: OCTMessageAbstract, in chat: OCTChat) -> String {
        // KHANDAQ (30.11.2026, system rows): a group's system line as the conversation draws it (AirSystemLine), never
        // read as a message: a member named like a quote or a place stays words (NAMES.md §6.3).
        if message.groupSystemMessage {
            return AirSystemLine.of(message).text
        }

        if message.messageText != nil {
            // KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 3): on one line, without what is no words at its ends
            // (textWords). A text with no words says what it is a part of: the caption of an album between two people
            // what the album holds, as its items do (MediaAlbumLog.listPreview); any other is "Message". Its line was
            // empty, with its time and its unread beside it.
            if let words = textWords(of: message) {
                return words
            }
            if !chat.isGroup, let tag = MediaAlbum.readTag(message.messageText?.msgv3HashHex, at: .text) {
                return MediaAlbum.title(count: tag.count, videos: tag.videos)
            }
            return String(localized: "chat_list_preview_empty")
        }
        else if let file = message.messageFile {
            // KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 5): a circle by its length, "Video message, 0:12".
            if let ms = VideoMessage.circleMs(of: message, isGroup: chat.isGroup) {
                return VideoMessageWords.line(lengthMs: ms)
            }
            // KHANDAQ (media albums, DESIGN-media-albums.md 5.5): an album by its caption, else by what it holds.
            // KHANDAQ (task 54): a caption with no words is none (MediaAlbumLog.listPreview).
            if let album = MediaAlbumLog.listPreview(of: message, in: chat) {
                return lineWords(of: EmojiShown.line(album)) ?? String(localized: "chat_list_preview_empty")
            }
            return fileLine(fileName: file.fileName, outgoing: message.isOutgoing())
        }
        else if let call = message.messageCall {
            return callPreview(call, outgoing: message.isOutgoing()).text
        }

        // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 3): a message that is neither a text, a file nor a call.
        return String(localized: "chat_list_preview_empty")
    }

    /// The words of the text `message` as the line shows them (rules 1 to 4); nil for a text with no words, and for any
    /// other message. KHANDAQ (inbox #256): the words of a caption too, after the glyph of its picture (ChatListMedia).
    static func textWords(of message: OCTMessageAbstract) -> String? {
        guard message.messageText != nil else {
            return nil
        }
        // KHANDAQ (#109): show the clean visible body in the list preview, not the reply and mention
        // wire markup ([KQ|...] ... [KQ/end]). KHANDAQ (GRP-16 stage 3; task 50, docs/LONG-TEXTS.md 7.4): the
        // first part of a whole by the words of the whole, as the conversation shows it.
        let body = GroupWholeShown.plainBody(of: message) ?? message.messageText?.text ?? ""
        // KHANDAQ (owner, 28.11): a place is named, not shown as its wire text "khandaq-location:...".
        // KHANDAQ (task 27): the words as drawn, "Emoji hidden" when nothing visible is left.
        let shown = LocationMessage.parse(body) == nil ? EmojiShown.line(body) : LocationMessage.title
        return lineWords(of: shown)
    }

    /// How long the start of a text said to VoiceOver is, as the list of chats starts a text (Android's
    /// ChatListUiHelper.PREVIEW_MAX_CHARS).
    static let spokenLength = 120

    /// KHANDAQ (APP-13 i13 and i14; Android's ChatListUiHelper.clip_preview): the start of `text` as VoiceOver is told
    /// it: on one line, `spokenLength` characters at most, whole characters, the last three "..." when it is longer.
    static func spokenStart(_ text: String) -> String {
        let single = text.replacingOccurrences(of: "\n", with: " ").replacingOccurrences(of: "\r", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return single.count <= spokenLength ? single : String(single.prefix(spokenLength - 3)) + "..."
    }

    /// KHANDAQ (inbox #141): a file where the list and the peek of a chat read of it, as its notification names it
    /// (OCTPushPreview.kindForFileName) and as the lists of Android and the desktop do: a voice note, a photo and a
    /// video by what they are, any other file by its name. A voice note read "Incoming file:" and the name of its file,
    /// in a group from Android the group's id and a number ("<group id>_<number>.file.m4a").
    static func fileLine(fileName: String?, outgoing: Bool) -> String {
        switch PushPreview.Kind(rawValue: OCTPushPreview.kind(forFileName: fileName)) {
            case .voice?:
                return String(localized: "voice_message_label")
            case .photo?:
                return String(localized: "media_label_photo")
            case .video?:
                return String(localized: "media_label_video")
            default:
                let name = NameDisplay.isolate(NameDisplay.fileName(fileName))
                return String(localized: outgoing ? "chat_outgoing_file" : "chat_incoming_file") + " \(name)"
        }
    }

    /// A call under a conversation's name says what its entry in the transcript says: "Call, 24:33",
    /// "Missed call", "No answer" (the forks' "Call finished - 24:33" stood here, a hyphen for a dash).
    static func callPreview(_ call: OCTMessageCall, outgoing: Bool) -> Preview {
        return Preview(text: AirCallText.entry(answered: call.callEvent == .answered, duration: call.callDuration, incoming: !outgoing),
                       kind: .message)
    }

    /// Time for today, a relative date for anything older (KHANDAQ 09.12.2026: our words for yesterday where the
    /// language's locale has none, DateFormatter.relativeString).
    static func timeText(for date: Date, timeFormatter: DateFormatter, dateFormatter: DateFormatter) -> String {
        let isToday = (Calendar.current as NSCalendar).compare(Date(), to: date, toUnitGranularity: .day) == .orderedSame

        return isToday ? timeFormatter.string(from: date) : dateFormatter.relativeString(from: date)
    }

    /// KHANDAQ (#46): the owner-changeable topic first (an NGC group's name cannot change after creation,
    /// so a "rename" changes the topic), then the immutable name. Khandaq Community is always "Khandaq
    /// Community" (KhandaqCommunity.displayName), whatever its topic.
    static func groupTitle(for chat: OCTChat) -> String {
        return namedGroupTitle(for: chat) ?? String(localized: "group_chat_default_title")
    }

    /// KHANDAQ (task 46): the group's own title, without the word that stands in for none: the name of its link and
    /// of Share link (LINKS §5); nil for a group with no name to show.
    static func namedGroupTitle(for chat: OCTChat) -> String? {
        if let fixed = KhandaqCommunity.displayName(for: chat) {
            return fixed
        }
        // KHANDAQ (names, docs/NAMES.md §8): display-safe text (no bidi or invisible controls, one line); a topic with
        // nothing left gives way to the name.
        // KHANDAQ (task 27): as drawn, without the emoji the rules hide, before one of the two is taken: a topic of
        // nothing but such emoji gives way to the name too, as on Android (HelperGroup.get_effective_group_title).
        for raw in [chat.groupTopic, chat.groupName] {
            if let title = NameDisplay.text(raw).map(EmojiShown.drawn), !EmojiRules.isBlank(title) {
                return title
            }
        }
        return nil
    }

    // KHANDAQ (audit F-6): a history-synced row whose author could not be resolved at insert time
    // carries groupSenderPeerId == 0, exactly the shape isOutgoing() used to misread as "ours".
    // Correcting the alignment (it IS someone else's message) would otherwise make those rows start
    // counting, so a long-idle group would jump to a brand-new unread number purely on update. Keep
    // them out of the badge; attributable synced rows (peerId > 0) count exactly as they always did.
    // KHANDAQ (notification parity, 2026-11-20): peer id 0 is what the history sync gives every row whose author is
    // not in the group at that moment (left, or offline), and in Khandaq Community, where members come and go all
    // day, that was most of what it brought: new messages showed no unread. Such a row still names its author by the
    // public key frozen on it at insert, so it counts like the message of a member who is there; only a legacy
    // synced row with no key, which nobody can be named for, stays out. The badge keeps the same rule
    // (NotificationCoordinator.unreadChatsPredicate).
    static func countsAsUnread(_ message: OCTMessageAbstract) -> Bool {
        if message.isOutgoing() || message.groupSystemMessage {
            return false
        }
        // KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): a part of a whole after its first counts for nothing: the
        // whole is unread when its first part is.
        if GroupWholeShown.isHidden(message) {
            return false
        }
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md 11.4): a row of a caption that came in the fields of its file's BEGIN
        // counts for nothing: its file does.
        if BeginCaptionRows.isRow(message) {
            return false
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 7.4): a message past its end counts for nothing, whether it went yet or not.
        if AutoDeleteSweeper.isHidden(message) {
            return false
        }
        // KHANDAQ (GRP-09): a hidden member's message, and one the hide marked read, count for nothing.
        if AirHiddenMembers.countsForNothing(message) {
            return false
        }

        guard message.groupHistorySync && message.groupSenderPeerId == 0 else {
            return true
        }
        return message.messageText?.groupSenderPubkey != nil || message.messageFile?.groupSenderPubkey != nil
    }

    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): whether `message` is a row of the history of a group
    /// that stands where it came, as on Android and the desktop: it keeps when it came in tsrcvd, apart from the time
    /// it says (dateInterval), by which what is unread is told. A row of the history stored before keeps no such time.
    static func standsWhereItCame(_ message: OCTMessageAbstract) -> Bool {
        return message.groupHistorySync && message.tsrcvd > 0
    }

    /// When `message` came to this device: a row of the history that stands where it came by tsrcvd, any other by its
    /// dateInterval.
    static func arrival(of message: OCTMessageAbstract) -> TimeInterval {
        return standsWhereItCame(message) ? message.tsrcvd : message.dateInterval
    }

    /// KHANDAQ (GRP-16, rule 33): whether the last message of `chat`, a group, came after its read date as a row of the
    /// history that stands where it came: it may say a time read, or count for nothing, over rows that came unread, so
    /// what is unread is told by the rows after the read date (holdsUnread), not by it.
    static func lastMayHideUnread(_ chat: OCTChat) -> Bool {
        guard chat.isGroup, let last = chat.lastMessage, standsWhereItCame(last) else {
            return false
        }
        return last.tsrcvd > chat.lastReadDateInterval
    }

    /// KHANDAQ (task 48, C4): countsAsUnread as a query reads it at `now`, all of it but the hide of a member, whose
    /// rows AirHiddenMembers.judgedPredicate names for countsAsUnread to judge: not ours (OCTMessageAbstract
    /// isOutgoing), not a line of the group, not a part of a whole after its first, not past its end, not a synced row
    /// nobody can be named for, not a row of a caption that came in the fields of its file's BEGIN. The two say the
    /// same.
    static func countsAsUnreadPredicate(now: Date) -> NSPredicate {
        let theirs = NSPredicate(format: "groupSystemMessage == NO AND beginCaptionOf == nil"
                                 + " AND (groupHistorySync == YES OR groupSenderPeerId > 0"
                                 + " OR senderUniqueIdentifier != nil)"
                                 + " AND NOT (groupHistorySync == YES AND groupSenderPeerId == 0"
                                 + " AND (messageText == nil OR messageText.groupSenderPubkey == nil)"
                                 + " AND (messageFile == nil OR messageFile.groupSenderPubkey == nil))")
        return AutoDeleteSweeper.shown(GroupWholeShown.shown(theirs), now: now)
    }

    /// KHANDAQ (GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 1): the newest message the row of `chat` shows:
    /// its last one, unless that is of a member hidden here, then the newest of the others.
    /// KHANDAQ (inbox #285, docs/CHATLIST-LINE.md rule 8, version 3): in a chat with a person, the message its
    /// conversation shows last while the last one is a text of the person that came late (cameLate). The chat keeps the
    /// message that came last, by which the badges and the dot of the iPad tell what is unread, and a late text stands
    /// at the second it says, before messages that came before it. The row showed a text of 29.11 that came again in
    /// late December, with its time, over our text after it.
    static func shownLastMessage(in chat: OCTChat) -> OCTMessageAbstract? {
        guard let last = chat.lastMessage else {
            return nil
        }
        // KHANDAQ (task 31, docs/AUTO-DELETE.md 7.4): nor a message past its end, as after a delete. KHANDAQ (GRP-16
        // stage 3; task 50, docs/LONG-TEXTS.md 7.4): nor a part of a whole after its first: the whole stands at its
        // first part, which shows its words, as in the conversation (GroupWholeShown).
        let hidden = (chat.isGroup && AirHiddenMembers.hides(last)) || GroupWholeShown.isHidden(last)
            || AutoDeleteSweeper.isHidden(last)
        let late = !hidden && cameLate(last, in: chat)
        guard hidden || late, let realm = chat.realm else {
            return last
        }
        var all = NSPredicate(format: "chatUniqueIdentifier == %@", chat.uniqueIdentifier)
        if late {
            // The rows from the place of the late text on: one that stands before it is not the last.
            all = NSCompoundPredicate(andPredicateWithSubpredicates: [
                all, NSPredicate(format: "sortTimestamp >= %@", NSNumber(value: last.sortTimestamp)),
            ])
        }
        let shown = GroupWholeShown.shown(AutoDeleteSweeper.shown(chat.isGroup ? AirHiddenMembers.shown(all) : all))
        return OCTMessageAbstract.objects(in: realm, with: shown)
            .sortedResults(using: OCTMessageAbstract.chatOrderSortDescriptors(ascending: false))
            .firstObject() as? OCTMessageAbstract
    }

    /// KHANDAQ (inbox #285, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): whether `message`, the last of `chat`, is a text of
    /// its person that came late: it stands at the second it says, more than kOCTLiveTextWindow before it came
    /// (OCTRealmManager sortTimestampOfTextWrittenInSecond), so that messages which came before it may stand after it.
    /// A text that came live stands where it came.
    private static func cameLate(_ message: OCTMessageAbstract, in chat: OCTChat) -> Bool {
        guard !chat.isGroup, message.messageText != nil, !message.isOutgoing() else {
            return false
        }
        let place = message.sortTimestamp > 0 ? message.sortTimestamp : message.dateInterval
        return message.dateInterval - place > kOCTLiveTextWindow
    }

    /// KHANDAQ (redesign v2, C02; on Android AirRowPreview): the member a group's row names before its preview: the
    /// author of the message shown there, when it is shown as a message (not a draft, not typing), is not ours and is
    /// not a system line (which names its member itself). Empty otherwise, and for an entry that kept no name.
    /// KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): "Author not confirmed" for a row its
    /// chat names nobody over (`confirmed`, OCTSubmanagerGroups isGroupMessageAttributable): only the bubble names the
    /// author such a row claims, and the member that relayed it; it named the author the row came with.
    static func previewAuthor(of message: OCTMessageAbstract?, shownAsMessage: Bool,
                              confirmed: (OCTMessageAbstract) -> Bool) -> String {
        // KHANDAQ (GRP-16 stage 3, rule 10): nor an event taken, a service line too.
        guard shownAsMessage, let message = message, !message.isInvalidated, !message.isOutgoing(),
              !message.groupSystemMessage, !ForumTopicScreens.isEventLine(message) else {
            return ""
        }
        guard confirmed(message) else {
            return String(localized: "air_group_author_unconfirmed")
        }
        return AirGroupTranscript.authorName(of: message) ?? ""
    }

    /// KHANDAQ (GRP-09): whether `chat` holds a message after its read date that counts as unread (countsAsUnread).
    /// KHANDAQ (task 48, C4): a query answers it (countsAsUnreadPredicate); of the rows, only those a hide may judge
    /// are read, and only while none of them counts. It read every row until one counted, all of them in a chat whose
    /// rows after the read date were a hidden member's or ours.
    static func holdsUnread(_ chat: OCTChat, submanagerObjects: OCTSubmanagerObjects) -> Bool {
        // KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 46): without the rows a place of a group with topics
        // read past the floor (ForumTopicUnread).
        let predicate = ForumTopicUnread.leavingOutMarks(NSPredicate(format: "chatUniqueIdentifier == %@ AND dateInterval > %@",
                                                                     chat.uniqueIdentifier,
                                                                     NSNumber(value: chat.lastReadDateInterval)),
                                                         of: chat)
        guard let results = submanagerObjects.objects(for: .messageAbstract, predicate: predicate) else {
            return false
        }
        let counting = Results<OCTMessageAbstract>(results: results).objects(with: countsAsUnreadPredicate(now: Date()))
        guard let judged = AirHiddenMembers.judgedPredicate(after: chat.lastReadDateInterval) else {
            return counting.count > 0
        }
        if counting.objects(with: NSCompoundPredicate(notPredicateWithSubpredicate: judged)).count > 0 {
            return true
        }
        var holds = false
        read(counting.objects(with: judged)) { message in
            holds = countsAsUnread(message)
            return !holds
        }
        return holds
    }

    /// KHANDAQ (task 48, C): up to unreadCap; past 99 the badge writes "99+", and VoiceOver says what it writes.
    static func unreadCount(for chat: OCTChat,
                            submanagerGroups: OCTSubmanagerGroups,
                            submanagerObjects: OCTSubmanagerObjects) -> Int {
        // KHANDAQ (GRP-09): without those of the members hidden here.
        let privateUnread = chat.isGroup ? AirHiddenMembers.privateUnread(in: chat, groups: submanagerGroups,
                                                                          objects: submanagerObjects) : 0
        if privateUnread > 0 {
            return min(privateUnread, unreadCap)
        }

        // KHANDAQ (#G8): do NOT gate on chat.hasUnreadMessages(). The core version is date-only and
        // disagrees with the app badge (which counts by lastMessage.dateInterval > lastReadDateInterval),
        // so a chat could show a badge yet no per-row pill. The predicate below already returns 0 for a
        // fully read chat, so the guard only introduced that inconsistency.
        // KHANDAQ (27.11): the moment of the reading as an NSNumber, to the second. With %f NSPredicate takes a float,
        // which holds today's dates only to 128 s: a message read up to a minute before counted unread, or one that
        // came up to a minute after the reading did not.
        // KHANDAQ (task 48, C): the chat named as namesByLike says.
        let chatId: String = chat.uniqueIdentifier
        let format = namesByLike(chatId, submanagerObjects: submanagerObjects)
            ? "chatUniqueIdentifier LIKE %@ AND dateInterval > %@"
            : "chatUniqueIdentifier == %@ AND dateInterval > %@"
        // KHANDAQ (GRP-16 stage 3, docs/DESIGN-group-topics.md rule 46): without the rows a place of a group with topics
        // read past the floor: the unread of its places add up to it (ForumTopicUnread).
        let predicate = ForumTopicUnread.leavingOutMarks(NSPredicate(format: format, chatId,
                                                                     NSNumber(value: chat.lastReadDateInterval)),
                                                         of: chat)
        guard let results = submanagerObjects.objects(for: .messageAbstract, predicate: predicate) else {
            return 0
        }
        // KHANDAQ (#41): only genuine incoming messages count: skip outgoing messages and "X joined"
        // system notices (isOutgoing() returns NO for system messages, so guard explicitly).
        // KHANDAQ (media albums, DESIGN-media-albums.md 5.5): an album with its caption counts once.
        let withheld: (OCTMessageAbstract) -> Bool = {
            AirGroupTranscript.withholdsAuthor(of: $0, in: chat, groups: submanagerGroups)
        }
        if let count = cappedUnreadCount(of: results, isGroup: chat.isGroup, withheld: withheld).count {
            return count
        }
        return min(unreadCount(of: Results<OCTMessageAbstract>(results: results), isGroup: chat.isGroup,
                               lastRead: chat.lastReadDateInterval, now: Date(), withheld: withheld), unreadCap)
    }

    /// KHANDAQ (task 48, C): the most the unread count of a chat's row counts. Its badge writes "99+" past 99
    /// (AirCountBadge.countText), and VoiceOver says what the badge writes; no one reads more of it.
    static let unreadCap = 100
    /// KHANDAQ (task 48, C): the rows cappedUnreadCount reads at most; past them the query counts (C4).
    static let unreadRowsRead = 2_000
    /// KHANDAQ (task 48, C): a chat is named by LIKE from this many rows of its own, when they are at least the
    /// likeShare-th part of the messages of the profile (namesByLike).
    static let likeFloor = 1_000
    static let likeShare = 10

    /// KHANDAQ (task 48, C): whether the unread count names the chat by LIKE rather than by ==. Realm answers == by the
    /// index of chatUniqueIdentifier and then reads every row of the chat for the read date, though only its last rows
    /// are unread: on a computer some 0.21 µs a row of the chat, about 42 ms for 200 000 texts. LIKE uses no index and
    /// reads every row of the table, some 0.021 µs a row. So LIKE once the chat holds a tenth of the messages of the
    /// profile, from 1 000 rows; never for an id with a sign LIKE reads as a pattern (* ? \).
    static func namesByLike(_ chatId: String, submanagerObjects: OCTSubmanagerObjects) -> Bool {
        // Of an index alone Realm counts the rows without reading them.
        let own = NSPredicate(format: "chatUniqueIdentifier == %@", chatId)
        return namesByLike(chatId,
                           rows: { Int(submanagerObjects.objects(for: .messageAbstract, predicate: own)?.count ?? 0) },
                           table: { Int(submanagerObjects.objects(for: .messageAbstract, predicate: nil)?.count ?? 0) })
    }

    /// The same of a chat whose rows `rows` counts, among the rows of the table `table` counts, each counted only when
    /// the answer needs it. KHANDAQ (inbox #256): also the rows the line reads around a picture (ChatListMedia).
    static func namesByLike(_ chatId: String, rows: () -> Int, table: () -> Int) -> Bool {
        guard !chatId.contains(where: { "*?\\".contains($0) }) else {
            return false
        }
        let own = rows()
        guard own >= likeFloor else {
            return false
        }
        return own * likeShare >= table()
    }

    /// KHANDAQ (task 48, C): how many of `unread`, the rows of one chat after its read date, count, as
    /// MediaAlbumLog.unreadCount counts all of them, up to unreadCap; nil when unreadRowsRead of them were read and
    /// told neither. They are read as rows from the last the table holds, the newest as a rule, and judged here
    /// (countsAsUnread); the count stops once unreadLowerBound of those that count reaches unreadCap, which no order
    /// of the rows puts above the count of all of them. C4 counted all the unread rows of a chat by a query on each
    /// count, about a second for a chat of 200 000 texts on a computer, all of them unread or only the last; this,
    /// some 5 ms with the last unread and 24 ms with all of them (task 48, probe r3). `read` is how many rows were
    /// judged.
    static func cappedUnreadCount(of unread: RLMResults<AnyObject>, isGroup: Bool,
                                  withheld: (OCTMessageAbstract) -> Bool) -> (count: Int?, read: Int) {
        // The first object makes the rows of the query, once; their count is then theirs, with no second pass.
        guard unread.firstObject() != nil else {
            return (0, 0)
        }
        var index = Int(unread.count) - 1
        var newestFirst: [OCTMessageAbstract] = []
        var read = 0
        while true {
            // Each row counts one at most, so no fewer than unreadCap less the bound can reach it; and no fewer than
            // all before, so that the bound, which albums and files cut by the edge hold back, is made a few times.
            let bound = newestFirst.isEmpty ? 0 : unreadLowerBound(of: newestFirst.reversed(), isGroup: isGroup,
                                                                   withheld: withheld)
            if bound >= unreadCap {
                return (unreadCap, read)
            }
            if read >= unreadRowsRead {
                return (nil, read)
            }
            let wanted = max(unreadCap - bound, newestFirst.count)
            var added = 0
            while index >= 0 && read < unreadRowsRead && added < wanted {
                if let message = unread.object(at: UInt(index)) as? OCTMessageAbstract, !message.isInvalidated,
                   countsAsUnread(message) {
                    newestFirst.append(message)
                    added += 1
                }
                index -= 1
                read += 1
            }
            if index < 0 {
                let count = MediaAlbumLog.unreadCount(of: newestFirst.reversed(), isGroup: isGroup,
                                                      countsAsUnread: { _ in true }, withheld: withheld)
                return (min(count, unreadCap), read)
            }
        }
    }

    /// KHANDAQ (task 48, C): what `counting`, some of the rows that count of one chat in the order of the table, count
    /// at least of all those rows, whichever they are: MediaAlbumLog.unreadCount of them, less what their albums
    /// (MediaAlbumLog.albumsSurplus) and forwarded files (ForwardLineLog.filesWithoutTheirLines) may count more there.
    ///
    /// Why (MediaAlbum.assemble, ForwardLine.linesOf): each row of all of them is of one entry of the count, which
    /// shows one row: an album's grid with its items, copies and caption, an item with its copies where no grid forms,
    /// any other row on its own; but a forwarded file that counts with its line shows none. Some of the rows count
    /// more than all of them only by the rows they show of an entry beyond the one it shows among all of them.
    /// - An album: of its grid among all the rows, at most its files there and its caption show, where one shows among
    ///   all: at most its files there more. Of an album there whole, each index once, the files show one row, so only
    ///   its caption may show apart, one more: in a group, where it goes by the 5 s after the last item, and only when
    ///   the tag says the album has one; to a person it goes by its tag, with its album there as among all the rows.
    /// - A forwarded file with no line there may show where all of them count it with its line: one more each.
    /// - Any other row shows there as among all of them, or not: a text an album takes there as its caption, a file
    ///   whose line there is a later text.
    /// The rows go in the order of the table, as all of them do, so that rows of one time sort as among all of them.
    static func unreadLowerBound(of counting: [OCTMessageAbstract], isGroup: Bool,
                                 withheld: (OCTMessageAbstract) -> Bool) -> Int {
        return MediaAlbumLog.unreadCount(of: counting, isGroup: isGroup, countsAsUnread: { _ in true },
                                         withheld: withheld)
            - MediaAlbumLog.albumsSurplus(of: counting, isGroup: isGroup, withheld: withheld)
            - ForwardLineLog.filesWithoutTheirLines(counting, isGroup: isGroup, withheld: withheld)
    }

    /// KHANDAQ (task 48, C4): how many of `unread`, the rows of one chat after its read date `lastRead`, count, as
    /// MediaAlbumLog.unreadCount counts them: those countsAsUnread counts, an album with its caption once and a
    /// forwarded file with its line once. A query counts them (countsAsUnreadPredicate); read into objects are only
    /// the rows that may change that number: those a hide may judge (AirHiddenMembers.judgedPredicate) and those an
    /// album or a line may join (rowsThatMayJoin). The count read every row into an object on each build of the list,
    /// with what countsAsUnread reads of it: on a computer 39 000 unread texts held some 21 MB until the build was
    /// over.
    static func unreadCount(of unread: Results<OCTMessageAbstract>, isGroup: Bool, lastRead: TimeInterval, now: Date,
                            withheld: (OCTMessageAbstract) -> Bool) -> Int {
        let counting = unread.objects(with: countsAsUnreadPredicate(now: now))
        var count = counting.count
        if count > 0, let judged = AirHiddenMembers.judgedPredicate(after: lastRead) {
            read(counting.objects(with: judged)) { message in
                if !countsAsUnread(message) {
                    count -= 1
                }
                return true
            }
        }
        guard count > 0 else {
            return 0
        }
        let joining = rowsThatMayJoin(counting, isGroup: isGroup)
        guard !joining.isEmpty else {
            return count
        }
        let counted = joining.filter { !$0.isInvalidated && countsAsUnread($0) }.count
        let joined = MediaAlbumLog.unreadCount(of: joining, isGroup: isGroup, countsAsUnread: countsAsUnread,
                                               withheld: withheld)
        return count - counted + joined
    }

    /// A stretch of dates or of places in the log, its ends included.
    private typealias Span = (from: TimeInterval, to: TimeInterval)

    /// The seconds after a file within which a group's caption (MediaAlbum.captionWindowMs) or line
    /// (ForwardLine.lineMs) may be dated, and how much wider the stretches that look for them are than the
    /// milliseconds the two read the rows in.
    private static let joinSeconds = TimeInterval(max(MediaAlbum.captionWindowMs, ForwardLine.lineMs)) / 1000
    private static let joinMargin: TimeInterval = 0.01

    /// KHANDAQ (task 48, C4): the rows of `counting` an album or the line of a forwarded file may join, in the order
    /// of the query, as MediaAlbumLog.unreadCount sorted all of them; none when none may. Of the others none changes
    /// the number: each counts one. A file joins by the tag that is its id: an album's, a forward's, a circle's. To a
    /// person a caption and a line join by theirs. In a group they go by time: a caption is a text within 5 s after
    /// the last item of its album, a line the next row of the file's author when it is dated within 5 s after the
    /// file (ForwardLine.linesOf). So the rows within 5 s after each such file, and, for a file a line may follow,
    /// every row that sorts between it and the last of those, which may stand between the file and its line.
    static func rowsThatMayJoin(_ counting: Results<OCTMessageAbstract>, isGroup: Bool) -> [OCTMessageAbstract] {
        func tagged(_ key: String, by prefixes: [String]) -> NSPredicate {
            return NSCompoundPredicate(orPredicateWithSubpredicates: prefixes.map {
                NSPredicate(format: "%K BEGINSWITH[c] %@", key, $0)
            })
        }
        let taggedFiles = tagged(isGroup ? "messageFile.groupMsgIdHashHex" : "messageFile.fileIdHex",
                                 by: [MediaAlbum.tagPrefixHex, ForwardLine.tagPrefixHex, VideoMessage.tagPrefixHex])
        guard isGroup else {
            let taggedTexts = tagged("messageText.msgv3HashHex",
                                     by: [MediaAlbum.tagPrefixHex, ForwardLine.tagPrefixHex])
            return allOf(counting.objects(with: NSCompoundPredicate(orPredicateWithSubpredicates: [taggedFiles,
                                                                                                    taggedTexts])))
        }
        let files = allOf(counting.objects(with: taggedFiles))
        guard !files.isEmpty else {
            return []
        }
        let noFile = NSPredicate(format: "messageFile == nil")
        func after(_ file: OCTMessageAbstract) -> Span {
            return (file.dateInterval - joinMargin, file.dateInterval + joinSeconds + joinMargin)
        }
        let windows = merged(files.map(after))
        let near = NSCompoundPredicate(andPredicateWithSubpredicates: [noFile, within(windows, key: "dateInterval")])
        let first = NSCompoundPredicate(orPredicateWithSubpredicates: [taggedFiles, near])
        let rows = allOf(counting.objects(with: first))
        var spans: [Span] = []
        for file in files where ForwardLine.saysALineFollows(ForwardLineLog.idOf(file, isGroup: true)) {
            let window = after(file)
            let last = rows.filter { row in
                row.messageFile == nil && row.dateInterval >= window.from && row.dateInterval <= window.to
            }.map { $0.sortTimestamp }.max()
            if let last = last, last >= file.sortTimestamp {
                spans.append((file.sortTimestamp, last))
            }
        }
        guard !spans.isEmpty else {
            return rows
        }
        let between = NSCompoundPredicate(andPredicateWithSubpredicates: [noFile,
                                                                          within(merged(spans), key: "sortTimestamp")])
        let beyond = NSCompoundPredicate(andPredicateWithSubpredicates: [
            between, NSCompoundPredicate(notPredicateWithSubpredicate: within(windows, key: "dateInterval")),
        ])
        guard counting.objects(with: beyond).count > 0 else {
            return rows
        }
        return allOf(counting.objects(with: NSCompoundPredicate(orPredicateWithSubpredicates: [first, between])))
    }

    /// The rows of `results`; a query that finds none is counted, not read, which would set up its notifier.
    private static func allOf(_ results: Results<OCTMessageAbstract>) -> [OCTMessageAbstract] {
        return results.count > 0 ? results.allObjects() : []
    }

    /// `spans`, those that meet joined into one.
    private static func merged(_ spans: [Span]) -> [Span] {
        var joined: [Span] = []
        for span in spans.sorted(by: { $0.from < $1.from }) {
            if let last = joined.last, span.from <= last.to {
                joined[joined.count - 1].to = max(last.to, span.to)
            }
            else {
                joined.append(span)
            }
        }
        return joined
    }

    /// The rows whose `key` is within any of `spans`; the ends as NSNumbers, which hold a date to the microsecond (a
    /// %f is a float).
    private static func within(_ spans: [Span], key: String) -> NSPredicate {
        return NSCompoundPredicate(orPredicateWithSubpredicates: spans.map { span in
            NSPredicate(format: "%K >= %@ AND %K <= %@", key, NSNumber(value: span.from), key, NSNumber(value: span.to))
        })
    }

    /// Reads `rows` one by one while `each` says to go on, a thousand to an autorelease pool, so that what they read
    /// goes as it is read.
    private static func read(_ rows: Results<OCTMessageAbstract>, while each: (OCTMessageAbstract) -> Bool) {
        let total = rows.count
        var index = 0
        var goesOn = true
        while goesOn, index < total {
            autoreleasepool {
                let end = min(index + 1000, total)
                while goesOn, index < end {
                    if let message = rows.object(at: index) {
                        goesOn = each(message)
                    }
                    index += 1
                }
            }
        }
    }

    /// KHANDAQ (X-1, docs/MESSAGE-MENU.md section 5.1; docs/GROUP-SETTINGS.md section 8, rule 5): Delete of a group asks
    /// once, "Delete %1?": the group, its messages and its files go from this device, left first while we are a member.
    /// It asked to clear the history or to leave the group. The caller presents the sheet (E21: from below on the phone).
    static func groupDeleteQuestion(for chat: OCTChat, submanagerGroups: OCTSubmanagerGroups, source: UIView?) -> UIAlertController {
        let name = NameDisplay.isolate(groupTitle(for: chat))
        return AirConfirm.sheet(title: String(localized: "air_group_delete_title_format", name),
                                message: String(localized: "air_group_delete_message"),
                                verb: String(localized: "alert_delete"),
                                source: source) { [weak submanagerGroups] in
            guard let submanagerGroups = submanagerGroups, !chat.isInvalidated else {
                return
            }
            leaveAndRemove(chat, submanagerGroups: submanagerGroups)
        }
    }

    // KHANDAQ (Figma): mass delete from the multi-select edit mode. 1:1 chats are removed with their
    // messages; groups are left (best effort) and removed: the same semantics as the row-level
    // destructive actions, applied without per-chat prompts (the caller confirms once for all).
    static func removeChats(_ chats: [OCTChat], submanagerChats: OCTSubmanagerChats, submanagerGroups: OCTSubmanagerGroups) {
        for chat in chats {
            if chat.isGroup {
                leaveAndRemove(chat, submanagerGroups: submanagerGroups)
            }
            else {
                // KHANDAQ (a chat's own sound, 30.11.2026): its sound goes with it.
                ChatNotifications.chatWillBeDeleted(chat)
                submanagerChats.removeAllMessages(in: chat, removeChat: true)
            }
        }
    }

    /// The tile a chat has in the list: the bookmark of Saved Messages, the logo of the app for Khandaq Community, the
    /// initials of a group or a person in their tone. A person's photo, when there is one, goes over it.
    static func tileStyle(for chat: OCTChat, title: String) -> AirTileView.Style {
        if chat.isSavedMessages {
            return .saved
        }
        if chat.isGroup {
            if KhandaqCommunity.isCommunity(chat) {
                return .community
            }
            return .group(initials: AirInitials.from(title), tone: AirTone.index(for: chat.uniqueIdentifier))
        }
        let friend = chat.friends.lastObject() as? OCTFriend
        let key: String = friend?.publicKey ?? chat.uniqueIdentifier ?? ""
        return .person(initials: AirInitials.from(title), tone: AirTone.index(for: key))
    }

    /// The read-only conversation shown when a row is pressed and held. It has no side effects and
    /// does not mark anything read (KHANDAQ #13).
    /// KHANDAQ (inbox #24, 27.11): with the tile of the row (tileStyle), and in a group with the authors over the
    /// entries; a group's preview had letters in a circle instead of the logo of Khandaq Community, and bubbles
    /// without names, as the talk of two.
    /// KHANDAQ (inbox #28, 28.11): the entries quote the messages they answer and show photos, videos and places as the
    /// conversation does; submanagerChats tells which quoted messages were deleted here.
    static func previewController(for chat: OCTChat,
                                  theme: Theme,
                                  submanagerChats: OCTSubmanagerChats?,
                                  submanagerGroups: OCTSubmanagerGroups,
                                  submanagerObjects: OCTSubmanagerObjects) -> ChatPreviewController {
        let title: String
        var photo: UIImage?

        if chat.isSavedMessages {
            // KHANDAQ (#109/#110): the long-press peek of Saved Messages shows its own title and the
            // bookmark, not the 1:1 fallback "deleted contact" (Saved Messages has no friend).
            title = String(localized: "saved_messages_title")
        }
        else if chat.isGroup {
            title = groupTitle(for: chat)
            // KHANDAQ (GRP-25, docs/GROUP-PHOTO.md rule 34): the preview of a long press stands under the group's photo.
            photo = AirGroupPhoto.image(of: chat)
        }
        else {
            let friend = chat.friends.lastObject() as? OCTFriend
            title = friend?.displayName ?? String(localized: "contact_deleted")
            photo = friend?.avatarData.flatMap { UIImage(data: $0) }
        }

        // KHANDAQ (0.2.56): in the conversation's order (OCTMessageAbstract.chatOrderSortDescriptors), so the
        // preview shows the parts of a long text as the conversation does. KHANDAQ (inbox #28): and the messages the
        // conversation shows: a group's notices only while its settings show them (ChatGroupController.makeMessagesResults).
        let showsNotices = !chat.isGroup || UserDefaultsManager().groupShowSystemMessages
        let format = showsNotices
            ? "chatUniqueIdentifier == %@"
            : "chatUniqueIdentifier == %@ AND (groupSystemMessage == NO OR \(AutoDeleteWords.lineFormat))"
        // KHANDAQ (GRP-09): and not the messages of the members hidden here. KHANDAQ (task 31, docs/AUTO-DELETE.md 7.4;
        // the audit of MSG-34, 2k): nor a message past its end, as the conversation leaves it out. KHANDAQ (task 50,
        // MSG-44, docs/LONG-TEXTS.md 7.4): nor the parts of a whole after its first, which shows its words.
        let allMessages = submanagerObjects.messages(predicate: GroupWholeShown.shown(AutoDeleteSweeper.shown(
            AirHiddenMembers.shown(NSPredicate(format: format, chat.uniqueIdentifier)))))
            .sortedResultsUsingDescriptors(OCTMessageAbstract.chatOrderSortDescriptors(ascending: true))

        var recent = [OCTMessageAbstract]()
        let total = allMessages.count
        var index = max(0, total - 24)
        while index < total {
            recent.append(allMessages[index])
            index += 1
        }

        // A quote of a message deleted here says so, as in the conversation (inbox #10).
        let deletedReplyTargets = ChatDeletedReplyTargets(chat: chat, submanagerChats: submanagerChats)
        // KHANDAQ (inbox #81): the tiles of the members known as contacts show their photos, as in the conversation.
        let memberPhotos = AirMemberPhotos()
        if chat.isGroup {
            memberPhotos.reload(chat: chat, submanagerGroups: submanagerGroups, submanagerObjects: submanagerObjects)
        }
        // KHANDAQ (names, docs/NAMES.md §9): a quote names its author as this device does, as in the conversation.
        // KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): and says what the conversation says of it, the words
        // now of the message it quotes, by the rule of the conversation (MessageReplyHelper.namedHere): the names as
        // ChatPrivateController and ChatGroupController give them, our key as theirs.
        let person = chat.isGroup || chat.isSavedMessages ? nil : chat.friends.lastObject() as? OCTFriend
        let replyAuthorNames = chat.isGroup
            ? ReplyAuthorNames(people: AirGroupMembers.load(chat: chat, submanagerGroups: submanagerGroups)
                .map { (key: $0.publicKey, name: $0.cleanName == "" ? "" : $0.name, alias: "") }, role: .member)
            : ReplyAuthorNames(people: [(key: person?.publicKey, name: person?.cleanName ?? "",
                                         alias: NameDisplay.clean(person?.nickname))], role: .contact)
        let ownTail = MessageReplyHelper.pubkeyTail(chat.isGroup ? submanagerGroups.groupSelfPublicKey(for: chat)
                                                                 : MessageForwarder.toxManager?.user.publicKey)
        let authors: ReplyTargetMatcher.Authors = chat.isGroup
            ? .group(ownTail: ownTail)
            : .direct(ownTail: ownTail, personTail: MessageReplyHelper.pubkeyTail(person?.publicKey))
        let entries = ChatPreviewController.entries(of: recent, in: chat, groups: submanagerGroups,
                                                    memberPhotos: memberPhotos.byMember) { reply, message in
            let headsChat = ReplyHeads.chat(near: { ReplyTargetMatcher.messagesNear($0, in: allMessages) },
                                            reply: message,
                                            authors: authors,
                                            names: replyAuthorNames,
                                            ownTail: ownTail,
                                            isGroup: chat.isGroup,
                                            withholds: { message in
                                                chat.isGroup && AirGroupTranscript.withholdsAuthor(of: message, in: chat,
                                                                                                    groups: submanagerGroups)
                                            },
                                            deletedWithin: { deletedReplyTargets.deleted(fromMs: $0, toMs: $1) })
            return MessageReplyHelper.namedHere(deletedReplyTargets.marked(reply, of: message, in: allMessages),
                                                in: headsChat,
                                                ourReply: message.isOutgoing())
        }

        return ChatPreviewController(theme: theme,
                                     title: title,
                                     tile: tileStyle(for: chat, title: title),
                                     photo: photo,
                                     entries: entries,
                                     chatKey: ChatWallpaperTarget.key(of: chat))
    }

    /// The group is left (when toxcore still has it) and goes from this device with what it kept here. KHANDAQ (MED-16,
    /// docs/GROUP-SETTINGS.md section 8 rule 5): the groups submanager leaves it once the members that send its files
    /// were told they stopped (STOP); once left, a member alone can be told nothing.
    static func leaveAndRemove(_ chat: OCTChat, submanagerGroups: OCTSubmanagerGroups) {
        // Read while the chat is still there: removing it below invalidates it.
        KhandaqCommunity.willLeave(chat)
        // KHANDAQ (mute for a time, 30.11.2026): and its muted_until and sound on this device.
        ChatNotifications.forget(chat)
        // KHANDAQ (task 16, stage 3, part 2): and its own wallpaper.
        ThemeAppearance.resetChatBackground(chat: ChatWallpaperTarget.key(of: chat))
        // KHANDAQ (0.2.60): our invitations to it that wait for their contacts go too.
        AirLocalStore.shared.dropOutgoingInvites(groupKey: chat.groupChatIdHex ?? "")
        // KHANDAQ (29.11.2026, inbox #70): and which of its members each contact said they are.
        AirLocalStore.shared.dropInviteMembers(groupKey: chat.groupChatIdHex ?? "")
        // The local chat goes if the tox leave fails too (already left, disconnected).
        submanagerGroups.removeAllMessages(in: chat, removeChat: true, leaveGroup: true)
    }
}

extension AirUnreadBand {
    /// KHANDAQ (ideas 1): the band over a conversation's messages, newest first, by the rule the unread
    /// count keeps: a message's dateInterval against the read date, and only what countsAsUnread counts
    /// (not your own messages, not the notices of a group, not a synced row nobody can be named for).
    /// KHANDAQ (task 48 F): past AirUnreadBand.messagesWalked of them, which is the first message that came by the read
    /// date is asked of the log (firstCame), not read from it message by message.
    /// KHANDAQ (task 48 H): and so is which of those above that first one is the oldest that counts (oldestCounting).
    /// `judge` is countsAsUnread; a test counts what it is asked.
    /// KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.8 rule 33): a row of the history that stands where it came came
    /// when its tsrcvd says (ChatListContent.arrival(of:)), and counts only when the time it says is after the read
    /// date, as the unread count tells it: one that came after the read and says a time before it is read.
    init(messages: Results<OCTMessageAbstract>, lastRead: TimeInterval,
         judge: @escaping (OCTMessageAbstract) -> Bool = ChatListContent.countsAsUnread) {
        let readUntil = lastRead - AirUnreadBand.creationLead
        self.init(count: messages.count,
                  lastRead: lastRead,
                  arrival: { ChatListContent.arrival(of: messages[$0]) },
                  countsAsUnread: { messages[$0].dateInterval > readUntil && judge(messages[$0]) },
                  id: { messages[$0].uniqueIdentifier },
                  boundary: { AirUnreadBand.firstCame(by: $0, in: messages) },
                  oldestCounting: { readUntil, range in
                      AirUnreadBand.oldestCounting(among: range, cameAfter: readUntil, in: messages, judge: judge)
                  })
    }

    /// KHANDAQ (task 48 H): the index in `messages` (newest first) of the oldest of those in `range` that counts as
    /// unread, every one of them having come after `readUntil`; `range.upperBound` for none, nil when the log cannot
    /// say. It is looked for (AirUnreadBand.oldestCounting(among:candidates:listIndex:counts:)) among the messages a
    /// query of the same list finds, in its order: those that came after `readUntil` and count as the query of the
    /// unread count reads them (ChatListContent.countsAsUnreadPredicate). Each of them it asks of is judged (`judge`)
    /// for the hide of a member, which the query leaves to it. A message the query does not count is not read at all.
    static func oldestCounting(among range: Range<Int>,
                               cameAfter readUntil: TimeInterval,
                               in messages: Results<OCTMessageAbstract>,
                               now: Date = Date(),
                               judge: (OCTMessageAbstract) -> Bool = ChatListContent.countsAsUnread) -> Int? {
        let came = NSPredicate(format: "dateInterval > %@", NSNumber(value: readUntil))
        let counting = messages.objects(with: NSCompoundPredicate(andPredicateWithSubpredicates: [
            came, ChatListContent.countsAsUnreadPredicate(now: now)
        ]))
        return AirUnreadBand.oldestCounting(among: range,
                                            candidates: counting.count,
                                            listIndex: { position in
                                                autoreleasepool {
                                                    counting.object(at: position).map(messages.indexOfObject) ?? -1
                                                }
                                            },
                                            counts: { position in
                                                autoreleasepool { counting.object(at: position).map(judge) ?? false }
                                            })
    }

    /// KHANDAQ (task 48 F): the index in `messages` (newest first) of the first of them that came by `readUntil`: a
    /// query of the same list for those that came by then, in its order, its first message found in the list;
    /// `messages.count` for none, nil when the list does not hold it. KHANDAQ (GRP-16, rule 33): not a row of the
    /// history that came after it, whatever time it says (ChatListContent.arrival(of:)).
    static func firstCame(by readUntil: TimeInterval, in messages: Results<OCTMessageAbstract>) -> Int? {
        let until = NSNumber(value: readUntil)
        let came = messages.objects(with: NSPredicate(format: "dateInterval <= %@"
                                                          + " AND NOT (groupHistorySync == YES AND tsrcvd > %@)",
                                                      until, until))
        guard let first = came.object(at: 0) else {
            return messages.count
        }
        let index = messages.indexOfObject(first)
        return index >= 0 ? index : nil
    }
}

// MARK: - The words of the line under the name (task 54, docs/CHATLIST-LINE.md)

extension ChatListContent {
    /// Rule 1: the line breaks, each of them a space, CR LF one.
    static let lineBreaks: Set<UInt32> = [0x000A, 0x000D, 0x0085, 0x2028, 0x2029]

    /// Rule 2: what is no words: White_Space, Default_Ignorable_Code_Point and U+2800 of Unicode 15.1, as
    /// tools/chatlist-line/line_vectors.json holds them. The blank of the emoji rules (EmojiRules) is among them.
    static let noWordRanges: [ClosedRange<UInt32>] = [
        0x0009...0x000D, 0x0020...0x0020, 0x0085...0x0085, 0x00A0...0x00A0, 0x00AD...0x00AD, 0x034F...0x034F,
        0x061C...0x061C, 0x115F...0x1160, 0x1680...0x1680, 0x17B4...0x17B5, 0x180B...0x180F, 0x2000...0x200F,
        0x2028...0x202F, 0x205F...0x206F, 0x2800...0x2800, 0x3000...0x3000, 0x3164...0x3164, 0xFE00...0xFE0F,
        0xFEFF...0xFEFF, 0xFFA0...0xFFA0, 0xFFF0...0xFFF8, 0x1BCA0...0x1BCA3, 0x1D173...0x1D17A, 0xE0000...0xE0FFF,
    ]

    /// Rule 4: those of them that join the code point before them, as a grapheme cluster takes them: the combining
    /// grapheme joiner, the inherent vowels of Khmer, the free variation selectors of Mongolian, the zero width
    /// non-joiner and joiner, the variation selectors and the tags.
    static let joiningRanges: [ClosedRange<UInt32>] = [
        0x034F...0x034F, 0x17B4...0x17B5, 0x180B...0x180D, 0x180F...0x180F, 0x200C...0x200D, 0xFE00...0xFE0F,
        0xE0020...0xE007F, 0xE0100...0xE01EF,
    ]

    /// Rule 4: those of them that stay at the ends, in their order, as they set the direction of the line: the Arabic
    /// letter mark, the left-to-right and right-to-left marks, the embeddings and overrides, and the isolates.
    static let directionRanges: [ClosedRange<UInt32>] = [
        0x061C...0x061C, 0x200E...0x200F, 0x202A...0x202E, 0x2066...0x2069,
    ]

    /// Whether `point` is a mark of direction that stays at an end (rule 4).
    static func setsDirection(_ point: UInt32) -> Bool {
        return directionRanges.contains { $0.contains(point) }
    }

    /// Whether `point` is no words (rule 2).
    static func isNoWords(_ point: UInt32) -> Bool {
        if point > 0x0020 && point < 0x007F {
            return false
        }
        return noWordRanges.contains { $0.contains(point) }
    }

    /// The words of `text` as the line shows them (rules 1 to 4): its line breaks spaces, without what is no words
    /// before its first word and after its last one, the joining ones right after the last kept with it, as they are
    /// part of it (the selector of an emoji, the tags of a flag), and the marks of direction at the ends kept in their
    /// order. Nil when the text has no words (rule 3).
    static func lineWords(of text: String) -> String? {
        var scalars = [Unicode.Scalar]()
        scalars.reserveCapacity(text.unicodeScalars.count)
        var previous: UInt32 = 0
        for scalar in text.unicodeScalars {
            let point = scalar.value
            defer {
                previous = point
            }
            if point == 0x000A && previous == 0x000D {
                continue
            }
            scalars.append(lineBreaks.contains(point) ? " " : scalar)
        }
        guard let first = scalars.firstIndex(where: { !isNoWords($0.value) }),
              let last = scalars.lastIndex(where: { !isNoWords($0.value) }) else {
            return nil
        }
        var end = last + 1
        while end < scalars.count && joiningRanges.contains(where: { $0.contains(scalars[end].value) }) {
            end += 1
        }
        var words = String.UnicodeScalarView()
        words.append(contentsOf: scalars[..<first].filter { setsDirection($0.value) })
        words.append(contentsOf: scalars[first..<end])
        words.append(contentsOf: scalars[end...].filter { setsDirection($0.value) })
        return String(words)
    }
}
